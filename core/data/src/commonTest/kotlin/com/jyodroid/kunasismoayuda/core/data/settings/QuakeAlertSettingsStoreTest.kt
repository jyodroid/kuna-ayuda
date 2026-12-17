package com.jyodroid.kunasismoayuda.core.data.settings

import com.jyodroid.kunasismoayuda.core.domain.model.AlertIntensity
import com.jyodroid.kunasismoayuda.core.domain.model.QuakeAlertSettings
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QuakeAlertSettingsStoreTest {

    private val fs = FakeFileSystem()
    private val path = "/data/quake_alerts.json".toPath()

    @Test
    fun returns_defaults_when_nothing_was_saved() = runTest {
        assertEquals(QuakeAlertSettings.DEFAULT, QuakeAlertSettingsStore(fs, path).get())
        assertNull(QuakeAlertSettingsStore(fs, path).subscribedTopic())
    }

    @Test
    fun round_trips_settings_and_the_subscribed_topic() = runTest {
        val saved = QuakeAlertSettings(
            enabled = true, maxDistanceKm = 100, intensity = AlertIntensity.VERY_STRONG,
            useDeviceLocation = false, cityName = "Cali", cellLat = 3.0, cellLon = -77.0, countryCode = "CO",
        )
        QuakeAlertSettingsStore(fs, path).apply {
            set(saved)
            setSubscribedTopic("quake_CO_3.0_-77.0_i6_d100")
        }
        // A fresh instance (an app restart) reads the same file.
        val reopened = QuakeAlertSettingsStore(fs, path)
        assertEquals(saved, reopened.get())
        assertEquals("quake_CO_3.0_-77.0_i6_d100", reopened.subscribedTopic())
    }

    @Test
    fun saving_settings_keeps_the_subscribed_topic() = runTest {
        val store = QuakeAlertSettingsStore(fs, path)
        store.setSubscribedTopic("t1")
        store.set(QuakeAlertSettings(enabled = true))
        assertEquals("t1", store.subscribedTopic())
    }

    @Test
    fun unknown_stored_values_fall_back_to_defaults() = runTest {
        fs.createDirectories(path.parent!!)
        fs.write(path) { writeUtf8("""{"enabled":true,"maxDistanceKm":75,"intensity":"HUGE"}""") }
        val s = QuakeAlertSettingsStore(fs, path).get()
        assertEquals(true, s.enabled)
        assertEquals(200, s.maxDistanceKm)
        assertEquals(AlertIntensity.STRONG, s.intensity)
    }

    @Test
    fun concurrent_updates_do_not_lose_each_others_change() = runTest {
        val store = QuakeAlertSettingsStore(fs, path)
        store.set(QuakeAlertSettings(enabled = true))
        listOf(
            async { store.update { it.copy(enabled = false) } },
            async { store.update { it.copy(cellLat = 4.5, cellLon = -74.5, countryCode = "CO") } },
            async { store.update { it.copy(maxDistanceKm = 50) } },
        ).awaitAll()
        val s = store.get()
        assertFalse(s.enabled)
        assertEquals(4.5, s.cellLat)
        assertEquals(50, s.maxDistanceKm)
    }

    @Test
    fun remembers_unconfirmed_topics_and_whether_push_was_turned_on() = runTest {
        val store = QuakeAlertSettingsStore(fs, path)
        assertFalse(store.pushEnabled())
        store.setPushEnabled(true)
        store.setUnconfirmed("t1", true)
        store.setUnconfirmed("t2", true)
        store.setUnconfirmed("t1", false)
        val reopened = QuakeAlertSettingsStore(fs, path)
        assertTrue(reopened.pushEnabled())
        assertEquals(setOf("t2"), reopened.unconfirmedTopics())
    }
}
