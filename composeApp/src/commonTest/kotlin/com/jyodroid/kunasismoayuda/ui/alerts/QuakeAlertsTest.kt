package com.jyodroid.kunasismoayuda.ui.alerts

import com.jyodroid.kunasismoayuda.core.data.settings.QuakeAlertSettingsStore
import com.jyodroid.kunasismoayuda.core.domain.model.AlertIntensity
import com.jyodroid.kunasismoayuda.core.domain.model.Country
import com.jyodroid.kunasismoayuda.core.domain.model.QuakeAlertSettings
import com.jyodroid.kunasismoayuda.core.location.Coordinates
import com.jyodroid.kunasismoayuda.core.location.LocationProvider
import com.jyodroid.kunasismoayuda.core.location.LocationResult
import com.jyodroid.kunasismoayuda.ui.alerts.QuakeAlertSubscriptions.SyncResult
import com.jyodroid.kunasismoayuda.ui.platform.PushMessaging
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QuakeAlertsTest {

    private class FakePush(var subscribeOk: Boolean = true, var unsubscribeOk: Boolean = true) : PushMessaging {
        override val isSupported = true
        override var isActive = false
        val log = mutableListOf<String>()
        override suspend fun enable() { log += "enable" }
        override suspend fun disable(): Boolean { log += "disable"; return true }
        override suspend fun subscribe(topic: String): Boolean { log += "sub:$topic"; return subscribeOk }
        override suspend fun unsubscribe(topic: String): Boolean { log += "unsub:$topic"; return unsubscribeOk }
    }

    private class FakeLocation(var result: LocationResult = LocationResult.Unavailable) : LocationProvider {
        var duringFix: suspend () -> Unit = {}
        override suspend fun current(): LocationResult {
            duringFix()
            return result
        }
    }

    private val store = QuakeAlertSettingsStore(fileSystem = null, path = null) // in-memory
    private val push = FakePush()
    private val location = FakeLocation()
    private val subs = QuakeAlertSubscriptions(store, push, location)

    private val cali = QuakeAlertSettings(enabled = true, useDeviceLocation = false, cityName = "Cali", cellLat = 3.0, cellLon = -77.0)

    @Test
    fun enabling_with_a_city_subscribes_to_its_topic() = runTest {
        store.set(cali)
        assertEquals(SyncResult.OK, subs.sync(Country.COLOMBIA))
        assertEquals(listOf("enable", "sub:quake_CO_3.0_-77.0_i5_d200"), push.log)
        assertEquals("quake_CO_3.0_-77.0_i5_d200", store.subscribedTopic())
    }

    @Test
    fun a_settings_change_moves_to_the_new_topic_and_a_resync_is_a_no_op() = runTest {
        store.set(cali)
        subs.sync(Country.COLOMBIA)
        store.set(cali.copy(maxDistanceKm = 50, intensity = AlertIntensity.VERY_STRONG))
        subs.sync(Country.COLOMBIA)
        subs.sync(Country.COLOMBIA)
        assertEquals(
            listOf(
                "enable", "sub:quake_CO_3.0_-77.0_i5_d200",
                // The new topic first (offline, each call can take its whole timeout), then the old one.
                "enable", "sub:quake_CO_3.0_-77.0_i6_d50", "unsub:quake_CO_3.0_-77.0_i5_d200",
            ),
            push.log,
        )
    }

    @Test
    fun turning_off_unsubscribes_and_drops_the_token() = runTest {
        store.set(cali)
        subs.sync(Country.COLOMBIA)
        store.set(cali.copy(enabled = false))
        assertEquals(SyncResult.OK, subs.sync(Country.COLOMBIA))
        assertEquals(listOf("unsub:quake_CO_3.0_-77.0_i5_d200", "disable"), push.log.takeLast(2))
        assertNull(store.subscribedTopic())
    }

    @Test
    fun a_failed_subscription_is_retried_on_the_next_sync() = runTest {
        push.subscribeOk = false
        store.set(cali)
        assertEquals(SyncResult.FAILED, subs.sync(Country.COLOMBIA))
        assertNull(store.subscribedTopic())
        push.subscribeOk = true
        assertEquals(SyncResult.OK, subs.sync(Country.COLOMBIA))
        assertNotNull(store.subscribedTopic())
    }

    @Test
    fun a_failed_unsubscribe_of_the_old_topic_is_retried_later() = runTest {
        store.set(cali)
        subs.sync(Country.COLOMBIA)
        push.unsubscribeOk = false
        store.set(cali.copy(maxDistanceKm = 50))
        assertEquals(SyncResult.OK, subs.sync(Country.COLOMBIA))
        // iOS would keep showing the old topic's alerts in the background: it isn't forgotten.
        assertEquals(setOf("quake_CO_3.0_-77.0_i5_d200"), store.unconfirmedTopics())
        push.unsubscribeOk = true
        subs.sync(Country.COLOMBIA)
        assertEquals("unsub:quake_CO_3.0_-77.0_i5_d200", push.log.last())
        assertTrue(store.unconfirmedTopics().isEmpty())
    }

    @Test
    fun turning_off_with_a_failed_unsubscribe_keeps_retrying_it() = runTest {
        store.set(cali)
        subs.sync(Country.COLOMBIA)
        push.unsubscribeOk = false
        store.set(cali.copy(enabled = false))
        subs.sync(Country.COLOMBIA)
        assertEquals(setOf("quake_CO_3.0_-77.0_i5_d200"), store.unconfirmedTopics())
        assertTrue(store.pushEnabled()) // the token is deleted again on the next sync
    }

    @Test
    fun a_firebase_state_restored_from_a_backup_is_deleted_at_launch() = runTest {
        // Restored phone: our state says never opted in, Firebase's own flag says on.
        push.isActive = true
        subs.reconcileAtLaunch()
        assertEquals(listOf("disable"), push.log)
    }

    @Test
    fun launch_leaves_an_opted_in_device_and_a_fresh_install_alone() = runTest {
        subs.reconcileAtLaunch() // fresh install: Firebase off
        store.set(cali)
        subs.sync(Country.COLOMBIA)
        push.isActive = true
        push.log.clear()
        subs.reconcileAtLaunch() // opted in: ours says on too
        assertTrue(push.log.isEmpty())
    }

    @Test
    fun device_location_sets_only_a_coarse_cell() = runTest {
        location.result = LocationResult.Granted(Coordinates(4.711, -74.072))
        store.set(QuakeAlertSettings(enabled = true))
        assertEquals(SyncResult.OK, subs.sync(Country.COLOMBIA))
        val s = store.get()
        assertEquals(4.5, s.cellLat)
        assertEquals(-74.5, s.cellLon)
        assertEquals("CO", s.countryCode)
    }

    @Test
    fun a_location_fix_finishing_late_does_not_undo_the_users_change() = runTest {
        location.result = LocationResult.Granted(Coordinates(4.711, -74.072))
        store.set(QuakeAlertSettings(enabled = true))
        // The user turns alerts off while the GPS fix is still coming.
        location.duringFix = { store.update { it.copy(enabled = false) } }
        subs.sync(Country.COLOMBIA)
        assertEquals(false, store.get().enabled)
        assertNull(store.subscribedTopic())
        assertTrue(push.log.none { it.startsWith("sub:") })
    }

    @Test
    fun a_failed_device_fix_without_an_earlier_area_says_so() = runTest {
        store.set(QuakeAlertSettings(enabled = true))
        assertEquals(SyncResult.LOCATION_UNAVAILABLE, subs.sync(Country.COLOMBIA))
    }

    @Test
    fun opting_out_after_a_failed_subscribe_still_drops_the_token() = runTest {
        push.subscribeOk = false
        store.set(cali)
        subs.sync(Country.COLOMBIA)
        store.set(cali.copy(enabled = false))
        subs.sync(Country.COLOMBIA)
        assertEquals("disable", push.log.last())
        // The topic asked for while offline may still complete inside FCM: it's unsubscribed too.
        assertTrue("unsub:quake_CO_3.0_-77.0_i5_d200" in push.log)
    }

    @Test
    fun a_device_that_never_opted_in_never_touches_push() = runTest {
        subs.sync(Country.COLOMBIA)
        subs.sync(Country.PERU)
        assertTrue(push.log.isEmpty())
    }

    @Test
    fun enabled_without_any_location_reports_no_location() = runTest {
        // A city is to be chosen, and none was.
        store.set(QuakeAlertSettings(enabled = true, useDeviceLocation = false))
        assertEquals(SyncResult.NO_LOCATION, subs.sync(Country.COLOMBIA))
        assertTrue(push.log.none { it.startsWith("sub:") })
    }

    @Test
    fun browsing_another_country_keeps_the_alert_area_and_its_country() = runTest {
        store.set(cali.copy(countryCode = "CO"))
        subs.sync(Country.COLOMBIA)
        assertEquals(SyncResult.OK, subs.sync(Country.SPAIN))
        assertEquals("Cali", store.get().cityName)
        assertEquals("quake_CO_3.0_-77.0_i5_d200", store.subscribedTopic())
    }

    @Test
    fun an_area_in_a_country_without_alerts_subscribes_nothing() = runTest {
        store.set(QuakeAlertSettings(enabled = true, useDeviceLocation = false, cityName = "Lima", cellLat = -12.5, cellLon = -77.5, countryCode = "PE"))
        assertEquals(SyncResult.NOT_AVAILABLE, subs.sync(Country.PERU))
        assertTrue(push.log.none { it.startsWith("sub:") })
        assertNull(store.subscribedTopic())
    }

    @Test
    fun switching_to_device_location_without_a_fix_keeps_the_citys_alerts() = runTest {
        store.set(cali.copy(countryCode = "CO"))
        subs.sync(Country.COLOMBIA)
        store.update { it.copy(useDeviceLocation = true, cityName = null) } // what the ViewModel does
        assertEquals(SyncResult.OK, subs.sync(Country.COLOMBIA)) // location Unavailable
        assertEquals("quake_CO_3.0_-77.0_i5_d200", store.subscribedTopic())
    }

    @Test
    fun stale_topics_are_dropped_one_per_sync_after_the_wanted_one() = runTest {
        push.subscribeOk = false
        store.set(cali.copy(countryCode = "CO"))
        subs.sync(Country.COLOMBIA)
        store.set(cali.copy(countryCode = "CO", maxDistanceKm = 50))
        subs.sync(Country.COLOMBIA) // two unconfirmed now
        push.log.clear()
        push.subscribeOk = true
        store.set(cali.copy(countryCode = "CO", maxDistanceKm = 300))
        subs.sync(Country.COLOMBIA)
        assertEquals("sub:quake_CO_3.0_-77.0_i5_d300", push.log[1])
        assertEquals(1, push.log.count { it.startsWith("unsub:") })
    }

    @Test
    fun opt_out_deletes_the_token_again_while_a_stale_topic_remains() = runTest {
        push.subscribeOk = false
        store.set(cali.copy(countryCode = "CO"))
        subs.sync(Country.COLOMBIA)
        push.unsubscribeOk = false // offline: the stale topic can't be dropped yet
        store.set(cali.copy(countryCode = "CO", enabled = false))
        subs.sync(Country.COLOMBIA)
        assertTrue(store.pushEnabled()) // kept, so the next sync deletes any token FCM mints for it
        push.unsubscribeOk = true
        subs.sync(Country.COLOMBIA)
        assertEquals(false, store.pushEnabled())
        assertEquals("disable", push.log.last())
    }

    @Test
    fun an_older_install_without_the_alert_country_gets_the_citys() = runTest {
        store.set(cali) // countryCode = null, as saved before the field existed
        subs.sync(Country.COLOMBIA)
        assertEquals("CO", store.get().countryCode)
    }

    private fun alert(lat: Double, lon: Double, country: String = "CO", test: Boolean = false) = QuakeAlertMessage.parse(
        buildMap {
            put("type", "quake_alert"); put("id", "e1"); put("mag", "6.0"); put("lat", "$lat"); put("lon", "$lon")
            put("time", "0"); put("country", country)
            if (test) put("test", "1")
        },
    )!!

    @Test
    fun alerts_outside_the_current_settings_are_dropped_on_receipt() {
        // Area: the Cali cell (centre 3.25,-76.75), 100 km.
        val s = cali.copy(countryCode = "CO", maxDistanceKm = 100)
        assertTrue(alertMatchesSettings(alert(3.45, -76.53), s))
        // ~300 km away (Bogotá): a stale 300-km topic would still deliver it.
        assertEquals(false, alertMatchesSettings(alert(4.7, -74.1), s))
        assertEquals(false, alertMatchesSettings(alert(3.45, -76.53, country = "PE"), s))
        assertEquals(false, alertMatchesSettings(alert(3.45, -76.53), s.copy(enabled = false)))
        assertTrue(alertMatchesSettings(alert(4.5, -74.2, test = true), s))
    }

    @Test
    fun parses_a_server_payload() {
        val msg = QuakeAlertMessage.parse(
            mapOf(
                "type" to "quake_alert", "id" to "us7000abcd", "mag" to "5.8", "depth" to "10.0",
                "lat" to "3.45", "lon" to "-76.53", "time" to "1800000000000", "place" to "near Cali",
                "src" to "USGS", "country" to "CO", "update" to "0",
            ),
        )
        assertNotNull(msg)
        assertEquals(5.8, msg.quake.magnitude)
        assertEquals(Country.COLOMBIA, msg.country)
        assertEquals(false, msg.isUpdate)
    }

    @Test
    fun ignores_other_or_broken_payloads() {
        assertNull(QuakeAlertMessage.parse(mapOf("type" to "other")))
        assertNull(QuakeAlertMessage.parse(mapOf("type" to "quake_alert", "id" to "x", "lat" to "nope")))
    }

    @Test
    fun wording_names_the_nearest_city_and_the_distance_from_the_area() {
        val msg = QuakeAlertMessage.parse(
            mapOf(
                "type" to "quake_alert", "id" to "e1", "mag" to "6.0", "lat" to "3.45", "lon" to "-76.53",
                "time" to "0", "country" to "CO",
            ),
        )!!
        // User's area: the Bogotá cell (4.5,-74.5), ~ 300 km from a quake at Cali.
        val w = alertWording(msg, QuakeAlertSettings(enabled = true, cellLat = 4.5, cellLon = -74.5, countryCode = "CO"))
        assertEquals("Cali", w.nearestCity)
        assertTrue(w.kmFromArea!! in 250..330, "got ${w.kmFromArea}")
    }
}
