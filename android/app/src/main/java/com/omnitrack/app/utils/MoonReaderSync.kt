package com.omnitrack.app.utils

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.documentfile.provider.DocumentFile
import com.omnitrack.app.data.AppLogger
import com.omnitrack.app.data.MangaBakaPreferences
import com.omnitrack.app.data.MangaBakaProgressSync
import com.omnitrack.app.data.OmniTrackPreferences
import com.omnitrack.app.data.OmniTrackPreferenceKeys
import com.omnitrack.app.data.SyncSingleFlight
import com.omnitrack.app.domain.model.MediaType
import com.omnitrack.app.domain.model.ProgressSource
import com.omnitrack.app.domain.repository.SeriesRepository
import java.math.BigDecimal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private val providerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

internal suspend fun <T> moonReaderProviderCall(timeout: Long, block: suspend () -> T): T? =
    withTimeoutOrNull(timeout) {
        suspendCancellableCoroutine { continuation ->
            val job = providerScope.launch {
                try {
                    continuation.resume(block())
                } catch (e: Exception) {
                    continuation.resumeWithException(e)
                }
            }
            continuation.invokeOnCancellation { job.cancel() }
        }
    }

internal suspend fun hasMoonReaderFolderAccess(context: Context, uri: Uri): Boolean =
    moonReaderProviderCall(10_000L) {
        runCatching {
            context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission } &&
                DocumentFile.fromTreeUri(context, uri)?.canRead() == true
        }.onFailure { AppLogger.warn("[MoonReaderSync] Could not check folder access", it) }.getOrDefault(false)
    } == true

internal const val MOON_READER_FOLDER_EXPIRED = "Folder access expired \u2014 tap to re-grant access"
internal class MoonReaderFolderAccessException(val folder: String) : IllegalStateException(MOON_READER_FOLDER_EXPIRED)

internal class MoonReaderProviderTimeoutException : IllegalStateException("Moon+ Reader provider timed out")

data class MoonReaderSyncResult(
    val updated: Int,
    val skipped: Int,
    val errors: Int,
    val details: List<String>,
    val filesScanned: Int = 0,
    val filesSkipped: Int = 0,
    val filesMatched: Int = 0,
    val unmatchedItems: List<String> = emptyList(),
    val reviewItems: List<String> = emptyList()
)

class MoonReaderSync(context: Context, private val repository: SeriesRepository) {
    private val context = context.applicationContext
    private val prefs = OmniTrackPreferences(this.context)
    private val mangaBakaPreferences = MangaBakaPreferences(this.context)

