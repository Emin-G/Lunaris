package studio.arite.lunaris.programs

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.RandomAccessFile

/** Reads the main icon out of a Windows executable's resources, at its largest size. */
object ExeIcon {
    private const val RT_ICON = 3
    private const val RT_GROUP_ICON = 14
    private const val MAX_ICON_BYTES = 4 shl 20

    fun read(exe: File): Bitmap? = runCatching {
        RandomAccessFile(exe, "r").use { Pe(it).icon() }
    }.getOrNull()

    private class Section(val rva: Long, val size: Long, val offset: Long)

    private class Pe(private val f: RandomAccessFile) {
        private val sections = mutableListOf<Section>()
        private var resourceRva = 0L

        init {
            require(u16(0) == 0x5A4D) // "MZ"
            val pe = u32(0x3C)
            require(u32(pe) == 0x4550L) // "PE\0\0"
            val count = u16(pe + 6)
            val optional = pe + 24
            val dirs = optional + if (u16(optional) == 0x20B) 112 else 96
            resourceRva = u32(dirs + 2 * 8)
            var s = optional + u16(pe + 20)
            repeat(count) {
                sections += Section(rva = u32(s + 12), size = maxOf(u32(s + 8), u32(s + 16)), offset = u32(s + 20))
                s += 40
            }
        }

        fun icon(): Bitmap? {
            if (resourceRva == 0L) return null
            val groups = entries(entryOf(root(), RT_GROUP_ICON) ?: return null)
            val group = dataOf(groups.firstOrNull() ?: return null)?.let { offsetOf(u32(it)) } ?: return null
            val count = u16(group + 4)
            // The biggest image, then the deepest colour: 0 in an icon directory means 256 pixels.
            var best: Triple<Int, Int, Int>? = null
            for (i in 0 until count) {
                val e = group + 6 + i * 14
                val size = (read8(e).takeIf { it != 0 } ?: 256)
                val bits = u16(e + 6)
                val id = u16(e + 12)
                if (best == null || size > best.first || (size == best.first && bits > best.second)) best = Triple(size, bits, id)
            }
            val id = best?.third ?: return null
            val icons = entries(entryOf(root(), RT_ICON) ?: return null)
            val data = bytesOf(icons.firstOrNull { it.id == id.toLong() } ?: return null) ?: return null
            return decode(data)
        }

        /** One entry of a resource directory: a subdirectory, or a data entry; both as file offsets. */
        private class Entry(val id: Long, val at: Long, val directory: Boolean)

        private fun root() = offsetOf(resourceRva)

        private fun entryOf(dir: Long, id: Int): Entry? = entries(dir).firstOrNull { it.id == id.toLong() }

        private fun entries(dir: Entry): List<Entry> = if (dir.directory) entries(dir.at) else emptyList()

        private fun entries(dir: Long): List<Entry> {
            val count = u16(dir + 12) + u16(dir + 14)
            return (0 until minOf(count, 4096)).map { i ->
                val e = dir + 16 + i * 8
                val name = u32(e)
                val target = u32(e + 4)
                Entry(
                    id = if (name and 0x80000000L != 0L) -1L else name,
                    at = root() + (target and 0x7FFFFFFFL),
                    directory = target and 0x80000000L != 0L,
                )
            }
        }

        /** The data entry under [entry], taking the first language of each level on the way. */
        private fun dataOf(entry: Entry): Long? {
            var e = entry
            repeat(3) {
                if (!e.directory) return e.at
                e = entries(e.at).firstOrNull() ?: return null
            }
            return if (e.directory) null else e.at
        }

        private fun bytesOf(entry: Entry): ByteArray? {
            val data = dataOf(entry) ?: return null
            val size = u32(data + 4)
            if (size <= 0 || size > MAX_ICON_BYTES) return null
            return ByteArray(size.toInt()).also {
                f.seek(offsetOf(u32(data)))
                f.readFully(it)
            }
        }

