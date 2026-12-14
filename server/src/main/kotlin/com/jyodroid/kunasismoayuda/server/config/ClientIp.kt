package com.jyodroid.kunasismoayuda.server.config

import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.origin
import org.slf4j.LoggerFactory

/**
 * How many proxies in front of the app APPEND to `X-Forwarded-For`. Heroku's router is one (the default).
 * Put a CDN in front of Heroku and it becomes 2 — otherwise every user behind one CDN edge would share a
 * rate-limit bucket. **`0` = no proxy** (self-hosted / Docker): the header is ignored, since every entry
 * would be client-written. From `TRUSTED_PROXY_HOPS`; unset ⇒ 1; unparseable/negative ⇒ 1 with an error log.
 */
val trustedProxyHops: Int = parseProxyHops(System.getenv("TRUSTED_PROXY_HOPS"))

internal fun parseProxyHops(raw: String?): Int {
    if (raw.isNullOrBlank()) return 1
    val n = raw.trim().toIntOrNull()
    if (n == null || n < 0) {
        LoggerFactory.getLogger("com.jyodroid.kunasismoayuda.server.config.ClientIp")
            .error("[security] TRUSTED_PROXY_HOPS='$raw' is not a number >= 0; using 1 (Heroku's router).")
        return 1
    }
    return n
}

/**
 * The real client IP, shared by the rate limiter and the audit log. Every `X-Forwarded-For` header LINE
 * is joined (a client can send several, and Ktor's own plugin reads only the first), then the entry
 * [hops] from the end is taken: the one our trusted proxy appended. Entries before it are client-supplied
 * and forgeable. No header (local dev) or too few entries ⇒ the socket peer.
 */
fun forwardedClientIp(xForwardedFor: List<String>, hops: Int = trustedProxyHops): String? {
    if (hops <= 0) return null // no trusted proxy: the header is entirely client-written
    val entries = xForwardedFor.flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }
    return entries.getOrNull(entries.size - hops)
}

fun ApplicationCall.realClientIp(): String? =
    forwardedClientIp(request.headers.getAll("X-Forwarded-For").orEmpty())
        ?: request.origin.remoteHost.ifBlank { null }