    fun hasFolderAccess(uri: Uri): Boolean =
        context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }

    suspend fun unlink(entryId: String) = MangaBakaProgressSync.withLinkLock {
        prefs.unlinkMoonReader(entryId)
    }

    suspend fun apply(match: MoonReaderMatch, value: Double, folder: String?) = MangaBakaProgressSync.withLinkLock {
        val entries = repository.getMediaEntriesStream().first()
        val current = entries.firstOrNull { it.id == match.entry.id }
        check(current != null && current.currentUnit == match.entry.currentUnit &&
            current.unitName == match.entry.unitName && current.type == match.entry.type) {
            "${match.entry.title} changed since the preview; scan again"
        }
        check(value.isFinite() && value in 0.0..99999.99 &&
            java.math.BigDecimal.valueOf(value).stripTrailingZeros().scale() <= 2) {
            "Invalid chapter for ${current.title}"
        }
        val progress = match.progress
        val isChapter = isChapterUnit(current.unitName)
        if (folder != null && isChapter && progress.fileUri != null && progress.fileName != null) {
            val existingFile = prefs.getString(OmniTrackPreferenceKeys.moonReaderFileUri(current.id))
            check(existingFile == null || existingFile == progress.fileUri.toString()) {
                "${current.title} is already linked to another Moon+ Reader file"
            }
            check(prefs.getString(OmniTrackPreferenceKeys.MoonReaderFolder) == folder &&
                hasFolderAccess(Uri.parse(folder))) {
                "Folder access changed; scan again"
            }
            val duplicate = entries.any {
                it.id != current.id &&
                    prefs.getString(OmniTrackPreferenceKeys.moonReaderFileUri(it.id)) == progress.fileUri.toString()
            }
            check(!duplicate) { "${progress.fileName} is already linked to another entry" }
        }
        repository.updateMoonReaderProgress(current.id, value, ProgressSource.IMPORT)
        if (isChapter) {
            val editor = prefs.edit()
                .putLong(
                    OmniTrackPreferenceKeys.moonReaderChapterOffset(current.id),
                    BigDecimal.valueOf(value).subtract(BigDecimal.valueOf(progress.spineChapterIndex.toLong() + 1))
                        .toDouble().toRawBits()
                )
                .putLong(
                    OmniTrackPreferenceKeys.moonReaderSpineOffset(current.id),
                    BigDecimal.valueOf(value).subtract(BigDecimal.valueOf(progress.spineChapterIndex.toLong()))
                        .toDouble().toRawBits()
                )
            if (folder != null && progress.fileUri != null && progress.fileName != null) {
                editor.putString(OmniTrackPreferenceKeys.moonReaderFileUri(current.id), progress.fileUri.toString())
                    .putString(OmniTrackPreferenceKeys.moonReaderFileName(current.id), progress.fileName)
                    .putLong(OmniTrackPreferenceKeys.moonReaderTimestamp(current.id), progress.timestamp)
                    .putInt(OmniTrackPreferenceKeys.moonReaderSpine(current.id), progress.spineChapterIndex)
                editor.remove(OmniTrackPreferenceKeys.moonReaderLastModified(current.id))
                    .remove(OmniTrackPreferenceKeys.moonReaderFileSize(current.id))
            }
            check(editor.commit()) { "Could not save Moon+ Reader state for ${current.title}" }
        }
        AppLogger.info("[MoonReaderSync] Imported progress for linked entry")
    }

    suspend fun sync(manual: Boolean, notify: suspend (String) -> Unit): MoonReaderSyncResult {
        val result = try {
            syncFlight.run { syncLocked(notify, SystemClock.elapsedRealtime()) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.error(
                "[MoonReaderSync] Sync failed",
                e,
                secrets = listOfNotNull(prefs.getString(OmniTrackPreferenceKeys.MoonReaderFolder))
            )
            throw e
        }
        AppLogger.info("[MoonReaderSync] Sync completed: ${result.updated} updated, ${result.skipped} skipped, ${result.errors} errors")
        if (result.skipped > 0) AppLogger.warn("[MoonReaderSync] Skipped ${result.skipped} items")
        if (result.errors > 0) AppLogger.error("[MoonReaderSync] Sync reported ${result.errors} errors")
        if (manual) {
            val message = if (result.updated == 0 && result.skipped == 0 && result.errors == 0) {
                "Moon+ Reader: already up to date"
            } else {
                "Moon+ Reader: ${result.updated} updated, ${result.skipped} skipped, ${result.errors} errors." +
                    if (result.details.isEmpty()) "" else " ${result.details.joinToString("; ")}"
            }
            notify(message)
        }
        return result
    }

    private suspend fun syncLocked(notify: suspend (String) -> Unit, lockStartedAt: Long) = MangaBakaProgressSync.withLinkLock {
        AppLogger.info("[MoonReaderSync] link_lock_wait=${SystemClock.elapsedRealtime() - lockStartedAt}ms")
        val preparationStartedAt = SystemClock.elapsedRealtime()
        val folder = prefs.getString(OmniTrackPreferenceKeys.MoonReaderFolder)
        if (folder == null) {
            AppLogger.warn("[MoonReaderSync] skipped reason=no_folder")
            return@withLinkLock MoonReaderSyncResult(0, 1, 0, listOf("Choose a folder first"))
        }
        val uri = Uri.parse(folder)
        val skippedDetails = mutableListOf<String>()
        val errors = mutableListOf<String>()
        var entries = repository.getMediaEntriesStream().first()
        if ((prefs.moonReaderLinkedEntryIds() - entries.map { it.id }.toSet()).isNotEmpty()) {
            try {
                repository.fetchFromSupabase()
                entries = repository.getMediaEntriesStream().first()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLogger.error("[MoonReaderSync] Could not refresh missing linked entries", e)
                errors.add("Could not refresh missing linked entries: ${e.message ?: "refresh failed"}")
            }
        }
        val entryIds = entries.map { it.id }.toSet()
        (prefs.moonReaderLinkedEntryIds() - entryIds).forEach {
            skippedDetails.add("Linked entry $it no longer exists")
            AppLogger.warn("[MoonReaderSync] entry=$it skipped reason=missing_entry")
        }
        val links = entries.mapNotNull { entry ->
            val fileUri = prefs.getString(OmniTrackPreferenceKeys.moonReaderFileUri(entry.id))
            val name = prefs.getString(OmniTrackPreferenceKeys.moonReaderFileName(entry.id))
            if (fileUri != null && name != null) {
                val issue = when {
                    !isChapterUnit(entry.unitName) -> "${entry.title} no longer uses chapters"
                    entry.type != MediaType.NOVEL && entry.type != MediaType.COMIC ->
                        "${entry.title} is not a novel or comic"
                    entry.type == MediaType.COMIC && mangaBakaPreferences.isMangaBakaLinked(entry.id) ->
                        "${entry.title} is controlled by MangaBaka"
                    !prefs.contains(OmniTrackPreferenceKeys.moonReaderSpineOffset(entry.id)) ->
                        "Missing chapter offset for ${entry.title}"
                    !Double.fromBits(prefs.getLong(OmniTrackPreferenceKeys.moonReaderSpineOffset(entry.id))).isFinite() ->
                        "Invalid chapter offset for ${entry.title}"
                    else -> null
                }
                if (issue != null) {
                    skippedDetails.add(issue)
                    AppLogger.warn("[MoonReaderSync] entry=${entry.id} skipped: $issue", secrets = listOf(entry.title))
                    return@mapNotNull null
                }
                entry.id to MoonReaderFile(fileUri, name)
            } else {
                if (fileUri != null || name != null) {
                    skippedDetails.add("${entry.title}: incomplete book link")
                    AppLogger.warn("[MoonReaderSync] entry=${entry.id} skipped reason=incomplete_link")
                }
                null
            }
        }.toMap()
        if (links.isEmpty()) {
            if (skippedDetails.isEmpty()) skippedDetails.add("No linked chapter entries")
            AppLogger.warn("[MoonReaderSync] skipped reason=no_eligible_links count=${skippedDetails.size}")
            return@withLinkLock MoonReaderSyncResult(
                0, skippedDetails.size, errors.size, skippedDetails + errors
            )
        }
        AppLogger.info("[MoonReaderSync] prepare=${SystemClock.elapsedRealtime() - preparationStartedAt}ms entries=${entries.size} links=${links.size}")
        val reservedFileUris = (prefs.moonReaderLinkedEntryIds() - links.keys)
            .mapNotNull { prefs.getString(OmniTrackPreferenceKeys.moonReaderFileUri(it)) }.toSet()
        if (!hasFolderAccess(uri)) throw MoonReaderFolderAccessException(folder)
        val scanStartedAt = SystemClock.elapsedRealtime()
        val scan = try {
            val readable = moonReaderProviderCall(10_000L) {
                DocumentFile.fromTreeUri(context, uri)?.canRead() == true
            } ?: throw MoonReaderProviderTimeoutException()
            if (!readable) throw MoonReaderFolderAccessException(folder)
            moonReaderProviderCall(60_000L) {
                MoonReaderImport.scan(context, uri, true, entries, links, reservedFileUris)
            } ?: throw MoonReaderProviderTimeoutException()
        } catch (e: SecurityException) {
            throw MoonReaderFolderAccessException(folder)
        }
        AppLogger.info("[MoonReaderSync] scan=${SystemClock.elapsedRealtime() - scanStartedAt}ms files=${scan.filesScanned} matches=${scan.matches.size}")
        val matchStartedAt = SystemClock.elapsedRealtime()
        val successfulMatches = linkedMapOf<String, MoonReaderMatch>()
        val progressUpdates = linkedMapOf<String, Double>()
        for (match in scan.matches) {
          try {
            if (!hasFolderAccess(uri)) throw MoonReaderFolderAccessException(folder)
            check(prefs.getString(OmniTrackPreferenceKeys.MoonReaderFolder) == folder) {
                "Folder access changed during sync; try again"
            }
            val entry = match.entry
            if (!isChapterUnit(entry.unitName)) {
                skippedDetails.add("${entry.title} no longer uses chapters")
                continue
            }
            val progress = match.progress
            val lastTime = prefs.getLong(OmniTrackPreferenceKeys.moonReaderTimestamp(entry.id), -1L)
            val lastSpine = prefs.getInt(OmniTrackPreferenceKeys.moonReaderSpine(entry.id), -1)
            if (progress.timestamp < lastTime ||
                (progress.timestamp == lastTime && progress.spineChapterIndex < lastSpine)) {
                AppLogger.info("[MoonReaderSync] entry=${entry.id} skipped reason=older_watermark timestamp=${progress.timestamp} spine=${progress.spineChapterIndex} savedTimestamp=$lastTime savedSpine=$lastSpine")
                successfulMatches[entry.id] = match
                continue
            }
            val spineOffset = OmniTrackPreferenceKeys.moonReaderSpineOffset(entry.id)
            if (!prefs.contains(spineOffset)) {
                skippedDetails.add("Missing chapter offset for ${entry.title}")
                continue
            }
            val offset = Double.fromBits(prefs.getLong(spineOffset))
            if (!offset.isFinite()) {
                skippedDetails.add("Invalid chapter or offset for ${entry.title}")
                continue
            }
            val chapterValue = BigDecimal.valueOf(offset).add(BigDecimal.valueOf(progress.spineChapterIndex.toLong()))
            if (chapterValue < BigDecimal.ZERO || chapterValue > BigDecimal("99999.99") ||
                chapterValue.stripTrailingZeros().scale() > 2) {
                skippedDetails.add("Invalid chapter or offset for ${entry.title}")
                continue
            }
            val chapter = chapterValue.toDouble()
            successfulMatches[entry.id] = match
            if (progress.timestamp == lastTime && progress.spineChapterIndex == lastSpine &&
                chapter <= entry.currentUnit) {
                AppLogger.info("[MoonReaderSync] entry=${entry.id} skipped reason=already_up_to_date")
            } else {
                if (chapter <= entry.currentUnit) {
                    AppLogger.info("[MoonReaderSync] entry=${entry.id} skipped reason=progress_not_higher; watermark will advance")
                } else if (progress.timestamp == lastTime && progress.spineChapterIndex == lastSpine) {
                    AppLogger.info("[MoonReaderSync] entry=${entry.id} rechecking unchanged watermark against local progress")
                }
                progressUpdates[entry.id] = chapter
            }
          } catch (e: CancellationException) {
              throw e
          } catch (e: MoonReaderFolderAccessException) {
              throw e
          } catch (e: Exception) {
              AppLogger.error("[MoonReaderSync] Could not sync linked entry", e, secrets = listOf(match.entry.title))
              errors.add("${match.entry.title}: ${e.message ?: "sync failed"}")
          }
        }

        AppLogger.info("[MoonReaderSync] evaluate=${SystemClock.elapsedRealtime() - matchStartedAt}ms updates=${progressUpdates.size}")
        val persistenceStartedAt = SystemClock.elapsedRealtime()
        var updatedIds: Set<String>
        try {
            updatedIds = repository.updateMoonReaderChaptersIfHigher(progressUpdates)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.error("[MoonReaderSync] Batch progress update failed; retrying individually", e)
            updatedIds = emptySet()
            for ((entryId, chapter) in progressUpdates) {
                try {
                    if (repository.updateMoonReaderChapterIfHigher(entryId, chapter)) {
                        updatedIds = updatedIds + entryId
                    }
                } catch (itemError: CancellationException) {
                    throw itemError
                } catch (itemError: Exception) {
                    val title = scan.matches.first { it.entry.id == entryId }.entry.title
                    successfulMatches.remove(entryId)
                    AppLogger.error("[MoonReaderSync] Could not sync linked entry", itemError, secrets = listOf(title))
                    errors.add("$title: ${itemError.message ?: "sync failed"}")
                }
            }
        }

        AppLogger.info("[MoonReaderSync] repository=${SystemClock.elapsedRealtime() - persistenceStartedAt}ms")
        val stateStartedAt = SystemClock.elapsedRealtime()
        val editor = prefs.edit()
        for ((entryId, match) in successfulMatches) {
            val progress = match.progress
            editor.putString(OmniTrackPreferenceKeys.moonReaderFileUri(entryId), requireNotNull(progress.fileUri).toString())
                .putString(OmniTrackPreferenceKeys.moonReaderFileName(entryId), requireNotNull(progress.fileName))
            if (entryId in progressUpdates) {
                editor.putLong(OmniTrackPreferenceKeys.moonReaderTimestamp(entryId), progress.timestamp)
                    .putInt(OmniTrackPreferenceKeys.moonReaderSpine(entryId), progress.spineChapterIndex)
            }
        }
        var stateSaved = true
        try {
            if (successfulMatches.isNotEmpty()) {
                check(editor.commit()) { "Could not save Moon+ Reader sync state" }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            stateSaved = false
            AppLogger.error("[MoonReaderSync] Could not save Moon+ Reader sync state", e)
            errors.addAll(successfulMatches.values.map { "${it.entry.title}: could not save sync state" })
        }
        AppLogger.info("[MoonReaderSync] state=${SystemClock.elapsedRealtime() - stateStartedAt}ms updated=${updatedIds.size}")
        val updates = updatedIds.size
        if (stateSaved) {
            for (entryId in updatedIds) {
                val match = successfulMatches[entryId] ?: continue
                val chapter = progressUpdates.getValue(entryId)
                val formatted = if (chapter % 1.0 == 0.0) chapter.toLong().toString() else chapter.toString()
                notify("Moon+ Reader: updated ${match.entry.title} to Ch. $formatted")
            }
        }
        if (scan.hasProblems) skippedDetails.add(scan.message)
        val skipped = skippedDetails.size - (if (scan.hasProblems) 1 else 0) + scan.skipped
        val errorCount = errors.size + scan.errors
        val details = skippedDetails + errors
        val logSecrets = entries.map { it.title } + links.values.flatMap { listOf(it.uri, it.name) } + folder
        skippedDetails.filter { it != scan.message }
            .forEach { AppLogger.warn("[MoonReaderSync] skipped: $it", secrets = logSecrets) }
        MoonReaderSyncResult(
            updates, skipped, errorCount, details,
            filesScanned = scan.filesScanned,
            filesSkipped = scan.filesSkipped,
            filesMatched = scan.matches.size,
            unmatchedItems = scan.unmatchedDetails,
            reviewItems = scan.reviewDetails
        )
    }

    companion object {
        private val syncFlight = SyncSingleFlight<MoonReaderSyncResult>()

        fun isChapterUnit(unit: String): Boolean =
            unit.trim().equals("chapter", ignoreCase = true) ||
                unit.trim().equals("chapters", ignoreCase = true)
    }
}
