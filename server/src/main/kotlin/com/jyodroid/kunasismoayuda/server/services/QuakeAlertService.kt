package com.jyodroid.kunasismoayuda.server.services

import com.jyodroid.kunasismoayuda.server.domain.models.QuakeAlertDecision
import com.jyodroid.kunasismoayuda.server.domain.models.QuakeAlertRecord
import com.jyodroid.kunasismoayuda.server.domain.repositories.QuakeAlertRepository
import com.jyodroid.kunasismoayuda.server.upstream.AlertCandidate
import com.jyodroid.kunasismoayuda.server.upstream.CountryBBoxes
import com.jyodroid.kunasismoayuda.server.upstream.QuakeAlertFeed
import com.jyodroid.kunasismoayuda.server.upstream.expandedBy
import kotlinx.coroutines.CancellationException
import org.slf4j.LoggerFactory
import java.time.Instant
import kotlin.math.abs

/**
 * `QUAKE_ALERTS_MODE`: OFF = the loop doesn't run; DRY_RUN = decide + record + log, never send;
 * LIVE = send through FCM (needs `FCM_SERVICE_ACCOUNT`, else it falls back to DRY_RUN with an error).
 */
enum class QuakeAlertMode { OFF, DRY_RUN, LIVE }

/**
 * Thresholds for the alert gates. Conservative by default: the product rule is "never alert anyone
 * without need". Every value is overridable by env so phase 1's dry run can be tuned without a deploy
 * of code.
 */
data class QuakeAlertConfig(
    val mode: QuakeAlertMode = QuakeAlertMode.DRY_RUN,
    val countries: List<String> = listOf("CO"),
    /** Gate 1: origin time at most this old. An alert later than this is noise. */
    val freshWindowMillis: Long = 10 * 60_000L,
    /** Gate 2: minimum magnitude to alert. */
    val minMagnitude: Double = 4.5,
    /** Events from here up to [minMagnitude] are still recorded as SKIP, for tuning. */
    val recordMagnitude: Double = 4.0,
    /** Gate 3 floor: the weakest predicted intensity any user can opt into (MMI IV). */
    val minMmi: Double = 4.0,
    /** Gate 3 floor: the farthest any user can opt into (km from the epicentre). */
    val maxDistanceKm: Double = 300.0,
    /** Gate 4: an unreviewed, uncorroborated (single automatic source) event alerts alone only at this size. */
    val soloMagnitude: Double = 6.0,
    /** Gate 5: a magnitude revision of at least this re-alerts as an UPDATE. */
    val revisionDelta: Double = 0.5,
    /** How far back each poll looks (must exceed [freshWindowMillis] so late-published events are seen). */
    val lookbackMillis: Long = 60 * 60_000L,
    /** Circuit breaker: at most this many alerts (ALERT + UPDATE) per country per rolling hour. */
    val maxAlertsPerHour: Int = 3,
) {
    companion object {
        private val logger = LoggerFactory.getLogger(QuakeAlertConfig::class.java)

        fun fromEnv(getenv: (String) -> String? = System::getenv): QuakeAlertConfig {
            val d = QuakeAlertConfig()
            return QuakeAlertConfig(
                mode = parseMode(getenv("QUAKE_ALERTS_MODE")),
                countries = parseCountries(getenv("QUAKE_ALERTS_COUNTRIES")) ?: d.countries,
                freshWindowMillis = num(getenv, "QUAKE_ALERTS_FRESH_MINUTES")?.let { (it * 60_000).toLong() }
                    ?: d.freshWindowMillis,
                minMagnitude = num(getenv, "QUAKE_ALERTS_MIN_MAGNITUDE") ?: d.minMagnitude,
                soloMagnitude = num(getenv, "QUAKE_ALERTS_SOLO_MAGNITUDE") ?: d.soloMagnitude,
                maxAlertsPerHour = num(getenv, "QUAKE_ALERTS_MAX_PER_HOUR")?.toInt() ?: d.maxAlertsPerHour,
            )
        }

        /** Unset ⇒ DRY_RUN (it never sends). Anything unrecognised fails CLOSED to OFF, with an error log. */
        internal fun parseMode(raw: String?): QuakeAlertMode = when (raw?.trim()?.lowercase()) {
            null, "" -> QuakeAlertMode.DRY_RUN
            "off" -> QuakeAlertMode.OFF
            "dryrun", "dry_run", "dry-run" -> QuakeAlertMode.DRY_RUN
            "live" -> QuakeAlertMode.LIVE
            else -> {
                logger.error("[quake-alerts] QUAKE_ALERTS_MODE='$raw' is not off|dryrun|live — alerts OFF until fixed.")
                QuakeAlertMode.OFF
            }
        }

        /** Known codes only ([CountryBBoxes.CODES]): an unknown one would silently alert over Colombia's box. */
        internal fun parseCountries(raw: String?): List<String>? {
            val codes = raw?.takeIf { it.isNotBlank() }?.split(',')?.map { it.trim().uppercase() }?.filter { it.isNotEmpty() }
                ?: return null
            val (known, unknown) = codes.distinct().partition { it in CountryBBoxes.CODES }
            if (unknown.isNotEmpty()) {
                logger.error("[quake-alerts] QUAKE_ALERTS_COUNTRIES has unknown codes $unknown — ignored (known: ${CountryBBoxes.CODES}).")
            }
            return known
        }

        private fun num(getenv: (String) -> String?, name: String): Double? {
            val raw = getenv(name)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return raw.toDoubleOrNull()?.takeIf { it > 0 } ?: run {
                logger.error("[quake-alerts] $name='$raw' is not a positive number — using the default.")
                null
            }
        }
    }
}

