package com.omnitrack.app.worker

import android.content.Context
import android.os.SystemClock
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.omnitrack.app.data.AppLogger
import com.omnitrack.app.data.AniListPreferences
import com.omnitrack.app.data.MangaBakaPreferences
import com.omnitrack.app.data.OmniTrackPreferences
import com.omnitrack.app.data.TrackerSyncCoordinator
import com.omnitrack.app.data.TrackerSyncTrigger
import com.omnitrack.app.data.local.AppDatabase
import com.omnitrack.app.data.repository.SeriesRepositoryImpl
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

class TrackerSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        AppLogger.info("[TrackerSyncWorker] start id=$id attempt=$runAttemptCount")
        return run(applicationContext)
    }

    companion object {
        private const val WORK_NAME = "tracker_periodic_sync"
        private val LEGACY_WORK_NAMES = listOf(
            "moon_reader_periodic_sync",
            "mangabaka_periodic_sync",
            "anilist_periodic_sync"
        )

        fun schedule(context: Context) {
            val manager = WorkManager.getInstance(context)
            LEGACY_WORK_NAMES.forEach { manager.cancelUniqueWork(it) }
            val request = PeriodicWorkRequestBuilder<TrackerSyncWorker>(15, TimeUnit.MINUTES)
                .build()
            val operation = manager.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
            AppLogger.info("[TrackerSyncWorker] schedule requested interval=15min network=not_required policy=UPDATE; Android controls execution time")
            operation.result.addListener({
                try {
                    operation.result.get()
                    AppLogger.info("[TrackerSyncWorker] schedule confirmed")
                } catch (e: Exception) {
                    AppLogger.error("[TrackerSyncWorker] schedule failed", e)
                }
            }, context.mainExecutor)
        }

        internal suspend fun run(context: Context): Result {
            val appContext = context.applicationContext
            val startedAt = SystemClock.elapsedRealtime()
            AppLogger.info("[TrackerSyncWorker] periodic run started")
            return try {
                val database = AppDatabase.getInstance(appContext)
                val repository = SeriesRepositoryImpl(
                    database, database.mediaEntryDao(), database.progressHistoryDao(),
                    MangaBakaPreferences(appContext), OmniTrackPreferences(appContext),
                    AniListPreferences(appContext)
                )
                val summary = TrackerSyncCoordinator(appContext, repository).sync(TrackerSyncTrigger.PERIODIC)
                var pendingFailed = false
                try {
                    repository.retryPendingLibraryMutations()
                    AppLogger.info("[TrackerSyncWorker] pending library mutations checked")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    pendingFailed = true
                    AppLogger.error("[TrackerSyncWorker] pending library mutation retry failed", e)
                }
                val data = workDataOf(
                    "updated" to summary.updated,
                    "skipped" to summary.skipped,
                    "errors" to summary.errors,
                    "details" to summary.toToastMessage().take(2000)
                )
                if (summary.hasIssues) {
                    AppLogger.warn("Periodic tracker sync completed with ${summary.skipped} skipped and ${summary.errors} errors")
                }
                val retry = summary.hasErrors || pendingFailed
                AppLogger.info(
                    "[TrackerSyncWorker] completed sources=${summary.sources.size} updated=${summary.updated} " +
                        "skipped=${summary.skipped} errors=${summary.errors} pendingFailed=$pendingFailed result=${if (retry) "retry" else "success"}"
                )
                if (retry) Result.retry() else Result.success(data)
            } catch (e: CancellationException) {
                AppLogger.warn("[TrackerSyncWorker] cancelled")
                throw e
            } catch (e: Exception) {
                AppLogger.error("Periodic sync failed", e)
                Result.retry()
            } finally {
                AppLogger.info("[TrackerSyncWorker] total=${SystemClock.elapsedRealtime() - startedAt}ms")
            }
        }
    }
}
