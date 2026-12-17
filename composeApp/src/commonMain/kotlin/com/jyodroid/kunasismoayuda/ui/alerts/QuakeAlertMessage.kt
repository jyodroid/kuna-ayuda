package com.jyodroid.kunasismoayuda.ui.alerts

import com.jyodroid.kunasismoayuda.core.domain.model.Country
import com.jyodroid.kunasismoayuda.core.domain.model.CountryRegions
import com.jyodroid.kunasismoayuda.core.domain.model.Quake
import com.jyodroid.kunasismoayuda.core.domain.model.QuakeAlertSettings
import com.jyodroid.kunasismoayuda.core.domain.util.Geo

/**
 * A quake alert as received from FCM (a **data** message, so the app builds the notification itself in
 * the device's language). Keys mirror the server's `FcmAlertSender.dataFor`.
 */
data class QuakeAlertMessage(
    val quake: Quake,
    val country: Country,
    val isUpdate: Boolean,
    /** A super-admin test (debug builds only): labelled "PRUEBA" so it's never mistaken for a real quake. */
    val isTest: Boolean = false,
) {
    companion object {
        const val TYPE = "quake_alert"

        /** Null when the payload isn't a well-formed quake alert (ignored, never shown half-filled). */
        fun parse(data: Map<String, String>): QuakeAlertMessage? {
            if (data["type"] != TYPE) return null
            val id = data["id"]?.takeIf { it.isNotBlank() } ?: return null
            val lat = data["lat"]?.toDoubleOrNull() ?: return null
            val lon = data["lon"]?.toDoubleOrNull() ?: return null
            val time = data["time"]?.toLongOrNull() ?: return null
            val mag = data["mag"]?.toDoubleOrNull() ?: return null
            return QuakeAlertMessage(
                quake = Quake(
                    id = id,
                    timeMillis = time,
                    magnitude = mag,
                    depthKm = data["depth"]?.toDoubleOrNull(),
                    latitude = lat,
                    longitude = lon,
                    place = data["place"].orEmpty(),
                    source = data["src"].orEmpty(),
                ),
                country = Country.fromCode(data["country"]),
                isUpdate = data["update"] == "1",
                isTest = data["test"] == "1",
            )
        }
    }
}

/** What the notification says: the nearest known city to the epicentre and the km from the user's area. */
data class AlertWording(val nearestCity: String?, val kmFromArea: Int?)

fun alertWording(msg: QuakeAlertMessage, settings: QuakeAlertSettings): AlertWording {
    val q = msg.quake
    val city = CountryRegions.of(msg.country)
        .minByOrNull { Geo.distanceKm(q.latitude, q.longitude, it.latitude, it.longitude) }
        ?.takeIf { Geo.distanceKm(q.latitude, q.longitude, it.latitude, it.longitude) <= 300.0 }
        ?.name
    // Distance to the centre of the user's ~55 km cell: approximate on purpose ("a unos N km").
    val km = settings.kmFromArea(q.latitude, q.longitude)?.toInt()
    return AlertWording(city, km)
}

/**
 * Whether an alert that arrived is still one these settings ask for. The server targets by topic, but a
 * topic left over from a failed unsubscribe (an old area or distance) would keep delivering: re-check
 * on the device that alerts are on, the country is the area's, and the epicentre is within the chosen
 * distance of the area (the server's own measure: from the cell centre; +1 km for rounding).
 * Intensity can't be re-checked here (the app doesn't predict MMI); the topic carries it.
 */
fun alertMatchesSettings(msg: QuakeAlertMessage, settings: QuakeAlertSettings): Boolean {
    if (!settings.enabled) return false
    if (msg.isTest) return true // debug builds only (quake_test): not tied to an area
    if (settings.alertCountry != msg.country) return false
    val km = settings.kmFromArea(msg.quake.latitude, msg.quake.longitude) ?: return false
    return km <= settings.maxDistanceKm + 1.0
}
