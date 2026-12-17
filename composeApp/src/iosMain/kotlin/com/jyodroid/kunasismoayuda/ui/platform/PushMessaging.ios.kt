package com.jyodroid.kunasismoayuda.ui.platform

import com.jyodroid.kunasismoayuda.ui.alerts.QuakeAlertTray
import kotlin.time.Clock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.jyodroid.kunasismoayuda.core.data.settings.CountryStore
import com.jyodroid.kunasismoayuda.core.data.settings.QuakeAlertSettingsStore
import com.jyodroid.kunasismoayuda.core.domain.model.Country
import com.jyodroid.kunasismoayuda.di.initKoin
import com.jyodroid.kunasismoayuda.ui.alerts.QuakeAlertDeepLink
import com.jyodroid.kunasismoayuda.ui.alerts.QuakeAlertMessage
import com.jyodroid.kunasismoayuda.ui.alerts.QuakeAlertSubscriptions
import com.jyodroid.kunasismoayuda.ui.alerts.alertMatchesSettings
import kotlin.coroutines.resume
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.Platform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.mp.KoinPlatform
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNAuthorizationStatusAuthorized
import platform.UserNotifications.UNAuthorizationStatusEphemeral
import platform.UserNotifications.UNAuthorizationStatusProvisional
import platform.UserNotifications.UNNotificationSettingEnabled
import platform.UserNotifications.UNUserNotificationCenter
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/** A yes/no answer from Swift (an ObjC protocol with a plain `Bool`, simpler to call than a Kotlin lambda). */
fun interface PushDone {
    fun done(ok: Boolean)
}

/**
 * Firebase Messaging, implemented in Swift (`iosApp/iosApp/PushBridge.swift`): Kotlin/Native can't call
 * the Firebase iOS SDK, which comes through Swift Package Manager. Each call answers once through `done`.
 */
interface IosPushBridge {
    /** Firebase's persisted auto-init flag (on once the user has opted in, or restored from a backup). */
    val isAutoInitOn: Boolean

    /** Ask iOS for the current APNs token again (Apple asks apps to do this at every launch). */
    fun registerAtLaunch()

    /** Register with APNs and get an FCM token (auto-init on). */
    fun enable(done: PushDone)

    /** Delete the FCM token and the Firebase installation (auto-init off). */
    fun disable(done: PushDone)

    fun subscribe(topic: String, done: PushDone)

    fun unsubscribe(topic: String, done: PushDone)
}

/** What Swift calls into: the bridge it installs at launch, plus the notification callbacks. */
object IosPush {
    /** Set by the app delegate when Firebase is linked and configured; null = no push on this build. */
    var bridge: IosPushBridge? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * From `didFinishLaunching`, after the bridge is set. Starts Koin now, not at the first Compose
     * frame, so a token refresh or a notification that arrives early finds it. Then: the notification
     * permission is fetched (screens start from the real answer), a Firebase state restored from a
     * backup without ours is deleted, and an opted-in device refreshes its APNs token.
     */
    fun onLaunch() {
        initKoin()
        primeNotificationPermission()
        val bridge = bridge ?: return
        val koin = KoinPlatform.getKoinOrNull() ?: return
        scope.launch {
            runCatching {
                koin.get<QuakeAlertSubscriptions>().reconcileAtLaunch()
                if (koin.get<QuakeAlertSettingsStore>().pushEnabled() && bridge.isAutoInitOn) {
                    dispatch_async(dispatch_get_main_queue()) { bridge.registerAtLaunch() }
                }
            }
        }
    }

    /**
     * A tapped alert. Unlike an Android intent, another app can't hand us a notification: only APNs
     * delivers to this app's notification delegate, so the payload itself can be trusted here.
     */
    fun onAlertTapped(data: Map<String, String>) {
        val msg = QuakeAlertMessage.parse(data) ?: return
        QuakeAlertDeepLink.open(msg.quake)
    }

    /**
     * An alert arriving while the app is open: shown only if it still matches the settings (alerts on,
     * same country, within the chosen distance), like Android does for every alert. In the background
     * iOS shows the notification without asking the app, so there the topic alone decides.
     */
    fun shouldPresent(data: Map<String, String>, done: (Boolean) -> Unit) {
        val msg = QuakeAlertMessage.parse(data)
        if (msg == null) {
            done(true) // not a quake alert: nothing of ours to judge
            return
        }
        val store = KoinPlatform.getKoinOrNull()?.getOrNull<QuakeAlertSettingsStore>()
        if (store == null) {
            done(true)
            return
        }
        scope.launch {
            val show = runCatching { alertMatchesSettings(msg, store.get()) }.getOrDefault(true)
            dispatch_async(dispatch_get_main_queue()) { done(show) }
        }
    }

