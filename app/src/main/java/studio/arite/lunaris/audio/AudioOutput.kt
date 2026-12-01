package studio.arite.lunaris.audio

import android.content.Context
import android.util.Log
import studio.arite.lunaris.runtime.WineRuntime
import java.io.File

/**
 * Sound for Windows programs: Wine plays into a PulseAudio daemon, whose Lunaris sink hands it to
 * this app's AAudio output. The daemon exits by itself when the app goes away.
 */
object AudioOutput {
    private const val TAG = "LunarisAudio"

    init {
        System.loadLibrary("lunaris_audio")
    }

    /** Sound settings PulseAudio runs with; changing them takes a restart of the daemon. */
    data class Format(val rate: Int = 48_000, val float: Boolean = false, val bufferMs: Int = 40)

    private var daemon: Process? = null

    private fun run(context: Context) = File(context.filesDir, "run")
    private fun outputSocket(context: Context) = File(run(context), "audio")
    private fun pulseDir(context: Context) = File(run(context), "pulse")
    fun home(context: Context) = File(context.filesDir, "pulse")

    /** Where Wine finds PulseAudio. */
    fun environment(context: Context): Map<String, String> = mapOf(
        "PULSE_SERVER" to "unix:${File(pulseDir(context), "native").path}",
        "PULSE_RUNTIME_PATH" to pulseDir(context).path,
    )

    /** Starts the output and the daemon unless they are already up. Blocks briefly; not on the main thread. */
    @Synchronized
    fun ensure(context: Context, format: Format = Format()) {
        if (daemon?.isAlive == true) return
        val home = home(context)
        val pulse = File(home, "bin/pulseaudio")
        if (!pulse.isFile) {
            Log.w(TAG, "PulseAudio isn't installed; programs will have no sound")
            return
        }
        if (!nativeStart(outputSocket(context).path)) {
            Log.e(TAG, "cannot start the audio output")
            return
        }
        val runtime = pulseDir(context).apply {
            mkdirs()
            setReadable(false, false)
            setReadable(true, true)
        }
        val state = File(home, "state").apply { mkdirs() }
        val conf = File(home, "daemon.conf")
        conf.writeText(
            """
            default-sample-format = ${if (format.float) "float32le" else "s16le"}
            default-sample-rate = ${format.rate}
            alternate-sample-rate = ${format.rate}
            default-sample-channels = 2
            realtime-scheduling = no
            high-priority = no
            flat-volumes = no
            exit-idle-time = -1
            """.trimIndent() + "\n",
        )
        val paths = WineRuntime.Paths(context)
        val modules = File(home, "lib/pulseaudio/modules")
        val sink = "module-lunaris-sink socket=${outputSocket(context).path} " +
            "format=${if (format.float) "float32le" else "s16le"} rate=${format.rate} channels=2 buffer_msec=${format.bufferMs}"
        val command = listOf(
            paths.loader.path, "--library-path", "${paths.libraryPath}:${modules.path}",
            pulse.path, "-n", "--daemonize=no", "--use-pid-file=no", "--system=no", "--exit-idle-time=-1",
            "--log-target=stderr", "--log-level=notice", "--dl-search-path=${modules.path}",
            "-L", sink,
            "-L", "module-native-protocol-unix socket=${File(runtime, "native").path} auth-anonymous=1",
            "-L", "module-suspend-on-idle timeout=3",
        )
        val native = File(runtime, "native").apply { delete() }
        val log = File(context.filesDir, "logs/pulse.log").apply { parentFile?.mkdirs() }
        daemon = ProcessBuilder(command)
            .directory(home)
            .redirectErrorStream(true)
            .redirectOutput(log)
            .apply {
                environment().putAll(
                    mapOf(
                        "HOME" to home.path,
                        "TMPDIR" to context.cacheDir.path,
                        "USER" to "lunaris",
                        // Otherwise it tries to re-exec itself with this set, which it can't from here.
                        "LD_BIND_NOW" to "1",
                        "PULSE_CONFIG" to conf.path,
                        "PULSE_RUNTIME_PATH" to runtime.path,
                        "PULSE_STATE_PATH" to state.path,
                        "XDG_RUNTIME_DIR" to runtime.path,
                    ),
                )
            }
            .start()
        // Wine connects as soon as a program opens a sound device: wait for the socket.
        for (i in 0 until 50) {
            if (native.exists() || daemon?.isAlive != true) break
            Thread.sleep(20)
        }
        if (daemon?.isAlive != true) Log.e(TAG, "PulseAudio exited at once; see logs/pulse.log")
    }

    @JvmStatic
    private external fun nativeStart(socket: String): Boolean
}
