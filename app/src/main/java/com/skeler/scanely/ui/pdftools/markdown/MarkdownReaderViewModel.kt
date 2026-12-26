/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.ui.pdftools.markdown

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.net.toUri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.skeler.scanely.R
import com.skeler.scanely.core.common.UriNames
import com.skeler.scanely.core.text.decodeText
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

/** Reads one text file, and again when the screen comes back after process death: nothing is copied or kept. */
@HiltViewModel
class MarkdownReaderViewModel @Inject constructor(
    @param:ApplicationContext private val appContext: Context,
    private val savedState: SavedStateHandle
) : ViewModel() {
    private val _state = MutableStateFlow<ReaderState>(ReaderState.Loading)
    val state: StateFlow<ReaderState> = _state.asStateFlow()

    private var reading: Job? = null

    init {
        savedState.get<String>(KEY_URI)?.let { open(it.toUri()) }
    }

    fun open(uri: Uri) {
        savedState[KEY_URI] = uri.toString()
        reading?.cancel()
        _state.value = ReaderState.Loading
        reading = viewModelScope.launch {
            _state.value = withContext(Dispatchers.IO) { read(uri) }
        }
    }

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
