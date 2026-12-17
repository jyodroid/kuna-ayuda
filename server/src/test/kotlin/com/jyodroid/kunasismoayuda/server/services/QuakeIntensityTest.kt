package com.jyodroid.kunasismoayuda.server.services

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class QuakeIntensityTest {

    private fun mmi(m: Double, depth: Double?, km: Double) = QuakeIntensity.predictMmi(m, depth, km)

    @Test
    fun shallow_m6_at_the_epicentre_is_about_vii() {
        val v = mmi(6.0, 10.0, 0.0)
        assertTrue(v in 6.8..7.6, "got $v")
    }

    @Test
    fun shallow_m6_at_100_km_is_about_iv() {
        val v = mmi(6.0, 10.0, 100.0)
        assertTrue(v in 3.8..4.7, "got $v")
    }

    @Test
    fun m7_at_100_km_is_strong() {
        val v = mmi(7.0, 10.0, 100.0)
        assertTrue(v in 5.2..6.2, "got $v")
    }

    @Test
    fun deep_quake_is_weaker_than_the_same_shallow_one() {
        // A Bucaramanga-nest style intermediate-depth M6 (150 km) shouldn't predict strong shaking.
        assertTrue(mmi(6.0, 150.0, 0.0) < 4.0)
        assertTrue(mmi(6.0, 150.0, 0.0) < mmi(6.0, 10.0, 0.0))
    }

    @Test
    fun intensity_falls_with_distance_and_rises_with_magnitude() {
        assertTrue(mmi(5.5, 10.0, 20.0) > mmi(5.5, 10.0, 80.0))
        assertTrue(mmi(6.5, 10.0, 50.0) > mmi(5.5, 10.0, 50.0))
    }

    @Test
    fun missing_depth_assumes_a_shallow_quake() {
        assertTrue(mmi(5.0, null, 30.0) == mmi(5.0, QuakeIntensity.DEFAULT_DEPTH_KM, 30.0))
    }

    @Test
    fun distance_bogota_medellin_is_about_240_km() {
        val km = QuakeIntensity.distanceKm(4.711, -74.072, 6.244, -75.581)
        assertTrue(km in 230.0..250.0, "got $km")
    }
}
