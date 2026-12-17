package com.jyodroid.kunasismoayuda.server.infrastructure.repositories

import com.jyodroid.kunasismoayuda.server.config.DatabaseFactory
import com.jyodroid.kunasismoayuda.server.domain.models.QuakeAlertDecision
import com.jyodroid.kunasismoayuda.server.domain.models.QuakeAlertRecord
import com.jyodroid.kunasismoayuda.server.domain.repositories.QuakeAlertRepository
import com.jyodroid.kunasismoayuda.server.infrastructure.tables.QuakeAlerts
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.greaterEq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.isNotNull
import org.jetbrains.exposed.sql.SqlExpressionBuilder.lessEq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.statements.UpdateBuilder
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * Postgres-backed when a DB is configured; otherwise an in-memory map, so dedupe still holds in DB-less
 * dev mode (lost on restart, which in dev is fine: the freshness gate stops old events re-alerting).
 */
class QuakeAlertRepositoryImpl : QuakeAlertRepository {

    private val memory = ConcurrentHashMap<String, QuakeAlertRecord>()

    private fun key(eventId: String, country: String) = "$country|$eventId"

    override fun find(eventId: String, country: String): QuakeAlertRecord? {
        if (!DatabaseFactory.initialized) return memory[key(eventId, country)]
        return transaction {
            QuakeAlerts.selectAll()
                .where { (QuakeAlerts.eventId eq eventId) and (QuakeAlerts.country eq country) }
                .singleOrNull()?.toRecord()
        }
    }

    override fun save(record: QuakeAlertRecord) {
        if (!DatabaseFactory.initialized) {
            memory[key(record.eventId, record.country)] = record
            return
        }
        transaction {
            val updated = QuakeAlerts.update(
                { (QuakeAlerts.eventId eq record.eventId) and (QuakeAlerts.country eq record.country) },
            ) { it.apply(record) }
            if (updated == 0) {
                QuakeAlerts.insert {
                    it[eventId] = record.eventId
                    it[country] = record.country
                    it[firstSeenAt] = record.firstSeenAt
                    it.apply(record)
                }
            }
        }
    }

    override fun findAlertedBetween(country: String, from: Instant, to: Instant): List<QuakeAlertRecord> {
        if (!DatabaseFactory.initialized) {
            return memory.values.filter {
                it.country == country && it.alertedMagnitude != null && it.originTime >= from && it.originTime <= to
            }
        }
        return transaction {
            QuakeAlerts.selectAll()
                .where {
                    (QuakeAlerts.country eq country) and (QuakeAlerts.originTime greaterEq from) and
                        (QuakeAlerts.originTime lessEq to) and QuakeAlerts.alertedMagnitude.isNotNull()
                }
                .map { it.toRecord() }
        }
    }

    /** Every column except the key and first_seen_at (set once, on insert). */
    private fun UpdateBuilder<*>.apply(r: QuakeAlertRecord) {
        this[QuakeAlerts.sourceName] = r.source.take(20)
        this[QuakeAlerts.magnitude] = r.magnitude
        this[QuakeAlerts.depthKm] = r.depthKm
        this[QuakeAlerts.latitude] = r.latitude
        this[QuakeAlerts.longitude] = r.longitude
        this[QuakeAlerts.place] = r.place?.take(300)
        this[QuakeAlerts.originTime] = r.originTime
        this[QuakeAlerts.decidedAt] = r.decidedAt
        this[QuakeAlerts.decision] = r.decision.name
        this[QuakeAlerts.reason] = r.reason?.take(300)
        this[QuakeAlerts.maxMmi] = r.maxMmi
        this[QuakeAlerts.cellCount] = r.cellCount
        this[QuakeAlerts.topicCount] = r.topicCount
        this[QuakeAlerts.alertedMagnitude] = r.alertedMagnitude
        this[QuakeAlerts.dryRun] = r.dryRun
    }

    private fun ResultRow.toRecord() = QuakeAlertRecord(
        eventId = this[QuakeAlerts.eventId],
        country = this[QuakeAlerts.country],
        source = this[QuakeAlerts.sourceName],
        magnitude = this[QuakeAlerts.magnitude],
        depthKm = this[QuakeAlerts.depthKm],
        latitude = this[QuakeAlerts.latitude],
        longitude = this[QuakeAlerts.longitude],
        place = this[QuakeAlerts.place],
        originTime = this[QuakeAlerts.originTime],
        firstSeenAt = this[QuakeAlerts.firstSeenAt],
        decidedAt = this[QuakeAlerts.decidedAt],
        decision = QuakeAlertDecision.valueOf(this[QuakeAlerts.decision]),
        reason = this[QuakeAlerts.reason],
        maxMmi = this[QuakeAlerts.maxMmi],
        cellCount = this[QuakeAlerts.cellCount],
        topicCount = this[QuakeAlerts.topicCount],
        alertedMagnitude = this[QuakeAlerts.alertedMagnitude],
        dryRun = this[QuakeAlerts.dryRun],
    )
}
