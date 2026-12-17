package com.jyodroid.kunasismoayuda.server.services

import com.jyodroid.kunasismoayuda.server.upstream.AlertCandidate
import io.ktor.client.HttpClient

/**
 * Sends a clearly-labelled **test** alert to the `quake_test` topic, which only **debug** builds of the
 * app subscribe to (Android `PushMessaging.enable`), so a real user can never receive it. Works in any
 * mode (even DRY_RUN) so the whole push path can be checked on a phone before going LIVE.
 */
class QuakeAlertTester(
    private val http: HttpClient,
    private val setup: FcmSetup,
    private val now: () -> Long = System::currentTimeMillis,
) {
    val isConfigured get() = setup.credentials != null

    /** One sender for the process, so its access token is reused across tests. */
    private val sender by lazy { setup.credentials?.let { FcmAlertSender(http, it, now) } }

    @Volatile
    private var lastSentAt = 0L

    enum class Result { SENT, FAILED, NOT_CONFIGURED, TOO_SOON }

    /**
     * NOT_CONFIGURED when FCM_SERVICE_ACCOUNT is unset/invalid; TOO_SOON within [MIN_INTERVAL_MS] of the
     * last test; FAILED when FCM refused it (bad key, missing role, Google down) — the point of the test.
     */
    suspend fun sendTest(): Result {
        val fcm = sender ?: return Result.NOT_CONFIGURED
        val t = now()
        synchronized(this) {
            if (t - lastSentAt < MIN_INTERVAL_MS) return Result.TOO_SOON
            lastSentAt = t
        }
        val alert = QuakeAlert(
            country = "CO",
            // A fake M5.0 just south of Bogotá, recognisably a test in the app (data test=1).
            event = AlertCandidate("test-$t", "TEST", t, 5.0, 10.0, 4.5, -74.2, "PRUEBA / TEST", true),
            topics = listOf(TEST_TOPIC),
            maxMmi = 5.0,
            isUpdate = false,
            isTest = true,
        )
        val result = fcm.send(alert)
        return if (result.failed > 0) Result.FAILED else Result.SENT
    }

    companion object {
        const val TEST_TOPIC = "quake_test"
        const val MIN_INTERVAL_MS = 30_000L
    }
}
