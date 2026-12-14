package com.jyodroid.kunasismoayuda.server.services

import com.jyodroid.kunasismoayuda.server.config.DatabaseFactory
import com.jyodroid.kunasismoayuda.server.domain.repositories.ApiUsageRepository
import org.slf4j.LoggerFactory
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap

/** Raised when a feature's monthly call cap is reached; routes map it to HTTP 429. */
class UsageLimitReachedException(val feature: String, val limit: Int) :
    RuntimeException("Monthly limit ($limit) reached for '$feature'")

/**
 * A hard **spend cap** for paid/quota external calls (Anthropic classify, Google Fact Check). This is
 * a personally-funded project, so each metered feature has an owner-configured **monthly** limit; once
 * the limit is hit the feature stops calling out and callers get a clean error (429), rather than the
 * bill growing unbounded.
 *
 * Limits come from env (per feature): unset/blank ⇒ **unlimited**; `0` ⇒ **disabled**; `N>0` ⇒ N calls
 * per calendar month (UTC). Counting is persistent via [ApiUsageRepository] when a DB is configured
 * (survives restarts); otherwise an in-memory fallback keeps the cap working in dev.
 */
class UsageLimiter(
    private val repository: ApiUsageRepository,
    private val limits: Map<String, Int?>,
) {
    private val logger = LoggerFactory.getLogger(UsageLimiter::class.java)
    private val memory = ConcurrentHashMap<String, Int>()

    companion object {
        const val FEATURE_ANTHROPIC = "anthropic"
        const val FEATURE_FACTCHECK = "factcheck"

        /** Build the limits map from env vars. */
        fun limitsFromEnv(getenv: (String) -> String? = System::getenv): Map<String, Int?> = mapOf(
            FEATURE_ANTHROPIC to parseLimit(getenv("ANTHROPIC_MONTHLY_LIMIT"), "ANTHROPIC_MONTHLY_LIMIT"),
            FEATURE_FACTCHECK to parseLimit(getenv("FACTCHECK_MONTHLY_LIMIT"), "FACTCHECK_MONTHLY_LIMIT"),
        )

        /**
         * Unset/blank ⇒ null (**unlimited**, the documented default); a non-negative integer ⇒ that cap.
         * Anything else (`1,000`, `500/mo`, `-1`) is a TYPO, and a typo must not silently remove the spend
         * cap: it fails closed to `0` (disabled) and logs an error.
         */
        internal fun parseLimit(raw: String?, name: String = "limit"): Int? {
            val trimmed = raw?.trim()
            if (trimmed.isNullOrEmpty()) return null
            val n = trimmed.toIntOrNull()
            if (n == null || n < 0) {
                LoggerFactory.getLogger(UsageLimiter::class.java)
                    .error("[usage] $name='$trimmed' is not a non-negative integer — feature DISABLED until fixed.")
                return 0
            }
            return n
        }
    }

    /** null ⇒ unlimited for this feature. */
    fun limitFor(feature: String): Int? = limits[feature]

    /** How many calls have been made this month for [feature]. */
    fun usedThisMonth(feature: String): Int {
        val period = currentPeriod()
        return if (DatabaseFactory.initialized) repository.countFor(feature, period)
        else memory[key(feature, period)] ?: 0
    }

    /**
     * Try to consume one call of [feature]. Returns true if allowed (and counted), false if the cap is
     * reached (or the feature is disabled with limit 0). Unlimited features always return true.
     */
    fun tryConsume(feature: String): Boolean = tryConsume(feature, currentPeriod())

    private fun tryConsume(feature: String, period: String): Boolean {
        val limit = limits[feature] ?: return true // unlimited
        if (limit <= 0) {
            logger.info("[usage] '$feature' is disabled (limit=0).")
            return false
        }
        val allowed = if (DatabaseFactory.initialized) {
            repository.tryConsume(feature, period, limit)
        } else {
            memTryConsume(feature, period, limit)
        }
        if (!allowed) logger.warn("[usage] monthly limit ($limit) reached for '$feature' ($period).")
        return allowed
    }

    /** Non-consuming check: is [feature] currently under its cap? Unlimited ⇒ true, disabled (0) ⇒ false. */
    fun check(feature: String): Boolean {
        val limit = limits[feature] ?: return true // unlimited
        if (limit <= 0) return false               // disabled
        return usedThisMonth(feature) < limit
    }

    /** Record one call of [feature] unconditionally (no-op for unlimited/disabled features). */
    fun record(feature: String) {
        val limit = limits[feature] ?: return
        if (limit <= 0) return
        val period = currentPeriod()
        if (DatabaseFactory.initialized) repository.increment(feature, period)
        else synchronized(this) { val k = key(feature, period); memory[k] = (memory[k] ?: 0) + 1 }
    }

    /** Check-or-throw (non-consuming). Prefer [reserve] before a paid call. */
    fun require(feature: String) {
        if (!check(feature)) throw UsageLimitReachedException(feature, limits[feature] ?: 0)
    }

    /**
     * Atomically take one unit of [feature] BEFORE a paid call, or throw [UsageLimitReachedException].
     * Reserving first means concurrent callers can't all slip under the cap at once. If the call then
     * turns out NOT to have been billed (a non-2xx, a missing key), give the unit back with [release];
     * anything else — success, a billed failure, a cancellation — keeps it.
     */
    fun reserve(feature: String): String =
        tryReserve(feature) ?: throw UsageLimitReachedException(feature, limits[feature] ?: 0)

    /**
     * Like [tryConsume], but returns the period (UTC `YYYY-MM`) the unit was taken from — pass it to
     * [release] so a unit reserved at 23:59:59 on the last day isn't given back to the NEXT month — or
     * null when the cap is reached / the feature is disabled.
     */
    fun tryReserve(feature: String): String? {
        val period = currentPeriod()
        return if (tryConsume(feature, period)) period else null
    }

    /** Give back a unit taken by [reserve] from [period] (no-op for unlimited/disabled features). */
    fun release(feature: String, period: String = currentPeriod()) {
        val limit = limits[feature] ?: return
        if (limit <= 0) return
        if (DatabaseFactory.initialized) repository.release(feature, period)
        else synchronized(this) {
            val k = key(feature, period)
            memory[k] = ((memory[k] ?: 0) - 1).coerceAtLeast(0)
        }
    }

    @Synchronized // same monitor as the synchronized(this) blocks in record/release
    private fun memTryConsume(feature: String, period: String, limit: Int): Boolean {
        val k = key(feature, period)
        val current = memory[k] ?: 0
        if (current >= limit) return false
        memory[k] = current + 1
        return true
    }

    private fun key(feature: String, period: String) = "$feature:$period"

    private fun currentPeriod(): String {
        val today = LocalDate.now(ZoneOffset.UTC)
        return "%04d-%02d".format(today.year, today.monthValue)
    }
}
