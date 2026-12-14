package studio.arite.lunaris.runtime

import android.content.Context
import android.system.Os
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Microsoft runtimes that programs need and Wine can't stand in for, fetched from Microsoft's own
 * servers as winetricks does, checked against known hashes, and never shipped with Lunaris.
 */
internal object MsRuntimes {
    private const val SCAN_BYTES = 4 shl 20

    /** One DLL: the cabinet inside the package that holds it, and the file as Microsoft signed it. */
    private class Dll(val name: String, val pkg: Download, val cab: String, val file: String, val sha256: String)

    private const val DIRECTX = "Microsoft DirectX"

    private val directX = Download(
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

    /** The DLLs Lunaris can fetch, by name, and where each is kept once it has been. */
    fun known(context: Context): Map<String, File> = dlls.keys.associateWith { cached(context, it) }

    fun remove(context: Context, name: String) {
        if (name in dlls) cached(context, name).delete()
    }

    /** Which of [names] still have to be downloaded. */
    fun missing(context: Context, names: List<String>): List<String> =
        names.filter { it in dlls && !cached(context, it).isFile }

    /**
     * Fetches the DLLs in [names] that aren't cached yet, unpacking them with Wine's extrac32 in
     * [prefix], then links them all into its system32. Blocks, telling [onTask] how far it got.
     */
    fun install(context: Context, names: List<String>, prefix: File, onTask: (WineRuntime.Task?) -> Unit) {
        val wanted = names.mapNotNull { dlls[it] }
        wanted.filter { !cached(context, it.name).isFile }.groupBy { it.pkg }.forEach { (pkg, missing) ->
            unpack(context, pkg, missing, prefix, onTask)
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

    private fun unpack(context: Context, pkg: Download, wanted: List<Dll>, prefix: File, onTask: (WineRuntime.Task?) -> Unit) {
        val download = File(context.cacheDir, "${pkg.id}.exe")
        Downloads.fetch(pkg, download) { onTask(WineRuntime.Task.Downloading(DIRECTX, it)) }
        // Wine's extrac32 says nothing while it works, so each cabinet it opens is a step.
        val steps = 2f + wanted.size
        fun unpacking(step: Int) = onTask(WineRuntime.Task.Unpacking(DIRECTX, step / steps))
        unpacking(0)
        // The package is a self-extracting cabinet: cut the cabinet out for Wine to read.
        val temp = File(prefix, "drive_c/windows/temp/lunaris-${pkg.id}").apply { deleteRecursively(); mkdirs() }
        try {
            val outer = File(temp, "package.cab")
            extractCabinet(download, outer)
            download.delete()
            unpacking(1)
            val wine = WineRuntime.Paths(context).wine
            val dosTemp = "C:\\windows\\temp\\lunaris-${pkg.id}"
            WineRuntime.run(context, wine, listOf("extrac32", "/Y", "/E", "/L", dosTemp, "$dosTemp\\package.cab") + wanted.map { it.cab }, prefix)
            outer.delete()
            wanted.forEachIndexed { i, dll ->
                unpacking(2 + i)
                WineRuntime.run(context, wine, listOf("extrac32", "/Y", "/E", "/L", dosTemp, "$dosTemp\\${dll.cab}", dll.file), prefix)
            }
            onTask(WineRuntime.Task.Installing(DIRECTX))
            wanted.forEach { dll ->
                val out = File(temp, dll.file)
                if (!out.isFile || Downloads.sha256(out) != dll.sha256) throw IOException("${dll.file} didn't come out of ${pkg.id} as expected")
                out.copyTo(cached(context, dll.name), overwrite = true)
            }
        } finally {
            temp.deleteRecursively()
            download.delete()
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
}