        private fun offsetOf(rva: Long): Long {
            val s = sections.firstOrNull { rva >= it.rva && rva < it.rva + it.size } ?: error("RVA outside sections")
            return rva - s.rva + s.offset
        }

        private fun read8(at: Long): Int {
            f.seek(at)
            return f.read()
        }

        private fun u16(at: Long): Int {
            f.seek(at)
            val b = ByteArray(2).also { f.readFully(it) }
            return (b[0].toInt() and 0xFF) or ((b[1].toInt() and 0xFF) shl 8)
        }

        private fun u16(at: Int) = u16(at.toLong())

        private fun u32(at: Long): Long {
            f.seek(at)
            val b = ByteArray(4).also { f.readFully(it) }
            return (b[0].toLong() and 0xFF) or ((b[1].toLong() and 0xFF) shl 8) or
                ((b[2].toLong() and 0xFF) shl 16) or ((b[3].toLong() and 0xFF) shl 24)
        }

        private fun u32(at: Int) = u32(at.toLong())
    }

    /** An icon image is either a PNG or a bottom-up DIB whose height counts its AND mask too. */
    private fun decode(data: ByteArray): Bitmap? {
        if (data.size > 8 && data[0] == 0x89.toByte() && data[1] == 'P'.code.toByte()) {
            return BitmapFactory.decodeByteArray(data, 0, data.size)
        }
        fun i32(at: Int) = (data[at].toInt() and 0xFF) or ((data[at + 1].toInt() and 0xFF) shl 8) or
            ((data[at + 2].toInt() and 0xFF) shl 16) or ((data[at + 3].toInt() and 0xFF) shl 24)
        fun u16(at: Int) = (data[at].toInt() and 0xFF) or ((data[at + 1].toInt() and 0xFF) shl 8)

        val header = i32(0)
        val width = i32(4)
        val height = i32(8) / 2
        val bits = u16(14)
        if (width !in 1..1024 || height !in 1..1024 || bits !in listOf(1, 4, 8, 24, 32)) return null
        val colors = if (bits <= 8) (i32(32).takeIf { it > 0 } ?: (1 shl bits)) else 0
        val palette = header
        val pixels = palette + colors * 4
        val stride = (width * bits + 31) / 32 * 4
        val maskStride = (width + 31) / 32 * 4
        val mask = pixels + stride * height
        if (mask > data.size) return null
        val hasMask = mask + maskStride * height <= data.size

        val argb = IntArray(width * height)
        var anyAlpha = false
        for (y in 0 until height) {
            val row = pixels + (height - 1 - y) * stride
            for (x in 0 until width) {
                val c = when (bits) {
                    32 -> i32(row + x * 4).also { if (it ushr 24 != 0) anyAlpha = true }
                    24 -> (0xFF shl 24) or (i32(row + x * 3) and 0xFFFFFF)
                    else -> {
                        val bit = x * bits
                        val index = (data[row + bit / 8].toInt() shr (8 - bits - bit % 8)) and ((1 shl bits) - 1)
                        (0xFF shl 24) or (i32(palette + index * 4) and 0xFFFFFF)
                    }
                }
                argb[y * width + x] = c
            }
        }
        // Without an alpha channel of its own, the AND mask says which pixels are transparent.
        if ((bits < 32 || !anyAlpha) && hasMask) {
            for (y in 0 until height) {
                val row = mask + (height - 1 - y) * maskStride
                for (x in 0 until width) {
                    val transparent = (data[row + x / 8].toInt() shr (7 - x % 8)) and 1 == 1
                    val i = y * width + x
                    argb[i] = if (transparent) 0 else argb[i] or (0xFF shl 24)
                }
            }
        } else if (bits == 32 && !anyAlpha) {
            for (i in argb.indices) argb[i] = argb[i] or (0xFF shl 24)
        }
        return Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888)
    }
}
