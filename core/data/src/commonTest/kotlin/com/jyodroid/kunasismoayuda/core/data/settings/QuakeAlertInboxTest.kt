package com.jyodroid.kunasismoayuda.core.data.settings

import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class QuakeAlertInboxTest {
    private val fs = FakeFileSystem()
    private val path = "/data/quake_alert_inbox.json".toPath()
    private var clock = 1_800_000_000_000L

    private fun inbox() = QuakeAlertInbox(fs, path) { clock }

    @Test
    fun finds_only_alerts_this_device_received() = runTest {
        inbox().add("us1", mapOf("type" to "quake_alert", "id" to "us1"))
        assertEquals("us1", inbox().find("us1")?.get("id")) // survives a restart
        assertNull(inbox().find("made-up"))
    }

    @Test
    fun old_and_excess_entries_are_dropped() = runTest {
        val box = inbox()
        box.add("old", mapOf("id" to "old"))
        clock += QuakeAlertInbox.MAX_AGE_MS + 1
        assertNull(box.find("old"))
        repeat(QuakeAlertInbox.MAX_ENTRIES + 5) { box.add("e$it", mapOf("id" to "e$it")) }
        assertNull(box.find("e0"))
        assertEquals("e24", box.find("e24")?.get("id"))
    }
}
