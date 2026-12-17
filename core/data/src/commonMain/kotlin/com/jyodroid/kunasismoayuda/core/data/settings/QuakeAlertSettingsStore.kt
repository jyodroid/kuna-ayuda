package com.jyodroid.kunasismoayuda.core.data.settings

import com.jyodroid.kunasismoayuda.core.domain.model.AlertIntensity
import com.jyodroid.kunasismoayuda.core.domain.model.QuakeAlertSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

/**
 * Device-local quake-alert preferences ([QuakeAlertSettings]) plus the FCM topic this device is currently
 * subscribed to, so a settings change can unsubscribe the old topic. Nothing here ever leaves the device.
 * In the device-only folder ([deviceOnlySettingsDir], never restored from a backup); in-memory fallback
 * without storage.
 */
class QuakeAlertSettingsStore(
    private val fileSystem: FileSystem? = settingsFileSystem(),
    private val path: Path? = deviceOnlySettingsDir()?.let { "$it/quake_alerts.json".toPath() },
) {
    @Serializable
    private data class Stored(
        val enabled: Boolean = false,
        val maxDistanceKm: Int = QuakeAlertSettings.DEFAULT_DISTANCE_KM,
        val intensity: String = QuakeAlertSettings.DEFAULT_INTENSITY.name,
        val useDeviceLocation: Boolean = true,
        val cityName: String? = null,
        val cellLat: Double? = null,
        val cellLon: Double? = null,
        val countryCode: String? = null,
        val subscribedTopic: String? = null,
        /** Topics asked for whose subscribe didn't confirm (offline): FCM may still complete them later. */
        val unconfirmedTopics: Set<String> = emptySet(),
        /** Push was turned on (token created) at some point and not turned off since. */
        val pushEnabled: Boolean = false,
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private var memory = Stored()

    suspend fun get(): QuakeAlertSettings = withContext(Dispatchers.Default) { read().toSettings() }

    suspend fun set(settings: QuakeAlertSettings) {
        update { settings }
    }

    /**
     * Read-modify-write under one lock, so two writers (a settings tap and a location refresh finishing)
     * can't lose each other's change. Returns the settings as stored.
     */
    suspend fun update(transform: (QuakeAlertSettings) -> QuakeAlertSettings): QuakeAlertSettings =
        withContext(Dispatchers.Default) {
            mutex.withLock {
                val current = read()
                val next = transform(current.toSettings())
                write(
                    current.copy(
                        enabled = next.enabled,
                        maxDistanceKm = next.maxDistanceKm,
                        intensity = next.intensity.name,
                        useDeviceLocation = next.useDeviceLocation,
                        cityName = next.cityName,
                        cellLat = next.cellLat,
                        cellLon = next.cellLon,
                        countryCode = next.countryCode,
                    ),
                )
                next
            }
        }

    /** The topic the device is subscribed to right now (null = none). */
    suspend fun subscribedTopic(): String? = withContext(Dispatchers.Default) { read().subscribedTopic }

    suspend fun setSubscribedTopic(topic: String?) = edit { it.copy(subscribedTopic = topic) }

    suspend fun unconfirmedTopics(): Set<String> = withContext(Dispatchers.Default) { read().unconfirmedTopics }

    suspend fun setUnconfirmed(topic: String, unconfirmed: Boolean) = edit {
        it.copy(unconfirmedTopics = if (unconfirmed) it.unconfirmedTopics + topic else it.unconfirmedTopics - topic)
    }

    suspend fun pushEnabled(): Boolean = withContext(Dispatchers.Default) { read().pushEnabled }

    suspend fun setPushEnabled(enabled: Boolean) = edit { it.copy(pushEnabled = enabled) }

    private suspend fun edit(change: (Stored) -> Stored) = withContext(Dispatchers.Default) {
        mutex.withLock { write(change(read())) }
    }

    private fun Stored.toSettings() = QuakeAlertSettings(
        enabled = enabled,
        // A value from an older/newer app that isn't a current option falls back to the default.
        maxDistanceKm = maxDistanceKm.takeIf { it in QuakeAlertSettings.DISTANCE_OPTIONS_KM }
            ?: QuakeAlertSettings.DEFAULT_DISTANCE_KM,
        intensity = AlertIntensity.entries.firstOrNull { it.name == intensity } ?: QuakeAlertSettings.DEFAULT_INTENSITY,
        useDeviceLocation = useDeviceLocation,
        cityName = cityName,
        cellLat = cellLat,
        cellLon = cellLon,
        countryCode = countryCode,
    )

    private fun read(): Stored {
        val fs = fileSystem
        val p = path
        if (fs == null || p == null) return memory
        if (!fs.exists(p)) return Stored()
        return runCatching { json.decodeFromString<Stored>(fs.read(p) { readUtf8() }) }.getOrElse { Stored() }
    }

    private fun write(stored: Stored) {
        val fs = fileSystem
        val p = path
        if (fs == null || p == null) {
            memory = stored
            return
        }
        p.parent?.let { fs.createDirectories(it) }
        val tmp = "$p.tmp".toPath()
        fs.write(tmp) { writeUtf8(json.encodeToString(stored)) }
        fs.atomicMove(tmp, p)
    }
}
