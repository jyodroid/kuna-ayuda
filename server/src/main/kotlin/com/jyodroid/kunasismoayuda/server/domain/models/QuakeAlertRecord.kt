package com.jyodroid.kunasismoayuda.server.domain.models

import java.time.Instant

/** What the alert pipeline decided about one quake for one country (see `quake_alerts`, V23). */
data class QuakeAlertRecord(
    val eventId: String,
    val country: String,
    val source: String,
    val magnitude: Double?,
    val depthKm: Double?,
    val latitude: Double,
    val longitude: Double,
    val place: String?,
    val originTime: Instant,
    val firstSeenAt: Instant,
    val decidedAt: Instant,
    val decision: QuakeAlertDecision,
    val reason: String?,
    val maxMmi: Double?,
    val cellCount: Int,
    val topicCount: Int,
    /** Magnitude when it was last alerted (ALERT/UPDATE); null if it never was. */
    val alertedMagnitude: Double?,
    val dryRun: Boolean,
)

enum class QuakeAlertDecision { ALERT, UPDATE, SKIP }
