package com.jyodroid.kunasismoayuda.ui.alerts

/**
 * How quake-alert notifications sit in the system tray, shared by Android and iOS.
 *
 * - **Groups:** real alerts and super-admin tests stack apart, so a "PRUEBA" never sits among real
 *   quakes. Two real quakes stay two notifications (a second strong quake must not hide behind the first);
 *   an UPDATE of one quake already replaces its first alert. The names match the server's APNs
 *   `thread-id` (`FcmAlertSender.threadId`).
 * - **Clean-up:** when the app opens, alert notifications delivered more than [STALE_AFTER_MS] ago are
 *   removed. An alert is sent within 15 minutes of the quake, so after an hour it is no longer news; the
 *   quake itself stays in the feed and in the alert inbox.
 */
object QuakeAlertTray {
    const val GROUP_ALERTS = "quake_alerts"
    const val GROUP_TEST = "quake_test"
    const val STALE_AFTER_MS = 60L * 60L * 1000L

    fun group(isTest: Boolean): String = if (isTest) GROUP_TEST else GROUP_ALERTS

    /** A notification delivered at [deliveredAtMillis] is past its use at [nowMillis]. */
    fun isStale(deliveredAtMillis: Long, nowMillis: Long): Boolean = nowMillis - deliveredAtMillis > STALE_AFTER_MS
}
