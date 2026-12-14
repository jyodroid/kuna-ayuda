package com.jyodroid.kunasismoayuda.server.services

import com.jyodroid.kunasismoayuda.server.routes.dto.FireResponse
import com.jyodroid.kunasismoayuda.server.upstream.BBox
import com.jyodroid.kunasismoayuda.server.upstream.CountryBBoxes
import com.jyodroid.kunasismoayuda.server.upstream.FireSource
import com.jyodroid.kunasismoayuda.server.upstream.FirmsSource
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.floor

/**
 * Aggregates active-wildfire data — the wildfire analog of [QuakeService]. Tries the primary source
 * (NASA FIRMS points) first; when it's disabled (no `FIRMS_MAP_KEY`) or returns nothing, falls back to
 * keyless GDACS wildfire events. Normalized results are cached per country for a short window so bursts
 * of clients don't hammer upstream.
 */
class FireService(
    private val primary: FireSource,
    private val fallback: FireSource,
    /** Keep only the [maxFires] most intense detections — FIRMS can return thousands of points per
     *  country, which is a heavy payload + map. We rank by Fire Radiative Power and drop the long tail
     *  of low-power detections so clients see the significant hotspots. */
    private val maxFires: Int = DEFAULT_MAX_FIRES,
    private val cacheTtlMillis: Long = 60_000,
    /** An empty result that came from source FAILURES is only kept this long, so a transient outage
     *  (or a cancelled request) doesn't blank the feed for a full [cacheTtlMillis]. */
    private val failureCacheTtlMillis: Long = 10_000,
    /** FIRMS, for the admin diagnostics in [status]; null when the primary isn't FIRMS (tests). */
    private val firms: FirmsSource? = null,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val logger = LoggerFactory.getLogger(FireService::class.java)

    companion object {
        const val DEFAULT_MAX_FIRES = 200

        /** Grid cell (degrees) for clustering hotspots. A single wildfire triggers many adjacent FIRMS
         *  pixels; ~0.1° (≈11 km at the equator) collapses that pixel cloud to one representative fire so
         *  the list/map show distinct fires, not duplicate-looking pixels. */
        const val CLUSTER_CELL_DEG = 0.1

        /** The countries with a bbox. Anything else is served as Colombia, under Colombia's cache key, so
         *  arbitrary `?country=` values can't each force an upstream fetch. */
        val KNOWN_COUNTRIES = setOf("CO", "ID", "ES", "IT", "PE")

        fun normalizeCountry(raw: String?): String =
            raw?.trim()?.uppercase()?.takeIf { it in KNOWN_COUNTRIES } ?: "CO"
    }

    /** What the latest uncached fetch did — surfaced by the admin `GET /api/fires/status`. */
    data class FetchStatus(val country: String, val sourceUsed: String, val rawCount: Int, val returned: Int, val atMillis: Long)

    /** Snapshot for the admin diagnostics endpoint. */
    data class Status(
        val firmsEnabled: Boolean,
        val firmsSensors: List<String>,
        val sensors: List<FirmsSource.SensorStatus>,
        val lastFetch: FetchStatus?,
    )

    @Volatile
    var lastFetch: FetchStatus? = null
        private set

    fun status(): Status = Status(
        firmsEnabled = firms?.isEnabled ?: false,
        firmsSensors = firms?.sensors ?: emptyList(),
        sensors = firms?.lastStatus ?: emptyList(),
        lastFetch = lastFetch,
    )

    private data class CacheEntry(val at: Long, val ttl: Long, val data: List<FireResponse>) {
        fun freshAt(now: Long) = now - at < ttl
    }

    private class Fetched(val fires: List<FireResponse>, val sourceName: String, val failed: Boolean)

    // One cache entry and one lock PER COUNTRY: countries don't evict each other, and a slow fetch for
    // one country doesn't queue requests for the others.
    private val cache = ConcurrentHashMap<String, CacheEntry>()
    private val locks = ConcurrentHashMap<String, Mutex>()

    suspend fun recentFires(country: String = "CO"): List<FireResponse> {
        val code = normalizeCountry(country)
        cache[code]?.let { if (it.freshAt(now())) return it.data }

        return locks.computeIfAbsent(code) { Mutex() }.withLock {
            cache[code]?.let { if (it.freshAt(now())) return it.data }

            // Cluster adjacent hotspots (one wildfire = many FIRMS pixels) → one entry per cell, then
            // rank by intensity (Fire Radiative Power) so the cap keeps the strongest fires; recency
            // breaks ties. GDACS events (no FRP) sort after FIRMS points but are few, so they survive.
            val fetched = fetchFromSources(CountryBBoxes.of(code))
            val fires = clusterHotspots(fetched.fires)
                .sortedWith(
                    compareByDescending<FireResponse> { it.frpMw ?: -1.0 }
                        .thenByDescending { it.time },
                )
                .take(maxFires)
            val ttl = if (fetched.failed && fires.isEmpty()) failureCacheTtlMillis else cacheTtlMillis
            cache[code] = CacheEntry(now(), ttl, fires)
            lastFetch = FetchStatus(code, fetched.sourceName, fetched.fires.size, fires.size, now())
            fires
        }
    }

    /** Collapses hotspots that fall in the same ~[CLUSTER_CELL_DEG] grid cell to the single most intense
     *  one (highest FRP, recency breaks ties) — de-duplicates a fire's pixel cloud into one entry. */
    internal fun clusterHotspots(fires: List<FireResponse>): List<FireResponse> =
        fires.groupBy {
            floor(it.latitude / CLUSTER_CELL_DEG).toInt() to floor(it.longitude / CLUSTER_CELL_DEG).toInt()
        }.values.map { group ->
            group.maxWithOrNull(
                compareBy<FireResponse> { it.frpMw ?: -1.0 }.thenBy { it.time },
            )!!
        }

    private suspend fun fetchFromSources(bbox: BBox): Fetched {
        var primaryFailed = false
        try {
            val fires = primary.recentFires(bbox)
            if (fires.isNotEmpty()) return Fetched(fires, primary.name, failed = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            primaryFailed = true
            logger.warn("Primary fire source ${primary.name} failed; falling back.", e)
        }

        return try {
            Fetched(fallback.recentFires(bbox), fallback.name, failed = primaryFailed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.error("Fallback fire source ${fallback.name} failed.", e)
            Fetched(emptyList(), fallback.name, failed = true)
        }
    }
}
