package com.jyodroid.kunasismoayuda.server.services

import com.jyodroid.kunasismoayuda.server.domain.models.QuakeAlertDecision
import com.jyodroid.kunasismoayuda.server.domain.models.QuakeAlertRecord
import com.jyodroid.kunasismoayuda.server.domain.repositories.QuakeAlertRepository
import com.jyodroid.kunasismoayuda.server.upstream.AlertCandidate
import com.jyodroid.kunasismoayuda.server.upstream.BBox
import com.jyodroid.kunasismoayuda.server.upstream.QuakeAlertFeed
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class QuakeAlertServiceTest {

    private val now = 1_800_000_000_000L
    private val minute = 60_000L

    private class FakeFeed(override val name: String, var events: List<AlertCandidate> = emptyList()) : QuakeAlertFeed {
        var fail = false
        override suspend fun recentForAlerts(bbox: BBox, sinceMillis: Long, minMagnitude: Double): List<AlertCandidate> {
            if (fail) throw RuntimeException("down")
            return events
        }
    }

    private class MemoryRepo : QuakeAlertRepository {
        val rows = mutableMapOf<String, QuakeAlertRecord>()
        override fun find(eventId: String, country: String) = rows["$country|$eventId"]
        override fun save(record: QuakeAlertRecord) { rows["${record.country}|${record.eventId}"] = record }
        override fun findAlertedBetween(country: String, from: java.time.Instant, to: java.time.Instant) =
            rows.values.filter { it.country == country && it.alertedMagnitude != null && it.originTime in from..to }
    }

    private val sent = mutableListOf<QuakeAlert>()
    private val repo = MemoryRepo()

    // Near Cali, shallow, reviewed, 2 min old: should alert.
    private fun quake(
        id: String = "us1",
        source: String = "USGS",
        mag: Double? = 5.8,
        depth: Double? = 10.0,
        lat: Double = 3.45,
        lon: Double = -76.53,
        ageMin: Long = 2,
        reviewed: Boolean = true,
        aliases: Set<String> = emptySet(),
    ) = AlertCandidate(id, source, now - ageMin * minute, mag, depth, lat, lon, "near Cali", reviewed, aliases)

    private var clock = now

    /** What the fake sender answers; a refused send delivers nothing. */
    private var sendResult = SendResult.NOT_ATTEMPTED

    private fun service(vararg feeds: QuakeAlertFeed, leader: AlertLeader = AlertLeader.ALWAYS) =
        QuakeAlertService(
            feeds.toList(), repo, { sent += it; sendResult }, QuakeAlertConfig(), now = { clock }, leader = leader,
        )

    private fun record(id: String = "us1") = repo.find(id, "CO")!!

    @Test
    fun strong_shallow_confirmed_fresh_quake_alerts() = runBlocking {
        val alerts = service(FakeFeed("USGS", listOf(quake()))).tick()
        assertEquals(1, alerts.size)
        assertEquals(1, sent.size)
        val own = QuakeAlertGrid.cellOf(3.45, -76.53)
        assertTrue("quake_CO_${own.lat}_${own.lon}_i5_d50" in alerts.single().topics)
        assertEquals(QuakeAlertDecision.ALERT, record().decision)
        assertTrue(record().dryRun)
    }

    @Test
    fun stale_quake_is_skipped_and_recorded() = runBlocking {
        service(FakeFeed("USGS", listOf(quake(ageMin = 20)))).tick()
        assertTrue(sent.isEmpty())
        assertEquals(QuakeAlertDecision.SKIP, record().decision)
        assertEquals("stale", record().reason)
    }

    @Test
    fun weak_quake_is_skipped() = runBlocking {
        service(FakeFeed("USGS", listOf(quake(mag = 4.2)))).tick()
        assertTrue(sent.isEmpty())
        assertTrue(record().reason!!.contains("weak"))
    }

    @Test
    fun deep_quake_is_not_felt() = runBlocking {
        service(FakeFeed("USGS", listOf(quake(mag = 5.0, depth = 160.0)))).tick()
        assertTrue(sent.isEmpty())
        assertTrue(record().reason!!.contains("not felt"))
    }

    @Test
    fun far_offshore_quake_is_not_felt() = runBlocking {
        // ~ 5° west of the Pacific coast: > 300 km from every Colombian cell.
        service(FakeFeed("USGS", listOf(quake(lon = -84.5)))).tick()
        assertTrue(sent.isEmpty())
        assertTrue(record().reason!!.contains("not felt"))
    }

    @Test
    fun single_automatic_source_needs_a_big_quake() = runBlocking {
        service(FakeFeed("USGS", listOf(quake(mag = 5.5, reviewed = false)))).tick()
        assertTrue(sent.isEmpty())
        assertEquals("unconfirmed", record().reason)

        service(FakeFeed("USGS", listOf(quake(id = "us2", mag = 6.2, reviewed = false)))).tick()
        assertEquals(1, sent.size)
    }

    @Test
    fun a_second_feed_corroborates_and_the_event_alerts_once() = runBlocking {
        val usgs = FakeFeed("USGS", listOf(quake(mag = 5.5, reviewed = false)))
        val other = FakeFeed("EMSC", listOf(quake(id = "emsc9", source = "EMSC", mag = 5.3, lat = 3.6, reviewed = false)))
        service(usgs, other).tick()
        assertEquals(1, sent.size)
        assertEquals("us1", sent.single().event.id)
        assertEquals(null, repo.find("emsc9", "CO"))
    }

    @Test
    fun alerts_once_and_again_only_on_a_big_revision() = runBlocking {
        val feed = FakeFeed("USGS", listOf(quake(mag = 5.8)))
        val svc = service(feed)
        svc.tick()
        svc.tick()
        assertEquals(1, sent.size)

        feed.events = listOf(quake(mag = 6.0)) // +0.2: no new alert
        svc.tick()
        assertEquals(1, sent.size)

        feed.events = listOf(quake(mag = 6.4)) // +0.6 from the alerted 5.8: UPDATE
        val update = svc.tick()
        assertTrue(update.isNotEmpty())
        assertEquals(QuakeAlertDecision.UPDATE, record().decision)
        // Devices that had the first alert are told it was updated; cells the bigger quake newly
        // reaches get a first alert, not an "update" of one they never saw.
        val first = sent.first().topics.toSet()
        val updated = update.single { it.isUpdate }
        assertTrue(updated.topics.all { it in first })
        update.filterNot { it.isUpdate }.forEach { fresh -> assertTrue(fresh.topics.none { it in first }) }
        assertEquals(update.flatMap { it.topics }.toSet().size, update.sumOf { it.topics.size })
    }

    @Test
    fun a_downward_revision_is_recorded_but_never_pushed() = runBlocking {
        val feed = FakeFeed("USGS", listOf(quake(mag = 6.4)))
        val svc = service(feed)
        svc.tick()
        feed.events = listOf(quake(mag = 5.6))
        assertTrue(svc.tick().isEmpty())
        assertEquals(1, sent.size)
        assertEquals(5.6, record().magnitude)
        assertEquals(6.4, record().alertedMagnitude)
        assertEquals(QuakeAlertDecision.ALERT, record().decision)
    }

    @Test
    fun a_reidentified_event_does_not_alert_twice() = runBlocking {
        val feed = FakeFeed("USGS", listOf(quake(id = "us1")))
        val svc = service(feed)
        svc.tick()
        // USGS's reviewed solution gets a new preferred id and lists the old one in `ids`.
        feed.events = listOf(quake(id = "us7000abcd", aliases = setOf("us1"), mag = 5.9))
        svc.tick()
        assertEquals(1, sent.size)
        assertEquals(null, repo.find("us7000abcd", "CO"))
    }

    @Test
    fun a_duplicate_solution_under_another_id_does_not_alert_twice() = runBlocking {
        // Same quake, two ids, no alias link, in one response.
        service(FakeFeed("USGS", listOf(quake(id = "us1"), quake(id = "pt9", mag = 5.7, lat = 3.5)))).tick()
        assertEquals(1, sent.size)
    }

    @Test
    fun a_duplicate_with_its_own_skip_row_does_not_alert_twice() = runBlocking {
        // Two unlinked solutions of one quake, both automatic: both recorded SKIP "unconfirmed".
        val feed = FakeFeed("USGS", listOf(quake(id = "usA", mag = 5.5, reviewed = false), quake(id = "usB", mag = 5.4, lat = 3.5, reviewed = false)))
        val svc = service(feed)
        svc.tick()
        assertTrue(sent.isEmpty())
        feed.events = listOf(quake(id = "usA", mag = 5.5), quake(id = "usB", mag = 5.4, lat = 3.5, reviewed = false))
        svc.tick() // usA reviewed → sent
        feed.events = listOf(quake(id = "usA", mag = 5.5), quake(id = "usB", mag = 5.4, lat = 3.5))
        svc.tick() // usB reviewed: its own SKIP row must not hide that usA already went out
        assertEquals(listOf("usA"), sent.map { it.event.id })
    }

    @Test
    fun a_mainshock_after_a_foreshock_is_its_own_quake() = runBlocking {
        val feed = FakeFeed("USGS", listOf(quake(id = "usF", mag = 5.0, ageMin = 3)))
        val svc = service(feed)
        svc.tick()
        // One minute later, 40 km away, bigger, its own id: a different quake, not a duplicate.
        feed.events = listOf(quake(id = "usF", mag = 5.0, ageMin = 3), quake(id = "usM", mag = 5.4, lat = 3.81, ageMin = 2))
        svc.tick()
        assertEquals(listOf("usF", "usM"), sent.map { it.event.id })
        assertEquals(5.0, record("usF").magnitude) // never rewritten by the other quake
    }

    @Test
    fun a_smaller_duplicate_never_rewrites_the_sent_record() = runBlocking {
        val feed = FakeFeed("USGS", listOf(quake(id = "us1", mag = 5.8)))
        val svc = service(feed)
        svc.tick()
        feed.events = listOf(quake(id = "us1", mag = 5.8), quake(id = "emsc1", source = "EMSC", mag = 5.3, lat = 3.6))
        svc.tick()
        assertEquals(5.8, record("us1").magnitude)
        assertEquals(null, record("us1").reason)
        assertEquals(1, sent.size)
    }

    @Test
    fun an_update_reuses_the_first_alerts_id() = runBlocking {
        val feed = FakeFeed("USGS", listOf(quake(id = "us1", mag = 5.8)))
        val svc = service(feed)
        svc.tick()
        feed.events = listOf(quake(id = "us7000x", aliases = setOf("us1"), mag = 6.4))
        svc.tick()
        assertTrue(sent.size >= 2)
        assertTrue(sent.all { it.event.id == "us1" })
    }

    @Test
    fun a_revision_of_exactly_the_step_counts_despite_floating_point() = runBlocking {
        val feed = FakeFeed("USGS", listOf(quake(mag = 7.7)))
        val svc = service(feed)
        svc.tick()
        feed.events = listOf(quake(mag = 8.2)) // 8.2 - 7.7 == 0.4999999999999991 in doubles
        assertTrue(svc.tick().any { it.isUpdate })
    }

    @Test
    fun a_send_that_delivered_nothing_is_retried_next_tick() = runBlocking {
        val feed = FakeFeed("USGS", listOf(quake()))
        val svc = service(feed)
        sendResult = SendResult(1, failed = 1, error = "token HTTP 403")
        assertTrue(svc.tick().isEmpty())
        assertEquals(QuakeAlertDecision.SKIP, record().decision)
        assertEquals(null, record().alertedMagnitude)
        assertEquals("send failed: token HTTP 403", record().reason)
        sendResult = SendResult(1)
        assertEquals(1, svc.tick().size)
        assertEquals(QuakeAlertDecision.ALERT, record().decision)
    }

    @Test
    fun a_capped_update_stays_recorded_as_sent() = runBlocking {
        val events = (1..3).map { quake(id = "us$it", mag = 5.8, lat = 3.45 + it * 0.6) }
        val feed = FakeFeed("USGS", events)
        val svc = service(feed)
        svc.tick() // 3 sent: the cap is full
        feed.events = events.take(2) + quake(id = "us3", mag = 6.5, lat = 3.45 + 3 * 0.6)
        svc.tick() // us3's UPDATE is capped
        assertEquals(QuakeAlertDecision.ALERT, record("us3").decision)
        assertEquals(5.8, record("us3").alertedMagnitude)
        assertEquals("hourly cap", record("us3").reason)
    }

    @Test
    fun a_follower_process_does_not_poll() = runBlocking {
        service(FakeFeed("USGS", listOf(quake())), leader = { false }).tick()
        assertTrue(sent.isEmpty())
        assertTrue(repo.rows.isEmpty())
    }

    @Test
    fun a_capped_event_keeps_why_it_never_went_out() = runBlocking {
        val events = (1..4).map { quake(id = "us$it", lat = 3.45 + it * 0.6) }
        val feed = FakeFeed("USGS", events)
        val svc = service(feed)
        svc.tick()
        assertEquals("hourly cap", record("us4").reason)
        clock = now + 30 * minute // us4 is stale now, and still inside the capped hour
        svc.tick()
        assertEquals("hourly cap; stale", record("us4").reason)
        assertEquals(3, sent.size)
    }

    @Test
    fun unknown_country_codes_are_dropped() {
        assertEquals(listOf("CO", "PE"), QuakeAlertConfig.parseCountries("co, pe, xx"))
        assertEquals(null, QuakeAlertConfig.parseCountries(" "))
    }

    @Test
    fun an_alerted_event_going_stale_keeps_its_alert_record() = runBlocking {
        val feed = FakeFeed("USGS", listOf(quake()))
        val svc = service(feed)
        svc.tick()
        feed.events = listOf(quake(ageMin = 30))
        svc.tick()
        assertEquals(QuakeAlertDecision.ALERT, record().decision)
    }

    @Test
    fun a_failing_feed_does_not_hide_another_feeds_events() = runBlocking {
        val broken = FakeFeed("EMSC").apply { fail = true }
        service(broken, FakeFeed("USGS", listOf(quake()))).tick()
        assertEquals(1, sent.size)
    }

    @Test
    fun the_hourly_cap_stops_a_burst() = runBlocking {
        // Four distinct strong quakes in one tick: only maxAlertsPerHour (3) go out, the 4th is capped.
        // Far enough apart (> 50 km) that they're distinct quakes, not duplicates of one.
        val events = (1..4).map { quake(id = "us$it", lat = 3.45 + it * 0.6) }
        service(FakeFeed("USGS", events)).tick()
        assertEquals(3, sent.size)
        assertEquals("hourly cap", record("us4").reason)
        assertEquals(QuakeAlertDecision.SKIP, record("us4").decision)
    }

    @Test
    fun mode_parsing_fails_closed() {
        assertEquals(QuakeAlertMode.DRY_RUN, QuakeAlertConfig.parseMode(null))
        assertEquals(QuakeAlertMode.DRY_RUN, QuakeAlertConfig.parseMode("dryrun"))
        assertEquals(QuakeAlertMode.OFF, QuakeAlertConfig.parseMode("off"))
        assertEquals(QuakeAlertMode.LIVE, QuakeAlertConfig.parseMode("LIVE"))
        // A typo must not run: unknown values fail closed.
        assertEquals(QuakeAlertMode.OFF, QuakeAlertConfig.parseMode("yes"))
    }
}
