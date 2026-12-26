package com.skeler.scanely.core.incoming

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Parcel
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.skeler.scanely.IncomingFileActivity
import com.skeler.scanely.core.pdftools.MIME_DOCX
import com.skeler.scanely.core.pdftools.MIME_PDF
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The intents other apps really send, through a parcel as Android delivers them. */
@RunWith(AndroidJUnit4::class)
class IncomingIntentTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val first = Uri.parse("content://sender/1")
    private val second = Uri.parse("content://sender/2")

    private fun delivered(intent: Intent): Intent {
        val parcel = Parcel.obtain()
        return try {
            intent.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            Intent.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
    }

    private fun request(intent: Intent) = delivered(intent).toIncomingRequest(fromOutside = true)

    @Test
    fun openWithIsTheIntentsOwnAddress() {
        val request = request(Intent(Intent.ACTION_VIEW).setDataAndType(first, MIME_PDF))!!

        assertTrue(request.opens)
        assertEquals(listOf(first), request.uris)
        assertEquals(MIME_PDF, request.mimeType)
    }

    @Test
    fun sharesAreReadFromTheStream() {
        val one = request(Intent(Intent.ACTION_SEND).setType(MIME_PDF).putExtra(Intent.EXTRA_STREAM, first))!!
        val two = request(
            Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/*")
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(first, second, first))
        )!!

        assertFalse(one.opens)
        assertEquals(listOf(first), one.uris)
        assertEquals("the same file twice is one file", listOf(first, second), two.uris)
    }

    @Test
    fun aShareThatOnlyFillsTheClipStillCounts() {
        val send = Intent(Intent.ACTION_SEND).setType(MIME_PDF).apply { clipData = ClipData.newRawUri(null, first) }

        assertEquals(listOf(first), request(send)!!.uris)
    }

    /** Scanly could read its own private files at such a path; the sender could not. */
    @Test
    fun aFilePathIsNotAccepted() {
        val path = Uri.parse("file:///data/data/${context.packageName}/files/secret.pdf")

        assertTrue(request(Intent(Intent.ACTION_VIEW).setDataAndType(path, MIME_PDF))!!.uris.isEmpty())
        assertTrue(
            request(Intent(Intent.ACTION_SEND).setType(MIME_PDF).putExtra(Intent.EXTRA_STREAM, path))!!.uris.isEmpty()
        )
    }

    @Test
    fun aShareWithNothingInItIsEmptyAndOtherActionsAreNotOurs() {
        assertTrue(request(Intent(Intent.ACTION_SEND).setType(MIME_PDF))!!.uris.isEmpty())
        assertTrue(
            request(Intent(Intent.ACTION_SEND).setType(MIME_PDF).putExtra(Intent.EXTRA_STREAM, "text"))!!.uris.isEmpty()
        )
        assertNull(request(Intent(Intent.ACTION_MAIN)))
    }

    @Test
    fun scanlyIsOfferedForTheFilesItTakesAndNoOthers() {
        assertTrue(offered(Intent(Intent.ACTION_VIEW).setDataAndType(first, MIME_PDF)))
        assertTrue(offered(Intent(Intent.ACTION_SEND).setType(MIME_PDF)))
        assertTrue(offered(Intent(Intent.ACTION_SEND).setType("image/jpeg")))
        assertTrue(offered(Intent(Intent.ACTION_SEND).setType(MIME_DOCX)))
        assertTrue(offered(Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/*")))

        assertTrue(offered(Intent(Intent.ACTION_VIEW).setDataAndType(first, "text/markdown")))
        assertTrue(offered(Intent(Intent.ACTION_VIEW).setDataAndType(first, "text/plain")))
        assertTrue(offered(Intent(Intent.ACTION_SEND).setType("text/markdown")))
        listOf("README.md", "v1.2/my.notes.md", "a.markdown").forEach { name ->
            val named = Uri.parse("content://sender/files/$name")
            assertTrue(name, offered(Intent(Intent.ACTION_VIEW).setDataAndType(named, "application/octet-stream")))
        }

        val archive = Uri.parse("content://sender/files/a.zip")
        assertFalse(offered(Intent(Intent.ACTION_VIEW).setDataAndType(archive, "application/octet-stream")))
        assertFalse(offered(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("file:///sdcard/a.pdf"), MIME_PDF)))
        assertFalse(offered(Intent(Intent.ACTION_VIEW).setDataAndType(first, "image/jpeg")))
        assertFalse(offered(Intent(Intent.ACTION_SEND).setType("text/plain")))
        assertFalse(offered(Intent(Intent.ACTION_SEND).setType("video/mp4")))
    }

    private fun offered(intent: Intent): Boolean = context.packageManager
        .queryIntentActivities(intent.setPackage(context.packageName), android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
        .any { it.activityInfo.name == IncomingFileActivity::class.java.name }
}
