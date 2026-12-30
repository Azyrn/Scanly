package com.skeler.scanely.core.pdfeditor

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.skeler.scanely.core.ocr.paddle.PaddleLineReader
import com.skeler.scanely.core.ocr.paddle.PaddleModelStore
import com.skeler.scanely.core.ocr.paddle.PaddleOcrEngine
import com.skeler.scanely.core.pdfeditor.engine.EncryptionState
import com.skeler.scanely.core.pdfeditor.engine.OverlayComposer
import com.skeler.scanely.core.pdfeditor.engine.PageText
import com.skeler.scanely.core.pdfeditor.engine.PdfEditResult
import com.skeler.scanely.core.pdfeditor.engine.PdfEditorEngine
import com.skeler.scanely.core.pdfeditor.engine.PdfPageReader
import com.skeler.scanely.core.pdfeditor.engine.PdfPermissions
import com.skeler.scanely.core.pdfeditor.engine.Qpdf
import com.skeler.scanely.core.pdfeditor.engine.QpdfEngine
import com.skeler.scanely.core.pdfeditor.engine.QpdfResult
import com.skeler.scanely.core.pdfeditor.form.FormAppearance
import com.skeler.scanely.core.pdfeditor.form.FormFiller
import com.skeler.scanely.core.pdfeditor.form.PrintReader
import com.skeler.scanely.core.pdfeditor.model.PdfEdit
import com.skeler.scanely.core.pdfeditor.signature.PdfSigner
import com.skeler.scanely.core.pdfeditor.stamp.StampPress
import com.skeler.scanely.core.pdftools.ToolWorkspace
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Adding a password-protected PDF to a merge must ask for its password, not be reported as
 * unreadable — the editor used to read its page count without one and reject it outright.
 */
@RunWith(AndroidJUnit4::class)
class StageMergeTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "stage-merge-test").apply { mkdirs() }

    private fun session(): PdfEditorSession {
        val reader = PdfPageReader(context)
        val qpdf = QpdfEngine()
        return PdfEditorSession(
            context,
            reader,
            qpdf,
            PdfEditorEngine(qpdf, OverlayComposer(PageText(context), StampPress(context)), reader, FormFiller(FormAppearance(PageText(context))), dagger.Lazy { ToolWorkspace(context) }, context),
            PdfSigner(context),
            FormFiller(FormAppearance(PageText(context))),
            PrintReader(reader, PaddleLineReader(PaddleOcrEngine(context, PaddleModelStore(context, dagger.Lazy { OkHttpClient() }))), PageText(context))
        )
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun encryptedPdfIsStagedNotRejected() = runBlocking {
        val plain = File(dir, "plain.pdf").apply { writeText(MINIMAL_PDF) }
        val locked = File(dir, "locked.pdf")
        QpdfEngine().encrypt(plain, locked, SECRET, SECRET)

        val session = session()

        assertEquals(StageMergeResult.NeedsPassword, session.stageMerge(Uri.fromFile(locked)))
        assertEquals(StageMergeResult.NeedsPassword, session.stageMerge(Uri.fromFile(locked), "wrong"))

        val staged = session.stageMerge(Uri.fromFile(locked), SECRET)
        assertTrue("an encrypted PDF was rejected as unreadable: $staged", staged is StageMergeResult.Staged)
        val candidate = (staged as StageMergeResult.Staged).candidate
        assertEquals(1, candidate.pageCount)
        // The append step reads the copy by path with no password, so it must be decrypted.
        assertEquals(EncryptionState.PLAIN, QpdfEngine().encryptionState(File(candidate.path)))
    }

    @Test
    fun randomBytesAreUnreadable() = runBlocking {
        val junk = File(dir, "junk.pdf").apply { writeBytes(ByteArray(4096) { it.toByte() }) }

        assertEquals(StageMergeResult.Unreadable, session().stageMerge(Uri.fromFile(junk)))
    }

    /** A locked file must come out locked: same passwords, same permissions, whatever its cipher. */
    @Test
    fun addingAFileKeepsTheDocumentLocked() = runBlocking {
        PDFBoxResourceLoader.init(context)
        val plain = File(dir, "plain.pdf").apply { writeText(MINIMAL_PDF) }
        CIPHERS.forEach { (name, cipher) ->
            val locked = File(dir, "$name.pdf")
            val made = Qpdf.run(
                "--allow-weak-crypto", "--encrypt", "--user-password=$SECRET", "--owner-password=$OWNER", *cipher,
                "--", plain.path, locked.path
            )
            assertEquals("$name fixture", QpdfResult.Ok, made)

            // Opened with either password: the owner's must not become the only one that works.
            listOf(SECRET, OWNER).forEach { password -> assertStaysLocked("$name opened with $password", locked, plain, password) }
        }
    }

    /** No password to open, but no copying or editing either: that limit must survive too. */
    @Test
    fun addingAFileKeepsPermissionsOfADocumentThatOpensFreely() = runBlocking {
        PDFBoxResourceLoader.init(context)
        val plain = File(dir, "plain.pdf").apply { writeText(MINIMAL_PDF) }
        val limited = File(dir, "limited.pdf")
        QpdfEngine().encrypt(plain, limited, "", OWNER, PdfPermissions(printing = false))

        assertStaysLocked("limited", limited, plain, "")
    }

    private suspend fun assertStaysLocked(case: String, source: File, added: File, password: String) {
        val session = session()
        session.open(Uri.fromFile(source))
        assertEquals(case, PdfOpenResult.Opened, session.unlock(password))
        val candidate = (session.stageMerge(Uri.fromFile(added)) as StageMergeResult.Staged).candidate
        session.edits.push(PdfEdit.AppendDocument(candidate.path))
        // A step after the append, so the password has to survive the append as well.
        session.edits.push(PdfEdit.RotatePage(0, QUARTER_TURN))

        val result = session.applyEdits()

        assertTrue("$case: $result", result is PdfEditResult.Saved)
        val saved = File(dir, "saved.pdf")
        (result as PdfEditResult.Saved).file.copyTo(saved, overwrite = true)
        assertEquals("$case lost its lock", lockOf(source, password), lockOf(saved, password))
        session.adopt(saved, password)
        assertEquals("$case: the session goes on with the saved file", 2, session.document.value?.pageCount)
        session.close()
    }

    /** What decides who opens a file and what they may do; "unlocked" when nothing does. */
    private fun lockOf(file: File, password: String): String = PDDocument.load(file, password).use { pdf ->
        val lock = pdf.document.encryptionDictionary ?: return@use "unlocked"
        listOf("V", "R", "P", "O", "U").joinToString { "$it=${lock.getDictionaryObject(COSName.getPDFName(it))}" }
    }

    private companion object {
        const val SECRET = "secret"
        const val OWNER = "owner"
        const val QUARTER_TURN = 90
        val CIPHERS = mapOf(
            "rc4-40" to arrayOf("--bits=40", "--print=n", "--modify=n"),
            "rc4-128" to arrayOf("--bits=128", "--use-aes=n", "--print=none", "--extract=n"),
            "aes-128" to arrayOf("--bits=128", "--use-aes=y", "--print=low", "--modify=none"),
            "aes-256" to arrayOf("--bits=256", "--print=none", "--modify=form", "--extract=n")
        )
        val MINIMAL_PDF = """
            %PDF-1.4
            1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj
            2 0 obj << /Type /Pages /Kids [3 0 R] /Count 1 >> endobj
            3 0 obj << /Type /Page /Parent 2 0 R /MediaBox [0 0 200 200] >> endobj
            trailer << /Root 1 0 R >>
            %%EOF
        """.trimIndent()
    }
}
