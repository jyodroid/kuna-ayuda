package com.jyodroid.kunasismoayuda.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.LifecycleResumeEffect

/**
 * Push for quake alerts, by **FCM topic only**: the device subscribes to the one topic that encodes its
 * coarse cell + its own alert settings (`QuakeAlertSettings.topic`). No registration token is ever
 * sent to our server, so the server can't address or identify a device.
 * Android = Firebase Messaging; iOS = Firebase Messaging through a Swift bridge (`IosPush`); Desktop = none.
 */
interface PushMessaging {
    val isSupported: Boolean

    /** Firebase's own persisted auto-init flag is on (it may come back from a backup without our state). */
    val isActive: Boolean get() = false

    /** Turn the push client on (creates the FCM token) before subscribing. */
    suspend fun enable()

    /** Unsubscribe-all side: drop the token and stop auto-init (opt-out leaves nothing behind). True if confirmed. */
    suspend fun disable(): Boolean

    /** True if the subscription was confirmed (false on failure or when it can't be confirmed in time). */
    suspend fun subscribe(topic: String): Boolean

    suspend fun unsubscribe(topic: String): Boolean
}

expect fun createPushMessaging(): PushMessaging

/** Notification permission (Android 13+ runtime permission; always granted where there's none). */
interface NotificationPermission {
    fun isGranted(): Boolean

    /**
     * The current answer, fetched again. Where the system answers asynchronously (iOS), [isGranted] is the
     * last answer fetched, and this is what brings it up to date.
     */
    fun refresh(onResult: (Boolean) -> Unit) = onResult(isGranted())

    /** Ask if needed; the result goes to the `onResult` given to [rememberNotificationPermission]. */
    fun request()

    /** Whether [openSettings] can take the user to this app's notification settings. */
    val canOpenSettings: Boolean get() = false

    /** The system's notification settings for this app (after "Don't allow" twice, the only way back). */
    fun openSettings() {}
}

@Composable
expect fun rememberNotificationPermission(onResult: (granted: Boolean) -> Unit): NotificationPermission

/**
 * Whether notifications are allowed, re-checked each time the screen resumes, so coming back from the
 * system settings (or a permission revoked there) shows up without restarting the app.
 */
@Composable
fun rememberNotificationsGranted(
    permission: NotificationPermission,
    // Pass one the permission's onResult also writes, so an answer that comes without a resume (iOS
    // answers at once when the choice was already made) shows up too.
    granted: MutableState<Boolean> = remember(permission) { mutableStateOf(permission.isGranted()) },
): State<Boolean> {
    LifecycleResumeEffect(permission) {
        permission.refresh { granted.value = it }
        onPauseOrDispose {}
    }
    return granted
}

/** No push on this platform (yet). */
internal object UnsupportedPush : PushMessaging {
    override val isSupported = false
    override suspend fun enable() {}
    override suspend fun disable() = true
    override suspend fun subscribe(topic: String) = false
    override suspend fun unsubscribe(topic: String) = false
}

internal object NoNotificationPermission : NotificationPermission {
    override fun isGranted() = false
    override fun request() {}
}
