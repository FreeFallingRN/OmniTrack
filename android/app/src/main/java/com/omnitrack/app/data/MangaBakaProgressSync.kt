package com.omnitrack.app.data

import android.os.SystemClock
import com.omnitrack.app.domain.model.MediaType
import com.omnitrack.app.domain.model.UserStatus
import com.omnitrack.app.domain.repository.SeriesRepository
import java.math.BigDecimal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class MangaBakaSyncResult(
    val titles: List<MangaBakaTitle>,
    val updated: Int,
    val skipped: List<String>,
    val errors: List<String>
)

class MangaBakaProgressSync(
    private val preferences: MangaBakaPreferences,
    private val service: MangaBakaService,
    private val repository: SeriesRepository
) {
    suspend fun syncMangaBakaProgress(): MangaBakaSyncResult = withContext(Dispatchers.IO) {
        try {
            syncFlight.run { syncMangaBakaProgressLocked() }.also { result ->
                AppLogger.info("[MangaBakaSync] Sync completed: ${result.updated} updated, ${result.skipped.size} skipped, ${result.errors.size} errors")
                if (result.errors.isNotEmpty()) AppLogger.error("[MangaBakaSync] Sync reported ${result.errors.size} errors")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.error("[MangaBakaSync] Sync failed (${e.javaClass.simpleName})")
            throw e
        }
    }

    private suspend fun syncMangaBakaProgressLocked(): MangaBakaSyncResult {
        val lockStartedAt = SystemClock.elapsedRealtime()
        return withLinkLock {
            AppLogger.info("[MangaBakaSync] link_lock_wait=${SystemClock.elapsedRealtime() - lockStartedAt}ms")
            val credentials = preferences.read()
            check(credentials.accessToken.isNotBlank() && credentials.userId.isNotBlank()) {
                "Connect your MangaBaka account first"
            }
            val links = preferences.links(credentials.userId)
            check(links.isNotEmpty()) { "Link a MangaBaka title first" }
            val pendingStartedAt = SystemClock.elapsedRealtime()
            pushPendingLocked(credentials, links)
            val pendingMs = SystemClock.elapsedRealtime() - pendingStartedAt
            val entriesStartedAt = SystemClock.elapsedRealtime()
            val entries = repository.getMediaEntriesStream().first().associateBy { it.id }
            val entriesMs = SystemClock.elapsedRealtime() - entriesStartedAt
            val fetchStartedAt = SystemClock.elapsedRealtime()
            val titles = service.library(credentials)
            val fetchMs = SystemClock.elapsedRealtime() - fetchStartedAt
            check(preferences.read() == credentials && preferences.links(credentials.userId) == links) {
                "MangaBaka account or link changed during sync; try again"
            }
            val matchStartedAt = SystemClock.elapsedRealtime()
            val titlesById = titles.groupBy { it.series.id }
            val linkCounts = links.values.groupingBy { it.entryId }.eachCount()
            val skipped = mutableListOf<String>()
            val errors = mutableListOf<String>()
            var updated = 0
            var repositoryNanos = 0L
            for ((seriesId, link) in links) {
                val entry = entries[link.entryId]
                val candidates = titlesById[seriesId].orEmpty()
                val issue = when {
                    entry == null -> "Linked entry ${link.entryId} no longer exists"
                    entry.type == MediaType.NOVEL -> "${entry.title}: novel progress is not synced from MangaBaka"
                    entry.type != MediaType.COMIC -> "${entry.title}: MangaBaka progress requires a comic"
                    !entry.unitName.trim().equals("chapter", true) &&
                        !entry.unitName.trim().equals("chapters", true) -> "${entry.title} no longer tracks chapters"
                    candidates.size != 1 -> "MangaBaka #$seriesId is missing or duplicated in the library"
                    candidates.single().entry.seriesId != seriesId -> "MangaBaka #$seriesId has a mismatched series ID"
                    candidates.single().series.type == "novel" -> "${entry.title}: MangaBaka title is a novel"
                    candidates.single().series.type !in setOf("manga", "manhwa", "manhua", "oel", "other") ->
                        "${entry.title}: unsupported MangaBaka media type"
                    linkCounts.getValue(link.entryId) > 1 ->
                        "${entry.title}: multiple MangaBaka links point to this entry"
                    else -> null
                }
                if (issue != null) {
                    skipped.add(issue)
                    continue
                }
                val current = checkNotNull(entry)
                val title = candidates.single()
                val progress = title.entry.progress
                if (progress == null) {
                    skipped.add("${current.title}: MangaBaka progress is unavailable")
                    continue
                }
                if (!progress.isFinite() || progress < 0.0 || !link.offset.isFinite()) {
                    skipped.add("${current.title}: invalid chapter or offset")
                    continue
                }
                val chapter = BigDecimal.valueOf(progress).add(BigDecimal.valueOf(link.offset))
                val total = title.series.totalChapters
                if (chapter < BigDecimal.ZERO || chapter > BigDecimal("99999.99") ||
                    chapter.stripTrailingZeros().scale() > 2 ||
                    (total != null && (!total.isFinite() || total <= 0.0))
                ) {
                    skipped.add("${current.title}: invalid chapter, offset, or chapter total")
                    continue
                }
                try {
                    val persistenceStartedAt = SystemClock.elapsedRealtimeNanos()
                    val changed = try {
                        repository.updateMangaBakaChapterIfHigher(
                            current.id, chapter.toDouble(), total != null && progress >= total,
                            title.series.status, linkKey = "${credentials.userId}:$seriesId"
                        )
                    } finally {
                        repositoryNanos += SystemClock.elapsedRealtimeNanos() - persistenceStartedAt
                    }
                    if (changed) updated++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLogger.error("[MangaBakaSync] Could not sync ${current.title}", e, listOf(credentials.accessToken))
                    errors.add("${current.title}: ${e.message ?: "sync failed"}")
                }
            }
            AppLogger.info(
                "[MangaBakaSync] pending=${pendingMs}ms entries=${entriesMs}ms fetch=${fetchMs}ms " +
                    "match_apply=${SystemClock.elapsedRealtime() - matchStartedAt}ms repository_in_match=${repositoryNanos / 1_000_000}ms " +
                    "links=${links.size} titles=${titles.size}"
            )
            MangaBakaSyncResult(titles, updated, skipped, errors)
        }
    }

    suspend fun pushPendingStatuses() = withContext(Dispatchers.IO) {
        withLinkLock {
            val credentials = preferences.read()
            if (credentials.userId.isNotBlank()) {
                pushPendingLocked(credentials, preferences.links(credentials.userId))
            }
        }
    }

    private suspend fun pushPendingLocked(credentials: MangaBakaCredentials, links: Map<Long, MangaBakaLink>) {
        val pending = repository.resolvePendingTrackerStatuses("mangabaka", links.entries.groupBy(
            { it.value.entryId }, { "${credentials.userId}:${it.key}" }
        ))
        for ((seriesId, link) in links) {
            val key = "${credentials.userId}:$seriesId"
            if ((link.entryId to key) !in pending) continue
            while (true) {
                val value = repository.pendingTrackerStatus(link.entryId, "mangabaka_status", key) ?: break
                val status = UserStatus.entries.firstOrNull { it.value == value }
                    ?: error("Invalid pending MangaBaka status: $value")
                AppLogger.debug("[MangaBakaSync] Pushing pending status for series $seriesId")
                service.updateStatus(credentials, seriesId, status)
                repository.clearPendingTrackerStatus(link.entryId, "mangabaka_status", key, value)
            }
        }
    }

    companion object {
        private val mutex = Mutex()
        private val syncFlight = SyncSingleFlight<MangaBakaSyncResult>()

        suspend fun <T> withLinkLock(block: suspend () -> T): T = mutex.withLock { block() }
    }
}
