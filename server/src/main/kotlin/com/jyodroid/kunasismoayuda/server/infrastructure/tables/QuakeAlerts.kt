package com.jyodroid.kunasismoayuda.server.infrastructure.tables

import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.javatime.timestamp

/** Exposed mapping for `quake_alerts` (schema owned by Flyway V23). */
object QuakeAlerts : Table("quake_alerts") {
    val eventId = varchar("event_id", 80)
    val country = varchar("country", 2)
    val sourceName = varchar("source", 20)
    val magnitude = double("magnitude").nullable()
    val depthKm = double("depth_km").nullable()
    val latitude = double("latitude")
    val longitude = double("longitude")
    val place = varchar("place", 300).nullable()
    val originTime = timestamp("origin_time")
    val firstSeenAt = timestamp("first_seen_at")
    val decidedAt = timestamp("decided_at")
    val decision = varchar("decision", 10)
    val reason = varchar("reason", 300).nullable()
    val maxMmi = double("max_mmi").nullable()
    val cellCount = integer("cell_count")
    val topicCount = integer("topic_count")
    val alertedMagnitude = double("alerted_magnitude").nullable()
    val dryRun = bool("dry_run")

    override val primaryKey = PrimaryKey(eventId, country)
}
