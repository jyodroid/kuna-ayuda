package com.jyodroid.kunasismoayuda.core.domain.model

import com.jyodroid.kunasismoayuda.core.domain.util.Geo
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/** Minimum predicted shaking (Modified Mercalli) where the user is, for an alert to reach them. */
enum class AlertIntensity(val mmi: Int) {
    /** MMI IV: felt indoors by many. More alerts, including light quakes. */
    FELT(4),

    /** MMI V: felt by everyone, objects fall. The recommended default. */
    STRONG(5),

    /** MMI VI: hard to stand, some damage. Only the most serious quakes. */
    VERY_STRONG(6),
}

/**
 * The user's quake-alert preferences. **Stored on the device only** (`core/data QuakeAlertSettingsStore`)
 * and never sent to the server: they're encoded in the one FCM topic the device subscribes to
 * ([topicFor]), so the server only ever addresses a coarse grid cell + a preference bucket.
 *
 * [cellLat]/[cellLon] are the SW corner of the user's 0.5° cell, already coarse: we never keep a
 * precise location here. [countryCode] is the country that area is in, not the country the app is
 * browsing: someone in Colombia looking at Spain keeps getting Colombia's alerts.
 */
data class QuakeAlertSettings(
    val enabled: Boolean = false,
    val maxDistanceKm: Int = DEFAULT_DISTANCE_KM,
    val intensity: AlertIntensity = DEFAULT_INTENSITY,
    /** Where alerts are for: the user's device location (refreshed on launch) or a chosen city. */
    val useDeviceLocation: Boolean = true,
    /** The city chosen when [useDeviceLocation] is false (a [Region.name] of [countryCode]'s regions). */
    val cityName: String? = null,
    val cellLat: Double? = null,
    val cellLon: Double? = null,
    /** The alert area's country ([Country.code]); set together with the cell. */
    val countryCode: String? = null,
) {
    /** The recommended values, keeping the user's on/off choice (reset never turns alerts on or off). */
    fun withRecommendedValues() = copy(maxDistanceKm = DEFAULT_DISTANCE_KM, intensity = DEFAULT_INTENSITY)

    val isRecommended get() = maxDistanceKm == DEFAULT_DISTANCE_KM && intensity == DEFAULT_INTENSITY

    /** The country alerts are for, or null with no area yet. */
    val alertCountry: Country? get() = countryCode?.let { code -> Country.entries.firstOrNull { it.code == code } }

    /** False when the area is in a country the server doesn't send alerts for yet ([ALERT_COUNTRIES]). */
    val isAreaCovered: Boolean get() = countryCode == null || countryCode in ALERT_COUNTRIES

    /**
     * The topic to subscribe to, or null when alerts are off, there is no area yet, or the area's country
     * has no alerts yet (subscribing there would only promise alerts that never come).
     */
    fun topic(): String? {
        if (!enabled) return null
        val lat = cellLat ?: return null
        val lon = cellLon ?: return null
        val country = alertCountry ?: return null
        if (country.code !in ALERT_COUNTRIES) return null
        return topic(country.code, lat, lon, intensity.mmi, maxDistanceKm)
    }

    /**
     * Km from the centre of the user's cell to a point (what the server measures too), or null with no
     * area. Anyone in the cell is within ~39 km of its centre, so this is approximate on purpose.
     */
    fun kmFromArea(lat: Double, lon: Double): Double? {
        val cLat = cellLat ?: return null
        val cLon = cellLon ?: return null
        val half = CELL_DEG / 2
        return Geo.distanceKm(lat, lon, cLat + half, cLon + half)
    }

    companion object {
        const val DEFAULT_DISTANCE_KM = 200
        val DEFAULT_INTENSITY = AlertIntensity.STRONG
        val DEFAULT = QuakeAlertSettings()

        /** The distance choices, km. ⚠️ Must match the server's `QuakeAlertGrid.DISTANCE_LEVELS_KM`. */
        val DISTANCE_OPTIONS_KM = listOf(50, 100, 200, 300)

        /** ⚠️ Must match the server's `QuakeAlertGrid.CELL_DEG`. */
        const val CELL_DEG = 0.5

        /**
         * The countries the server sends alerts for. ⚠️ Mirror the server's `QUAKE_ALERTS_COUNTRIES`
         * (default `CO`): adding a country there needs an app release adding it here, or its users are
         * told "not available yet" while alerts exist (the safe way round).
         */
        val ALERT_COUNTRIES = setOf("CO")

        /**
         * The country a point is in, as far as alerts are concerned: the one with the nearest known city
         * ([CountryRegions]). The server only alerts cells inside that country's box, so a point between
         * countries gets the alerts of the country it's closest to.
         */
        fun countryAt(lat: Double, lon: Double): Country = Country.entries.minBy { c ->
            CountryRegions.of(c).minOfOrNull { Geo.distanceKm(lat, lon, it.latitude, it.longitude) } ?: Double.MAX_VALUE
        }

        /** SW corner of the 0.5° cell containing a point. */
        fun cellOf(lat: Double, lon: Double): Pair<Double, Double> =
            floor(lat / CELL_DEG) * CELL_DEG to floor(lon / CELL_DEG) * CELL_DEG

        /**
         * `quake_<country>_<cellLat>_<cellLon>_i<mmi>_d<km>`, e.g. `quake_CO_4.5_-74.5_i5_d200`.
         * ⚠️ Byte-for-byte the server's `QuakeAlertGrid.topic` (pinned by tests on both sides).
         */
        fun topic(countryCode: String, cellLat: Double, cellLon: Double, mmi: Int, km: Int): String =
            "quake_${countryCode.uppercase()}_${oneDecimal(cellLat)}_${oneDecimal(cellLon)}_i${mmi}_d$km"

        // Common Kotlin has no String.format; cells are multiples of 0.5, so one decimal is exact.
        private fun oneDecimal(v: Double): String {
            val tenths = (v * 10).roundToInt()
            if (tenths == 0) return "0.0"
            val sign = if (tenths < 0) "-" else ""
            val a = abs(tenths)
            return "$sign${a / 10}.${a % 10}"
        }
    }
}
