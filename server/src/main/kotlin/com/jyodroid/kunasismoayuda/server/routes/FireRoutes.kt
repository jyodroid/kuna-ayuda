package com.jyodroid.kunasismoayuda.server.routes

import com.jyodroid.kunasismoayuda.server.routes.dto.FireFetchStatusDto
import com.jyodroid.kunasismoayuda.server.routes.dto.FireSensorStatusDto
import com.jyodroid.kunasismoayuda.server.routes.dto.FireStatusResponse
import com.jyodroid.kunasismoayuda.server.services.FireService
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route

/**
 * Public active-wildfire feed — the second-hazard parallel of [quakeRoutes]. No auth.
 * GET /api/fires?country=CO|ID|ES|IT|PE (anything else is served as CO)
 *
 * Plus an **admin-only** diagnostic, `GET /api/fires/status`: whether FIRMS is enabled, which sensors
 * it queries, each sensor's last row count/error per area (+ when it last returned anything), and which
 * source served the last fetch. Added after the S-NPP sensor went dark and the feed emptied silently.
 */
fun Route.fireRoutes(fireService: FireService) = route("/api/fires") {
    get {
        call.respond(fireService.recentFires(call.request.queryParameters["country"] ?: "CO"))
    }
    authenticate {
        get("/status") {
            requireAdmin()
            val status = fireService.status()
            call.respond(
                FireStatusResponse(
                    firmsEnabled = status.firmsEnabled,
                    firmsSensors = status.firmsSensors,
                    sensors = status.sensors.map {
                        FireSensorStatusDto(it.sensor, it.area, it.rows, it.error, it.atMillis, it.lastNonEmptyAtMillis, it.silentFetches)
                    },
                    lastFetch = status.lastFetch?.let {
                        FireFetchStatusDto(it.country, it.sourceUsed, it.rawCount, it.returned, it.atMillis)
                    },
                ),
            )
        }
    }
}
