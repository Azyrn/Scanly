package com.skeler.scanely.core.incoming

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Files another app opened in Scanly ([opens]) or shared to it.
 *
 * Not a data class: sharing the same file twice is two requests, and the second must be seen.
 *
 * @property mimeType what the sender says the files are; a hint, never trusted
 * @property fromOutside false when Scanly itself launched the intent, so there is no app to go back to
 */
class IncomingRequest(
    val uris: List<Uri>,
    val mimeType: String?,
    val opens: Boolean,
    val fromOutside: Boolean
)

/**
 * Where files from other apps wait for the screen that takes them.
 *
 * Kept in memory rather than in the activity's intent: Android delivers an old intent again after a
 * rotation or from Recents, when the file was handled long ago and its read access is gone.
 */
@Singleton
class IncomingFiles @Inject constructor() {
    private val _request = MutableStateFlow<IncomingRequest?>(null)
    val request: StateFlow<IncomingRequest?> = _request.asStateFlow()

    private val handedOver = ConcurrentHashMap<String, List<Uri>>()

    fun arrived(request: IncomingRequest) {
        _request.value = request
    }

    /** [request] is dealt with; one that arrived since is left alone. */
    fun handled(request: IncomingRequest) {
        _request.compareAndSet(request, null)
    }

    /** Leaves [uris] for a tool's screen, which takes them with the key returned. */
    fun handOver(uris: List<Uri>): String = UUID.randomUUID().toString().also { handedOver[it] = uris }

    /** The files left under [key], once; null when they were taken already. */
    fun take(key: String): List<Uri>? = handedOver.remove(key)
}

/**
 * The files in an "Open with" or "Share" intent; null when the intent is neither.
 *
 * Only content:// addresses count. A file:// one names a path that the sender chose and Scanly would read
 * with its own access, its private files included.
 */
internal fun Intent.toIncomingRequest(fromOutside: Boolean): IncomingRequest? {
    val named = when (action) {
        Intent.ACTION_VIEW -> listOfNotNull(data)
        Intent.ACTION_SEND ->
            listOfNotNull(IntentCompat.getParcelableExtra(this, Intent.EXTRA_STREAM, Uri::class.java))
        Intent.ACTION_SEND_MULTIPLE ->
            IntentCompat.getParcelableArrayListExtra(this, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else -> return null
    }
    // Some apps name the files only in the clip that carries the read access.
    val clipped = clipData?.let { clip -> (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri } }
    val uris = named.ifEmpty { clipped.orEmpty() }
    return IncomingRequest(
        uris = uris.filter { it.scheme == ContentResolver.SCHEME_CONTENT }.distinct(),
        mimeType = type,
        opens = action == Intent.ACTION_VIEW,
        fromOutside = fromOutside
    )
}
