package studio.arite.lunaris.runtime

import androidx.annotation.Keep
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.zip.CRC32

/** Unpacks the archives packages come in, also when they sit inside a self-extracting program. */
internal object Archives {
    private const val SCAN_BYTES = 16 shl 20
    private const val TAR_BLOCK = 512
    private val SEVEN_ZIP = byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C)
    private val USTAR = "ustar".toByteArray()

    init {
        System.loadLibrary("lunaris_archive")
    }

    /** How much of an archive has been read, out of all of it. Called from native code. */
    @Keep
    fun interface Progress {
        @Keep
        fun report(done: Long, total: Long)
    }

    /** Unpacks the 7z archive in [file] into [out]; returns how many files it wrote. */
    fun extract7z(file: File, out: File, onProgress: (Float) -> Unit = {}): Int {
        out.mkdirs()
        val start = find(file, SEVEN_ZIP) { f, at -> isSevenZip(f, at) } ?: throw IOException("no 7z archive in ${file.name}")
        return nativeExtract7z(file.path, start, out.path) { done, total ->
            if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
        }
    }

    /** Copies the first file of the tar archive in [file] whose name [pick] accepts to [out]. */
    fun extractFromTar(file: File, out: File, onProgress: (Float) -> Unit = {}, pick: (String) -> Boolean) {
        RandomAccessFile(file, "r").use { f ->
            val start = find(file, USTAR) { g, at -> at >= 257 && isTarHeader(g, at - 257) }?.minus(257)
                ?: throw IOException("no tar archive in ${file.name}")
            var at = start
            val header = ByteArray(TAR_BLOCK)
            while (at + TAR_BLOCK <= f.length()) {
                f.seek(at)
                f.readFully(header)
                if (header.all { it == 0.toByte() }) break
                val name = field(header, 0, 100).let { n -> field(header, 345, 155).let { if (it.isEmpty()) n else "$it/$n" } }
                val size = octal(header, 124, 12)
                val type = header[156].toInt().toChar()
                if ((type == '0' || type == '\u0000') && pick(name)) {
                    copy(f, at + TAR_BLOCK, size, out, onProgress)
                    return
                }
                at += TAR_BLOCK + (size + TAR_BLOCK - 1) / TAR_BLOCK * TAR_BLOCK
            }
            throw IOException("nothing wanted in ${file.name}")
        }
    }

    /** The first place [magic] appears near the start of [file] where [valid] agrees an archive begins. */
    private fun find(file: File, magic: ByteArray, valid: (RandomAccessFile, Long) -> Boolean): Long? =
        RandomAccessFile(file, "r").use { f ->
            val head = ByteArray(minOf(SCAN_BYTES.toLong(), f.length()).toInt()).also { f.readFully(it) }
            (0..head.size - magic.size).asSequence()
                .filter { i -> magic.indices.all { head[i + it] == magic[it] } }
                .map { it.toLong() }
                .firstOrNull { valid(f, it) }
        }

    /** A 7z signature header carries a CRC of the 20 bytes after it. */
    private fun isSevenZip(f: RandomAccessFile, at: Long): Boolean {
        if (at + 32 > f.length()) return false
        val header = ByteArray(32)
        f.seek(at)
        f.readFully(header)
        val stored = (header[8].toLong() and 0xFF) or ((header[9].toLong() and 0xFF) shl 8) or
            ((header[10].toLong() and 0xFF) shl 16) or ((header[11].toLong() and 0xFF) shl 24)
        return CRC32().apply { update(header, 12, 20) }.value == stored
    }

    /** A tar header's checksum is the sum of its bytes, counting the checksum field as spaces. */
    private fun isTarHeader(f: RandomAccessFile, at: Long): Boolean {
        if (at + TAR_BLOCK > f.length()) return false
        val header = ByteArray(TAR_BLOCK)
        f.seek(at)
        f.readFully(header)
        val sum = header.indices.sumOf { i -> if (i in 148 until 156) 0x20 else header[i].toInt() and 0xFF }
        return runCatching { octal(header, 148, 8) }.getOrNull() == sum.toLong()
    }

    private fun field(header: ByteArray, from: Int, length: Int): String {
        val end = (from until from + length).firstOrNull { header[it] == 0.toByte() } ?: (from + length)
        return String(header, from, end - from, Charsets.UTF_8)
    }

    private fun octal(header: ByteArray, from: Int, length: Int): Long {
        val text = field(header, from, length).trim(' ', '\u0000')
        if (text.isEmpty() || text.any { it !in '0'..'7' }) throw IOException("bad tar header")
        return text.toLong(8)
    }

    private fun copy(f: RandomAccessFile, from: Long, size: Long, out: File, onProgress: (Float) -> Unit) {
        out.parentFile?.mkdirs()
        f.seek(from)
        out.outputStream().use { o ->
            val buffer = ByteArray(1 shl 20)
            var left = size
            while (left > 0) {
                val n = f.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                if (n < 0) throw IOException("truncated tar archive")
                o.write(buffer, 0, n)
                left -= n
                onProgress(1f - left.toFloat() / size)
            }
        }
    }

    @JvmStatic
    private external fun nativeExtract7z(archive: String, offset: Long, out: String, progress: Progress): Int
}
