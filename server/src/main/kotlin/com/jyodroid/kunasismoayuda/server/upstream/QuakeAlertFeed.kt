package com.jyodroid.kunasismoayuda.server.upstream

/**
 * A quake as seen by the **alert** pipeline (`services/QuakeAlertService`). Separate from the client
 * contract `QuakeResponse` on purpose: the alert gates need the solution's review status, which the
 * public feed doesn't expose and must not change shape for.
 */
data class AlertCandidate(
    val id: String,
    val source: String,
    val timeMillis: Long,     // origin time, epoch millis UTC
    val magnitude: Double?,
    val depthKm: Double?,
    val latitude: Double,
    val longitude: Double,
    val place: String?,
    /** A seismologist reviewed the solution (USGS `status = reviewed`), not only the automatic pick. */
    val reviewed: Boolean,
    /**
     * Other ids the same source uses for this quake (USGS `ids`: the automatic pick's id stays listed
     * after the reviewed solution takes a new preferred id). Dedupe uses them so one quake alerts once.
     */
    val aliases: Set<String> = emptySet(),
)

/** A low-latency source of recent quakes for alerting. USGS today; SGC and EMSC later (phase 4). */
interface QuakeAlertFeed {
    val name: String

    /** Quakes in [bbox] with origin time ≥ [sinceMillis] and magnitude ≥ [minMagnitude]. Throws on failure. */
    suspend fun recentForAlerts(bbox: BBox, sinceMillis: Long, minMagnitude: Double): List<AlertCandidate>
}

/** [this] grown by [degrees] on every side, so quakes just across a border (that shake us) are fetched. */
fun BBox.expandedBy(degrees: Double) = BBox(
    minLat = (minLat - degrees).coerceAtLeast(-90.0),
    maxLat = (maxLat + degrees).coerceAtMost(90.0),
    minLon = (minLon - degrees).coerceAtLeast(-180.0),
    maxLon = (maxLon + degrees).coerceAtMost(180.0),
)
