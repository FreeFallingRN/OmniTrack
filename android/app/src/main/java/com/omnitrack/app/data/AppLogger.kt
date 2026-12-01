package com.omnitrack.app.data

import android.content.Context
import android.os.Process
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Log
import com.omnitrack.app.BuildConfig
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.util.ArrayDeque
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.system.exitProcess
import kotlinx.coroutines.ThreadContextElement
import kotlinx.coroutines.withContext

enum class AppLogLevel {
    DEBUG, INFO, WARN, ERROR, FATAL
}

class SeriesSaveTiming internal constructor(internal val startedAtMs: Long) {
    private val steps = mutableListOf<Pair<String, Long>>()
    private var finished = false
    private var failed = false

    @Synchronized
    internal fun record(stage: String, durationMs: Long) {
        if (!finished) steps.add(stage to durationMs)
    }

    @Synchronized
    internal fun markFailed() {
        failed = true
    }

    @Synchronized
    internal fun finish(label: String, failed: Boolean = false) {
        if (finished) return
        finished = true
        val logDetails = failed || this.failed
        val totalMs = SystemClock.elapsedRealtime() - startedAtMs
        val phaseSteps = steps.filterNot { (stage, _) ->
            stage in setOf(
                "library mutation including lock wait", "create entry", "update entry",
                "create series", "update series"
            )
        }
        val phases = phaseSteps.groupBy { (stage, _) -> seriesSavePhase(stage) }
            .mapValues { (_, timings) -> timings.maxOf { it.second } }
        val summary = phases.entries.joinToString(" ") { (phase, duration) -> "$phase=${duration}ms" }
        AppLogger.info("[SeriesSave] $label total=${totalMs}ms${if (summary.isBlank()) "" else " $summary"}")
        if (logDetails || totalMs > 1000) {
            steps.forEach { (stage, duration) ->
                AppLogger.debug("[SeriesSave] $label $stage: ${duration} ms")
            }
        }
    }
}

private fun seriesSavePhase(stage: String): String = when {
    stage.startsWith("refresh") || stage.contains("refresh") || stage.contains("reload") -> "refresh"
    stage.startsWith("editor") || stage.startsWith("series form") ||
        stage == "resolve and validate entry targets" -> "edit"
    stage.contains("author") || stage.contains("creator") || stage.contains("platform") ||
        stage.contains("validate") -> "setup"
    stage.startsWith("create") || stage.startsWith("update") || stage.contains("mutation") ||
        stage.contains("entry") || stage.contains("status") ||
        stage.contains("progress") || stage.contains("Room") || stage.contains("Supabase") -> "write"
    else -> "followup"
}

private val activeSeriesSaveTiming = ThreadLocal<SeriesSaveTiming?>()

internal fun <T> withSeriesSaveTiming(timing: SeriesSaveTiming, block: () -> T): T {
    val previous = activeSeriesSaveTiming.get()
    activeSeriesSaveTiming.set(timing)
    var succeeded = false
    return try {
        val result = block()
        succeeded = true
        result
    } finally {
        if (previous == null) activeSeriesSaveTiming.remove() else activeSeriesSaveTiming.set(previous)
        if (!succeeded) {
            timing.markFailed()
            timing.finish("save", failed = true)
        }
    }
}

private class SeriesSaveTimingElement(
    private val timing: SeriesSaveTiming
) : ThreadContextElement<SeriesSaveTiming?>, AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<SeriesSaveTimingElement>

    override fun updateThreadContext(context: CoroutineContext): SeriesSaveTiming? {
        val previous = activeSeriesSaveTiming.get()
        activeSeriesSaveTiming.set(timing)
        return previous
    }

    override fun restoreThreadContext(context: CoroutineContext, oldState: SeriesSaveTiming?) {
        if (oldState == null) activeSeriesSaveTiming.remove() else activeSeriesSaveTiming.set(oldState)
    }
}

internal suspend fun <T> withSeriesSaveLogging(
    label: String,
    timing: SeriesSaveTiming,
    block: suspend () -> T
): T = withContext(SeriesSaveTimingElement(timing)) {
    var succeeded = false
    try {
        val result = block()
        succeeded = true
        result
    } finally {
        timing.finish(label, failed = !succeeded)
    }
}

@PublishedApi
internal fun recordSeriesSaveStep(stage: String, durationMs: Long) {
    activeSeriesSaveTiming.get()?.record(stage, durationMs)
}

fun logSeriesSaveElapsed(stage: String, startedAtMs: Long, enabled: Boolean = true) {
    if (enabled) recordSeriesSaveStep(stage, SystemClock.elapsedRealtime() - startedAtMs)
}

inline fun <T> logSeriesSaveTime(stage: String, enabled: Boolean = true, block: () -> T): T {
    if (!enabled) return block()
    val started = SystemClock.elapsedRealtime()
    try {
        return block()
    } finally {
        recordSeriesSaveStep(stage, SystemClock.elapsedRealtime() - started)
    }
}

