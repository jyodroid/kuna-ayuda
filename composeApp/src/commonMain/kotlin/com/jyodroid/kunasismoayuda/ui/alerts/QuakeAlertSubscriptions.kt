package com.jyodroid.kunasismoayuda.ui.alerts

import com.jyodroid.kunasismoayuda.core.data.settings.QuakeAlertSettingsStore
import com.jyodroid.kunasismoayuda.core.domain.model.Country
import com.jyodroid.kunasismoayuda.core.domain.model.CountryRegions
import com.jyodroid.kunasismoayuda.core.domain.model.QuakeAlertSettings
import com.jyodroid.kunasismoayuda.core.location.LocationProvider
import com.jyodroid.kunasismoayuda.core.location.LocationResult
import com.jyodroid.kunasismoayuda.ui.platform.PushMessaging
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps the device subscribed to exactly the one topic its settings call for (or none). Idempotent:
 * call [sync] on launch, on a country change and after every settings change.
 *
 * It only ever writes the area fields of the settings (through [QuakeAlertSettingsStore.update]), so a
 * slow location fix finishing can't undo a change the user made meanwhile.
 */
class QuakeAlertSubscriptions(
    private val store: QuakeAlertSettingsStore,
    private val push: PushMessaging,
    private val location: LocationProvider,
) {
    private val mutex = Mutex()

    val isSupported get() = push.isSupported

    enum class SyncResult {
        OK,

        /** No area yet: device location is off for alerts, or no city was chosen. */
        NO_LOCATION,

        /** Device location is chosen but no fix could be had, and there's no earlier area. */
        LOCATION_UNAVAILABLE,

        /** The area is in a country without alerts yet: nothing is subscribed. */
        NOT_AVAILABLE,

        /** The subscription couldn't be confirmed (offline): retried on the next sync. */
        FAILED,
        UNSUPPORTED,
    }

    /**
     * Refresh the area (device location) if needed, then (un)subscribe so the topic matches the settings.
     * [browsingCountry] only fills in an older install's missing alert country.
     */
    suspend fun sync(browsingCountry: Country, refreshLocation: Boolean = true): SyncResult = mutex.withLock {
        if (!push.isSupported) return SyncResult.UNSUPPORTED
        var settings = store.get()

        // Settings saved before the alert country was stored: the city was of the browsing country, a
        // device cell is wherever it is.
        if (settings.cellLat != null && settings.cellLon != null && settings.countryCode == null) {
            val code = when {
                !settings.useDeviceLocation &&
                    CountryRegions.of(browsingCountry).any { it.name == settings.cityName } -> browsingCountry.code
                else -> QuakeAlertSettings.countryAt(settings.cellLat!! + 0.25, settings.cellLon!! + 0.25).code
            }
            settings = store.update { it.copy(countryCode = it.countryCode ?: code) }
        }

        var locationFailed = false
        if (settings.enabled && settings.useDeviceLocation && refreshLocation) {
            val fix = location.current()
            if (fix is LocationResult.Granted) {
                val lat = fix.coordinates.latitude
                val lon = fix.coordinates.longitude
                val (cellLat, cellLon) = QuakeAlertSettings.cellOf(lat, lon)
                val code = QuakeAlertSettings.countryAt(lat, lon).code
                // Only the area fields, and only if the user still wants device location.
                settings = store.update {
                    if (it.useDeviceLocation) it.copy(cellLat = cellLat, cellLon = cellLon, countryCode = code) else it
                }
            } else {
                locationFailed = true
                settings = store.get()
            }
        }

        val wanted = settings.topic()
        val current = store.subscribedTopic()

        if (wanted == null) {
            if (current != null) {
                // Failed: kept as unconfirmed so a later sync retries it. iOS shows a background alert
                // without asking the app, so there nothing would drop a stale topic's alerts.
                if (!push.unsubscribe(current)) store.setUnconfirmed(current, true)
                store.setSubscribedTopic(null)
            }
            dropOneStaleTopic(wanted)
            if (!settings.enabled) {
                // Opt-out leaves nothing behind: token + installation deleted, even if a subscribe never
                // confirmed. Last, so a token an FCM topic call just minted goes too. Only if push was ever
                // turned on (a never-opted-in device must not touch FCM); kept pending while a stale topic
                // may still complete inside FCM, so the next sync deletes again.
                if (store.pushEnabled() && push.disable() && store.unconfirmedTopics().isEmpty()) {
                    store.setPushEnabled(false)
                }
                return SyncResult.OK
            }
            return when {
                !settings.isAreaCovered -> SyncResult.NOT_AVAILABLE
                settings.useDeviceLocation && locationFailed -> SyncResult.LOCATION_UNAVAILABLE
                else -> SyncResult.NO_LOCATION
            }
        }
        if (wanted == current) {
            dropOneStaleTopic(wanted)
            return SyncResult.OK
        }
        // The wanted topic first: offline, every topic call can take its whole timeout, and this is
        // the one that matters.
        store.setPushEnabled(true)
        push.enable()
        val ok = push.subscribe(wanted)
        if (!ok) {
            store.setUnconfirmed(wanted, true)
        } else {
            store.setUnconfirmed(wanted, false)
            store.setSubscribedTopic(wanted)
        }
        if (current != null) {
            // Failed: retried by dropOneStaleTopic on a later sync (see above).
            if (!push.unsubscribe(current)) store.setUnconfirmed(current, true)
            if (!ok) store.setSubscribedTopic(null)
        }
        dropOneStaleTopic(wanted)
        return if (ok) SyncResult.OK else SyncResult.FAILED
    }

    /**
     * Asked-for topics that never confirmed may still complete inside FCM: drop one we no longer want.
     * One per sync, after the work that matters, so an offline launch waits at most one timeout for it.
     */
    private suspend fun dropOneStaleTopic(wanted: String?) {
        val stale = store.unconfirmedTopics().firstOrNull { it != wanted } ?: return
        if (push.unsubscribe(stale)) store.setUnconfirmed(stale, false)
    }

    /**
     * At launch: Firebase keeps its own "auto-init on" flag in preferences a backup restores, while our
     * state (`quake_alerts.json`) is never restored. A restored phone would then mint a token and a
     * Firebase installation the app doesn't know about, while it shows alerts off. Delete them.
     * Inside the mutex, so it can't race a user turning alerts on.
     */
    suspend fun reconcileAtLaunch() = mutex.withLock {
        if (!push.isSupported || !push.isActive) return@withLock
        if (store.pushEnabled()) return@withLock
        push.disable()
    }

    /** Re-subscribe after FCM rotates the token (Android `onNewToken`). */
    suspend fun resubscribe(browsingCountry: Country) {
        mutex.withLock { store.setSubscribedTopic(null) }
        sync(browsingCountry, refreshLocation = false)
    }
}
