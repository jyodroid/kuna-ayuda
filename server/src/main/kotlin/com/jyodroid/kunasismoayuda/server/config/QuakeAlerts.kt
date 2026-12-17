package com.jyodroid.kunasismoayuda.server.config

import com.jyodroid.kunasismoayuda.server.services.QuakeAlertConfig
import com.jyodroid.kunasismoayuda.server.services.QuakeAlertMode
import com.jyodroid.kunasismoayuda.server.services.QuakeAlertService
import io.ktor.server.application.Application
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.koin.ktor.ext.inject

/**
 * Starts the quake alert poll (every [intervalMillis]) on the application's scope, unless
 * `QUAKE_ALERTS_MODE=off`. DRY_RUN decides, records and logs, and sends nothing; LIVE also sends through
 * FCM, and needs both FCM_SERVICE_ACCOUNT and a database (else DI falls back to DRY_RUN). With a database
 * only the process holding the alert-leader lock polls.
 */
fun Application.startQuakeAlerts(intervalMillis: Long = 60_000L) {
    val config by inject<QuakeAlertConfig>()
    if (config.mode == QuakeAlertMode.OFF) {
        environment.log.info("[quake-alerts] OFF (QUAKE_ALERTS_MODE=off).")
        return
    }
    val service by inject<QuakeAlertService>()
    launch {
        while (isActive) {
            runCatching { service.tick() }
                .onFailure { environment.log.error("[quake-alerts] tick failed.", it) }
            delay(intervalMillis)
        }
    }
    environment.log.info(
        "[quake-alerts] ${config.mode} for ${config.countries.joinToString()} every ${intervalMillis / 1000}s " +
            "(M≥${config.minMagnitude}, fresh ≤${config.freshWindowMillis / 60_000} min).",
    )
}
