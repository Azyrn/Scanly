/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.geometry.Rect
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.skeler.scanely.core.pdfeditor.engine.OverlayComposer
import com.skeler.scanely.core.pdfeditor.engine.PageGeometry
import com.skeler.scanely.core.pdfeditor.engine.PageText
import com.skeler.scanely.core.pdfeditor.engine.PdfPageReader
import com.skeler.scanely.core.pdfeditor.model.PdfEdit
import com.skeler.scanely.core.pdfeditor.stamp.StampArt
import com.skeler.scanely.core.pdfeditor.stamp.StampPicture
import com.skeler.scanely.core.pdfeditor.stamp.StampPress
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** What a stamp looks like on the screen is what it looks like in the file, however far it is zoomed in to. */
@RunWith(AndroidJUnit4::class)
class StampExportTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val dir = File(context.cacheDir, "stamp-export").apply { mkdirs() }
    private val press = StampPress(context)

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun exported(stamp: PdfEdit.Stamp, picture: Bitmap?): Bitmap = runBlocking {
        val overlay = OverlayComposer(PageText(context), press).compose(
            listOf(PageGeometry(PAGE_PT, PAGE_PT)), mapOf(0 to listOf(stamp)),
            picture?.let { mapOf(stamp.imageId to it) }.orEmpty(), File(dir, "overlay.pdf")
        )!!
        PdfPageReader(context).renderPage(overlay, 0, (PAGE_PT * ZOOM).toInt())!!
    }

    private fun shown(stamp: PdfEdit.Stamp, picture: Bitmap?): Bitmap =
        Bitmap.createBitmap((PAGE_PT * ZOOM).toInt(), (PAGE_PT * ZOOM).toInt(), Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
            Canvas(this).apply { scale(ZOOM, ZOOM) }.also { press.draw(it, stamp, picture) }
        }

    /** The share of pixels that differ by more than an edge drawn by another renderer does. */
    private fun apart(a: Bitmap, b: Bitmap): Float {
        var other = 0
        for (y in 0 until a.height step 2) for (x in 0 until a.width step 2) {
            val (p, q) = a.getPixel(x, y) to b.getPixel(x, y)
            if (abs(Color.red(p) - Color.red(q)) + abs(Color.green(p) - Color.green(q)) + abs(Color.blue(p) - Color.blue(q)) > FAR) other++
        }
        return other * 4f / (a.width * a.height)
    }

    @Test
    fun theAppsOwnStampsAreTheSameInTheFile() = StampArt.entries.forEach { art ->
        val height = 150f / press.aspectRatio(art)
        val stamp = PdfEdit.Stamp(0, Rect(25f, 60f, 175f, 60f + height), art.id, rotationDegrees = -17f)
        val differing = apart(exported(stamp, null), shown(stamp, null))
        assertTrue("${art.id}: $differing", differing < 0.01f)
    }

    @Test
    fun aStampOnPaperLosesOnlyThePaper() {
        val photo = photoOfAStamp()
        val picture = StampPicture(photo)
        assertTrue(picture.isOnPaper)
        val ink = picture.withoutPaper()!!
        assertEquals("the paper between the letters is gone", 0, Color.alpha(ink.getPixel(ink.width / 2, ink.height / 4)))
        val border = ink.getPixel(ink.width / 2, 12)
        assertTrue("the ink stays: ${Integer.toHexString(border)} of ${ink.width} x ${ink.height}", Color.alpha(border) > 150 && Color.red(border) > 150)
        val stamp = PdfEdit.Stamp(0, Rect(20f, 50f, 180f, 50f + 160f * ink.height / ink.width), "own", rotationDegrees = 30f)
        val differing = apart(exported(stamp, ink), shown(stamp, ink))
        assertTrue("$differing", differing < 0.01f)
    }

    @Test
    fun aStampThatIsCutOutAlreadyIsLeftAlone() {
        val cut = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888)
        Canvas(cut).drawRect(40f, 20f, 160f, 80f, Paint().apply { color = Color.BLUE })
        val picture = StampPicture(cut)
        assertFalse(picture.isOnPaper)
        assertEquals("only its margins go", 124, picture.asIs().width)
        assertNull("nothing but paper is no stamp", StampPicture(cut.also { it.eraseColor(Color.WHITE) }).withoutPaper())
    }

    /** Red ink on paper that is darker towards one side, as under a lamp. */
    private fun photoOfAStamp(): Bitmap {
        val photo = Bitmap.createBitmap(800, 500, Bitmap.Config.ARGB_8888)
        for (y in 0 until 500) for (x in 0 until 800) {
            val light = 245 - x / 20 + (x * 31 + y * 17) % 5
            photo.setPixel(x, y, Color.rgb(light, light, light - 6))
        }
        Canvas(photo).drawRect(100f, 100f, 700f, 400f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 30f
            color = Color.rgb(200, 30, 40)
        })
        return photo
    }

    private companion object {
        const val PAGE_PT = 200f
        const val ZOOM = 6f
        const val FAR = 160
    }
}
