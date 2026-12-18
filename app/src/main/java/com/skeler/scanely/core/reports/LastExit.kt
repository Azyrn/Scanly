package com.skeler.scanely.core.reports

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import java.io.IOException

private const val TAG = "LastExit"
private const val KEY_SEEN = "exit_seen"

/** ApplicationExitInfo's fields, copied inside the API 30 check so nothing else touches the class. */
internal data class LastExit(val reason: Int, val status: Int, val timestamp: Long, val frames: List<String>) {
    /** Scanly's own code when it is on the stack, so one cause stays one line in the daily counts. */
    val where: String?
        get() = (frames.firstOrNull { it.startsWith("com.skeler.") } ?: frames.firstOrNull())?.substringBefore(':')

    companion object {
        /** The newest exit Android recorded since the last launch looked, or null. */
        fun read(context: Context, prefs: SharedPreferences): LastExit? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
            return try {
                val seen = prefs.getLong(KEY_SEEN, 0L)
                val manager = context.getSystemService(ActivityManager::class.java)
                val newest = manager.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull()
                // Marked even when there is no exit yet, or the first one after an install is taken for an
                // old one and never reported.
                prefs.edit { putLong(KEY_SEEN, newest?.timestamp ?: maxOf(seen, 1L)) }
                newest?.takeIf { seen != 0L && it.timestamp > seen }
                    ?.let { LastExit(it.reason, it.status, it.timestamp, framesOf(it)) }
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                Log.w(TAG, "Exit reasons unreadable: ${e.javaClass.simpleName}")
                null
            }
        }

        @RequiresApi(Build.VERSION_CODES.R)
        private fun framesOf(exit: ApplicationExitInfo): List<String> = try {
            when (exit.reason) {
                ApplicationExitInfo.REASON_ANR ->
                    exit.traceInputStream?.bufferedReader()?.useLines(ExitTrace::anrFrames)
                ApplicationExitInfo.REASON_CRASH_NATIVE ->
                    exit.traceInputStream?.use { ExitTrace.tombstoneFrames(it.readBytes()) }
                else -> null
            }.orEmpty()
        } catch (e: IOException) {
            Log.w(TAG, "Exit trace unreadable: ${e.javaClass.simpleName}")
            emptyList()
        }
    }
}
