package com.jyodroid.kunasismoayuda.server.domain.repositories

import com.jyodroid.kunasismoayuda.server.domain.models.QuakeAlertRecord
import java.time.Instant

/** Dedupe + decision log for quake alerts. */
interface QuakeAlertRepository {
    fun find(eventId: String, country: String): QuakeAlertRecord?

    /** Insert or replace the row for ([QuakeAlertRecord.eventId], [QuakeAlertRecord.country]). */
    fun save(record: QuakeAlertRecord)

    /**
     * Events of [country] that were sent (they have an alerted magnitude, whatever their latest decision —
     * a capped UPDATE keeps it) with an origin time in [[from], [to]].
     */
    fun findAlertedBetween(country: String, from: Instant, to: Instant): List<QuakeAlertRecord>
}
