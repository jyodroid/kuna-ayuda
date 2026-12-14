package com.jyodroid.kunasismoayuda.server.routes.dto

import kotlinx.serialization.Serializable

/** Admin-only `GET /api/fires/status`: is FIRMS on, what each sensor returned, which source served. */
@Serializable
data class FireStatusResponse(
    val firmsEnabled: Boolean,
    val firmsSensors: List<String>,
    val sensors: List<FireSensorStatusDto>,
    val lastFetch: FireFetchStatusDto?,
)

@Serializable
data class FireSensorStatusDto(
    val sensor: String,
    /** The FIRMS area (minLon,minLat,maxLon,maxLat) this row was fetched for. */
    val area: String,
    val rows: Int,
    val error: String?,
    val atMillis: Long,
    /** Last time this sensor returned rows for any area since boot; null = never. */
    val lastNonEmptyAtMillis: Long?,
    /** Consecutive fetches with 0 rows while another sensor saw fires here — a high value = sensor dark. */
    val silentFetches: Int,
)

@Serializable
data class FireFetchStatusDto(
    val country: String,
    val sourceUsed: String,
    val rawCount: Int,
    val returned: Int,
    val atMillis: Long,
)