object AppLogger {
    private const val TAG = "OmniTrack"
    private const val MAX_BUFFER_BYTES = 1024 * 1024
    private const val MAX_ENTRY_CHARS = 8192
    private val lock = Any()
    private val entries = ArrayDeque<ByteArray>()
    private var bufferBytes = 0
    private lateinit var preferences: OmniTrackPreferences
    private lateinit var fatalFile: AtomicFile
    private var initialized = false

    fun initialize(context: Context) {
        synchronized(lock) {
            if (initialized) return
            preferences = OmniTrackPreferences(context.applicationContext)
            fatalFile = AtomicFile(File(context.noBackupFilesDir, "app-fatal.log"))
            val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                try {
                    fatal(crashTrace(throwable))
                } catch (_: Throwable) {
                    Log.e(TAG, "Could not persist fatal logs")
                    try {
                        flush()
                    } catch (_: Throwable) {
                        Log.e(TAG, "Could not flush buffered logs")
                    }
                } finally {
                    if (previousHandler != null) {
                        previousHandler.uncaughtException(thread, throwable)
                    } else {
                        Process.killProcess(Process.myPid())
                        exitProcess(10)
                    }
                }
            }
            initialized = true
        }
    }

    fun debug(message: String, throwable: Throwable? = null, secrets: Collection<String> = emptyList()) =
        log(AppLogLevel.DEBUG, message, throwable, secrets)

    fun info(message: String, throwable: Throwable? = null, secrets: Collection<String> = emptyList()) =
        log(AppLogLevel.INFO, message, throwable, secrets)

    fun warn(message: String, throwable: Throwable? = null, secrets: Collection<String> = emptyList()) =
        log(AppLogLevel.WARN, message, throwable, secrets)

    fun error(message: String, throwable: Throwable? = null, secrets: Collection<String> = emptyList()) =
        log(AppLogLevel.ERROR, message, throwable, secrets)

    fun fatal(message: String, throwable: Throwable? = null, secrets: Collection<String> = emptyList()) {
        log(AppLogLevel.FATAL, message, throwable, secrets)
        try {
            flush()
        } catch (_: IOException) {
            Log.e(TAG, "Could not persist fatal logs")
        }
        LokiLogPush.flushFatal()
    }

    fun snapshot(): String = synchronized(lock) {
        entries.joinToString(separator = "") { it.toString(Charsets.UTF_8) }
    }

    @Throws(IOException::class)
    fun fatalSnapshot(): String? = synchronized(lock) {
        check(initialized) { "AppLogger has not been initialized" }
        try {
            fatalFile.openRead().bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: FileNotFoundException) {
            if (fatalFile.baseFile.exists() || File("${fatalFile.baseFile.path}.bak").exists()) throw e
            null
        }
    }

    private fun crashTrace(throwable: Throwable): String {
        val seen = java.util.Collections.newSetFromMap(
            java.util.IdentityHashMap<Throwable, Boolean>()
        )
        val result = StringBuilder("Uncaught exception")
        var current: Throwable? = throwable
        while (current != null && seen.size < 16 && seen.add(current)) {
            result.append("\n").append(current.javaClass.name)
            current.message?.let { result.append(": ").append(it) }
            current.stackTrace.take(256).forEach { result.append("\n  at ").append(it) }
            current = current.cause
        }
        return result.toString()
    }

    @Throws(IOException::class)
    fun flush() {
        synchronized(lock) {
            check(initialized) { "AppLogger has not been initialized" }
            val stream = fatalFile.startWrite()
            try {
                entries.forEach { stream.write(it) }
                fatalFile.finishWrite(stream)
            } catch (e: IOException) {
                fatalFile.failWrite(stream)
                throw e
            }
        }
    }

    private fun log(level: AppLogLevel, message: String, throwable: Throwable?, secrets: Collection<String>) {
        val stackTrace = throwable?.let {
            StringWriter().also { writer -> it.printStackTrace(PrintWriter(writer)) }.toString()
        }
        val text = LogRedaction.redact(
            listOfNotNull(message, stackTrace).joinToString("\n"),
            secrets + listOfNotNull(BuildConfig.SUPABASE_ANON_KEY, LokiLogPush.secret())
        ).take(MAX_ENTRY_CHARS)
        val timestamp = Instant.now()
        val line = "$timestamp ${level.name} $text\n"
        val bytes = line.toByteArray(Charsets.UTF_8)
        synchronized(lock) {
            check(initialized) { "AppLogger has not been initialized" }
            while (bufferBytes + bytes.size > MAX_BUFFER_BYTES) {
                bufferBytes -= entries.removeFirst().size
            }
            entries.addLast(bytes)
            bufferBytes += bytes.size
            LokiLogPush.append(timestamp, level, line)
            if (preferences.isLiveLoggingActive()) {
                val priority = when (level) {
                    AppLogLevel.DEBUG -> Log.DEBUG
                    AppLogLevel.INFO -> Log.INFO
                    AppLogLevel.WARN -> Log.WARN
                    AppLogLevel.ERROR -> Log.ERROR
                    AppLogLevel.FATAL -> Log.ASSERT
                }
                Log.println(priority, TAG, text)
            }
        }
    }
}
