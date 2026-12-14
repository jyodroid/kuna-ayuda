package com.jyodroid.kunasismoayuda.server.config

import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.plugins.forwardedheaders.XForwardedHeaders
import io.ktor.server.plugins.ratelimit.RateLimit
import io.ktor.server.plugins.ratelimit.RateLimitName
import kotlin.time.Duration.Companion.seconds

/** Per-IP limiter for user-submitted content (aid-board / search / photo posts), to curb spam/abuse. */
val BoardRateLimit = RateLimitName("board")

/** Per-IP limiter for moderator login — its own bucket so credential brute-forcing is throttled
 *  independently of board traffic (board spam must not lock out logins, and vice versa). */
val LoginRateLimit = RateLimitName("login")

/**
 * The rate-limit bucket key: the real client IP ([realClientIp] — the `X-Forwarded-For` entry our trusted
 * proxy appended, see `config/ClientIp.kt`). A blank address folds into one shared "unknown" bucket so a
 * missing IP can't dodge the limit by scattering across null keys.
 */
private fun ApplicationCall.clientKey(): String = realClientIp() ?: "unknown"

fun Application.configureRateLimit() {
    // Rewrites request.origin's scheme/host/port from X-Forwarded-Proto/-Host/-Port. Ktor's CORS plugin
    // decides "same origin" from those: without it, behind Heroku's TLS router a same-origin
    // `Origin: https://host` is compared to `http://host:80` and the console/webapp POSTs get 403.
    // The client IP does NOT come from here (the plugin reads only the first X-Forwarded-For line) —
    // [realClientIp] parses the header itself.
    install(XForwardedHeaders)
    install(RateLimit) {
        // Aid-board / search / photo posting: 5 writes per minute, PER IP.
        register(BoardRateLimit) {
            rateLimiter(limit = 5, refillPeriod = 60.seconds)
            requestKey { call -> call.clientKey() }
        }
        // Login: stricter — 10 attempts per 5 minutes, PER IP (brute-force deterrent, still humane for typos).
        register(LoginRateLimit) {
            rateLimiter(limit = 10, refillPeriod = 300.seconds)
            requestKey { call -> call.clientKey() }
        }
    }
}