/** One alert to deliver: the event, and the topics whose subscribers should get it. */
data class QuakeAlert(
    val country: String,
    val event: AlertCandidate,
    val topics: List<String>,
    val maxMmi: Double,
    val isUpdate: Boolean,
    /** A super-admin test (`POST /api/alerts/test`), shown as "Prueba" by the app. */
    val isTest: Boolean = false,
)

/**
 * What a send achieved: [messages] attempted, [failed] of them refused, and why ([error], status or
 * exception class only). DRY_RUN attempts none.
 */
data class SendResult(val messages: Int, val failed: Int = 0, val error: String? = null) {
    /** Something was attempted and nothing got through: safe to try again. */
    val nothingDelivered get() = messages > 0 && failed >= messages

    companion object {
        val NOT_ATTEMPTED = SendResult(0)
    }
}

/** Delivers an alert: [DryRunAlertSender] only logs; [FcmAlertSender] sends (LIVE). */
fun interface QuakeAlertSender {
    suspend fun send(alert: QuakeAlert): SendResult
}

class DryRunAlertSender : QuakeAlertSender {
    private val logger = LoggerFactory.getLogger(DryRunAlertSender::class.java)
    override suspend fun send(alert: QuakeAlert): SendResult {
        val e = alert.event
        logger.info(
            "[quake-alerts] DRY RUN — would ${if (alert.isUpdate) "UPDATE" else "ALERT"} ${alert.country}: " +
                "M${e.magnitude} ${e.place ?: "?"} (${e.id}, depth ${e.depthKm} km), " +
                "max MMI %.1f, %d topics".format(alert.maxMmi, alert.topics.size),
        )
        return SendResult.NOT_ATTEMPTED
    }
}

