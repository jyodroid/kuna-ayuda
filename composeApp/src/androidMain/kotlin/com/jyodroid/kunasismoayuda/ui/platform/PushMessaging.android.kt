package com.jyodroid.kunasismoayuda.ui.platform

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.tasks.Task
import com.google.firebase.installations.FirebaseInstallations
import com.google.firebase.messaging.FirebaseMessaging
import com.jyodroid.kunasismoayuda.core.location.AndroidLocationContext
import com.jyodroid.kunasismoayuda.push.QuakeAlertNotifier
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

actual fun createPushMessaging(): PushMessaging = FirebasePush

private const val TEST_TOPIC = "quake_test"

private object FirebasePush : PushMessaging {
    override val isSupported = true

    override val isActive: Boolean get() = runCatching { FirebaseMessaging.getInstance().isAutoInitEnabled }.getOrDefault(false)

    override suspend fun enable() {
        // The manifest ships with auto-init OFF: no token exists until the user opts in.
        val messaging = FirebaseMessaging.getInstance()
        messaging.isAutoInitEnabled = true
        val app = AndroidLocationContext.appContext
        // The "Quake alerts" channel exists only once the user opts in (not for every install).
        app?.let(QuakeAlertNotifier::ensureChannel)
        // Debug builds also get the super-admin test alerts (POST /api/alerts/test). Release builds
        // never subscribe, so no real user can receive a test.
        if (app != null && (app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            messaging.subscribeToTopic(TEST_TOPIC).awaitSuccess()
        }
    }

    override suspend fun disable(): Boolean {
        val messaging = FirebaseMessaging.getInstance()
        messaging.isAutoInitEnabled = false
        // The token (and with it every topic), then the Firebase installation ID it was issued to: opting
        // out leaves no Firebase identifier on the device or with Google. A new one is made on opt-in.
        if (!messaging.deleteToken().awaitSuccess()) return false
        return FirebaseInstallations.getInstance().delete().awaitSuccess()
    }

    override suspend fun subscribe(topic: String) =
        FirebaseMessaging.getInstance().subscribeToTopic(topic).awaitSuccess()

    override suspend fun unsubscribe(topic: String) =
        FirebaseMessaging.getInstance().unsubscribeFromTopic(topic).awaitSuccess()
}

/**
 * Offline, FCM queues topic operations and their Task can stay pending for a long time: give up waiting
 * after [TOPIC_TIMEOUT_MS] (FCM keeps the queued operation; the caller records it as unconfirmed).
 */
private suspend fun <T> Task<T>.awaitSuccess(): Boolean = withTimeoutOrNull(TOPIC_TIMEOUT_MS) {
    suspendCancellableCoroutine { cont ->
        addOnCompleteListener { if (cont.isActive) cont.resume(it.isSuccessful) }
    }
} ?: false

private const val TOPIC_TIMEOUT_MS = 10_000L

@Composable
actual fun rememberNotificationPermission(onResult: (granted: Boolean) -> Unit): NotificationPermission {
    val context = LocalContext.current
    val latest by rememberUpdatedState(onResult)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { latest(it) }
    return remember(context, launcher) {
        object : NotificationPermission {
            private fun hasPermission(): Boolean =
                Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED

            /**
             * Alerts can actually be shown: the permission, the app's notifications on, and the "Quake alerts"
             * channel (once it exists) not blocked — the user can switch off just that channel.
             */
            override fun isGranted(): Boolean {
                if (!hasPermission()) return false
                val manager = NotificationManagerCompat.from(context)
                if (!manager.areNotificationsEnabled()) return false
                val channel = manager.getNotificationChannel(QuakeAlertNotifier.CHANNEL_ID)
                return channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE
            }

            override fun request() {
                // Only the permission can be asked for; a blocked channel is reported as not granted, and
                // the screen offers the app's notification settings, where it is switched back on.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasPermission()) {
                    launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    latest(isGranted())
                }
            }

            override val canOpenSettings = true

            override fun openSettings() {
                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(intent) }
            }
        }
    }
}
