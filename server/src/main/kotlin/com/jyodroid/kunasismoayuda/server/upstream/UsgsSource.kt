package com.jyodroid.kunasismoayuda.server.upstream

import com.jyodroid.kunasismoayuda.server.routes.dto.QuakeResponse
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant

/**
 * USGS FDSN event service, bounded to the requested [BBox]. No API key required; CORS-friendly and
 * updated ~every minute. This is the reliable global fallback source (and primary for non-Colombia
 * countries, which have no SGC).
 * Docs: https://earthquake.usgs.gov/fdsnws/event/1/
 */
class UsgsSource(private val client: HttpClient) : QuakeSource, QuakeAlertFeed {

    override val name: String = "USGS"

    override suspend fun recentQuakes(minMagnitude: Double, bbox: BBox): List<QuakeResponse> {
        val url = buildString {
            append("https://earthquake.usgs.gov/fdsnws/event/1/query")
            append("?format=geojson")
            append("&minmagnitude=$minMagnitude")
            append("&minlatitude=${bbox.minLat}")
            append("&maxlatitude=${bbox.maxLat}")
            append("&minlongitude=${bbox.minLon}")
            append("&maxlongitude=${bbox.maxLon}")
            append("&orderby=time")
            append("&limit=200")
        }
        val response: UsgsFeatureCollection = client.get(url).body()
        return response.features.mapNotNull { it.toQuakeOrNull() }
    }

    override suspend fun recentForAlerts(
        bbox: BBox,
        sinceMillis: Long,
        minMagnitude: Double,
    ): List<AlertCandidate> {
        val url = buildString {
            append("https://earthquake.usgs.gov/fdsnws/event/1/query")
            append("?format=geojson")
            append("&starttime=${Instant.ofEpochMilli(sinceMillis)}")
            append("&minmagnitude=$minMagnitude")
            append("&minlatitude=${bbox.minLat}")
            append("&maxlatitude=${bbox.maxLat}")
            append("&minlongitude=${bbox.minLon}")
            append("&maxlongitude=${bbox.maxLon}")
            append("&orderby=time")
            append("&limit=50")
        }
        val response: UsgsFeatureCollection = client.get(url).body()
        return response.features.mapNotNull { it.toAlertCandidateOrNull() }
    }

    private fun UsgsFeature.toAlertCandidateOrNull(): AlertCandidate? {
        val coords = geometry?.coordinates ?: return null
        if (coords.size < 2) return null
        return AlertCandidate(
            id = id ?: return null,
            source = name,
            timeMillis = properties?.time ?: return null,
            magnitude = properties.mag,
            depthKm = coords.getOrNull(2),
            latitude = coords[1],
            longitude = coords[0],
            place = properties.place,
            reviewed = properties.status.equals("reviewed", ignoreCase = true),
            aliases = parseIds(properties.ids).filterNot { it == id }.toSet(),
        )
    }

    private fun UsgsFeature.toQuakeOrNull(): QuakeResponse? {
        val coords = geometry?.coordinates ?: return null
        if (coords.size < 2) return null
        val lon = coords[0]
        val lat = coords[1]
        val depth = coords.getOrNull(2)
        val time = properties?.time ?: return null
        return QuakeResponse(
            id = id ?: return null,
            time = time,
            magnitude = properties.mag,
            depthKm = depth,
            latitude = lat,
            longitude = lon,
            place = properties.place ?: "Desconocido",
            source = name,
            url = properties.url,
        )
    }
}

/** USGS `ids` (",a,b,") as a set, blanks dropped. */
internal fun parseIds(raw: String?): Set<String> =
    raw?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet().orEmpty()

@Serializable
private data class UsgsFeatureCollection(val features: List<UsgsFeature> = emptyList())

@Serializable
private data class UsgsFeature(
    val id: String? = null,
    val properties: UsgsProperties? = null,
    val geometry: UsgsGeometry? = null,
)

@Serializable
private data class UsgsProperties(
    val mag: Double? = null,
    val place: String? = null,
    val time: Long? = null,
    val url: String? = null,
    /** "automatic" or "reviewed" (used only by the alert gates). */
    val status: String? = null,
    /** Every id this quake has had, e.g. ",us7000abcd,pt26123000,": used only to dedupe alerts. */
    val ids: String? = null,
)

@Serializable
private data class UsgsGeometry(
    @SerialName("coordinates") val coordinates: List<Double> = emptyList(),
)
