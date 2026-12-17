package com.jyodroid.kunasismoayuda.core.data.settings

import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask

internal actual fun settingsFileSystem(): FileSystem? = FileSystem.SYSTEM

internal actual fun settingsFilePath(): Path? {
    val documents = NSSearchPathForDirectoriesInDomains(
        directory = NSDocumentDirectory,
        domainMask = NSUserDomainMask,
        expandTilde = true,
    ).firstOrNull() as? String ?: return null
    return "$documents/country_settings.json".toPath()
}

/**
 * Application Support/device-only, marked excluded from backup. The mark is on the folder, not the files:
 * the stores replace their file on every write (temp file + rename), which would drop a per-file mark.
 * If the folder can't be made or marked, null: the stores keep the state in memory (alerts start off
 * next launch) rather than in Documents, which a backup would restore.
 */
@OptIn(ExperimentalForeignApi::class)
internal actual fun deviceOnlySettingsDir(): Path? {
    val support = NSSearchPathForDirectoriesInDomains(
        directory = NSApplicationSupportDirectory,
        domainMask = NSUserDomainMask,
        expandTilde = true,
    ).firstOrNull() as? String ?: return null
    val dir = "$support/device-only"
    val url = NSURL.fileURLWithPath(dir, isDirectory = true)
    if (!NSFileManager.defaultManager.createDirectoryAtURL(url, true, null, null)) {
        println("[Kuna] could not create $dir: quake-alert state kept in memory only")
        return null
    }
    if (!url.setResourceValue(NSNumber(bool = true), NSURLIsExcludedFromBackupKey, null)) {
        println("[Kuna] could not exclude $dir from backup: quake-alert state kept in memory only")
        return null
    }
    return dir.toPath()
}
