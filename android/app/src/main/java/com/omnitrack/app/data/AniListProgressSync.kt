package com.omnitrack.app.data

import android.os.SystemClock
import com.omnitrack.app.domain.model.MediaType
import com.omnitrack.app.domain.model.UserStatus
import com.omnitrack.app.domain.repository.SeriesRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class AniListSyncResult(
    val titles: List<AniListLibraryEntry>,
    val updated: Int,
    val skipped: List<String>,
    val errors: List<String>
)

class AniListProgressSync(
    private val credentialsStore: AniListPreferences,
    private val preferences: OmniTrackPreferences,
    private val service: AniListService,
    private val repository: SeriesRepository
) {
    suspend fun sync(): AniListSyncResult = withContext(Dispatchers.IO) {
        try {
            syncFlight.run { syncLocked() }.also { result ->
                AppLogger.info("[AniListSync] Sync completed: ${result.updated} updated, ${result.skipped.size} skipped, ${result.errors.size} errors")
                if (result.skipped.isNotEmpty()) AppLogger.warn("[AniListSync] Skipped: ${result.skipped.joinToString("; ")}")
                if (result.errors.isNotEmpty()) AppLogger.error("[AniListSync] Sync reported ${result.errors.size} errors")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.error("[AniListSync] Sync failed (${e.javaClass.simpleName})")
            throw e
        }
    }

    private suspend fun syncLocked(): AniListSyncResult {
        val lockStartedAt = SystemClock.elapsedRealtime()
        return withLinkLock {
            AppLogger.info("[AniListSync] link_lock_wait=${SystemClock.elapsedRealtime() - lockStartedAt}ms")
            val credentials = credentialsStore.read()
            check(credentials.accessToken.isNotBlank() && credentials.userId > 0) { "Connect AniList first" }
            val links = preferences.aniListLinks(credentials.userId)
            check(links.isNotEmpty()) { "Link an AniList title first" }
            val pendingStartedAt = SystemClock.elapsedRealtime()
            pushPendingLocked(credentials, links)
            val pendingMs = SystemClock.elapsedRealtime() - pendingStartedAt
            val entriesStartedAt = SystemClock.elapsedRealtime()
            val entries = repository.getMediaEntriesStream().first().associateBy { it.id }
            val entriesMs = SystemClock.elapsedRealtime() - entriesStartedAt
            val fetchStartedAt = SystemClock.elapsedRealtime()
            val titles = service.library(credentials)
            val fetchMs = SystemClock.elapsedRealtime() - fetchStartedAt
            check(credentialsStore.read() == credentials &&
                preferences.aniListLinks(credentials.userId) == links) {
                "AniList account or link changed during sync; try again"
            }
            val matchStartedAt = SystemClock.elapsedRealtime()
            val remote = titles.groupBy { it.mediaId }
            val linkCounts = links.values.groupingBy { it.entryId }.eachCount()
            val watermarks = links.toMutableMap()
            val skipped = mutableListOf<String>()
            val errors = mutableListOf<String>()
            var updated = 0
            var repositoryNanos = 0L
            var stateNanos = 0L
            suspend fun <T> measurePersistence(action: suspend () -> T): T {
                val startedAt = SystemClock.elapsedRealtimeNanos()
                try {
                    return action()
                } finally {
                    repositoryNanos += SystemClock.elapsedRealtimeNanos() - startedAt
                }
            }
            var cancellation: CancellationException? = null
            try {
                for ((mediaId, link) in links) {
                    val entry = entries[link.entryId]
                    val candidates = remote[mediaId].orEmpty()
                    val issue = when {
                        entry == null -> "Linked entry ${link.entryId} no longer exists"
                        entry.type != MediaType.ANIME -> "${entry.title}: AniList requires an anime entry"
                        !entry.unitName.trim().equals("episode", true) &&
                            !entry.unitName.trim().equals("episodes", true) -> "${entry.title} no longer tracks episodes"
                        linkCounts.getValue(link.entryId) > 1 -> "${entry.title} has multiple AniList links"
                        candidates.size != 1 -> "AniList #$mediaId is missing or duplicated in the library"
                        else -> null
                    }
                    if (issue != null) {
                        skipped.add(issue)
                        continue
                    }
                    try {
                        val title = candidates.single()
                        val urlChanged = try {
                            measurePersistence { repository.updateAniListUrl(link.entryId, title.sourceUrl, retryPending = false) }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            AppLogger.error("[AniListSync] Could not sync AniList URL", e, listOf(credentials.accessToken))
                            errors.add("${entry?.title}: ${e.message ?: "URL sync failed"}")
                            false
                        }
                        val metadataChanged = try {
                            measurePersistence {
                                repository.updateAniListMetadata(
                                    link.entryId, title.media.coverImage?.large, title.media.episodes,
                                    retryPending = false
                                )
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            AppLogger.error("[AniListSync] Could not sync AniList metadata", e, listOf(credentials.accessToken))
                            errors.add("${entry?.title}: ${e.message ?: "metadata sync failed"}")
                            false
                        }
                        val progress = title.progress
                        if (progress == null) {
                            if (urlChanged || metadataChanged) updated++
                            skipped.add("${entry?.title}: AniList progress is unavailable")
                            continue
                        }
                        val progressChanged = measurePersistence {
                            repository.updateAniListEpisodeIfHigher(
                                link.entryId, progress.toDouble(), link.initialSync, title.status,
                                linkKey = "${credentials.userId}:$mediaId"
                            )
                        }
                        if (urlChanged || metadataChanged || progressChanged) {
                            updated++
                        }
                        watermarks[mediaId] = link.copy(
                            initialSync = false, mediaListId = title.id, lastProgress = title.progress,
                            lastUpdatedAt = title.updatedAt
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        AppLogger.error("[AniListSync] Could not sync AniList entry", e, listOf(credentials.accessToken))
                        errors.add("${entry?.title}: ${e.message ?: "sync failed"}")
                    }
                }
                try {
                    measurePersistence { repository.retryPendingLibraryMutations() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLogger.error("[AniListSync] Could not sync pending library changes", e, listOf(credentials.accessToken))
                    errors.add(e.message ?: "Pending library sync failed")
                }
            } catch (e: CancellationException) {
                cancellation = e
                throw e
            } finally {
                if (watermarks != links) {
                    val stateStartedAt = SystemClock.elapsedRealtimeNanos()
                    try {
                        preferences.saveAniListLinks(credentials.userId, watermarks)
                    } catch (e: Exception) {
                        if (cancellation == null) throw e
                        AppLogger.error("[AniListSync] Could not save watermarks during cancellation", e, listOf(credentials.accessToken))
                    } finally {
                        stateNanos += SystemClock.elapsedRealtimeNanos() - stateStartedAt
                    }
                }
            }
            AppLogger.info(
                "[AniListSync] pending=${pendingMs}ms entries=${entriesMs}ms fetch=${fetchMs}ms " +
                    "match_apply=${SystemClock.elapsedRealtime() - matchStartedAt}ms repository_in_match=${repositoryNanos / 1_000_000}ms " +
                    "state_in_match=${stateNanos / 1_000_000}ms links=${links.size} titles=${titles.size}"
            )
            AniListSyncResult(titles, updated, skipped, errors)
        }
    }

    suspend fun pushPendingStatuses() = withContext(Dispatchers.IO) {
        withLinkLock {
            val credentials = credentialsStore.read()
            if (credentials.userId > 0) {
                pushPendingLocked(credentials, preferences.aniListLinks(credentials.userId))
            }
        }
    }

    private suspend fun pushPendingLocked(credentials: AniListCredentials, links: Map<Int, AniListLink>) {
        val pending = repository.resolvePendingTrackerStatuses("anilist", links.entries.groupBy(
            { it.value.entryId }, { "${credentials.userId}:${it.key}" }
        ))
        for ((mediaId, link) in links) {
            val key = "${credentials.userId}:$mediaId"
            if ((link.entryId to key) !in pending) continue
            while (true) {
                val value = repository.pendingTrackerStatus(link.entryId, "anilist_status", key) ?: break
                val status = UserStatus.entries.firstOrNull { it.value == value }
                    ?: error("Invalid pending AniList status: $value")
                AppLogger.debug("[AniListSync] Pushing pending status for media $mediaId")
                service.updateStatus(credentials, mediaId, status)
                repository.clearPendingTrackerStatus(link.entryId, "anilist_status", key, value)
            }
        }
    }

    companion object {
        private val mutex = Mutex()
        private val syncFlight = SyncSingleFlight<AniListSyncResult>()
        suspend fun <T> withLinkLock(block: suspend () -> T): T = mutex.withLock { block() }
    }
}
