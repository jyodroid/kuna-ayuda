package com.jyodroid.kunasismoayuda.core.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QuakeAlertSettingsTest {

    @Test
    fun defaults_are_off_200_km_and_strong() {
        val d = QuakeAlertSettings.DEFAULT
        assertFalse(d.enabled)
        assertEquals(200, d.maxDistanceKm)
        assertEquals(AlertIntensity.STRONG, d.intensity)
        assertTrue(d.isRecommended)
    }

    @Test
    fun reset_restores_recommended_values_but_keeps_the_on_off_choice() {
        val custom = QuakeAlertSettings(enabled = true, maxDistanceKm = 50, intensity = AlertIntensity.FELT)
        val reset = custom.withRecommendedValues()
        assertTrue(reset.enabled)
        assertEquals(200, reset.maxDistanceKm)
        assertEquals(AlertIntensity.STRONG, reset.intensity)
        assertFalse(QuakeAlertSettings.DEFAULT.withRecommendedValues().enabled)
    }

    @Test
    fun topic_matches_the_server_format() {
        // Same string as the server's QuakeAlertGridTest.topic_name_format_is_stable.
        val (lat, lon) = QuakeAlertSettings.cellOf(4.711, -74.072)
        val s = QuakeAlertSettings(enabled = true, cellLat = lat, cellLon = lon, countryCode = "CO")
        assertEquals("quake_CO_4.5_-74.5_i5_d200", s.topic())
    }

    @Test
    fun negative_cells_and_zero_format_like_the_server() {
        assertEquals("quake_CO_-1.0_-77.0_i4_d50", QuakeAlertSettings.topic("CO", -1.0, -77.0, 4, 50))
        assertEquals("quake_CO_0.0_10.0_i4_d50", QuakeAlertSettings.topic("CO", -0.0, 10.0, 4, 50))
        assertEquals(-1.0 to -77.0, QuakeAlertSettings.cellOf(-0.6, -76.6))
    }

    @Test
    fun no_topic_when_off_or_without_a_location() {
        assertNull(QuakeAlertSettings(enabled = false, cellLat = 4.5, cellLon = -74.5, countryCode = "CO").topic())
        assertNull(QuakeAlertSettings(enabled = true).topic())
        // An area without its country (never stored that way) has no topic rather than a guessed one.
        assertNull(QuakeAlertSettings(enabled = true, cellLat = 4.5, cellLon = -74.5).topic())
        // A country the server doesn't alert yet: no topic, and the screen says so.
        val lima = QuakeAlertSettings(enabled = true, cellLat = -12.5, cellLon = -77.5, countryCode = "PE")
        assertNull(lima.topic())
        assertEquals(false, lima.isAreaCovered)
    }

    @Test
    fun the_alert_country_is_where_the_area_is() {
        assertEquals(Country.COLOMBIA, QuakeAlertSettings.countryAt(4.71, -74.07)) // Bogotá
        assertEquals(Country.PERU, QuakeAlertSettings.countryAt(-12.05, -77.04)) // Lima
        assertEquals(Country.ITALY, QuakeAlertSettings.countryAt(41.9, 12.5)) // Rome
    }

    @Test
    fun km_from_area_is_measured_from_the_cell_centre() {
        val s = QuakeAlertSettings(cellLat = 4.5, cellLon = -74.5)
        assertEquals(0.0, s.kmFromArea(4.75, -74.25)!!, 1e-6)
        assertNull(QuakeAlertSettings().kmFromArea(4.75, -74.25))
    }
}
