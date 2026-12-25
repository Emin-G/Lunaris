package studio.arite.lunaris.runtime

import android.content.Context
import android.system.Os
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * The Java that Minecraft runs on, as Mojang builds it for Windows on ARM64. The launcher only
 * fetches the x64 build here, which runs emulated and crashes, so Lunaris fetches the ARM64 one
 * from Mojang and points the launcher's profiles at it.
 */
internal object MojangJava {
    private const val TAG = "LunarisMojangJava"
    const val ID = "mojang-java"
    private const val RUNTIMES = "https://launchermeta.mojang.com/v1/products/java-runtime/2ec0cc96c44e5a76b9c8b7c39df7210883d12871/all.json"
    private const val VERSIONS = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"
    private const val PLATFORM = "windows-arm64"
    private const val PREFIX_FOLDER = "drive_c/windows/lunaris/java"
    private const val WINDOWS_FOLDER = "C:\\windows\\lunaris\\java"
    private const val PARALLEL = 4

    /** The launcher's arguments for Java 25, with G1 in place of ZGC (see [tunedArgs]). */
    private const val JAVA_25_ARGS =
        "-XX:ErgoHeapSizeLimit=4G -XX:MaxRAMPercentage=25 -XX:+UseCompactObjectHeaders -XX:+UseStringDeduplication -XX:+UseG1GC"

    private class Java(val component: String, val major: Int)

    /**
     * Gives every profile that hasn't picked a Java of its own the ARM64 build its game version
     * asks for, fetching it first. Before the launcher's first run there are no profiles yet, so
     * this writes the one it would make, which it then keeps. Blocks.
     */
    fun tune(context: Context, prefix: File, onTask: (WineRuntime.Task?) -> Unit) {
        val users = File(prefix, "drive_c/users").listFiles().orEmpty()
        val home = users.map { File(it, "AppData/Roaming/.minecraft") }.firstOrNull { it.isDirectory }
            ?: users.firstOrNull { File(it, "AppData/Roaming").isDirectory }?.let { File(it, "AppData/Roaming/.minecraft") }
            ?: return
        val file = File(home, "launcher_profiles.json")
        val root = if (file.isFile) JSONObject(file.readText()) else firstProfiles()
        val profiles = root.optJSONObject("profiles") ?: return
        val runtimes by lazy { JSONObject(Downloads.text(RUNTIMES)).getJSONObject(PLATFORM) }
        val versions by lazy { versionList(home) }
        var changed = false
        for (key in profiles.keys()) {
            val profile = profiles.getJSONObject(key)
            val javaDir = profile.optString("javaDir")
            if (javaDir.isNotEmpty() && !javaDir.startsWith(WINDOWS_FOLDER)) continue
            val java = javaOf(home, versions, profile.optString("lastVersionId")) ?: continue
            val entry = runtimes.optJSONArray(java.component)?.optJSONObject(0)
            if (entry == null) {
                // No ARM64 build of this Java: the launcher's own x64 one is all there is.
                if (javaDir.isNotEmpty()) changed = profile.remove("javaDir") != null || changed
                continue
            }
            install(context, prefix, java.component, entry, onTask)
            val dir = "$WINDOWS_FOLDER\\${java.component}\\bin\\javaw.exe"
            if (javaDir != dir) {
                profile.put("javaDir", dir)
                changed = true
            }
            val args = profile.optString("javaArgs")
            val tuned = tunedArgs(args, java.major)
            if (tuned != null && tuned != args) {
                profile.put("javaArgs", tuned)
                changed = true
            }
        }
        if (!changed) return
        home.mkdirs()
        val temp = File(home, "launcher_profiles.json.lunaris")
        temp.writeText(root.toString(2))
        if (!temp.renameTo(file)) throw IOException("cannot write ${file.name}")
        Log.i(TAG, "tuned the launcher's profiles")
    }

    private fun firstProfiles() = JSONObject()
        .put("profiles", JSONObject().put(UUID.randomUUID().toString().replace("-", ""), JSONObject()
            .put("created", "1970-01-02T00:00:00.000Z")
            .put("icon", "Grass")
            .put("lastVersionId", "latest-release")
            .put("name", "")
            .put("type", "latest-release")))
        // Without settings the launcher stays open behind the game, which its own first run doesn't do.
        .put("settings", JSONObject().put("keepLauncherOpen", false))
        .put("version", 6)

    /**
     * ZGC reserves its heap far above the 512 GB of address space the kernel gives a program here,
     * so Java fails to start with it; G1 takes its place. With no arguments the launcher picks ZGC
     * for Java 25.
     */
    private fun tunedArgs(args: String, major: Int): String? {
        if (args.isBlank()) return if (major >= 25) JAVA_25_ARGS else null
        return args.split(' ').filter { it.isNotEmpty() }.mapNotNull {
            when (it) {
                "-XX:+UseZGC" -> "-XX:+UseG1GC"
                "-XX:+ZGenerational", "-XX:-ZGenerational" -> null
                else -> it
            }
        }.joinToString(" ")
    }

