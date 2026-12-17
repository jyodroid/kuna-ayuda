package com.jyodroid.kunasismoayuda.server.services

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Predicted shaking (Modified Mercalli Intensity) at a distance from a quake.
 *
 * Intensity prediction equation of **Allen, Wald & Worden (2012)**, "Intensity attenuation for active
 * crustal regions", J. Seismology 16, hypocentral-distance form (the one the USGS ShakeMap family uses
 * when only the hypocentre is known; coefficients as implemented in OpenQuake `AllenEtAl2012Rhypo`):
 *
 *   MMI = c0 + c1·M + c2·ln(√(R² + Rm²))  [+ c4·ln(R/50) when R > 50 km]
 *   Rm  = m1 + m2·e^(M−5),   R = hypocentral distance (km)
 *
 * Limits worth knowing when tuning the alerts: σ ≈ 0.8–1.2 MMI units, it was fit on crustal quakes, and
 * a point source underestimates the near field of a long rupture (M ≥ 7). That's why big quakes can
 * alert on their own (see [QuakeAlertConfig.soloMagnitude]) and why phase 1 only logs ("dry run").
 */
object QuakeIntensity {
    private const val C0 = 2.085
    private const val C1 = 1.428
    private const val C2 = -1.402
    private const val C4 = 0.078
    private const val M1 = -0.209
    private const val M2 = 2.042

    /** Assumed depth when a feed omits it (a typical shallow crustal quake). */
    const val DEFAULT_DEPTH_KM = 10.0

    fun predictMmi(magnitude: Double, depthKm: Double?, epicentralKm: Double): Double {
        val depth = (depthKm ?: DEFAULT_DEPTH_KM).coerceAtLeast(0.0)
        val rHypo = sqrt(epicentralKm.pow(2) + depth.pow(2)).coerceAtLeast(1.0)
        val rM = M1 + M2 * exp(magnitude - 5.0)
        var mmi = C0 + C1 * magnitude + C2 * ln(sqrt(rHypo.pow(2) + rM.pow(2)))
        if (rHypo > 50.0) mmi += C4 * ln(rHypo / 50.0)
        return mmi.coerceIn(1.0, 12.0)
    }

    /** Great-circle distance in km (haversine), the same formula as the client's `Geo.distanceKm`. */
    fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }
}
