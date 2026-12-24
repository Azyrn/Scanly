package com.skeler.scanely.history.data

import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

private const val TAG = "SavedScan"

/** The History entry of the result on screen, which its edits go back to. */
class SavedScan(private val scope: CoroutineScope, private val history: HistoryManager) {

    private var id: Deferred<String?>? = null

    fun save(text: String, uri: Uri?, fromAi: Boolean = false) {
        id = scope.async(Dispatchers.IO) {
            try {
                history.saveItem(text, uri?.toString().orEmpty(), fromAi).id
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "History save failed", e)
                null
            }
        }
    }

    /** Follows an entry that is there already. */
    fun open(savedId: String) {
        id = CompletableDeferred(savedId)
    }

    fun update(text: String) {
        val pending = id ?: return
        scope.launch(Dispatchers.IO) {
            try {
                // Null when saving failed: there is no entry to change.
                pending.await()?.let { history.updateItemText(it, text) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "History text update failed", e)
            }
        }
    }

    fun forget() {
        id = null
    }
}
