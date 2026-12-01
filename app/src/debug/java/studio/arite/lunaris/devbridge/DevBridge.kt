package studio.arite.lunaris.devbridge

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageInstaller
import android.graphics.Bitmap
import android.graphics.Canvas
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import studio.arite.lunaris.BuildConfig
import studio.arite.lunaris.display.Compositor
import studio.arite.lunaris.runtime.RuntimeService
import studio.arite.lunaris.runtime.WineRuntime
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.lang.ref.WeakReference
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

internal object DevBridge {
    const val TAG = "LunarisBridge"

    private lateinit var app: Application
    @Volatile private var started = false
    @Volatile private var current: WeakReference<Activity>? = null

    private val pool = Executors.newCachedThreadPool()
    private val killer = Executors.newSingleThreadScheduledExecutor()
    private val copyHandler by lazy { Handler(HandlerThread("dev-bridge-copy").apply { start() }.looper) }

    fun start(application: Application) {
        if (started || BuildConfig.BRIDGE_TOKEN.isEmpty()) return
        started = true
        app = application
        app.registerActivityLifecycleCallbacks(ActivityTracker)
        thread(name = "dev-bridge", isDaemon = true) {
            try {
                serve()
            } catch (e: IOException) {
                Log.e(TAG, "bridge stopped", e)
            }
        }
    }

    private fun serve() {
        val allowed = BuildConfig.BRIDGE_ALLOW.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        ServerSocket(BuildConfig.BRIDGE_PORT).use { server ->
            Log.i(TAG, "listening on :${BuildConfig.BRIDGE_PORT}")
            while (true) {
                val socket = server.accept()
                val remote = socket.inetAddress
                val address = remote.hostAddress.orEmpty()
                if (!remote.isLoopbackAddress && address !in allowed) {
                    Log.w(TAG, "rejected $address")
                    socket.close()
                    continue
                }
                pool.execute { socket.use(::handle) }
            }
        }
    }

    private class Request(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, String>,
        val length: Long,
        val body: InputStream,
    )

    private fun handle(socket: Socket) {
        val input = socket.getInputStream().buffered()
        val out = socket.getOutputStream().buffered()
        val req = readRequest(input) ?: return
        try {
            if (!authorized(req)) return respond(out, 401, "unauthorized\n")
            if (req.headers["expect"].equals("100-continue", ignoreCase = true)) {
                out.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                out.flush()
            }
            when (req.method to req.path) {
                "GET" to "/ping" -> respond(out, 200, ping())
                "POST" to "/exec" -> exec(req, out)
                "GET" to "/file" -> download(req, out)
                "PUT" to "/file" -> upload(req, out)
                "GET" to "/screenshot" -> screenshot()
                    ?.let { respond(out, 200, it, "image/png") }
                    ?: respond(out, 503, "no visible activity\n")
                "GET" to "/icon" -> respond(out, 200, icon(req), "image/png")
                "PUT" to "/install", "POST" to "/install" -> respond(out, 200, install(req))
                "POST" to "/start" -> respond(out, 200, startActivity(req))
                "POST" to "/ime" -> respond(out, 200, ime(req))
                "POST" to "/wine" -> respond(out, 200, wine(req))
                "GET" to "/probe" -> respond(out, 200, probe())
                "POST" to "/click" -> respond(out, 200, click(req))
                else -> respond(out, 404, "not found\n")
            }
        } catch (e: Exception) {
            Log.e(TAG, "${req.method} ${req.path} failed", e)
            runCatching { respond(out, 500, "${e.javaClass.simpleName}: ${e.message}\n") }
        }
    }

    private fun authorized(req: Request): Boolean {
        val given = req.headers["authorization"]?.removePrefix("Bearer ")?.trim() ?: return false
        return MessageDigest.isEqual(given.toByteArray(), BuildConfig.BRIDGE_TOKEN.toByteArray())
    }

    private fun ping(): String =
        "lunaris ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n" +
            "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), " +
            "${Build.SUPPORTED_ABIS.joinToString()}\n" +
            "data: ${app.dataDir}\n"

