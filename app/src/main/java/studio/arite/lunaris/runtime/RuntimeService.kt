package studio.arite.lunaris.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import studio.arite.lunaris.MainActivity
import studio.arite.lunaris.R

// Keeps the app process (and the Wine processes it spawned) out of the cached-app
// freezer while anything holds it. Start it only while an activity is visible:
// Android refuses foreground service starts from the background.
class RuntimeService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.runtime_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.runtime_title))
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        // A release can land between startForegroundService and here.
        if (synchronized(holds) { holds.isEmpty() }) stopSelf()
        return START_NOT_STICKY
    }

    companion object {
        private const val TAG = "LunarisRuntime"
        private const val CHANNEL = "runtime"
        private const val NOTIFICATION_ID = 1
        private val holds = mutableSetOf<String>()

        // Returns false when Android refused the start (app not in the foreground).
        fun hold(context: Context, reason: String): Boolean {
            synchronized(holds) { holds.add(reason) }
            return try {
                context.startForegroundService(Intent(context, RuntimeService::class.java))
                true
            } catch (e: IllegalStateException) {
                Log.w(TAG, "cannot start runtime service for $reason", e)
                false
            }
        }

        fun release(context: Context, reason: String) {
            val last = synchronized(holds) { holds.remove(reason) && holds.isEmpty() }
            if (last) context.stopService(Intent(context, RuntimeService::class.java))
        }
    }
}
