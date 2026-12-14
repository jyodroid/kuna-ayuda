package com.jyodroid.kunasismoayuda.server.upstream

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.http.HttpHeaders
import io.ktor.http.ContentType
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.LocalDateTime
import java.time.ZoneOffset

class FirmsSourceTest {

    private val bbox = BBox(minLat = -5.0, maxLat = 13.0, minLon = -82.0, maxLon = -66.0)

    private fun sourceReturning(body: String, status: HttpStatusCode = HttpStatusCode.OK): FirmsSource {
        val engine = MockEngine {
            respond(
                content = body,
                status = status,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Text.CSV.toString()),
            )
        }
        return FirmsSource(HttpClient(engine), mapKey = "test-key", sensors = listOf("VIIRS_NOAA20_NRT"))
    }

    @Test
    fun defaults_skip_the_retired_snpp_sensor() {
        // S-NPP NRT stopped publishing 2026-11-02; querying it alone emptied the feed silently.
        assertTrue("VIIRS_SNPP_NRT" !in FirmsSource.DEFAULT_SENSORS)
        assertEquals(FirmsSource.DEFAULT_SENSORS, FirmsSource.sensorsFromEnv(null))
        assertEquals(FirmsSource.DEFAULT_SENSORS, FirmsSource.sensorsFromEnv(" , "))
        assertEquals(listOf("MODIS_NRT", "VIIRS_NOAA21_NRT"), FirmsSource.sensorsFromEnv("MODIS_NRT, VIIRS_NOAA21_NRT"))
    }

    @Test
    fun merges_every_sensor_and_records_per_sensor_status() = runBlocking {
        val engine = MockEngine { request ->
            val body = if ("NOAA20" in request.url.encodedPath) {
                "latitude,longitude,acq_date,acq_time,frp\n3.0,-74.0,2026-12-13,0830,10.0"
            } else {
                "Invalid MAP_KEY."
            }
            respond(body, HttpStatusCode.OK)
        }
        val source = FirmsSource(HttpClient(engine), mapKey = "k", sensors = listOf("VIIRS_NOAA20_NRT", "VIIRS_NOAA21_NRT"))
        val fires = source.recentFires(bbox)
        assertEquals(1, fires.size)
        assertEquals("FIRMS (VIIRS_NOAA20_NRT)", fires.single().source)
        val status = source.lastStatus.associateBy { it.sensor }
        assertEquals(1, status.getValue("VIIRS_NOAA20_NRT").rows)
        assertNull(status.getValue("VIIRS_NOAA20_NRT").error)
        assertEquals(0, status.getValue("VIIRS_NOAA21_NRT").rows)
        assertTrue(status.getValue("VIIRS_NOAA21_NRT").error!!.startsWith("non-CSV"))
    }

    @Test
    fun error_text_never_carries_the_map_key() = runBlocking {
        // An error page that echoes the request path must not put the key into logs or the admin status.
        val engine = MockEngine { request ->
            if ("NOAA20" in request.url.encodedPath) {
                respond("Not found: ${request.url.encodedPath}", HttpStatusCode.OK)
            } else {
                respond("<html>/api/area/csv/secret-key-123/ forbidden</html>", HttpStatusCode.Forbidden)
            }
        }
        val source = FirmsSource(HttpClient(engine), mapKey = "secret-key-123", sensors = listOf("VIIRS_NOAA20_NRT", "VIIRS_NOAA21_NRT"))
        // Every sensor failed → an outage, so it throws (and the message must not carry the key either).
        val outage = assertThrows<FireSourceUnavailableException> { runBlocking { source.recentFires(bbox) } }
        assertFalse("secret-key-123" in outage.message!!)
        val errors = source.lastStatus.mapNotNull { it.error }
        assertEquals(2, errors.size)
        errors.forEach { assertFalse("secret-key-123" in it, it) }
        assertTrue(errors.any { it == "HTTP 403" })
    }

    @Test
    fun warns_about_a_sensor_that_stays_empty_while_another_sees_fires() = runBlocking {
        // The S-NPP failure mode: a valid header-only CSV, no error, while a sibling sensor sees fires.
        val engine = MockEngine { request ->
            val body = if ("NOAA20" in request.url.encodedPath) {
                "latitude,longitude,acq_date,acq_time,frp\n3.0,-74.0,2026-12-13,0830,10.0"
            } else {
                "latitude,longitude,acq_date,acq_time,frp"
            }
            respond(body, HttpStatusCode.OK)
        }
        val source = FirmsSource(HttpClient(engine), mapKey = "k", sensors = listOf("VIIRS_NOAA20_NRT", "VIIRS_NOAA21_NRT"))
        repeat(FirmsSource.SILENT_FETCHES_WARN) { source.recentFires(bbox) }
        val status = source.lastStatus.associateBy { it.sensor }
        assertEquals(FirmsSource.SILENT_FETCHES_WARN, status.getValue("VIIRS_NOAA21_NRT").silentFetches)
        assertEquals(0, status.getValue("VIIRS_NOAA20_NRT").silentFetches)
    }

    @Test
    fun an_area_with_no_fires_anywhere_is_not_a_silent_sensor() = runBlocking {
        val engine = MockEngine { respond("latitude,longitude,acq_date,acq_time,frp", HttpStatusCode.OK) }
        val source = FirmsSource(HttpClient(engine), mapKey = "k", sensors = listOf("VIIRS_NOAA20_NRT", "VIIRS_NOAA21_NRT"))
        repeat(10) { assertTrue(source.recentFires(bbox).isEmpty()) } // empty, but NOT an outage
        assertTrue(source.lastStatus.all { it.silentFetches == 0 && it.error == null })
    }

    @Test
    fun tracks_when_each_sensor_last_returned_detections() = runBlocking {
        // A dark sensor answers a valid header-only CSV: rows=0, error=null. lastNonEmptyAtMillis is what
        // tells it apart from "no fires here right now".
        var clock = 1_000L
        val engine = MockEngine { request ->
            val body = if ("NOAA20" in request.url.encodedPath) {
                "latitude,longitude,acq_date,acq_time,frp\n3.0,-74.0,2026-12-13,0830,10.0"
            } else {
                "latitude,longitude,acq_date,acq_time,frp"
            }
            respond(body, HttpStatusCode.OK)
        }
        val source = FirmsSource(
            HttpClient(engine), mapKey = "k", sensors = listOf("VIIRS_NOAA20_NRT", "VIIRS_NOAA21_NRT"), now = { clock },
        )
        source.recentFires(bbox)
        val status = source.lastStatus.associateBy { it.sensor }
        assertEquals(1_000L, status.getValue("VIIRS_NOAA20_NRT").lastNonEmptyAtMillis)
        assertNull(status.getValue("VIIRS_NOAA21_NRT").lastNonEmptyAtMillis)
        assertNull(status.getValue("VIIRS_NOAA21_NRT").error)
    }

    @Test
    fun disabled_without_a_map_key() = runBlocking {
        val engine = MockEngine { respond("", HttpStatusCode.OK) }
        val source = FirmsSource(HttpClient(engine), mapKey = "  ")
        assertTrue(source.recentFires(bbox).isEmpty())
        assertEquals(false, source.isEnabled)
    }

    @Test
    fun parses_rows_and_resolves_columns_by_header_name() = runBlocking {
        val csv = """
            latitude,longitude,bright_ti4,scan,track,acq_date,acq_time,satellite,instrument,confidence,version,bright_ti5,frp,daynight
            3.5,-75.2,330.1,0.4,0.4,2026-08-17,1830,N,VIIRS,high,2.0,290.0,42.7,D
            4.1,-73.9,310.0,0.4,0.4,2026-08-17,0905,N,VIIRS,nominal,2.0,280.0,5.3,N
        """.trimIndent()
        val fires = sourceReturning(csv).recentFires(bbox)
        assertEquals(2, fires.size)
        val first = fires.first()
        assertEquals(3.5, first.latitude)
        assertEquals(-75.2, first.longitude)
        assertEquals(42.7, first.frpMw)
        assertEquals(330.1, first.brightnessK) // from bright_ti4
        assertEquals("high", first.confidence)
        assertEquals("D", first.daynight)
        assertNull(first.place) // FIRMS points carry no place label
    }

    @Test
    fun tolerates_a_different_column_order() = runBlocking {
        // Columns reordered vs. the canonical header — must still resolve by name, not index.
        val csv = """
            frp,acq_time,longitude,latitude,acq_date,confidence,satellite
            99.9,1200,-74.0,4.0,2026-08-17,high,N
        """.trimIndent()
        val fire = sourceReturning(csv).recentFires(bbox).single()
        assertEquals(4.0, fire.latitude)
        assertEquals(-74.0, fire.longitude)
        assertEquals(99.9, fire.frpMw)
    }

    @Test
    fun computes_utc_epoch_from_acq_date_and_time() = runBlocking {
        val csv = """
            latitude,longitude,acq_date,acq_time,frp
            1.0,-70.0,2026-08-17,0830,10.0
        """.trimIndent()
        val fire = sourceReturning(csv).recentFires(bbox).single()
        val expected = LocalDateTime.of(2026, 8, 17, 8, 30).toInstant(ZoneOffset.UTC).toEpochMilli()
        assertEquals(expected, fire.time)
    }

    @Test
    fun skips_rows_with_unparseable_coordinates() = runBlocking {
        val csv = """
            latitude,longitude,acq_date,acq_time,frp
            not-a-number,-70.0,2026-08-17,0830,10.0
            2.0,-71.0,2026-08-17,0830,11.0
        """.trimIndent()
        val fires = sourceReturning(csv).recentFires(bbox)
        assertEquals(1, fires.size)
        assertEquals(2.0, fires.single().latitude)
    }

    @Test
    fun a_quota_message_from_every_sensor_is_an_outage() {
        // FIRMS returns a plain-text error/quota notice (no CSV header) instead of rows: that's a failure,
        // not "no fires", so it throws and FireService falls back + caches it only briefly.
        val body = "Invalid MAP_KEY or you have exceeded your transaction limit."
        val e = assertThrows<FireSourceUnavailableException> { runBlocking { sourceReturning(body).recentFires(bbox) } }
        assertTrue("non-CSV" in e.message!!)
    }

    @Test
    fun a_failed_request_from_every_sensor_is_an_outage() {
        val source = sourceReturning("boom", status = HttpStatusCode.InternalServerError)
        val e = assertThrows<FireSourceUnavailableException> { runBlocking { source.recentFires(bbox) } }
        assertTrue("HTTP 500" in e.message!!)
    }
}
