package com.skeler.scanely.core.review

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.play.core.ktx.launchReview
import com.google.android.play.core.ktx.requestReview
import com.google.android.play.core.review.ReviewManagerFactory
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

private const val TAG = "ReviewPrompt"
private const val PREFS = "review_prompt"
private const val KEY_SAVE_DAYS = "save_days"
private const val KEY_LAST_SAVE_DAY = "last_save_day"
private const val KEY_LAST_ASK_DAY = "last_ask_day"
private const val NEVER = -1L

private const val MIN_SAVE_DAYS = 2
private const val DAYS_BETWEEN_ASKS = 90L

/** Days are whole days since 1970 UTC; [NEVER] when it has not happened. */
internal data class ReviewHistory(
    val saveDays: Int = 0,
    val lastSaveDay: Long = NEVER,
    val lastAskDay: Long = NEVER
) {
    // Days, not files: splitting one PDF saves dozens of files in a second.
    fun saved(today: Long): ReviewHistory =
        if (today == lastSaveDay) this else copy(saveDays = saveDays + 1, lastSaveDay = today)

    /** Someone who came back and saved something again today, and was not asked lately. */
    fun shouldAsk(today: Long): Boolean =
        saveDays >= MIN_SAVE_DAYS &&
            lastSaveDay == today &&
            (lastAskDay == NEVER || today - lastAskDay >= DAYS_BETWEEN_ASKS)
}

private fun today(): Long = TimeUnit.MILLISECONDS.toDays(System.currentTimeMillis())

private fun prefs(context: Context): SharedPreferences =
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

private fun SharedPreferences.history() = ReviewHistory(
    saveDays = getInt(KEY_SAVE_DAYS, 0),
    lastSaveDay = getLong(KEY_LAST_SAVE_DAY, NEVER),
    lastAskDay = getLong(KEY_LAST_ASK_DAY, NEVER)
)

/** Call after a file reached Downloads or the gallery. */
internal fun recordFileSaved(context: Context) {
    val prefs = prefs(context)
    val before = prefs.history()
    val after = before.saved(today())
    if (after == before) return
    prefs.edit {
        putInt(KEY_SAVE_DAYS, after.saveDays)
        putLong(KEY_LAST_SAVE_DAY, after.lastSaveDay)
    }
}

/**
 * Lets Play show its rating card when the user is back on Home after a save, so it never covers
 * a result. Play decides whether the card appears and never says, so asking once counts as asked.
 */
@Composable
fun ReviewPromptEffect(enabled: Boolean) {
    val activity = LocalActivity.current ?: return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val canAsk by rememberUpdatedState(enabled)
    LaunchedEffect(activity, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (canAsk && prefs(activity).history().shouldAsk(today())) activity.askForReview()
        }
    }
}

private suspend fun Activity.askForReview() {
    try {
        val manager = ReviewManagerFactory.create(this)
        val review = manager.requestReview()
        prefs(this).edit { putLong(KEY_LAST_ASK_DAY, today()) }
        manager.launchReview(this, review)
    } catch (e: CancellationException) {
        throw e
    } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
        // No Play Store or offline: not marked as asked, so a later visit tries again.
        Log.w(TAG, "Play review unavailable", e)
    }
}