    /** Mojang's list of game versions, or the launcher's copy of it when Mojang can't be reached. */
    private fun versionList(home: File): JSONObject? =
        runCatching { JSONObject(Downloads.text(VERSIONS)) }
            .recoverCatching { JSONObject(File(home, "versions/version_manifest_v2.json").readText()) }
            .onFailure { Log.w(TAG, "no version list", it) }
            .getOrNull()

    /** The Java [id] asks for, following a modded version to the one it builds on. */
    private fun javaOf(home: File, versions: JSONObject?, id: String, depth: Int = 0): Java? {
        if (id.isEmpty() || depth > 4) return null
        val resolved = when (id) {
            "latest-release" -> versions?.optJSONObject("latest")?.optString("release")
            "latest-snapshot" -> versions?.optJSONObject("latest")?.optString("snapshot")
            else -> id
        }?.takeIf { it.isNotEmpty() } ?: return null
        val json = versionJson(home, versions, resolved) ?: return null
        json.optJSONObject("javaVersion")?.let { return Java(it.getString("component"), it.optInt("majorVersion")) }
        json.optString("inheritsFrom").takeIf { it.isNotEmpty() }?.let { return javaOf(home, versions, it, depth + 1) }
        return Java("jre-legacy", 8)
    }

    private fun versionJson(home: File, versions: JSONObject?, id: String): JSONObject? {
        val local = File(home, "versions/$id/$id.json")
        if (local.isFile) return runCatching { JSONObject(local.readText()) }.getOrNull()
        val list = versions?.optJSONArray("versions") ?: return null
        val entry = (0 until list.length()).map { list.getJSONObject(it) }.firstOrNull { it.optString("id") == id } ?: return null
        val text = Downloads.text(entry.getString("url"))
        if (sha1(text.toByteArray()) != entry.getString("sha1")) throw IOException("$id doesn't match what Mojang lists")
        return JSONObject(text)
    }

    /** Fetches [component] as [entry] of Mojang's runtime list describes it, and links it into [prefix]. */
    private fun install(context: Context, prefix: File, component: String, entry: JSONObject, onTask: (WineRuntime.Task?) -> Unit) {
        val name = entry.getJSONObject("version").getString("name")
        val version = "$component-$name"
        val title = "Java $name"
        val folder = Components.install(context, ID, version) { staging ->
            val m = entry.getJSONObject("manifest")
            val manifestFile = File(context.cacheDir, "$version.json")
            Downloads.fetch(Download(version, m.getString("url"), m.getLong("size"), m.getString("sha1"), "SHA-1"), manifestFile) {}
            val files = JSONObject(manifestFile.readText()).getJSONObject("files")
            manifestFile.delete()
            val wanted = mutableListOf<Pair<File, Download>>()
            for (path in files.keys()) {
                if (path.startsWith("/") || path.split('/').any { it == ".." }) throw IOException("$component lists $path")
                val f = files.getJSONObject(path)
                val target = File(staging, path)
                when (f.getString("type")) {
                    "directory" -> target.mkdirs()
                    "link" -> {
                        target.parentFile?.mkdirs()
                        Os.symlink(f.getString("target"), target.path)
                    }
                    "file" -> {
                        val raw = f.getJSONObject("downloads").getJSONObject("raw")
                        wanted += target to Download(path, raw.getString("url"), raw.getLong("size"), raw.getString("sha1"), "SHA-1")
                    }
                }
            }
            val total = wanted.sumOf { it.second.size }.coerceAtLeast(1)
            val done = AtomicLong()
            onTask(WineRuntime.Task.Downloading(title, 0f))
            val pool = Executors.newFixedThreadPool(PARALLEL)
            try {
                wanted.map { (target, download) ->
                    pool.submit {
                        Downloads.fetch(download, target) {}
                        onTask(WineRuntime.Task.Downloading(title, done.addAndGet(download.size).toFloat() / total))
                    }
                }.forEach { it.get() }
            } finally {
                pool.shutdownNow()
            }
            onTask(WineRuntime.Task.Installing(title))
        }
        val link = File(prefix, "$PREFIX_FOLDER/$component")
        if (runCatching { Os.readlink(link.path) }.getOrNull() != folder.path) {
            link.parentFile?.mkdirs()
            link.delete()
            Os.symlink(folder.path, link.path)
            Log.i(TAG, "$component is $name")
        }
        // Older builds of the same Java aren't linked from anywhere once a newer one is.
        folder.parentFile?.listFiles().orEmpty()
            .filter { it.name.startsWith("$component-") && it.name != version }
            .forEach { Components.remove(context, ID, it.name) }
    }

    private fun sha1(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }
}