    private fun exec(req: Request, out: OutputStream) {
        val command = req.body.readBytes().toString(Charsets.UTF_8)
        val timeout = req.query["timeout"]?.toLongOrNull() ?: 120
        val process = ProcessBuilder("sh", "-c", command)
            .directory(app.dataDir)
            .redirectErrorStream(true)
            .apply {
                environment()["HOME"] = app.filesDir.path
                environment()["TMPDIR"] = app.cacheDir.path
            }
            .start()
        process.outputStream.close()
        val watchdog = killer.schedule({ process.destroyForcibly() }, timeout, TimeUnit.SECONDS)
        try {
            writeHead(out, 200, "text/plain; charset=utf-8", null)
            val buffer = ByteArray(8192)
            val stream = process.inputStream
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                out.flush()
            }
            out.write("\n[exit ${process.waitFor()}]\n".toByteArray())
            out.flush()
        } catch (e: IOException) {
            process.destroyForcibly()
        } finally {
            watchdog.cancel(false)
        }
    }

    private fun resolve(path: String?): File? = when {
        path.isNullOrEmpty() -> null
        path.startsWith("/") -> File(path)
        else -> File(app.dataDir, path)
    }

    private fun download(req: Request, out: OutputStream) {
        val file = resolve(req.query["path"]) ?: return respond(out, 400, "path required\n")
        when {
            file.isDirectory -> {
                val listing = file.listFiles().orEmpty().sortedBy { it.name }.joinToString("") {
                    if (it.isDirectory) "${it.name}/\n" else "${it.name}\t${it.length()}\n"
                }
                respond(out, 200, listing)
            }
            file.isFile -> {
                writeHead(out, 200, "application/octet-stream", file.length())
                file.inputStream().use { it.copyTo(out) }
                out.flush()
            }
            else -> respond(out, 404, "no such file: $file\n")
        }
    }

    private fun upload(req: Request, out: OutputStream) {
        val file = resolve(req.query["path"]) ?: return respond(out, 400, "path required\n")
        file.parentFile?.mkdirs()
        val written = file.outputStream().use { req.body.copyTo(it) }
        respond(out, 200, "wrote $written bytes to $file\n")
    }

    private fun screenshot(): ByteArray? {
        val activity = current?.get() ?: return null
        val latch = CountDownLatch(1)
        var png: ByteArray? = null
        Handler(Looper.getMainLooper()).post {
            val window = activity.window
            val view = window.decorView
            if (view.width == 0 || view.height == 0) {
                latch.countDown()
                return@post
            }
            // The window's views and a SurfaceView's content are separate layers: copy both and
            // lay the views, which are see-through over the SurfaceView, on top.
            val surfaceView = findSurfaceView(view)
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            val views = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            val finish = {
                png = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
                bitmap.recycle()
                views.recycle()
                latch.countDown()
            }
            val copyViews = {
                PixelCopy.request(window, views, { result ->
                    if (result == PixelCopy.SUCCESS) Canvas(bitmap).drawBitmap(views, 0f, 0f, null)
                    finish()
                }, copyHandler)
            }
            try {
                if (surfaceView == null) {
                    copyViews()
                } else {
                    val surface = Bitmap.createBitmap(surfaceView.width, surfaceView.height, Bitmap.Config.ARGB_8888)
                    PixelCopy.request(surfaceView, surface, { result ->
                        if (result == PixelCopy.SUCCESS) {
                            val at = IntArray(2).also(surfaceView::getLocationInWindow)
                            Canvas(bitmap).drawBitmap(surface, at[0].toFloat(), at[1].toFloat(), null)
                        }
                        surface.recycle()
                        Handler(Looper.getMainLooper()).post { copyViews() }
                    }, copyHandler)
                }
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "screenshot failed", e)
                bitmap.recycle()
                views.recycle()
                latch.countDown()
            }
        }
        latch.await(5, TimeUnit.SECONDS)
        return png
    }

    private fun findSurfaceView(view: View): SurfaceView? {
        if (view is SurfaceView && view.width > 0 && view.height > 0 && view.holder.surface.isValid) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) findSurfaceView(view.getChildAt(i))?.let { return it }
        return null
    }

    /** The body is the activity, then optional `key=value` string extras, one per line. */
    private fun startActivity(req: Request): String {
        val lines = req.body.readBytes().toString(Charsets.UTF_8).lines().map { it.trim() }.filter { it.isNotEmpty() }
        val name = lines.firstOrNull().orEmpty()
        val className = if (name.startsWith(".")) app.packageName + name else name
        require(className.startsWith(app.packageName + ".")) { "not a Lunaris activity: $className" }
        val intent = Intent().setClassName(app.packageName, className)
        lines.drop(1).forEach { line ->
            val (key, value) = line.split('=', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
            intent.putExtra(key, value)
        }
        val activity = current?.get()
        Handler(Looper.getMainLooper()).post {
            if (activity != null) activity.startActivity(intent)
            else app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        return "started $className\n"
    }

    /** Feeds text to the focused Wine window as if an IME produced it. */
    // A left click at display pixels, straight to the compositor as a mouse would send it.
    private fun click(req: Request): String {
        val x = req.query["x"]?.toFloatOrNull() ?: return "x and y are display pixels\n"
        val y = req.query["y"]?.toFloatOrNull() ?: return "x and y are display pixels\n"
        Compositor.pointer(Compositor.POINTER_MOVE, x, y)
        Compositor.pointer(Compositor.POINTER_DOWN, x, y)
        Thread.sleep(40)
        Compositor.pointer(Compositor.POINTER_UP, x, y)
        return "clicked $x,$y\n"
    }

    private fun ime(req: Request): String {
        val text = req.body.readBytes().toString(Charsets.UTF_8)
        when (req.query["mode"]) {
            "preedit" -> Compositor.text("", text)
            "commit" -> Compositor.text(text, "")
            else -> return "mode must be preedit or commit\n"
        }
        return "ok\n"
    }

    /** Launches Wine the way the app does; one argument per line. Output goes to files/logs/wine.log. */
    private fun wine(req: Request): String {
        val args = req.body.readBytes().toString(Charsets.UTF_8).lines().filter { it.isNotEmpty() }
        if (args.isEmpty()) return "no arguments\n"
        WineRuntime.launch(app, args)
        return "launching $args\n"
    }

    /** What the device's EGL and GLES drivers offer, for choosing how the compositor draws. */
    private fun probe(): String = buildString {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return "eglInitialize failed\n"
        append("EGL ${version[0]}.${version[1]} ${EGL14.eglQueryString(display, EGL14.EGL_VENDOR)}\n")
        append("EGL extensions:\n")
        EGL14.eglQueryString(display, EGL14.EGL_EXTENSIONS).split(' ').filter { it.isNotBlank() }.forEach {
            append("  $it\n")
        }
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        val attribs = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, 0x40 /* EGL_OPENGL_ES3_BIT */, EGL14.EGL_NONE)
        if (EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, count, 0) && count[0] > 0) {
            val context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
            val surface = EGL14.eglCreatePbufferSurface(display, configs[0],
                intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            if (EGL14.eglMakeCurrent(display, surface, surface, context)) {
                append("GL ${GLES20.glGetString(GLES20.GL_VERSION)} | ${GLES20.glGetString(GLES20.GL_RENDERER)}\n")
                append("GL extensions:\n")
                GLES20.glGetString(GLES20.GL_EXTENSIONS).split(' ').filter { it.isNotBlank() }.forEach {
                    append("  $it\n")
                }
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            }
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
        }
        EGL14.eglTerminate(display)
    }

    private fun icon(req: Request): ByteArray {
        val size = req.query["size"]?.toIntOrNull() ?: 192
        val density = req.query["density"]?.toIntOrNull() ?: app.resources.displayMetrics.densityDpi
        val info = app.packageManager.getApplicationInfo(app.packageName, 0)
        val drawable = app.resources.getDrawableForDensity(info.icon, density, app.theme)
            ?: error("no icon")
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(Canvas(bitmap))
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private fun install(req: Request): String {
        if (req.length <= 0) return "empty body\n"
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(req.length)
            if (Build.VERSION.SDK_INT >= 31) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("base.apk", 0, req.length).use { out ->
                req.body.copyTo(out)
                session.fsync(out)
            }
            val intent = Intent(app, InstallResultReceiver::class.java)
            val pending = PendingIntent.getBroadcast(
                app, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            session.commit(pending.intentSender)
        }
        return "install session $id committed\n"
    }

    private fun readRequest(input: InputStream): Request? {
        val parts = readLine(input)?.split(' ') ?: return null
        if (parts.size < 2) return null
        val headers = HashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: return null
            if (line.isEmpty()) break
            val i = line.indexOf(':')
            if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
        }
        val target = parts[1]
        val q = target.indexOf('?')
        val query = if (q < 0) emptyMap() else target.substring(q + 1).split('&').filter { it.isNotEmpty() }.associate {
            val j = it.indexOf('=')
            if (j < 0) decode(it) to "" else decode(it.substring(0, j)) to decode(it.substring(j + 1))
        }
        val length = headers["content-length"]?.toLongOrNull() ?: 0L
        return Request(
            method = parts[0],
            path = if (q < 0) target else target.substring(0, q),
            query = query,
            headers = headers,
            length = length,
            body = LimitedInputStream(input, length),
        )
    }

    private fun decode(s: String): String = URLDecoder.decode(s, "UTF-8")

    private fun readLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (buf.size() == 0) null else buf.toString("ISO-8859-1")
            if (b == '\n'.code) break
            if (b != '\r'.code) buf.write(b)
            if (buf.size() > 16384) return null
        }
        return buf.toString("ISO-8859-1")
    }

    private fun writeHead(out: OutputStream, code: Int, type: String, length: Long?) {
        val reason = when (code) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            503 -> "Service Unavailable"
            else -> "Internal Server Error"
        }
        val head = buildString {
            append("HTTP/1.1 $code $reason\r\nContent-Type: $type\r\nConnection: close\r\n")
            if (length != null) append("Content-Length: $length\r\n")
            append("\r\n")
        }
        out.write(head.toByteArray(Charsets.ISO_8859_1))
    }

    private fun respond(out: OutputStream, code: Int, body: String) =
        respond(out, code, body.toByteArray(), "text/plain; charset=utf-8")

    private fun respond(out: OutputStream, code: Int, body: ByteArray, type: String) {
        writeHead(out, code, type, body.size.toLong())
        out.write(body)
        out.flush()
    }

    private class LimitedInputStream(private val inner: InputStream, private var left: Long) : InputStream() {
        override fun read(): Int {
            if (left <= 0) return -1
            val b = inner.read()
            if (b >= 0) left--
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val n = inner.read(b, off, minOf(len.toLong(), left).toInt())
            if (n > 0) left -= n
            return n
        }
    }

    private object ActivityTracker : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: Activity) {
            current = WeakReference(activity)
        }

        override fun onActivityDestroyed(activity: Activity) {
            if (current?.get() === activity) current = null
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityStarted(activity: Activity) {
            RuntimeService.hold(activity.applicationContext, "dev-bridge")
        }
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    }
}