/**
 * The quake alert pipeline: poll the feeds, run each event through the gates, dedupe, deliver.
 *
 * Gates — ALL must pass:
 *  1. **fresh** — origin ≤ [QuakeAlertConfig.freshWindowMillis] ago;
 *  2. **strong** — M ≥ [QuakeAlertConfig.minMagnitude];
 *  3. **felt** — some cell of the country, within [QuakeAlertConfig.maxDistanceKm], is predicted at
 *     MMI ≥ [QuakeAlertConfig.minMmi] ([QuakeIntensity]); users narrow this with their own settings via
 *     the topic they subscribe to ([QuakeAlertGrid]);
 *  4. **confirmed** — reviewed, OR seen by a second feed (±0.5 M, ±50 km, ±2 min), OR M ≥ solo;
 *  5. **once** — not already alerted (by id, a USGS alias id, or a same-quake duplicate — see
 *     [sameQuake]), unless the magnitude was revised UP by ≥ revisionDelta (→ UPDATE). A downward
 *     revision is recorded, never pushed.
 * A send that delivered nothing (FCM refused) is recorded as not sent, so the next tick retries it
 * while the quake is still fresh.
 * Every evaluated event ≥ recordMagnitude is recorded with the gates it failed, for tuning.
 */
class QuakeAlertService(
    private val feeds: List<QuakeAlertFeed>,
    private val repository: QuakeAlertRepository,
    private val sender: QuakeAlertSender,
    private val config: QuakeAlertConfig,
    private val now: () -> Long = System::currentTimeMillis,
    /** Only the leader polls, so two processes never send the same alert ([AlertLeader]). */
    private val leader: AlertLeader = AlertLeader.ALWAYS,
) {
    private val logger = LoggerFactory.getLogger(QuakeAlertService::class.java)

    /** Send times per country, for the [QuakeAlertConfig.maxAlertsPerHour] circuit breaker. */
    private val recentSends = mutableMapOf<String, MutableList<Long>>()

    /** Countries whose cap trip was already logged, so a capped burst shouts once, not every minute. */
    private val capLogged = mutableSetOf<String>()

    /** One poll of every configured country. Returns the alerts delivered (for tests and logs). */
    suspend fun tick(): List<QuakeAlert> {
        if (!leader.isLeader()) return emptyList()
        return config.countries.flatMap { country ->
            try {
                tickCountry(country)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.error("[quake-alerts] tick failed for $country.", e)
                emptyList()
            }
        }
    }

    private suspend fun tickCountry(country: String): List<QuakeAlert> {
        val countryBox = CountryBBoxes.of(country)
        // ~3° ≈ 330 km > maxDistanceKm: a quake just across the border can shake us.
        val fetchBox = countryBox.expandedBy(3.0)
        val since = now() - config.lookbackMillis
        // Each feed is isolated: one failing must not hide what the others see.
        val byFeed = feeds.map { feed ->
            try {
                feed.recentForAlerts(fetchBox, since, config.recordMagnitude)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn("[quake-alerts] feed ${feed.name} failed: ${e.javaClass.simpleName}")
                emptyList()
            }
        }
        // The first feed that has an event leads it; later feeds' copies only corroborate.
        val leads = mutableListOf<Pair<AlertCandidate, Boolean>>()
        byFeed.forEachIndexed { i, events ->
            events.forEach { e ->
                val earlierCopy = byFeed.take(i).flatten().any { sameEvent(it, e) }
                if (!earlierCopy) {
                    val corroborated = byFeed.withIndex().any { (j, other) -> j != i && other.any { sameEvent(it, e) } }
                    leads += e to corroborated
                }
            }
        }
        // Sequential on purpose: an event's record is saved before the next is looked at, so a duplicate
        // later in the same response finds it.
        return leads.flatMap { (event, corroborated) -> process(country, event, corroborated) }
    }

    /**
     * The record this event already has: under its own id, under one of its [AlertCandidate.aliases] (USGS
     * replaced the automatic id with the reviewed one), or, failing both, an already-sent record of what is
     * evidently the same quake under another id (a duplicate solution in the feed).
     */
    private fun priorFor(country: String, event: AlertCandidate): Prior? {
        val own = repository.find(event.id, country)
            ?: event.aliases.firstNotNullOfOrNull { repository.find(it, country) }
        // An own row that was sent decides. One that never was (a SKIP: unconfirmed, capped…) must not
        // hide a copy of the same quake that already went out under another id.
        if (own?.alertedMagnitude != null) return Prior(own, viaDuplicate = false)
        val duplicate = repository.findAlertedBetween(
            country,
            Instant.ofEpochMilli(event.timeMillis - DUPLICATE_WINDOW_MS),
            Instant.ofEpochMilli(event.timeMillis + DUPLICATE_WINDOW_MS),
        ).firstOrNull { it.eventId != event.id && sameQuake(it, event) }
        return duplicate?.let { Prior(it, viaDuplicate = true) } ?: own?.let { Prior(it, viaDuplicate = false) }
    }

    private data class Prior(val record: QuakeAlertRecord, val viaDuplicate: Boolean)

    private suspend fun process(country: String, event: AlertCandidate, corroborated: Boolean): List<QuakeAlert> {
        val nowMs = now()
        val found = priorFor(country, event)
        val prior = found?.record
        // One row per quake: a re-identified event keeps the id it was first recorded under.
        val recordId = prior?.eventId ?: event.id
        val e = evaluate(country, event, corroborated, nowMs)
        val alertedMag = prior?.alertedMagnitude
        val mag = event.magnitude

        if (found?.viaDuplicate == true && alertedMag != null && (mag == null || mag - alertedMag < config.revisionDelta - EPS)) {
            // Another report of a quake already sent, and not a bigger one: the first record stands
            // untouched (a smaller duplicate must never rewrite it as "revised down").
            return emptyList()
        }

        if (prior != null && alertedMag != null && mag != null && mag <= alertedMag - config.revisionDelta + EPS) {
            // Revised DOWN after we alerted: record it, but never push "it was weaker" as a new alarm.
            if (prior.magnitude != mag) {
                repository.save(prior.copy(magnitude = mag, decidedAt = Instant.ofEpochMilli(nowMs), reason = "revised down to M$mag"))
                logger.info("[quake-alerts] $country ${prior.eventId} revised down M$alertedMag → M$mag; no push.")
            }
            return emptyList()
        }

        val decision = when {
            !e.passed -> QuakeAlertDecision.SKIP
            alertedMag == null -> QuakeAlertDecision.ALERT
            mag != null && mag - alertedMag >= config.revisionDelta - EPS -> QuakeAlertDecision.UPDATE
            else -> null // already alerted, no significant upward revision: nothing to do
        }

        // An alerted event stays recorded as alerted; a later SKIP (it went stale) doesn't overwrite it.
        if (decision == null || (decision == QuakeAlertDecision.SKIP && alertedMag != null)) return emptyList()

        var sends = decision != QuakeAlertDecision.SKIP
        var reason = e.reason
        val capped = sends && overHourlyCap(country, nowMs)
        if (capped) {
            sends = false
            reason = CAP_REASON
        } else if (!sends) {
            // Keep why it never went out: "hourly cap; stale", not just "stale".
            val carried = prior?.reason?.substringBefore(';')?.takeIf { it == CAP_REASON || it.startsWith(SEND_FAILED) }
            if (carried != null) reason = listOfNotNull(carried, reason?.takeIf { it != carried }).joinToString("; ")
        }
        // An event that was already sent stays recorded as sent (ALERT/UPDATE) even when its UPDATE is
        // capped, so the duplicate lookup still finds it.
        val finalDecision = when {
            sends -> decision
            alertedMag != null -> prior?.decision ?: QuakeAlertDecision.SKIP
            else -> QuakeAlertDecision.SKIP
        }
        if (!sends && prior?.decision == finalDecision && prior.reason == reason && prior.magnitude == mag) {
            return emptyList() // nothing new to record or log
        }
        if (capped && capLogged.add(country)) {
            // A burst this large is far more likely a bug or a bad feed than real quakes: stop and shout (once).
            logger.error("[quake-alerts] hourly cap (${config.maxAlertsPerHour}) reached for $country — NOT sending ${event.id} or later events this hour.")
        }
        val record = QuakeAlertRecord(
            eventId = recordId,
            country = country,
            source = event.source,
            magnitude = mag,
            depthKm = event.depthKm,
            latitude = event.latitude,
            longitude = event.longitude,
            place = event.place,
            originTime = Instant.ofEpochMilli(event.timeMillis),
            firstSeenAt = prior?.firstSeenAt ?: Instant.ofEpochMilli(nowMs),
            decidedAt = Instant.ofEpochMilli(nowMs),
            decision = finalDecision,
            reason = reason,
            maxMmi = e.maxMmi,
            cellCount = e.cellCount,
            topicCount = e.topics.size,
            alertedMagnitude = if (sends) mag else alertedMag,
            dryRun = config.mode != QuakeAlertMode.LIVE,
        )
        val latencyS = (record.firstSeenAt.toEpochMilli() - event.timeMillis) / 1000
        if (!sends) {
            logger.info(
                "[quake-alerts] SKIP $country M$mag ${event.place ?: "?"} (${event.id}): " +
                    "$reason; max MMI ${e.maxMmi?.let { "%.1f".format(it) } ?: "-"}; feed latency ${latencyS}s",
            )
            repository.save(record)
            return emptyList()
        }
        val maxMmi = e.maxMmi ?: 0.0
        // Sent under the id of the first record, so an UPDATE replaces that notification (same id +
        // collapse key) instead of arriving beside it.
        val sendEvent = event.copy(id = recordId)
        val alerts = if (decision == QuakeAlertDecision.UPDATE && prior != null && alertedMag != null) {
            // Only devices that got the first alert are told it was updated; topics the bigger revision
            // newly reaches get it as a first alert. (Measured at the location recorded with that alert.)
            val before = evaluate(
                country,
                event.copy(magnitude = alertedMag, latitude = prior.latitude, longitude = prior.longitude, depthKm = prior.depthKm),
                corroborated = true,
                nowMs = event.timeMillis,
            ).topics.toSet()
            listOf(
                QuakeAlert(country, sendEvent, e.topics.filter { it in before }, maxMmi, isUpdate = true),
                QuakeAlert(country, sendEvent, e.topics.filterNot { it in before }, maxMmi, isUpdate = false),
            ).filter { it.topics.isNotEmpty() }
        } else {
            listOf(QuakeAlert(country, sendEvent, e.topics, maxMmi, isUpdate = false))
        }
        // Record first, then send: if the send throws, the next tick won't re-send a duplicate.
        repository.save(record)
        val sendTimes = recentSends.getOrPut(country) { mutableListOf() }
        sendTimes += nowMs
        val results = alerts.map { sender.send(it) }
        if (results.isNotEmpty() && results.all { it.nothingDelivered }) {
            // Nothing got through (e.g. Google refused the token): record it as NOT sent, so the next
            // tick retries while the quake is fresh, and don't count it against the hourly cap.
            val why = results.firstNotNullOfOrNull { it.error } ?: "FCM refused"
            repository.save(
                record.copy(
                    decision = if (alertedMag != null) prior?.decision ?: QuakeAlertDecision.SKIP else QuakeAlertDecision.SKIP,
                    alertedMagnitude = alertedMag,
                    reason = "$SEND_FAILED: $why",
                ),
            )
            sendTimes.remove(nowMs)
            return emptyList()
        }
        val failed = results.sumOf { it.failed }
        if (failed > 0) {
            repository.save(record.copy(reason = "partial send: $failed/${results.sumOf { it.messages }} messages failed"))
        }
        return alerts
    }

    private fun overHourlyCap(country: String, nowMs: Long): Boolean {
        val times = recentSends.getOrPut(country) { mutableListOf() }
        times.removeAll { nowMs - it > 60 * 60_000L }
        val over = times.size >= config.maxAlertsPerHour
        if (!over) capLogged.remove(country)
        return over
    }

    internal data class Evaluation(
        val passed: Boolean,
        val reason: String?,
        val maxMmi: Double?,
        val cellCount: Int,
        val topics: List<String>,
    )

    internal fun evaluate(country: String, event: AlertCandidate, corroborated: Boolean, nowMs: Long): Evaluation {
        val mag = event.magnitude
            ?: return Evaluation(false, "no magnitude", null, 0, emptyList())
        val failed = mutableListOf<String>()

        val ageMs = nowMs - event.timeMillis
        // No age in the text: it would change every tick and re-log the same SKIP each minute. The age is
        // recoverable from first_seen_at − origin_time.
        if (ageMs > config.freshWindowMillis) failed += "stale"
        if (mag < config.minMagnitude) failed += "weak M$mag"

        val impacts = QuakeAlertGrid.impacts(
            epiLat = event.latitude,
            epiLon = event.longitude,
            magnitude = mag,
            depthKm = event.depthKm,
            countryBox = CountryBBoxes.of(country),
            maxKm = config.maxDistanceKm,
        )
        val felt = impacts.filter { it.mmi >= config.minMmi }
        val maxMmi = impacts.maxOfOrNull { it.mmi }
        if (felt.isEmpty()) failed += "not felt"

        val confirmed = event.reviewed || corroborated || mag >= config.soloMagnitude
        if (!confirmed) failed += "unconfirmed"

        val topics = felt.flatMap { QuakeAlertGrid.topicsFor(country, it) }.distinct()
        return Evaluation(
            passed = failed.isEmpty(),
            reason = failed.joinToString("; ").ifEmpty { null },
            maxMmi = maxMmi,
            cellCount = felt.size,
            topics = topics,
        )
    }

    /**
     * Two reports of the same quake. Within one source, the same id or a listed alias; across sources,
     * ±0.5 M, ±50 km, ±2 min.
     */
    private fun sameEvent(a: AlertCandidate, b: AlertCandidate): Boolean {
        if (a.source == b.source) return a.id == b.id || b.id in a.aliases || a.id in b.aliases
        return close(a.timeMillis, a.magnitude, a.latitude, a.longitude, b.timeMillis, b.magnitude, b.latitude, b.longitude)
    }

    /**
     * An already-sent quake and a new report under another id that is evidently the same quake. Across
     * sources the usual ±0.5 M / ±50 km / ±2 min. Within ONE source two ids are normally two real quakes
     * (a foreshock and its mainshock can be 1 min and 40 km apart), so only a near-identical solution —
     * ±0.3 M, ≤10 km, ≤20 s — counts as a duplicate there.
     */
    private fun sameQuake(r: QuakeAlertRecord, e: AlertCandidate): Boolean {
        val t = r.originTime.toEpochMilli()
        return if (r.source == e.source) {
            close(t, r.magnitude, r.latitude, r.longitude, e.timeMillis, e.magnitude, e.latitude, e.longitude, 20_000L, 0.3, 10.0)
        } else {
            close(t, r.magnitude, r.latitude, r.longitude, e.timeMillis, e.magnitude, e.latitude, e.longitude)
        }
    }

    private fun close(
        ta: Long, ma: Double?, latA: Double, lonA: Double,
        tb: Long, mb: Double?, latB: Double, lonB: Double,
        windowMs: Long = DUPLICATE_WINDOW_MS, magDelta: Double = 0.5, km: Double = 50.0,
    ): Boolean {
        if (abs(ta - tb) > windowMs) return false
        if (ma == null || mb == null || abs(ma - mb) > magDelta + EPS) return false
        return QuakeIntensity.distanceKm(latA, lonA, latB, lonB) <= km
    }

    companion object {
        private const val DUPLICATE_WINDOW_MS = 2 * 60_000L
        internal const val CAP_REASON = "hourly cap"
        internal const val SEND_FAILED = "send failed"

        /** Magnitudes are tenths: 8.2 − 7.7 is 0.49999… in doubles, and must still count as 0.5. */
        private const val EPS = 1e-9
    }
}
