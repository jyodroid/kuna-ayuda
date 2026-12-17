package com.jyodroid.kunasismoayuda.push

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.jyodroid.kunasismoayuda.KunaApp
import com.jyodroid.kunasismoayuda.core.data.settings.CountryStore
import com.jyodroid.kunasismoayuda.core.data.settings.QuakeAlertInbox
import com.jyodroid.kunasismoayuda.core.data.settings.QuakeAlertSettingsStore
import com.jyodroid.kunasismoayuda.core.domain.model.Country
import com.jyodroid.kunasismoayuda.ui.alerts.QuakeAlertMessage
import com.jyodroid.kunasismoayuda.ui.alerts.QuakeAlertSubscriptions
import com.jyodroid.kunasismoayuda.ui.alerts.alertMatchesSettings
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.koin.android.ext.android.inject

/**
 * Receives quake alerts. The server sends **data** messages (high priority), so this runs whether the
 * app is open or not, and the notification is built here in the device's language.
 * No token is ever sent anywhere: targeting is by topic only.
 */
class KunaMessagingService : FirebaseMessagingService() {

    private val settingsStore: QuakeAlertSettingsStore by inject()
    private val countryStore: CountryStore by inject()
    private val subscriptions: QuakeAlertSubscriptions by inject()
    private val inbox: QuakeAlertInbox by inject()

    // Called on a background thread; blocking briefly here (local files only) is the documented way.
    override fun onMessageReceived(message: RemoteMessage) {
        val msg = QuakeAlertMessage.parse(message.data) ?: return
        val show = runBlocking {
            val settings = settingsStore.get()
            // Alerts since turned off, or from a topic left over from an old area/distance: drop it.
            if (!alertMatchesSettings(msg, settings)) return@runBlocking null
            // Remembered so tapping the notification can open it (the intent carries only the id).
            inbox.add(msg.quake.id, message.data)
            settings
        } ?: return
        QuakeAlertNotifier.show(applicationContext, msg, show)
    }

    /**
     * A rotated token may lose topic subscriptions: subscribe again to the current topic. Off FCM's
     * thread: the subscribe can wait on the network, and queued messages are delivered on that thread.
     */
    override fun onNewToken(token: String) {
        // Outlives this service instance (FCM may destroy it right after onNewToken returns).
        KunaApp.processScope.launch {
            val country = countryStore.get() ?: Country.DEFAULT
            if (settingsStore.get().enabled) subscriptions.resubscribe(country)
        }
    }
}
