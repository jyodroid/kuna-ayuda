package com.jyodroid.kunasismoayuda.core.data.settings

import okio.FileSystem
import okio.Path

/**
 * Per-platform file location for small app settings (currently just the chosen country). Both return
 * `null` when durable storage is unavailable (e.g. the Android app context has not been set yet), in
 * which case [CountryStore] keeps the choice in memory for the current session only. Mirrors the SOS
 * outbox storage (`OutboxStorage`).
 */
internal expect fun settingsFileSystem(): FileSystem?

internal expect fun settingsFilePath(): Path?

/**
 * Where state that must NOT come back from a backup lives: the quake-alert settings + subscribed topic and
 * the alert inbox. A restored phone has no FCM subscription, so restoring "alerts on, subscribed to X"
 * would show alerts as working while nothing arrives. Android excludes these files by name in its backup
 * rules (`res/xml/data_extraction_rules.xml`), so there this is the settings directory; iOS uses its own
 * folder marked excluded from iCloud/device backup.
 */
internal expect fun deviceOnlySettingsDir(): Path?
