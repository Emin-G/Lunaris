package studio.arite.lunaris.runtime

import android.content.Context
import android.system.Os
import android.util.Log
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Microsoft runtimes that programs need and Wine can't stand in for, fetched from Microsoft's own
 * servers as winetricks does, checked against known hashes, and never shipped with Lunaris.
 */
internal object MsRuntimes {
    private const val TAG = "LunarisRuntimes"
    private const val SCAN_BYTES = 4 shl 20

    private class Package(val id: String, val url: String, val size: Long, val sha256: String)

    /** One DLL: the cabinet inside the package that holds it, and the file as Microsoft signed it. */
    private class Dll(val name: String, val pkg: Package, val cab: String, val file: String, val sha256: String)

    private val directX = Package(
        "directx-jun2010",
        "https://download.microsoft.com/download/8/4/A/84A35BF1-DAFE-4AE8-82AF-AD2AE20B6B14/directx_Jun2010_redist.exe",
        100_275_120,
        "053f76dcbb28802e23341b6a787e3b0791c0fa5c8d4d011b1044172dbf89c73b",
    )

    private val dlls = listOf(
        Dll("d3dx9_43", directX, "Jun2010_d3dx9_43_x64.cab", "d3dx9_43.dll", "84b900dbd7fa978d6e0caee26fc54f2f61d92c9c75d10b35f00e3e82cd1d67b4"),
        Dll("d3dcompiler_43", directX, "Jun2010_D3DCompiler_43_x64.cab", "D3DCompiler_43.dll", "44c3a7e330b54a35a9efa015831392593aa02e7da1460be429d17c3644850e8a"),
    ).associateBy { it.name }

    private fun dir(context: Context) = File(context.filesDir, "runtimes").apply { mkdirs() }

    private fun cached(context: Context, name: String) = File(dir(context), "$name.dll")

    /** Which of [names] still have to be downloaded. */
    fun missing(context: Context, names: List<String>): List<String> =
        names.filter { it in dlls && !cached(context, it).isFile }

    /**
     * Fetches the DLLs in [names] that aren't cached yet, unpacking them with Wine's extrac32 in
     * [prefix], then links them all into its system32. Blocks; [onProgress] gets 0..1 while downloading.
     */
    fun install(context: Context, names: List<String>, prefix: File, onProgress: (Float) -> Unit) {
        val wanted = names.mapNotNull { dlls[it] }
        wanted.filter { !cached(context, it.name).isFile }.groupBy { it.pkg }.forEach { (pkg, missing) ->
            unpack(context, pkg, missing, prefix, onProgress)
        }
        val system32 = File(prefix, "drive_c/windows/system32")
        wanted.forEach { dll ->
            val link = File(system32, "${dll.name}.dll")
            val target = cached(context, dll.name)
            if (runCatching { Os.readlink(link.path) }.getOrNull() == target.path) return@forEach
            link.delete()
            Os.symlink(target.path, link.path)
        }
    }

    private fun unpack(context: Context, pkg: Package, wanted: List<Dll>, prefix: File, onProgress: (Float) -> Unit) {
        val download = File(context.cacheDir, "${pkg.id}.exe")
        fetch(pkg, download, onProgress)
        // The package is a self-extracting cabinet: cut the cabinet out for Wine to read.
        val temp = File(prefix, "drive_c/windows/temp/lunaris-${pkg.id}").apply { deleteRecursively(); mkdirs() }
        try {
            val outer = File(temp, "package.cab")
            extractCabinet(download, outer)
            download.delete()
            val wine = WineRuntime.Paths(context).wine
            val dosTemp = "C:\\windows\\temp\\lunaris-${pkg.id}"
            WineRuntime.run(context, wine, listOf("extrac32", "/Y", "/E", "/L", dosTemp, "$dosTemp\\package.cab") + wanted.map { it.cab }, prefix)
            outer.delete()
            wanted.forEach { dll ->
                WineRuntime.run(context, wine, listOf("extrac32", "/Y", "/E", "/L", dosTemp, "$dosTemp\\${dll.cab}", dll.file), prefix)
                val out = File(temp, dll.file)
                if (!out.isFile || sha256(out) != dll.sha256) throw IOException("${dll.file} didn't come out of ${pkg.id} as expected")
                out.copyTo(cached(context, dll.name), overwrite = true)
            }
        } finally {
            temp.deleteRecursively()
            download.delete()
        }
    }

    private fun fetch(pkg: Package, file: File, onProgress: (Float) -> Unit) {
        if (file.length() == pkg.size && sha256(file) == pkg.sha256) return
        Log.i(TAG, "downloading ${pkg.url}")
        val connection = URL(pkg.url).openConnection() as HttpURLConnection
        connection.connectTimeout = 20_000
        connection.readTimeout = 30_000
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("${pkg.url}: HTTP ${connection.responseCode}")
            var done = 0L
            connection.inputStream.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        onProgress((done.toFloat() / pkg.size).coerceIn(0f, 1f))
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
        if (file.length() != pkg.size || sha256(file) != pkg.sha256) {
            file.delete()
            throw IOException("${pkg.id} doesn't match the package Microsoft published")
        }
    }

    /** Copies the cabinet a self-extracting package carries: it starts at "MSCF" and says its own size. */
    private fun extractCabinet(exe: File, cab: File) {
        RandomAccessFile(exe, "r").use { f ->
            val head = ByteArray(minOf(SCAN_BYTES.toLong(), f.length()).toInt()).also { f.readFully(it) }
            val signature = byteArrayOf('M'.code.toByte(), 'S'.code.toByte(), 'C'.code.toByte(), 'F'.code.toByte(), 0, 0, 0, 0)
            val start = (0..head.size - 12).firstOrNull { i -> signature.indices.all { head[i + it] == signature[it] } }
                ?: throw IOException("no cabinet in ${exe.name}")
            val size = (head[start + 8].toLong() and 0xFF) or ((head[start + 9].toLong() and 0xFF) shl 8) or
                ((head[start + 10].toLong() and 0xFF) shl 16) or ((head[start + 11].toLong() and 0xFF) shl 24)
            if (start + size > f.length()) throw IOException("truncated cabinet in ${exe.name}")
            f.seek(start.toLong())
            cab.outputStream().use { out ->
                val buffer = ByteArray(1 shl 16)
                var left = size
                while (left > 0) {
                    val n = f.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                    if (n < 0) throw IOException("truncated cabinet in ${exe.name}")
                    out.write(buffer, 0, n)
                    left -= n
                }
            }
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