    /**
     * Whether a delivered notification is one of our quake alerts and over an hour old: the app delegate
     * removes those when the app becomes active (`QuakeAlertTray`).
     */
    fun isStaleAlert(data: Map<String, String>, deliveredAtMillis: Long): Boolean =
        QuakeAlertMessage.parse(data) != null &&
            QuakeAlertTray.isStale(deliveredAtMillis, Clock.System.now().toEpochMilliseconds())

    /** A new FCM token can lose topic subscriptions: subscribe again to the current topic (as Android's `onNewToken`). */
    fun onTokenRefresh() {
        val koin = KoinPlatform.getKoinOrNull() ?: return
        scope.launch {
            runCatching {
                val settings = koin.get<QuakeAlertSettingsStore>()
                if (!settings.get().enabled) return@launch
                val country = koin.get<CountryStore>().get() ?: Country.DEFAULT
                koin.get<QuakeAlertSubscriptions>().resubscribe(country)
            }
        }
    }
}

actual fun createPushMessaging(): PushMessaging = IosFirebasePush

private const val TEST_TOPIC = "quake_test"
private const val TIMEOUT_MS = 10_000L

private object IosFirebasePush : PushMessaging {
    override val isSupported: Boolean get() = IosPush.bridge != null

    override val isActive: Boolean get() = IosPush.bridge?.isAutoInitOn == true

    @OptIn(ExperimentalNativeApi::class)
    override suspend fun enable() {
        val bridge = IosPush.bridge ?: return
        if (!call { bridge.enable(it) }) return
        // Debug builds also get the super-admin test alerts; App Store/TestFlight builds never subscribe.
        if (Platform.isDebugBinary) call { bridge.subscribe(TEST_TOPIC, it) }
    }

    override suspend fun disable(): Boolean = IosPush.bridge?.let { b -> call { b.disable(it) } } ?: true

    override suspend fun subscribe(topic: String): Boolean =
        IosPush.bridge?.let { b -> call { b.subscribe(topic, it) } } ?: false

    override suspend fun unsubscribe(topic: String): Boolean =
        IosPush.bridge?.let { b -> call { b.unsubscribe(topic, it) } } ?: false

    /** Offline, Firebase can sit on a call for a long time: give up after [TIMEOUT_MS] (unconfirmed). */
    private suspend fun call(start: (PushDone) -> Unit): Boolean = withTimeoutOrNull(TIMEOUT_MS) {
        suspendCancellableCoroutine { cont ->
            start(PushDone { ok -> if (cont.isActive) cont.resume(ok) })
        }
    } ?: false
}

/** The last answer from the system, so a new screen starts from it instead of "not allowed". */
private var lastKnownGranted = false

/** Allowed and showing alerts (the user can keep notifications on but turn alerts off). */
private fun fetchNotificationsGranted(onResult: (Boolean) -> Unit) {
    UNUserNotificationCenter.currentNotificationCenter().getNotificationSettingsWithCompletionHandler { settings ->
        val status = settings?.authorizationStatus
        val ok = settings != null &&
            (status == UNAuthorizationStatusAuthorized || status == UNAuthorizationStatusProvisional ||
                status == UNAuthorizationStatusEphemeral) &&
            settings.alertSetting == UNNotificationSettingEnabled
        dispatch_async(dispatch_get_main_queue()) {
            lastKnownGranted = ok
            onResult(ok)
        }
    }
}

/** At launch, so the Guide row and the settings screen don't start from a wrong "not allowed". */
private fun primeNotificationPermission() = fetchNotificationsGranted {}

@Composable
actual fun rememberNotificationPermission(onResult: (granted: Boolean) -> Unit): NotificationPermission {
    val latest by rememberUpdatedState(onResult)
    return remember { IosNotificationPermission { latest(it) } }
}

private class IosNotificationPermission(private val onResult: (Boolean) -> Unit) : NotificationPermission {
    private val center get() = UNUserNotificationCenter.currentNotificationCenter()

    override fun isGranted(): Boolean = lastKnownGranted

    override fun refresh(onResult: (Boolean) -> Unit) = fetchNotificationsGranted(onResult)

    /** Asks once; after "Don't Allow" iOS answers no at once, and only Settings can change it. */
    override fun request() {
        center.requestAuthorizationWithOptions(UNAuthorizationOptionAlert or UNAuthorizationOptionSound) { _, _ ->
            refresh(onResult)
        }
    }

    override val canOpenSettings = true

    override fun openSettings() {
        val url = NSURL.URLWithString(UIApplicationOpenSettingsURLString) ?: return
        UIApplication.sharedApplication.openURL(url, emptyMap<Any?, Any>(), null)
    }
}
