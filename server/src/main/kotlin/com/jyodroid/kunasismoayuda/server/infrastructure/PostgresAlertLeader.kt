package com.jyodroid.kunasismoayuda.server.infrastructure

import com.jyodroid.kunasismoayuda.server.config.DbEnvParser
import com.jyodroid.kunasismoayuda.server.services.AlertLeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.sql.Connection
import java.sql.DriverManager
import java.util.Properties

/**
 * Leader election with a Postgres **session advisory lock** held on a dedicated connection for the
 * process's lifetime. Postgres frees the lock when that connection closes, so a dyno that dies or is
 * replaced hands over on its own: the next process's poll takes it. During a preboot overlap the old
 * dyno keeps sending until it stops, and the new one waits.
 */
class PostgresAlertLeader(
    private val now: () -> Long = System::currentTimeMillis,
    private val connect: () -> Connection = ::defaultConnection,
) : AlertLeader {
    private val logger = LoggerFactory.getLogger(PostgresAlertLeader::class.java)
    private val mutex = Mutex()
    private var connection: Connection? = null
    private var leading = false
    private var loggedFollower = false

    /** When a process that used to lead last lost the lead (null = never led, or leading now). */
    private var lostLeadAt: Long? = null
    private var warnedStuck = false

    override suspend fun isLeader(): Boolean = mutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                val current = connection
                if (leading && current != null && current.isValid(5)) return@withContext true
                if (leading) {
                    logger.warn("[quake-alerts] lost the alert-leader connection; trying to take the lead again.")
                    lostLeadAt = now()
                }
                leading = false
                runCatching { current?.close() }
                val fresh = connect().also { connection = it }
                leading = fresh.prepareStatement("SELECT pg_try_advisory_lock(?)").use { st ->
                    st.setLong(1, LOCK_KEY)
                    st.executeQuery().use { rs -> rs.next() && rs.getBoolean(1) }
                }
                if (leading) {
                    logger.info("[quake-alerts] this process is the alert leader.")
                    loggedFollower = false
                    lostLeadAt = null
                    warnedStuck = false
                } else {
                    // Don't keep an idle connection open while another process leads.
                    runCatching { fresh.close() }
                    connection = null
                    if (!loggedFollower) logger.info("[quake-alerts] another process is the alert leader; this one waits.")
                    loggedFollower = true
                    warnIfStuck()
                }
                leading
            } catch (e: Exception) {
                // Fail closed: without the lock we don't know we're alone, so we don't send.
                logger.warn("[quake-alerts] alert-leader check failed (${e.javaClass.simpleName}); skipping this poll.")
                runCatching { connection?.close() }
                connection = null
                leading = false
                false
            }
        }
    }

    /**
     * This process led, lost its connection, and still can't take the lock back. Usually that's a ghost
     * session of its own old connection that Postgres hasn't reaped — and then NO process sends. Shout once.
     */
    private fun warnIfStuck() {
        val since = lostLeadAt ?: return
        if (!warnedStuck && now() - since > STUCK_WARN_MS) {
            logger.error(
                "[quake-alerts] lost the alert lead ${(now() - since) / 60_000} min ago and can't take it back; " +
                    "if no other process logs as leader, a stale session holds the lock and NO alerts go out.",
            )
            warnedStuck = true
        }
    }

    companion object {
        /** An arbitrary app-wide key for this lock ("KUNAQALT"). */
        const val LOCK_KEY = 0x4B554E4151414C54L
        internal const val STUCK_WARN_MS = 10 * 60_000L

        /**
         * Bounded on every side: without a socket timeout a read on a half-open connection waits forever
         * (holding the mutex, so polling stops); keepalive lets both ends notice a dead peer, so Postgres
         * frees a dead leader's lock sooner.
         */
        private fun defaultConnection(): Connection {
            val db = DbEnvParser.resolve()
            val props = Properties().apply {
                setProperty("user", db.user)
                setProperty("password", db.password)
                setProperty("connectTimeout", "10")
                setProperty("socketTimeout", "15")
                setProperty("tcpKeepAlive", "true")
            }
            return DriverManager.getConnection(db.jdbcUrl, props)
        }
    }
}
