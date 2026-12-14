package studio.arite.lunaris.runtime

import android.content.Context
import java.io.File
import java.io.IOException

/**
 * Parts Lunaris fetches rather than ships, each version in its own folder under files/components
 * so that several can sit side by side.
 */
internal object Components {
    private const val DIR = "components"
    private const val STAGING = ".staging"

    fun folder(context: Context, id: String, version: String) = File(File(context.filesDir, DIR), "$id/$version")

    fun installed(context: Context, id: String, version: String) = folder(context, id, version).isDirectory

    /**
     * Installs [id] [version] by letting [build] fill an empty folder, which takes its place only once
     * [build] has finished, so a broken install never looks like a complete one.
     */
    fun install(context: Context, id: String, version: String, build: (File) -> Unit): File {
        val target = folder(context, id, version)
        if (target.isDirectory) return target
        val staging = File(File(context.filesDir, DIR), "$STAGING/$id-$version")
        staging.deleteRecursively()
        staging.mkdirs()
        try {
            build(staging)
            target.parentFile?.mkdirs()
            if (!staging.renameTo(target)) throw IOException("cannot move $id $version into place")
        } finally {
            staging.deleteRecursively()
        }
        return target
    }

    /** Deletes [id] [version] at once, by moving it aside first; programs fetch it again when they need it. */
    fun remove(context: Context, id: String, version: String) {
        val target = folder(context, id, version)
        if (!target.isDirectory) return
        val trash = File(File(context.filesDir, DIR), "$STAGING/$id-$version-removed")
        trash.deleteRecursively()
        trash.parentFile?.mkdirs()
        if (!target.renameTo(trash)) throw IOException("cannot remove $id $version")
        trash.deleteRecursively()
    }
}
