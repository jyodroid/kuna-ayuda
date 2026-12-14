package com.jyodroid.kunasismoayuda.server.upstream

import com.jyodroid.kunasismoayuda.server.routes.dto.FireResponse
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset

/**
 * NASA FIRMS active-fire / thermal-anomaly points (VIIRS/MODIS), bounded to the requested [BBox].
 * The wildfire analog of [UsgsSource]: a dense per-point live feed. The **Area CSV API** returns rows
 * of `latitude,longitude,bright_ti4,scan,track,acq_date,acq_time,satellite,instrument,confidence,
 * version,bright_ti5,frp,daynight` (column order varies slightly by sensor, so we resolve columns by
 * header name rather than by index).
 *
 * Requires a **free `MAP_KEY`** ([mapKey], from the `FIRMS_MAP_KEY` env). When it's blank the source is
 * disabled and returns an empty list — the aggregating [com.jyodroid.kunasismoayuda.server.services.FireService]
 * then falls back to keyless GDACS, so the server runs fine without a key (like the other env-gated
 * integrations). Docs: https://firms.modaps.eosdis.nasa.gov/api/area/
 */
class FirmsSource(
    private val client: HttpClient,
    private val mapKey: String?,
    /**
     * VIIRS near-real-time products to query and merge. Defaults to NOAA-20 + NOAA-21: **S-NPP NRT
     * stopped publishing on 2026-11-02** (FIRMS `data_availability`), which silently emptied the feed.
     * Overlapping pixels from the two satellites are de-duplicated by `FireService.clusterHotspots`.
     * Overridable via the `FIRMS_SENSORS` env (comma list, see [sensorsFromEnv]).
     */
    val sensors: List<String> = DEFAULT_SENSORS,
    /** Rolling window in days (FIRMS Area API allows 1–10). */
    private val dayRange: Int = 2,
    private val now: () -> Long = System::currentTimeMillis,
) : FireSource {

    companion object {
        val DEFAULT_SENSORS = listOf("VIIRS_NOAA20_NRT", "VIIRS_NOAA21_NRT")

        /**
         * A sensor that returns 0 rows while another sensor sees fires over the SAME area, this many
         * fetches in a row, has probably stopped publishing (S-NPP did: a valid header-only CSV, no error).
         * The sensors overpass the same areas, so this needs no long uptime — Heroku restarts dynos daily.
         */
        const val SILENT_FETCHES_WARN = 5

        /** Parses a `FIRMS_SENSORS`-style comma list; blank/absent ⇒ [DEFAULT_SENSORS]. */
        fun sensorsFromEnv(raw: String?): List<String> =
            raw?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.ifEmpty { null } ?: DEFAULT_SENSORS
    }

    /**
     * Outcome of the latest fetch for one sensor over one [area] — surfaced by the admin `/api/fires/status`.
     * [lastNonEmptyAtMillis]: last time this sensor returned rows for ANY area since boot (null = never).
     * [silentFetches]: consecutive fetches in which this sensor returned 0 rows while another sensor saw
     * fires over the same area — the "sensor went dark" signal (a dark sensor returns a valid empty CSV).
     */
    data class SensorStatus(
        val sensor: String,
        val area: String,
        val rows: Int,
        val error: String?,
        val atMillis: Long,
        val lastNonEmptyAtMillis: Long?,
        val silentFetches: Int,
    )

    override val name: String = "FIRMS (${sensors.joinToString("+")})"
    private val logger = LoggerFactory.getLogger(FirmsSource::class.java)

    val isEnabled: Boolean get() = !mapKey.isNullOrBlank()

    private val lastNonEmpty = ConcurrentHashMap<String, Long>()
    private val silentCount = ConcurrentHashMap<String, Int>()
    private val silentWarned = ConcurrentHashMap.newKeySet<String>()
    private val statusByArea = ConcurrentHashMap<String, List<SensorStatus>>()

    /** The latest per-sensor status for every area fetched since boot. */
    val lastStatus: List<SensorStatus> get() = statusByArea.values.flatten().sortedBy { it.area + it.sensor }

    override suspend fun recentFires(bbox: BBox): List<FireResponse> {
        val key = mapKey?.takeIf { it.isNotBlank() } ?: return emptyList()
        // FIRMS area order is west,south,east,north = minLon,minLat,maxLon,maxLat.
        val area = "${bbox.minLon},${bbox.minLat},${bbox.maxLon},${bbox.maxLat}"
        // Sensors are fetched in parallel so a second sensor doesn't double the latency.
        val results = coroutineScope {
            sensors.map { sensor -> async { sensor to fetchSensor(key, sensor, area) } }.awaitAll()
        }
        val at = now()
        val someoneSawFires = results.any { it.second.fires.isNotEmpty() }
        statusByArea[area] = results.map { (sensor, result) ->
            when {
                result.error != null -> logger.warn("FIRMS $sensor [$area]: ${result.error}")
                result.fires.isEmpty() -> logger.info("FIRMS $sensor [$area]: 0 detections")
            }
            val silent = trackSilence(sensor, result, someoneSawFires, at)
            SensorStatus(sensor, area, result.fires.size, result.error, at, lastNonEmpty[sensor], silent)
        }
        // Every sensor failed: that's an outage, not "no fires" — throw so FireService falls back to GDACS
        // and caches the failure only briefly.
        if (results.all { it.second.error != null }) {
            throw FireSourceUnavailableException("FIRMS: every sensor failed (${results.joinToString { "${it.first}: ${it.second.error}" }})")
        }
        return results.flatMap { it.second.fires }
    }

    /** Updates the "dark sensor" counter for [sensor] and WARNs once when it crosses [SILENT_FETCHES_WARN]. */
    private fun trackSilence(sensor: String, result: CsvResult, someoneSawFires: Boolean, at: Long): Int {
        if (result.fires.isNotEmpty()) {
            lastNonEmpty[sensor] = at
            silentCount[sensor] = 0
            silentWarned.remove(sensor)
            return 0
        }
        // Only a clean empty answer while a sibling sees fires counts; an error is reported on its own.
        if (result.error != null || !someoneSawFires) return silentCount[sensor] ?: 0
        val n = silentCount.merge(sensor, 1, Int::plus) ?: 1
        if (n >= SILENT_FETCHES_WARN && silentWarned.add(sensor)) {
            logger.warn(
                "FIRMS $sensor returned 0 detections in $n fetches in a row while another sensor saw fires " +
                    "over the same area — it may have stopped publishing (check FIRMS data_availability; " +
                    "override with FIRMS_SENSORS).",
            )
        }
        return n
    }

    private suspend fun fetchSensor(key: String, sensor: String, area: String): CsvResult {
        val url = "https://firms.modaps.eosdis.nasa.gov/api/area/csv/$key/$sensor/$area/$dayRange"
        return try {
            val response = client.get(url)
            if (!response.status.isSuccess()) {
                // Status only: an error page may echo the request path, which carries the MAP_KEY.
                CsvResult(emptyList(), "HTTP ${response.status.value}")
            } else {
                parseCsv(response.bodyAsText(), sensor, key)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Class name only: Ktor messages can embed the URL, which carries the MAP_KEY.
            CsvResult(emptyList(), "request failed: ${e::class.simpleName}")
        }
    }

    private class CsvResult(val fires: List<FireResponse>, val error: String? = null)

    private fun parseCsv(csv: String, sensor: String, key: String): CsvResult {
        val lines = csv.lineSequence().filter { it.isNotBlank() }.toList()
        if (lines.isEmpty()) return CsvResult(emptyList(), "empty body")
        // The API returns an error/quota message as plain text (no commas) instead of a CSV header.
        val header = lines.first().split(',').map { it.trim().lowercase() }
        if (!header.contains("latitude") || !header.contains("longitude")) {
            // Mask the key in case the body echoes the request path; it goes to logs + the admin status.
            return CsvResult(emptyList(), "non-CSV body: ${lines.first().replace(key, "***").take(120)}")
        }
        val idx = header.withIndex().associate { (i, name) -> name to i }
        fun cols(row: List<String>, name: String): String? = idx[name]?.let { row.getOrNull(it)?.trim() }

        return CsvResult(lines.drop(1).mapNotNull { line ->
            val row = line.split(',')
            val lat = cols(row, "latitude")?.toDoubleOrNull() ?: return@mapNotNull null
            val lon = cols(row, "longitude")?.toDoubleOrNull() ?: return@mapNotNull null
            val acqDate = cols(row, "acq_date")
            val acqTime = cols(row, "acq_time")
            val satellite = cols(row, "satellite") ?: sensor
            val brightness = cols(row, "bright_ti4")?.toDoubleOrNull()
                ?: cols(row, "brightness")?.toDoubleOrNull()
            FireResponse(
                id = "firms:$lat,$lon,${acqDate ?: ""},${acqTime ?: ""},$satellite",
                time = toEpochMillis(acqDate, acqTime),
                latitude = lat,
                longitude = lon,
                brightnessK = brightness,
                frpMw = cols(row, "frp")?.toDoubleOrNull(),
                confidence = cols(row, "confidence"),
                daynight = cols(row, "daynight"),
                source = "FIRMS ($sensor)",
                place = null,
            )
        })
    }

    /** FIRMS `acq_date` = "YYYY-MM-DD", `acq_time` = UTC "HHmm" (may be 1–4 digits). */
    private fun toEpochMillis(acqDate: String?, acqTime: String?): Long {
        if (acqDate == null) return System.currentTimeMillis()
        return runCatching {
            val date = LocalDate.parse(acqDate)
            val padded = (acqTime ?: "0").padStart(4, '0')
            val time = LocalTime.of(padded.substring(0, 2).toInt(), padded.substring(2, 4).toInt())
            LocalDateTime.of(date, time).toInstant(ZoneOffset.UTC).toEpochMilli()
        }.getOrDefault(System.currentTimeMillis())
    }
}
