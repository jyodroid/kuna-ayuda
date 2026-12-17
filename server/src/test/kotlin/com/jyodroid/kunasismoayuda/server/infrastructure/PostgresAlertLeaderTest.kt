package com.jyodroid.kunasismoayuda.server.infrastructure

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet

class PostgresAlertLeaderTest {

    private fun connection(gotLock: Boolean, valid: Boolean = true): Connection {
        val rs = mockk<ResultSet>(relaxed = true) {
            every { next() } returns true
            every { getBoolean(1) } returns gotLock
        }
        val st = mockk<PreparedStatement>(relaxed = true) { every { executeQuery() } returns rs }
        return mockk(relaxed = true) {
            every { prepareStatement(any()) } returns st
            every { isValid(any()) } returns valid
        }
    }

    @Test
    fun the_lock_holder_leads_and_keeps_its_one_connection() = runBlocking {
        var connects = 0
        val conn = connection(gotLock = true)
        val leader = PostgresAlertLeader { connects++; conn }
        assertTrue(leader.isLeader())
        assertTrue(leader.isLeader())
        assertEquals(1, connects)
        verify(exactly = 0) { conn.close() }
    }

    @Test
    fun a_follower_does_not_lead_and_closes_its_connection() = runBlocking {
        val conn = connection(gotLock = false)
        assertFalse(PostgresAlertLeader { conn }.isLeader())
        verify { conn.close() }
    }

    @Test
    fun a_dropped_connection_is_replaced_and_the_lock_retaken() = runBlocking {
        val dead = connection(gotLock = true, valid = false)
        val fresh = connection(gotLock = true)
        val conns = ArrayDeque(listOf(dead, fresh))
        val leader = PostgresAlertLeader { conns.removeFirst() }
        assertTrue(leader.isLeader())
        assertTrue(leader.isLeader())
        verify { dead.close() }
    }

    @Test
    fun a_database_error_fails_closed() = runBlocking {
        assertFalse(PostgresAlertLeader { error("db down") }.isLeader())
    }

    @Test
    fun a_lost_lead_that_cannot_be_retaken_still_fails_closed() = runBlocking {
        var clock = 0L
        // Leads with `first`; it dies, and a ghost session keeps the lock from the next connections.
        val first = connection(gotLock = true)
        val conns = ArrayDeque(listOf(first, connection(gotLock = false), connection(gotLock = false)))
        val leader = PostgresAlertLeader(now = { clock }) { conns.removeFirst() }
        assertTrue(leader.isLeader())
        every { first.isValid(any()) } returns false
        assertFalse(leader.isLeader())
        clock = PostgresAlertLeader.STUCK_WARN_MS + 1
        assertFalse(leader.isLeader()) // still fails closed; the "stuck" error is logged once here
    }
}
