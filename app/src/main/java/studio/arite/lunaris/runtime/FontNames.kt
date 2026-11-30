package studio.arite.lunaris.runtime

import java.io.File
import java.io.RandomAccessFile

/** Reads the name and character map tables of a TrueType/OpenType font or collection. */
internal object FontNames {
    private const val TTC = 0x74746366 // 'ttcf'
    private const val NAME = 0x6E616D65 // 'name'
    private const val CMAP = 0x636D6170 // 'cmap'
    private const val MAXP = 0x6D617870 // 'maxp'

    /** The English family name of every face in the file, in face order; null if it can't be read. */
    fun families(file: File): List<String>? = runCatching {
        RandomAccessFile(file, "r").use { font -> faces(font).map { family(font, it) ?: return@runCatching null } }
    }.getOrNull()

    /** Whether the first face maps every one of [chars] (all in the Basic Multilingual Plane). */
    fun covers(file: File, chars: String): Boolean = runCatching {
        RandomAccessFile(file, "r").use { font ->
            val cmap = table(font, faces(font).first(), CMAP) ?: return@runCatching false
            chars.all { covers(font, cmap, it.code) }
        }
    }.getOrDefault(false)

    /** The number of glyphs in the first face, or 0. */
    fun glyphCount(file: File): Int = runCatching {
        RandomAccessFile(file, "r").use { font ->
            val maxp = table(font, faces(font).first(), MAXP) ?: return@runCatching 0
            font.seek(maxp + 4)
            font.readUnsignedShort()
        }
    }.getOrDefault(0)

    private fun faces(font: RandomAccessFile): List<Long> {
        font.seek(0)
        return if (font.readInt() == TTC) {
            font.readInt() // version
            List(font.readInt()) { font.readInt().toLong() and 0xFFFFFFFFL }
        } else {
            listOf(0L)
        }
    }

    private fun table(font: RandomAccessFile, face: Long, tag: Int): Long? {
        font.seek(face + 4)
        val tables = font.readUnsignedShort()
        for (i in 0 until tables) {
            font.seek(face + 12 + i * 16L)
            if (font.readInt() != tag) continue
            font.readInt() // checksum
            return font.readInt().toLong() and 0xFFFFFFFFL
        }
        return null
    }

    /** Looks [code] up in the Windows Unicode subtables (format 4 or 12) of a cmap table. */
    private fun covers(font: RandomAccessFile, cmap: Long, code: Int): Boolean {
        font.seek(cmap + 2)
        val subtables = font.readUnsignedShort()
        for (i in 0 until subtables) {
            font.seek(cmap + 4 + i * 8L)
            val platform = font.readUnsignedShort()
            val encoding = font.readUnsignedShort()
            val offset = cmap + (font.readInt().toLong() and 0xFFFFFFFFL)
            if (platform != 3 || (encoding != 1 && encoding != 10)) continue
            font.seek(offset)
            when (font.readUnsignedShort()) {
                4 -> {
                    font.seek(offset + 6)
                    val segments = font.readUnsignedShort() / 2
                    val ends = offset + 14
                    val starts = ends + segments * 2L + 2
                    for (s in 0 until segments) {
                        font.seek(ends + s * 2L)
                        if (font.readUnsignedShort() < code) continue
                        font.seek(starts + s * 2L)
                        return font.readUnsignedShort() <= code
                    }
                }
                12 -> {
                    font.seek(offset + 12)
                    val groups = font.readInt()
                    for (g in 0 until groups) {
                        val start = font.readInt()
                        val end = font.readInt()
                        font.readInt() // glyph
                        if (code in start..end) return true
                    }
                }
            }
        }
        return false
    }

    private fun family(font: RandomAccessFile, face: Long): String? {
        val name = table(font, face, NAME) ?: return null
        font.seek(name + 2)
        val count = font.readUnsignedShort()
        val strings = name + font.readUnsignedShort()
        var fallback: String? = null
        for (i in 0 until count) {
            font.seek(name + 6 + i * 12L)
            val platform = font.readUnsignedShort()
            val encoding = font.readUnsignedShort()
            val language = font.readUnsignedShort()
            val id = font.readUnsignedShort()
            val length = font.readUnsignedShort()
            val offset = font.readUnsignedShort()
            if (id != 1 || platform != 3 || encoding != 1) continue
            val bytes = ByteArray(length)
            font.seek(strings + offset)
            font.readFully(bytes)
            val text = String(bytes, Charsets.UTF_16BE)
            if (language == 0x409) return text
            if (fallback == null) fallback = text
        }
        return fallback
    }
}
