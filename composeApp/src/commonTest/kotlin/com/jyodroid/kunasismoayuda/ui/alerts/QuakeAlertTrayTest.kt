package com.jyodroid.kunasismoayuda.ui.alerts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QuakeAlertTrayTest {
    @Test
    fun tests_stack_apart_from_real_alerts() {
        assertEquals("quake_alerts", QuakeAlertTray.group(isTest = false))
        assertEquals("quake_test", QuakeAlertTray.group(isTest = true))
    }

    @Test
    fun an_alert_is_cleared_only_after_an_hour() {
        val now = 10_000_000_000L
        assertFalse(QuakeAlertTray.isStale(now - 5 * 60_000, now))
        assertFalse(QuakeAlertTray.isStale(now - 60 * 60_000, now))
        assertTrue(QuakeAlertTray.isStale(now - 61 * 60_000, now))
    }
}
