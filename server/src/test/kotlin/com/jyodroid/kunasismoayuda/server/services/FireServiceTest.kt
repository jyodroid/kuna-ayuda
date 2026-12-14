package com.jyodroid.kunasismoayuda.server.services

import com.jyodroid.kunasismoayuda.server.routes.dto.FireResponse
import com.jyodroid.kunasismoayuda.server.upstream.BBox
import com.jyodroid.kunasismoayuda.server.upstream.FireSource
import com.jyodroid.kunasismoayuda.server.upstream.FirmsSource
import com.jyodroid.kunasismoayuda.server.upstream.GdacsFireSource
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.coroutines.cancellation.CancellationException

class FireServiceTest {

    // Distinct lat per fire (>0.1° apart) so hotspot clustering keeps them separate; overridable.
    private var nextLat = 0.0
    private fun fire(id: String, frp: Double?, time: Long, lat: Double = nextLat.also { nextLat += 1.0 }, lon: Double = 0.0) =
        FireResponse(id, time, lat, lon, null, frp, null, null, "TEST", null)

    private fun source(sourceName: String, fires: List<FireResponse>) = object : FireSource {
        override val name = sourceName
        override suspend fun recentFires(bbox: BBox) = fires
    }

    private val emptySource = source("empty", emptyList())

    @Test
    fun ranks_by_frp_descending_and_caps_to_max() = runBlocking {
        val primary = source("primary", listOf(fire("a", 10.0, 1), fire("b", 50.0, 2), fire("c", 30.0, 3)))
        val service = FireService(primary, emptySource, maxFires = 2)
        assertEquals(listOf("b", "c"), service.recentFires("CO").map { it.id })
    }

    @Test
    fun falls_back_when_primary_returns_empty() = runBlocking {
        val fallback = source("fallback", listOf(fire("x", null, 1)))
        val service = FireService(emptySource, fallback)
        assertEquals(listOf("x"), service.recentFires("CO").map { it.id })
    }

    @Test
    fun falls_back_when_primary_throws() = runBlocking {
        val throwing = object : FireSource {
            override val name = "boom"
            override suspend fun recentFires(bbox: BBox): List<FireResponse> = throw RuntimeException("down")
        }
        val fallback = source("fallback", listOf(fire("x", 5.0, 1)))
        val service = FireService(throwing, fallback)
        assertEquals(listOf("x"), service.recentFires("CO").map { it.id })
    }

    @Test
    fun clusters_adjacent_hotspots_keeping_the_most_intense() = runBlocking {
        // Three pixels of ONE fire (same ~0.1° cell) + one distant fire → two entries, and the cluster
        // keeps the highest-FRP pixel (mirrors the "duplicate-looking" list of FIRMS pixels).
        val pixelA = fire("a", 10.0, 1, lat = 11.01, lon = -73.05)
        val pixelB = fire("b", 90.0, 2, lat = 11.02, lon = -73.06) // strongest in the cluster
        val pixelC = fire("c", 30.0, 3, lat = 11.03, lon = -73.07)
        val distant = fire("far", 50.0, 4, lat = 3.05, lon = -75.05)
        val service = FireService(source("p", listOf(pixelA, pixelB, pixelC, distant)), emptySource)

        val result = service.recentFires("CO").map { it.id }
        assertEquals(listOf("b", "far"), result) // cluster collapses to "b"; ranked by FRP (90 > 50)
    }

    @Test
    fun records_which_source_served_the_last_fetch() = runBlocking {
        val fallback = source("fallback", listOf(fire("x", null, 1)))
        val service = FireService(emptySource, fallback)
        service.recentFires("co")
        val status = service.lastFetch!!
        assertEquals("CO", status.country)
        assertEquals("fallback", status.sourceUsed)
        assertEquals(1, status.returned)

        val primaryService = FireService(source("primary", listOf(fire("p", 5.0, 1))), fallback)
        primaryService.recentFires("CO")
        assertEquals("primary", primaryService.lastFetch!!.sourceUsed)
    }

    private class CountingSource(override val name: String, private val fires: List<FireResponse>) : FireSource {
        var calls = 0
        override suspend fun recentFires(bbox: BBox): List<FireResponse> { calls++; return fires }
    }

