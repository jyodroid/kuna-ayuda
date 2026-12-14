package com.jyodroid.kunasismoayuda.server.config

import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.install
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.response.respondText
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Behind Heroku's TLS router the socket is plain http. CORS decides "same origin" from request.origin,
 * so without the forwarded-headers rewrite a same-origin `Origin: https://<app>.herokuapp.com` POST (the
 * console login) was compared to `http://…:80` and refused with 403 unless that host was in ALLOWED_ORIGIN.
 */
class CorsBehindProxyTest {

    @Test
    fun a_same_origin_post_behind_the_tls_router_is_not_refused() = testApplication {
        application {
            configureRateLimit() // installs XForwardedHeaders
            install(CORS) { allowHost("kuna.example", schemes = listOf("https")) } // prod: custom domain only
            routing { post("/x") { call.respondText("ok") } }
        }
        val status = client.post("/x") {
            header(HttpHeaders.Host, "kuna-app.herokuapp.com")
            header(HttpHeaders.Origin, "https://kuna-app.herokuapp.com")
            header("X-Forwarded-Proto", "https")
            header("X-Forwarded-For", "203.0.113.9")
        }.status
        assertEquals(HttpStatusCode.OK, status)
    }

    @Test
    fun without_the_rewrite_the_same_request_is_refused() = testApplication {
        // Pins WHY configureRateLimit installs XForwardedHeaders: CORS alone refuses this request.
        application {
            install(CORS) { allowHost("kuna.example", schemes = listOf("https")) }
            routing { post("/x") { call.respondText("ok") } }
        }
        val status = client.post("/x") {
            header(HttpHeaders.Host, "kuna-app.herokuapp.com")
            header(HttpHeaders.Origin, "https://kuna-app.herokuapp.com")
            header("X-Forwarded-Proto", "https")
        }.status
        assertEquals(HttpStatusCode.Forbidden, status)
    }

    @Test
    fun a_foreign_origin_is_still_refused() = testApplication {
        application {
            configureRateLimit()
            install(CORS) { allowHost("kuna.example", schemes = listOf("https")) }
            routing { post("/x") { call.respondText("ok") } }
        }
        val status = client.post("/x") {
            header(HttpHeaders.Host, "kuna-app.herokuapp.com")
            header(HttpHeaders.Origin, "https://evil.example")
            header("X-Forwarded-Proto", "https")
        }.status
        assertEquals(HttpStatusCode.Forbidden, status)
    }
}
