package duplicity.app.svc

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.getSystemService
import duplicity.app.Duplicity
import duplicity.app.R
import duplicity.app.RelayHistoryStorage
import duplicity.app.ui.activity.MainActivity
import duplicity.app.ui.activity.SettingsActivity


class ProgressDisplay(
    private val ctx: Context,
    private val event: RelayHistoryStorage.Event,
) {
    companion object {
        private const val CHANNEL_ID = "relay_progress"
        private const val NOTIFICATION_ID = 67
    }

    private val manager = ctx.getSystemService<NotificationManager>()

    private fun ensureChannel() {
        manager ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            ctx.getString(R.string.notification_channel_relay_progress),
            NotificationManager.IMPORTANCE_HIGH
        )
        manager.createNotificationChannel(channel)
    }

    fun show() {
        manager ?: return
        if (!manager.areNotificationsEnabled()) return
        ensureChannel()

        val msg = when (event.type) {
            RelayHistoryStorage.EventType.CLASSIC_TOKEN -> ctx.getString(R.string.notification_minting_classic_token)
            RelayHistoryStorage.EventType.STANDARD_WARMUP -> ctx.getString(R.string.notification_warming_up_standard_token)
            RelayHistoryStorage.EventType.STANDARD_TOKEN -> ctx.getString(R.string.notification_minting_standard_token)
        }

        val notification = Notification.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.duplicity_notif)
            .setContentTitle(ctx.getString(R.string.notification_relay_in_progress))
            .setContentText(msg)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setProgress(0, 0, true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .build()

        Log.d(Duplicity.TAG, "Showing progress notification")
        manager.notify(NOTIFICATION_ID, notification)
    }

    fun showServerNotConfigured() {
        manager ?: return
        if (!manager.areNotificationsEnabled()) return
        ensureChannel()
        Log.d(Duplicity.TAG, "Showing server not configured notification")

        val notificationIntent = Intent(ctx, SettingsActivity::class.java)
        val intent = PendingIntent.getActivity(ctx, 0, notificationIntent, PendingIntent.FLAG_IMMUTABLE)

        val notification = Notification.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.duplicity_notif)
            .setContentTitle(ctx.getString(R.string.notification_relay_failed))
            .setStyle(Notification.BigTextStyle().bigText(ctx.getString(R.string.server_not_configured)))
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_ERROR)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(intent)
            .build()

        manager.notify(NOTIFICATION_ID, notification)
    }

    fun finishSuccess() {
        Log.d(Duplicity.TAG, "Hiding progress notification")
        manager?.cancel(NOTIFICATION_ID)
    }

    fun finishError(errorMessage: String) {
        manager ?: return
        Log.d(Duplicity.TAG, "Showing error notification")

        val notificationIntent = Intent(ctx, MainActivity::class.java)
        val intent = PendingIntent.getActivity(ctx, 0, notificationIntent, PendingIntent.FLAG_IMMUTABLE)

        val notification = Notification.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.duplicity_notif)
            .setContentTitle(ctx.getString(R.string.notification_relay_failed))
            .setStyle(Notification.BigTextStyle().bigText(errorMessage))
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_ERROR)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(intent)
            .build()

        manager.notify(NOTIFICATION_ID, notification)
    }
}