    @Test
    fun unknown_countries_share_colombias_cache_entry() = runBlocking {
        // Arbitrary ?country= values must not each force an upstream fetch (cache-bypass DoS).
        val primary = CountingSource("p", listOf(fire("a", 5.0, 1)))
        val service = FireService(primary, emptySource)
        service.recentFires("CO")
        service.recentFires("a1")
        service.recentFires("zz")
        service.recentFires("co")
        assertEquals(1, primary.calls)
        assertEquals("CO", FireService.normalizeCountry("a1"))
        assertEquals("PE", FireService.normalizeCountry(" pe "))
    }

    @Test
    fun countries_do_not_evict_each_other() = runBlocking {
        val primary = CountingSource("p", listOf(fire("a", 5.0, 1)))
        val service = FireService(primary, emptySource)
        service.recentFires("CO")
        service.recentFires("ID")
        service.recentFires("CO")
        service.recentFires("ID")
        assertEquals(2, primary.calls)
    }

    @Test
    fun an_empty_result_from_failures_is_cached_only_briefly() = runBlocking {
        var clock = 0L
        val throwing = object : FireSource {
            override val name = "boom"
            var calls = 0
            override suspend fun recentFires(bbox: BBox): List<FireResponse> { calls++; throw RuntimeException("down") }
        }
        val service = FireService(throwing, emptySource, cacheTtlMillis = 60_000, failureCacheTtlMillis = 10_000, now = { clock })
        assertEquals(emptyList<FireResponse>(), service.recentFires("CO"))
        clock = 5_000
        service.recentFires("CO")
        assertEquals(1, throwing.calls) // still inside the short failure TTL
        clock = 11_000
        service.recentFires("CO")
        assertEquals(2, throwing.calls) // retried after 10 s, not after a full minute
    }

    @Test
    fun cancellation_is_not_swallowed_as_a_source_failure() {
        val cancelling = object : FireSource {
            override val name = "cancel"
            override suspend fun recentFires(bbox: BBox): List<FireResponse> = throw CancellationException("client gone")
        }
        val fallback = CountingSource("fallback", listOf(fire("x", 1.0, 1)))
        val service = FireService(cancelling, fallback)
        assertThrows<CancellationException> { runBlocking { service.recentFires("CO") } }
        assertEquals(0, fallback.calls)
        assertNull(service.lastFetch) // nothing cached or recorded for a cancelled request
    }

    @Test
    fun a_real_gdacs_outage_is_cached_only_briefly() = runBlocking {
        // The production sources (not a throwing stub): GDACS answering 500 must count as a FAILURE, so the
        // empty feed is retried after the short failure TTL instead of staying blank for a full minute.
        var clock = 0L
        var gdacsCalls = 0
        val engine = MockEngine { gdacsCalls++; respond("upstream down", HttpStatusCode.InternalServerError) }
        val firmsDisabled = FirmsSource(HttpClient(engine), mapKey = null)
        val service = FireService(
            firmsDisabled, GdacsFireSource(HttpClient(engine)),
            cacheTtlMillis = 60_000, failureCacheTtlMillis = 10_000, now = { clock },
        )
        assertEquals(emptyList<FireResponse>(), service.recentFires("CO"))
        clock = 11_000
        service.recentFires("CO")
        assertEquals(2, gdacsCalls)
    }

    @Test
    fun a_gdacs_204_or_empty_body_is_no_fires_not_an_outage() = runBlocking {
        // GDACS answers "nothing" with 204 / an empty body: a real answer, cached for the full TTL.
        listOf(HttpStatusCode.NoContent to "", HttpStatusCode.OK to "  ").forEach { (status, body) ->
            var clock = 0L
            var gdacsCalls = 0
            val engine = MockEngine { gdacsCalls++; respond(body, status) }
            val service = FireService(
                FirmsSource(HttpClient(engine), mapKey = null), GdacsFireSource(HttpClient(engine)),
                cacheTtlMillis = 60_000, failureCacheTtlMillis = 10_000, now = { clock },
            )
            assertEquals(emptyList<FireResponse>(), service.recentFires("CO"))
            clock = 11_000
            service.recentFires("CO")
            assertEquals(1, gdacsCalls, "status $status")
        }
    }
}
