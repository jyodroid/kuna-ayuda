package com.jyodroid.kunasismoayuda.server.services

import com.jyodroid.kunasismoayuda.server.upstream.BBox
import java.util.Locale
import kotlin.math.cos
import kotlin.math.floor

/**
 * The coarse grid + FCM topic scheme that lets alerts be targeted **without the server knowing where
 * anyone is**. A device subscribes to exactly one topic that encodes its cell and its own (device-local)
 * settings: `quake_<country>_<cellLat>_<cellLon>_i<minMmi>_d<maxKm>`, e.g. `quake_CO_4.5_-74.0_i5_d200`.
 * For an event the server sends to every topic variant the event satisfies.
 *
 * ⚠️ The client builds the same names (`core/domain QuakeAlertSettings.topicFor`): [CELL_DEG],
 * [INTENSITY_LEVELS], [DISTANCE_LEVELS_KM] and [topic]'s format must stay in step with it.
 */
object QuakeAlertGrid {
    /** 0.5° ≈ 55 km: coarse enough to say nothing precise about a person, fine enough to target. */
    const val CELL_DEG = 0.5

    /** The minimum-intensity choices a user can pick (MMI IV "felt", V "strong", VI "very strong"). */
    val INTENSITY_LEVELS = listOf(4, 5, 6)

    /** The maximum-distance choices a user can pick, in km from the epicentre. */
    val DISTANCE_LEVELS_KM = listOf(50, 100, 200, 300)

    /** A grid cell, identified by its south-west corner. */
    data class Cell(val lat: Double, val lon: Double) {
        val centerLat get() = lat + CELL_DEG / 2
        val centerLon get() = lon + CELL_DEG / 2
    }

    /** How one cell is affected by an event. */
    data class CellImpact(val cell: Cell, val distanceKm: Double, val mmi: Double)

    fun cellOf(lat: Double, lon: Double) = Cell(snap(lat), snap(lon))

    private fun snap(v: Double) = floor(v / CELL_DEG) * CELL_DEG

    fun topic(country: String, cell: Cell, minMmi: Int, maxKm: Int): String =
        "quake_${country.uppercase()}_${fmt(cell.lat)}_${fmt(cell.lon)}_i${minMmi}_d$maxKm"

    // "-0.0" would differ from the client's "0.0"; normalise it.
    private fun fmt(v: Double) = String.format(Locale.ROOT, "%.1f", if (v == 0.0) 0.0 else v)

    /**
     * Cells whose centre lies in [countryBox] and within [maxKm] of the epicentre. Distance and MMI are
     * measured at the cell's **centre**, which the app also uses for the distance it shows. Anyone in the
     * cell is within half its diagonal (~39 km) of that centre, so the error is ±39 km either way. (The
     * cell's nearest point would only ever err toward alerting, up to a whole diagonal (~78 km) past
     * the user's chosen distance; "never alert without need" rules that out.)
     *
     * The one exception is the **epicentre's own cell**, judged at distance 0: someone there may be right
     * above the quake, and its centre can be ~37 km off (an M4.8 under Cali would read "not felt"). It's a
     * single cell, and its centre is still ≤ ~39 km away, inside every distance a user can pick.
     */
    fun impacts(
        epiLat: Double,
        epiLon: Double,
        magnitude: Double,
        depthKm: Double?,
        countryBox: BBox,
        maxKm: Double,
    ): List<CellImpact> {
        val dLat = maxKm / 111.0 + CELL_DEG
        val dLon = maxKm / (111.0 * cos(Math.toRadians(epiLat)).coerceAtLeast(0.1)) + CELL_DEG
        val epicentreCell = cellOf(epiLat, epiLon)
        val out = mutableListOf<CellImpact>()
        var lat = snap(epiLat - dLat)
        while (lat <= epiLat + dLat) {
            var lon = snap(epiLon - dLon)
            while (lon <= epiLon + dLon) {
                val cell = Cell(lat, lon)
                if (countryBox.contains(cell.centerLat, cell.centerLon)) {
                    val km = if (cell == epicentreCell) 0.0 else QuakeIntensity.distanceKm(epiLat, epiLon, cell.centerLat, cell.centerLon)
                    if (km <= maxKm) out += CellImpact(cell, km, QuakeIntensity.predictMmi(magnitude, depthKm, km))
                }
                lon += CELL_DEG
            }
            lat += CELL_DEG
        }
        return out
    }

    /** Every topic variant a cell's users should receive: each `i ≤ predicted MMI` × each `d ≥ distance`. */
    fun topicsFor(country: String, impact: CellImpact): List<String> {
        val levels = INTENSITY_LEVELS.filter { impact.mmi >= it }
        val distances = DISTANCE_LEVELS_KM.filter { impact.distanceKm <= it }
        return levels.flatMap { i -> distances.map { d -> topic(country, impact.cell, i, d) } }
    }
}
