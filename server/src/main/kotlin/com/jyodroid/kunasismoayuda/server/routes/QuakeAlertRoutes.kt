package com.jyodroid.kunasismoayuda.server.routes

import com.jyodroid.kunasismoayuda.server.error.ErrorCode
import com.jyodroid.kunasismoayuda.server.error.appError
import com.jyodroid.kunasismoayuda.server.services.AuditService
import com.jyodroid.kunasismoayuda.server.services.QuakeAlertTester
import io.ktor.http.HttpStatusCode
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.server.routing.route

/**
 * `POST /api/alerts/test` (**super-admin**, audited as `ALERT_TEST`): sends a labelled test quake alert
 * to the `quake_test` topic, which only debug builds subscribe to. 202 when sent, 429 within 30 s of the
 * last test, 503 when FCM isn't configured, 502 when FCM refused it (only a real send is audited).
 */
fun Route.quakeAlertRoutes(tester: QuakeAlertTester, audit: AuditService) = route("/api/alerts") {
    authenticate {
        post("/test") {
            requireSuperAdmin()
            when (tester.sendTest()) {
                QuakeAlertTester.Result.SENT -> {
                    audit.alertTestSent(actor())
                    call.respond(HttpStatusCode.Accepted, mapOf("sent" to true))
                }
                QuakeAlertTester.Result.FAILED -> throw appError(
                    ErrorCode.UPSTREAM_UNAVAILABLE,
                    "FCM refused the test alert; see the server log",
                    HttpStatusCode.BadGateway,
                )
                QuakeAlertTester.Result.TOO_SOON -> throw appError(
                    ErrorCode.RATE_LIMITED,
                    "A test alert was sent less than 30 s ago",
                    HttpStatusCode.TooManyRequests,
                )
                QuakeAlertTester.Result.NOT_CONFIGURED -> throw appError(
                    ErrorCode.UPSTREAM_UNAVAILABLE,
                    "Push is not configured (FCM_SERVICE_ACCOUNT)",
                    HttpStatusCode.ServiceUnavailable,
                )
            }
        }
    }
}
