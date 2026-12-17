package com.jyodroid.kunasismoayuda.core.data.settings

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

/**
 * The quake alerts this device actually received (their FCM data, by event id). A tapped notification
 * carries only the id and the quake is read back from here, so another app can't open a made-up quake
 * through the app's launch intent: an id this device never received opens nothing.
 * Keeps the last [MAX_ENTRIES] for [MAX_AGE_MS]. A sibling of the settings file; in-memory without storage.
 */
class QuakeAlertInbox(
    private val fileSystem: FileSystem? = settingsFileSystem(),
    private val path: Path? = deviceOnlySettingsDir()?.let { "$it/quake_alert_inbox.json".toPath() },
    private val now: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) {
    @Serializable
    private data class Entry(val id: String, val receivedAt: Long, val data: Map<String, String>)

    @Serializable
    private data class Stored(val entries: List<Entry> = emptyList())

    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private var memory = Stored()

    suspend fun add(id: String, data: Map<String, String>) = withContext(Dispatchers.Default) {
        mutex.withLock {
            val t = now()
            val kept = read().entries.filter { it.id != id && t - it.receivedAt <= MAX_AGE_MS }
            write(Stored((kept + Entry(id, t, data)).takeLast(MAX_ENTRIES)))
        }
    }

    /** The data of a received alert, or null for an id this device never received (or long ago). */
    suspend fun find(id: String): Map<String, String>? = withContext(Dispatchers.Default) {
        val t = now()
        read().entries.lastOrNull { it.id == id && t - it.receivedAt <= MAX_AGE_MS }?.data
    }

    private fun read(): Stored {
        val fs = fileSystem
        val p = path
        if (fs == null || p == null) return memory
        if (!fs.exists(p)) return Stored()
        return runCatching { json.decodeFromString<Stored>(fs.read(p) { readUtf8() }) }.getOrElse { Stored() }
    }

    private fun write(stored: Stored) {
        val fs = fileSystem
        val p = path
        if (fs == null || p == null) {
            memory = stored
            return
        }
        p.parent?.let { fs.createDirectories(it) }
        val tmp = "$p.tmp".toPath()
        fs.write(tmp) { writeUtf8(json.encodeToString(stored)) }
        fs.atomicMove(tmp, p)
    }

    companion object {
        const val MAX_ENTRIES = 20
        const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
    }
}
