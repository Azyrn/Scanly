package com.skeler.scanely.core.pictures

import android.content.Context
import android.net.Uri
import android.util.Base64
import android.util.Log
import com.skeler.scanely.core.di.BaseHttpClient
import com.skeler.scanely.core.di.derive
import com.skeler.scanely.core.lookup.await
import com.skeler.scanely.core.text.MdPicture
import dagger.Lazy
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URLDecoder
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

private typealias OnPicture = (address: String, picture: MdPicture) -> Unit

private const val TAG = "DocumentPictures"
private const val FOLDER = "document-pictures"
private const val MAX_PICTURE_BYTES = 20L * 1024 * 1024
private const val MAX_ALL_BYTES = 300L * 1024 * 1024
private const val AT_ONCE = 4
private const val PICTURE_TIMEOUT_S = 30L
private const val LEFT_OVER_MS = 24L * 60 * 60 * 1000

/**
 * Fetches the pictures of the documents one screen opens into files of its own, which [close] deletes. Each picture is
 * handed over as soon as it is there.
 */
class DocumentPictures @Inject constructor(
    @param:ApplicationContext private val context: Context,
    @BaseHttpClient base: Lazy<OkHttpClient>
) {
    private val root = File(context.cacheDir, FOLDER)
    private val folder = File(root, UUID.randomUUID().toString())

    /** Bytes that all pictures together may still take: a document can name any number of them. */
    private val room = AtomicLong(MAX_ALL_BYTES)

    /** A page of another site learns nothing of the app: no cookies, no account. */
    private val client by lazy { base.get().derive().callTimeout(PICTURE_TIMEOUT_S, TimeUnit.SECONDS).build() }

    suspend fun inTheFile(addresses: List<String>, onPicture: OnPicture) =
        load(addresses, onPicture) { address -> embedded(address)?.let(::ByteArrayInputStream) }

    suspend fun fromFolder(addresses: List<String>, tree: Uri, document: Uri, onPicture: OnPicture) {
        val source = PictureFolder(context, tree, document)
        load(addresses, onPicture) { source.open(folderPath(it)) }
    }

    suspend fun fromWeb(addresses: List<String>, onPicture: OnPicture) = load(addresses, onPicture) { address ->
        val request = Request.Builder().url(webAddress(address)).header("User-Agent", "Mozilla/5.0 (Android)").build()
        val response = client.newCall(request).await()
        if (response.isSuccessful) {
            response.body.byteStream()
        } else {
            response.close()
            null
        }
    }

    fun close() {
        Dispatchers.IO.asExecutor().execute { folder.deleteRecursively() }
    }

    private suspend fun load(
        addresses: List<String>,
        onPicture: OnPicture,
        open: suspend (String) -> InputStream?
    ) = withContext(Dispatchers.IO) {
        prepareFolder()
        val turns = Semaphore(AT_ONCE)
        addresses.forEach { address ->
            launch { turns.withPermit { fetch(address, open)?.let { onPicture(address, it) } } }
        }
    }

    /** The app can be ended without a word, so what others left is cleared away a day later. */
    private fun prepareFolder() {
        val old = System.currentTimeMillis() - LEFT_OVER_MS
        root.listFiles()?.filter { it != folder && it.lastModified() < old }?.forEach { it.deleteRecursively() }
        folder.mkdirs()
    }

    // The address and what it leads to are a stranger's: a picture that fails in any way is only not shown.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun fetch(address: String, open: suspend (String) -> InputStream?): MdPicture? {
        val file = File(folder, UUID.randomUUID().toString())
        val picture = try {
            val isWhole = open(address)?.use { it.copyTo(file, room) } == true
            if (isWhole) readPicture(context.contentResolver, file) else null
        } catch (e: Throwable) {
            // Also an OutOfMemoryError or a StackOverflowError from a picture made to cause one.
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "A picture could not be read: ${e.javaClass.simpleName}")
            null
        }
        if (picture == null) file.delete()
        return picture
    }
}

/** False when there is more than a picture has, or than there is [room] for. */
@Throws(IOException::class)
private fun InputStream.copyTo(file: File, room: AtomicLong): Boolean {
    var left = MAX_PICTURE_BYTES
    file.outputStream().use { out ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = read(buffer)
            if (count < 0) return true
            left -= count
            if (left < 0 || room.addAndGet(-count.toLong()) < 0) return false
            out.write(buffer, 0, count)
        }
    }
}

/** `data:image/png;base64,…`, or a drawing written out as `data:image/svg+xml,%3Csvg…`. */
private fun embedded(address: String): ByteArray? {
    val comma = address.indexOf(',')
    if (comma < 0) return null
    val content = address.substring(comma + 1)
    val isBase64 = address.substring(0, comma).endsWith(";base64", ignoreCase = true)
    if (!isBase64) return URLDecoder.decode(content.replace("+", "%2B"), "UTF-8").toByteArray()
    return Base64.decode(content, if ('-' in content || '_' in content) Base64.URL_SAFE else Base64.DEFAULT)
}
