/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.ui.pdftools.markdown

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.net.toUri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.skeler.scanely.R
import com.skeler.scanely.core.common.UriNames
import com.skeler.scanely.core.pictures.DocumentPictures
import com.skeler.scanely.core.pictures.PictureFolder
import com.skeler.scanely.core.pictures.PictureSource
import com.skeler.scanely.core.pictures.pictureSource
import com.skeler.scanely.core.text.MarkdownParser
import com.skeler.scanely.core.text.MdPicture
import com.skeler.scanely.core.text.MdPictures
import com.skeler.scanely.core.text.decodeText
import com.skeler.scanely.core.text.pictureAddresses
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Locale
import javax.inject.Inject

private const val TAG = "MarkdownReader"

/** The name of `Destination.MarkdownReader.uri`, which navigation puts in the saved state. */
private const val KEY_URI = "uri"

/** About a thousand pages of text: more is a log or a database dump, which nobody reads on a phone. */
internal const val MAX_FILE_BYTES = 2 * 1024 * 1024

sealed interface ReaderState {
    data object Loading : ReaderState
    data class Reading(val source: Uri, val name: String?, val text: String) : ReaderState
    data class Failed(@param:StringRes val message: Int) : ReaderState
}

/** Whether a kind of picture still waits for the user. */
enum class PictureOffer { NONE, OFFERED, LOADING, SOME_MISSING }

/** The pictures [shown] in the file, and those on the [web] and in the file's [folder] that a tap can add. */
data class ReaderPictures(
    val shown: MdPictures = emptyMap(),
    val web: PictureOffer = PictureOffer.NONE,
    val folder: PictureOffer = PictureOffer.NONE
)

/** Reads one text file, and again when the screen comes back after process death: nothing is copied or kept. */
@HiltViewModel
class MarkdownReaderViewModel @Inject constructor(
    @param:ApplicationContext private val appContext: Context,
    private val savedState: SavedStateHandle,
    private val source: DocumentPictures
) : ViewModel() {
    private val _state = MutableStateFlow<ReaderState>(ReaderState.Loading)
    val state: StateFlow<ReaderState> = _state.asStateFlow()

    private val _pictures = MutableStateFlow(ReaderPictures())
    val pictures: StateFlow<ReaderPictures> = _pictures.asStateFlow()

    private var reading: Job? = null

    /** Everything that adds pictures to the open file; ends with it, or they would turn up in the next one. */
    private var fetching = Job()
    private var addresses: Map<PictureSource?, List<String>> = emptyMap()

    init {
        savedState.get<String>(KEY_URI)?.let { open(it.toUri()) }
    }

    fun open(uri: Uri) {
        savedState[KEY_URI] = uri.toString()
        reading?.cancel()
        fetching.cancel()
        fetching = Job()
        addresses = emptyMap()
        _pictures.value = ReaderPictures()
        _state.value = ReaderState.Loading
        reading = viewModelScope.launch {
            val file = withContext(Dispatchers.IO) { read(uri) }
            _state.value = file
            if (file is ReaderState.Reading) findPictures(file)
        }
    }

    /** Only what is on the phone is shown unasked: the web would learn who reads what. */
    private suspend fun findPictures(file: ReaderState.Reading) {
        addresses = withContext(Dispatchers.Default) {
            pictureAddresses(MarkdownParser.parse(file.text)).groupBy(::pictureSource)
        }
        val inFolder = missing(PictureSource.FOLDER)
        val folder = if (inFolder.isEmpty()) null else withContext(Dispatchers.IO) { known(file.source) }
        _pictures.update {
            it.copy(
                web = if (missing(PictureSource.WEB).isEmpty()) PictureOffer.NONE else PictureOffer.OFFERED,
                folder = if (inFolder.isEmpty() || folder != null) PictureOffer.NONE else PictureOffer.OFFERED
            )
        }
        fetch { source.inTheFile(missing(PictureSource.IN_THE_FILE), ::show) }
        if (folder != null) fetchFrom(folder, file.source)
    }

    fun showWebPictures() {
        _pictures.update { it.copy(web = PictureOffer.LOADING) }
        fetch {
            source.fromWeb(missing(PictureSource.WEB), ::show)
            _pictures.update { it.copy(web = left(PictureSource.WEB)) }
        }
    }

    /** [folder] stays open to the app, so the next file in it shows its pictures at once. */
    fun showPicturesFrom(folder: Uri) {
        val file = _state.value as? ReaderState.Reading ?: return
        try {
            appContext.contentResolver.takePersistableUriPermission(folder, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            // Not every storage app allows it; this once the folder can be read all the same.
            Log.w(TAG, "The folder is only open for now: ${e.javaClass.simpleName}")
        }
        _pictures.update { it.copy(folder = PictureOffer.LOADING) }
        fetchFrom(folder, file.source)
    }

    private fun fetchFrom(folder: Uri, document: Uri) = fetch {
        source.fromFolder(missing(PictureSource.FOLDER), folder, document, ::show)
        _pictures.update { it.copy(folder = left(PictureSource.FOLDER)) }
    }

    private fun fetch(work: suspend () -> Unit) {
        viewModelScope.launch(fetching) { work() }
    }

    private fun known(document: Uri): Uri? = PictureFolder.known(appContext, document)

    private fun missing(kind: PictureSource): List<String> =
        addresses[kind].orEmpty().filter { it !in _pictures.value.shown }

    private fun left(kind: PictureSource) =
        if (missing(kind).isEmpty()) PictureOffer.NONE else PictureOffer.SOME_MISSING

    private fun show(address: String, picture: MdPicture) =
        _pictures.update { it.copy(shown = it.shown + (address to picture)) }

    override fun onCleared() = source.close()

    // Another app's provider answers here, and can throw anything.
    @Suppress("TooGenericExceptionCaught")
    private fun read(uri: Uri): ReaderState = try {
        val bytes = appContext.contentResolver.openInputStream(uri)?.use { it.readUpTo(MAX_FILE_BYTES + 1) }
        if (bytes == null) {
            ReaderState.Failed(R.string.pdf_tool_error_unreadable)
        } else {
            stateOf(bytes) { text -> ReaderState.Reading(uri, UriNames.displayName(appContext, uri), text) }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Could not read the file: ${e.javaClass.simpleName}")
        ReaderState.Failed(R.string.pdf_tool_error_unreadable)
    }
}

private fun stateOf(bytes: ByteArray, reading: (String) -> ReaderState): ReaderState {
    if (bytes.size > MAX_FILE_BYTES) return ReaderState.Failed(R.string.pdf_tool_markdown_reader_too_long)
    val text = decodeText(bytes, Locale.getDefault().language)
    return when {
        text == null -> ReaderState.Failed(R.string.pdf_tool_markdown_reader_not_text)
        text.isBlank() -> ReaderState.Failed(R.string.pdf_tool_markdown_reader_empty)
        else -> reading(text)
    }
}

/** No more than [limit] bytes, however long the file is or says it is. */
private fun InputStream.readUpTo(limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (out.size() < limit) {
        val count = read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (count < 0) break
        out.write(buffer, 0, count)
    }
    return out.toByteArray()
}
