package com.skeler.scanely.ui.pdftools.markdown

import androidx.core.net.toUri
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.skeler.scanely.R
import com.skeler.scanely.core.pictures.DocumentPictures
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** What the reader makes of each kind of file a picker can hand it. */
@RunWith(AndroidJUnit4::class)
class MarkdownReaderDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = File(context.cacheDir, "markdown-reader-test.md")
    private val pictures = DocumentPictures(context) { OkHttpClient() }

    @After
    fun delete() {
        file.delete()
    }

    @Test
    fun onlyPicturesInTheFileAreShownUnasked() {
        val dot = "data:image/png;base64," +
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
        file.writeText("![a]($dot)\n\n![b](https://pictures.invalid/b.png)\n\n![c](images/c.png)")
        val vm = MarkdownReaderViewModel(context, SavedStateHandle(mapOf("uri" to file.toUri().toString())), pictures)
        runBlocking {
            val shown = withTimeout(TIMEOUT_MS) { vm.pictures.first { it.shown.isNotEmpty() } }
            assertEquals(setOf(dot), shown.shown.keys)
            assertEquals(PictureOffer.OFFERED to PictureOffer.OFFERED, shown.web to shown.folder)
            vm.showWebPictures()
            withTimeout(TIMEOUT_MS) { vm.pictures.first { it.web == PictureOffer.SOME_MISSING } }
        }
    }

    private fun read(bytes: ByteArray?): ReaderState {
        if (bytes == null) file.delete() else file.writeBytes(bytes)
        val vm = MarkdownReaderViewModel(context, SavedStateHandle(mapOf("uri" to file.toUri().toString())), pictures)
        return runBlocking { withTimeout(TIMEOUT_MS) { vm.state.first { it != ReaderState.Loading } } }
    }

    private fun assertFails(message: Int, bytes: ByteArray?) = assertEquals(ReaderState.Failed(message), read(bytes))

    @Test
    fun aTextFileIsReadWhole() {
        val text = "# Title\n\nWords عربي\n"
        assertEquals(text, (read(text.toByteArray()) as ReaderState.Reading).text)
        val longest = "a".repeat(MAX_FILE_BYTES)
        assertEquals(longest, (read(longest.toByteArray()) as ReaderState.Reading).text)
    }

    @Test
    fun whatCannotBeShownSaysWhy() {
        assertFails(R.string.pdf_tool_markdown_reader_not_text, byteArrayOf(0x50, 0x4B, 0x03, 0x04))
        assertFails(R.string.pdf_tool_markdown_reader_empty, " \n".toByteArray())
        assertFails(R.string.pdf_tool_markdown_reader_too_long, ByteArray(MAX_FILE_BYTES + 1) { 'a'.code.toByte() })
        assertFails(R.string.pdf_tool_error_unreadable, null)
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
