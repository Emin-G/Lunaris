package studio.arite.lunaris.runtime

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.FileObserver
import android.util.Log
import studio.arite.lunaris.display.DisplayActivity
import java.io.File
import java.util.concurrent.Executors

/**
 * Links between Windows programs and Android: web pages a program opens go to Android's browser, and
 * links back into a program, such as a sign-in callback, go to the Wine environment that registered them.
 */
object Links {
    private const val TAG = "LunarisLinks"
    private const val SCRIPT = "open-url.sh"
    private const val INBOX = "links"
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "links") }
    private var watcher: FileObserver? = null

    /** What Wine runs as its browser. It leaves the address for [watch] to open. */
    fun browser(context: Context): String {
        val script = File(context.filesDir, SCRIPT)
        val text = "#!/system/bin/sh\ndir=\"\${0%/*}/$INBOX\"\nprintf '%s' \"\$1\" > \"\$dir/.\$\$\" && mv \"\$dir/.\$\$\" \"\$dir/\$\$\"\n"
        if (!script.isFile || script.readText() != text) script.writeText(text)
        File(context.filesDir, INBOX).mkdirs()
        return "/system/bin/sh ${script.path}"
    }

    /** Opens the web pages programs ask for, from here on. */
    fun watch(context: Context) {
        if (watcher != null) return
        val app = context.applicationContext
        val inbox = File(app.filesDir, INBOX).apply { mkdirs() }
        watcher = object : FileObserver(inbox, MOVED_TO) {
            override fun onEvent(event: Int, path: String?) {
                val file = File(inbox, path ?: return)
                val url = runCatching { file.readText().trim() }.getOrNull()
                file.delete()
                // Web pages only: a program has no business opening anything else on the device.
                if (url == null || !(url.startsWith("https://") || url.startsWith("http://"))) return
                runCatching {
                    app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.onFailure { Log.w(TAG, "no browser for a link", it) }
            }
        }.also { it.startWatching() }
    }

    /** Hands [url] to the program whose Wine environment registered its scheme, and shows that program. */
    fun deliver(context: Context, url: String) {
        val app = context.applicationContext
        val scheme = Uri.parse(url).scheme ?: return
        val key = "[Software\\\\Classes\\\\$scheme]"
        val prefixes = WineRuntime.Paths(app).prefixes.listFiles().orEmpty().filter { prefix ->
            listOf("system.reg", "user.reg").any { reg ->
                File(prefix, reg).takeIf { it.isFile }?.useLines { lines -> lines.any { it.startsWith(key, ignoreCase = true) } } == true
            }
        }
        val prefix = prefixes.firstOrNull { WineRuntime.running[it.name] == true } ?: prefixes.firstOrNull() ?: return
        worker.execute { WineRuntime.start(app, WineRuntime.Paths(app).wine, listOf("start", url), prefix) }
        if (WineRuntime.running[prefix.name] == true) {
            app.startActivity(
                Intent(app, DisplayActivity::class.java)
                    .putExtra(DisplayActivity.EXTRA_PROGRAM, prefix.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}

/** Receives links into Windows programs from Android, such as the browser finishing a sign-in. */
class LinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.dataString?.let { Links.deliver(this, it) }
        finish()
    }
}
