package com.jyodroid.kunasismoayuda.push

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.jyodroid.kunasismoayuda.MainActivity
import com.jyodroid.kunasismoayuda.R
import com.jyodroid.kunasismoayuda.core.domain.model.QuakeAlertSettings
import com.jyodroid.kunasismoayuda.resources.Res
import com.jyodroid.kunasismoayuda.resources.alert_channel_desc
import com.jyodroid.kunasismoayuda.resources.alert_channel_name
import com.jyodroid.kunasismoayuda.resources.alert_notif_body
import com.jyodroid.kunasismoayuda.resources.alert_notif_test
import com.jyodroid.kunasismoayuda.resources.alert_notif_title
import com.jyodroid.kunasismoayuda.resources.alert_notif_title_update
import com.jyodroid.kunasismoayuda.resources.whatnow_aftershock
import com.jyodroid.kunasismoayuda.ui.alerts.QuakeAlertMessage
import com.jyodroid.kunasismoayuda.ui.alerts.QuakeAlertTray
import com.jyodroid.kunasismoayuda.ui.alerts.alertWording
import com.jyodroid.kunasismoayuda.ui.quakes.formatMagnitude
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString

/** Builds and posts quake-alert notifications, and reads a tapped one's event id back from its intent. */
object QuakeAlertNotifier {

    /** The channel id; also the manifest's FCM default (`@string/quake_alert_channel_id`). */
    const val CHANNEL_ID = "quake_alerts"

    /**
     * (Re)creates the channel with the localized name; creating an existing channel only renames it.
     * Called when the user turns alerts on and before each alert, never at startup, so the channel
     * doesn't appear in the settings of users who never opted in.
     */
    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val (name, desc) = runBlocking { getString(Res.string.alert_channel_name) to getString(Res.string.alert_channel_desc) }
        val channel = NotificationChannel(CHANNEL_ID, name, NotificationManager.IMPORTANCE_HIGH).apply {
            description = desc
            enableVibration(true)
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    fun show(context: Context, msg: QuakeAlertMessage, settings: QuakeAlertSettings) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannel(context)
        val q = msg.quake
        val words = alertWording(msg, settings)
        val mag = formatMagnitude(q.magnitude ?: 0.0)
        val (title, body) = runBlocking {
            val base = getString(if (msg.isUpdate) Res.string.alert_notif_title_update else Res.string.alert_notif_title, mag)
            val t = if (msg.isTest) "${getString(Res.string.alert_notif_test)} · $base" else base
            // Fall back to the feed's own place text when no known city is near.
            val place = words.nearestCity ?: q.place
            val b = if (words.kmFromArea != null) getString(Res.string.alert_notif_body, words.kmFromArea, place) else place
            t to "$b\n${getString(Res.string.whatnow_aftershock)}"
        }

        val open = Intent(context, MainActivity::class.java).apply {
            // CLEAR_TOP too: with a picker or permission dialog above MainActivity, SINGLE_TOP alone
            // would start a second MainActivity.
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            // Only the id: MainActivity reads the quake back from the inbox of alerts this device received.
            putExtra(X_ID, q.id)
        }
        val pending = PendingIntent.getActivity(
            context,
            q.id.hashCode(),
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_quake)
            .setColor(ContextCompat.getColor(context, R.color.notification_accent))
            .setContentTitle(title)
            .setContentText(body.lineSequence().first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setWhen(q.timeMillis)
            .setShowWhen(true)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .setGroup(QuakeAlertTray.group(msg.isTest))
            .build()
        val manager = NotificationManagerCompat.from(context)
        // One notification per quake: an UPDATE replaces the first alert instead of stacking.
        manager.notify(q.id.hashCode(), notification)
        postGroupSummary(context, manager, msg.isTest)
    }

    /**
     * The header that stacks one group: real alerts and tests apart, so a "PRUEBA" never sits among real
     * quakes. It never sounds itself (the alert inside does), and Android drops it with its last alert.
     */
    private fun postGroupSummary(context: Context, manager: NotificationManagerCompat, isTest: Boolean) {
        val group = QuakeAlertTray.group(isTest)
        val title = runBlocking {
            val name = getString(Res.string.alert_channel_name)
            if (isTest) "${getString(Res.string.alert_notif_test)} · $name" else name
        }
        val open = PendingIntent.getActivity(
            context,
            group.hashCode(),
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val summary = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_quake)
            .setColor(ContextCompat.getColor(context, R.color.notification_accent))
            .setContentTitle(title)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setGroup(group)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        manager.notify(group.hashCode(), summary)
    }

    /**
     * When the app opens: removes quake alerts delivered more than an hour ago (no longer news; the quake
     * stays in the feed and the inbox), and a group header left with no alert under it.
     */
    fun clearStale(context: Context, nowMillis: Long = System.currentTimeMillis()) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val ours = runCatching { manager.activeNotifications }.getOrNull()
            ?.filter { it.notification.channelId == CHANNEL_ID } ?: return
        val (summaries, alerts) = ours.partition { it.notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY != 0 }
        val (stale, kept) = alerts.partition { QuakeAlertTray.isStale(it.postTime, nowMillis) }
        stale.forEach { manager.cancel(it.tag, it.id) }
        val liveGroups = kept.mapNotNull { it.notification.group }.toSet()
        summaries.filter { it.notification.group !in liveGroups }.forEach { manager.cancel(it.tag, it.id) }
    }

    private const val X_ID = "kuna.quake.id"

    /** The event id of a tapped alert, or null for any other launch. */
    /**
     * Reading one extra unparcels them all: before Android 13 another app can launch us with a bundle
     * holding a class we don't have, which would throw (and crash). Such a launch just opens no alert.
     */
    fun alertIdFrom(intent: Intent?): String? =
        runCatching { intent?.getStringExtra(X_ID) }.getOrNull()?.takeIf { it.isNotBlank() }

    /** Forget the tapped alert, so a later re-delivery of this intent doesn't reopen it. */
    fun clearAlert(intent: Intent?) {
        runCatching { intent?.removeExtra(X_ID) }
    }
}
