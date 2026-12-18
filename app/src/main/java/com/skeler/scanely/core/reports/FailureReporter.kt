package com.skeler.scanely.core.reports

import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.content.edit
import com.skeler.scanely.BuildConfig
import com.skeler.scanely.core.network.AppReportDto
import com.skeler.scanely.core.network.ScanlyPublicApi
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "FailureReporter"

/**
 * Crash and conversion-failure reports for the alert chat (Worker `/v1/reports`).
 *
 * Reports carry the device model and code locations; JVM crashes also a screen name and a fixed
 * diagnostic message when recognized. Never include arbitrary exception text, route arguments or
 * file names.
 *
 * Settings > Help improve Scanly turns all of it off: nothing is written or sent, and what was
 * waiting to be sent is deleted.
 *
 * Every report is written to disk first and sent from there, so one made offline, or by a crash
 * that kills the process, goes out on the next launch. Native crashes and ANRs are not seen by the
 * JVM handler; Android records them, and they are read back on the next launch (API 30+). A
 * conversion that was running when the process died leaves its marker behind, so it is reported
 * as that conversion failing.
 */
@Singleton
class FailureReporter internal constructor(
    private val context: Context,
    private val api: ScanlyPublicApi,
    private val scope: CoroutineScope
) {
    @Inject
    constructor(@ApplicationContext context: Context, api: ScanlyPublicApi) :
        this(context, api, CoroutineScope(SupervisorJob() + Dispatchers.IO))

    @Volatile private var screen = "Startup"

    fun onScreenChanged(route: String?) {
        screen = screenName(route)
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val dir get() = File(context.filesDir, "reports").apply { mkdirs() }
    private val inflight get() = File(dir, INFLIGHT)
    private val prefs get() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val sending = Mutex()

    // SharedPreferences, not the app's DataStore: the crash handler must read it without suspending.
    private val _enabled by lazy { MutableStateFlow(prefs.getBoolean(KEY_ENABLED, true)) }
    val enabled: StateFlow<Boolean> get() = _enabled

    fun setEnabled(enabled: Boolean) {
        _enabled.value = enabled
        prefs.edit { putBoolean(KEY_ENABLED, enabled) }
        if (!enabled) {
            scope.launch {
                inflight.delete()
                sending.withLock { pending().forEach(File::delete) }
            }
        }
    }

    /** From Application.onCreate: the crash handler first, then whatever the last run left. */
    fun install() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val marker = readInflight()
                val cause = rootCause(error)
                write(
                    report(
                        kind = if (marker != null) KIND_CONVERSION else KIND_CRASH,
                        direction = marker?.tool,
                        error = rootType(cause),
                        where = appFrame(error) ?: topFrames(cause).firstOrNull()?.substringBefore(':'),
                        durationMs = marker?.let { SystemClock.elapsedRealtime() - it.startedElapsed }
                            ?.takeIf { it >= 0 },
                        pages = marker?.pages
                    ).copy(
                        message = diagnosticMessage(cause),
                        frames = topFrames(cause),
                        screen = screen
                    )
                )
                inflight.delete()
            } catch (@Suppress("TooGenericExceptionCaught") e: Throwable) {
                Log.w(TAG, "Crash report not written: ${e.javaClass.simpleName}")
            }
            previous?.uncaughtException(thread, error)
        }
        scope.launch {
            collectLastRun()
            flush()
        }
    }

    /** Written before a conversion runs, so a process death during it is reported as that conversion. */
    fun conversionStarted(tool: String, pages: Int?) {
        if (!enabled.value) return
        runCatching {
            val marker = Inflight(tool, pages, System.currentTimeMillis(), SystemClock.elapsedRealtime())
            inflight.writeText(json.encodeToString(Inflight.serializer(), marker))
        }
    }

    fun conversionEnded() {
        inflight.delete()
    }

    /** A conversion that failed with a message on screen: [error] is the failure's name. */
    fun conversionFailed(tool: String, error: String, durationMs: Long, pages: Int?, where: String? = null) {
        scope.launch {
            write(report(KIND_CONVERSION, tool, error, where, durationMs, pages))
            flush()
        }
    }

    private fun collectLastRun() {
        val marker = readInflight()
        val exit = LastExit.read(context, prefs)
        if (!enabled.value) {
            // The exit is marked as seen, so turning reports on later does not send this one.
            inflight.delete()
            return
        }
        when {
            marker != null -> {
                write(diedDuring(marker, exit?.takeIf { it.timestamp >= marker.startedWall }))
                inflight.delete()
            }
            exit?.reason == ApplicationExitInfo.REASON_CRASH_NATIVE ->
                write(diedIdle(KIND_NATIVE, "signal_${exit.status}", exit))
            exit?.reason == ApplicationExitInfo.REASON_ANR -> write(diedIdle(KIND_ANR, "ANR", exit))
        }
    }

    private fun diedIdle(kind: String, error: String, exit: LastExit): AppReportDto =
        report(kind, null, error, exit.where, null, null).copy(frames = exit.frames)

    /** A conversion the process died in, with how it died when Android recorded it. */
    private fun diedDuring(marker: Inflight, died: LastExit?): AppReportDto = report(
        kind = KIND_CONVERSION,
        direction = marker.tool,
        error = when (died?.reason) {
            null -> "ProcessDied"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "NativeCrash"
            ApplicationExitInfo.REASON_ANR -> "ANR"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "LowMemoryKill"
            else -> "ProcessDied_${died.reason}"
        },
        where = died?.where,
        durationMs = died?.let { it.timestamp - marker.startedWall }?.takeIf { it >= 0 },
        pages = marker.pages
    ).copy(frames = died?.frames.orEmpty())

    private fun pending(): List<File> =
        dir.listFiles { file -> file.name.startsWith(PENDING) }?.sortedBy { it.name }.orEmpty()

    /** One at a time, or a failure reported while the launch is still sending goes out twice. */
    private suspend fun flush(): Unit = sending.withLock {
        for (file in pending()) {
            if (!enabled.value) return
            val report = runCatching { json.decodeFromString(AppReportDto.serializer(), file.readText()) }.getOrNull()
            if (report == null) {
                file.delete()
                continue
            }
            try {
                // A non-2xx (an older server without the route, an outage) keeps it for the next launch.
                if (!api.report(report).isSuccessful) return
                file.delete()
            } catch (e: CancellationException) {
                throw e
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                // Offline or the server is down: kept for the next launch.
                Log.w(TAG, "Report not sent yet: ${e.javaClass.simpleName}")
                return
            }
        }
    }

    private fun write(report: AppReportDto) {
        if (!enabled.value) return
        val existing = pending()
        if (existing.size >= MAX_PENDING) return
        File(dir, "$PENDING${System.currentTimeMillis()}-${existing.size}.json")
            .writeText(json.encodeToString(AppReportDto.serializer(), report))
    }

    private fun readInflight(): Inflight? =
        runCatching { json.decodeFromString(Inflight.serializer(), inflight.readText()) }.getOrNull()

    @Suppress("LongParameterList")
    private fun report(
        kind: String,
        direction: String?,
        error: String,
        where: String?,
        durationMs: Long?,
        pages: Int?
    ) = AppReportDto(
        kind = kind,
        direction = direction?.let { safe(it.lowercase(), DIRECTION_CHARS, DIRECTION_MAX) },
        error = safe(error, ERROR_CHARS, ERROR_MAX),
        where = where?.let { safe(it, WHERE_CHARS, WHERE_MAX) },
        durationMs = durationMs,
        pages = pages,
        appVersion = safe(BuildConfig.VERSION_NAME, VERSION_CHARS, VERSION_MAX),
        versionCode = BuildConfig.VERSION_CODE,
        sdk = Build.VERSION.SDK_INT,
        deviceModel = safe(Build.MODEL.orEmpty(), MODEL_CHARS, MODEL_MAX)
    )

    @Serializable
    private data class Inflight(val tool: String, val pages: Int?, val startedWall: Long, val startedElapsed: Long)

    companion object {
        const val KIND_CRASH = "crash"
        const val KIND_NATIVE = "native_crash"
        const val KIND_ANR = "anr"
        const val KIND_CONVERSION = "conversion"
        private const val INFLIGHT = "inflight.json"
        private const val PENDING = "pending-"
        private const val PREFS = "failure_reports"
        private const val KEY_ENABLED = "enabled"
        private const val MAX_PENDING = 20
        private const val DIRECTION_MAX = 40
        private const val ERROR_MAX = 80
        private const val WHERE_MAX = 160
        private const val VERSION_MAX = 32
        private const val MODEL_MAX = 80
        private val MODEL_CHARS = Regex("[^A-Za-z0-9 ._()+-]")
        private val SCREEN_NAME = Regex("[A-Za-z][A-Za-z0-9_]{0,63}")
        private val DIAGNOSTICS = setOf(
            "You cannot access the Navigator's state until the Navigator is attached",
            "No Navigator provided",
            "Can not perform this action after onSaveInstanceState",
            "Already downloading"
        )

        // What the Worker accepts in each field (worker/src/reports.ts); anything else becomes `_`.
        private val DIRECTION_CHARS = Regex("[^a-z0-9_]")
        private val ERROR_CHARS = Regex("[^A-Za-z0-9_.$]")
        private val WHERE_CHARS = Regex("[^A-Za-z0-9_.$<>]")
        private val VERSION_CHARS = Regex("[^0-9A-Za-z.+-]")

        fun safe(value: String, disallowed: Regex, max: Int): String =
            value.replace(disallowed, "_").take(max).ifEmpty { "_" }

        // Only the static part of a typed destination. Arguments may contain private identifiers.
        fun screenName(route: String?): String = route?.substringBefore('/')?.substringBefore('?')
            ?.substringAfterLast('.')?.takeIf(SCREEN_NAME::matches) ?: "Startup"

        fun diagnosticMessage(error: Throwable): String? = error.message?.takeIf { it in DIAGNOSTICS }

        fun topFrames(cause: Throwable): List<String> = cause.stackTrace.take(ExitTrace.FRAME_COUNT).map {
            val name = safe("${it.className}.${it.methodName}", WHERE_CHARS, WHERE_MAX)
            if (it.lineNumber > 0) "$name:${it.lineNumber}" else name
        }

        private fun rootCause(error: Throwable): Throwable {
            var cause = error
            while (cause.cause != null && cause.cause !== cause) cause = cause.cause!!
            return cause
        }

        fun rootType(error: Throwable): String = rootCause(error).javaClass.let {
            it.simpleName.ifEmpty { it.name.substringAfterLast('.') }
        }

        /** The first frame in Scanly's own code, as `Class.method`: where, not what. */
        fun appFrame(error: Throwable): String? =
            error.stackTrace.firstOrNull { it.className.startsWith("com.skeler.") }
                ?.let { "${it.className.substringAfterLast('.')}.${it.methodName}" }
    }
}
