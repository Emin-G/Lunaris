package studio.arite.lunaris.programs

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.Settings
import java.io.File

/** Shared storage, where users keep their Windows programs and what those programs save. */
object SharedStorage {
    class Volume(val label: String, val dir: File)

    fun granted(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
        else context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    /** Android 11+ grants all-files access only from its settings page. */
    fun settingsIntent(context: Context): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))
        } else {
            null
        }

    fun volumes(context: Context, internalLabel: String): List<Volume> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val manager = context.getSystemService(StorageManager::class.java)
            val volumes = manager.storageVolumes.mapNotNull { v ->
                v.directory?.let { Volume(if (v.isPrimary) internalLabel else v.getDescription(context), it) }
            }
            if (volumes.isNotEmpty()) return volumes
        }
        @Suppress("DEPRECATION")
        return listOf(Volume(internalLabel, Environment.getExternalStorageDirectory()))
    }
}
