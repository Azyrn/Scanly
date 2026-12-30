/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.stamp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.LruCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.PathParser
import androidx.core.graphics.createBitmap
import androidx.core.graphics.toColorInt
import androidx.core.graphics.withRotation
import androidx.core.graphics.withTranslation
import com.skeler.scanely.core.pdfeditor.model.PdfEdit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import kotlin.math.ceil

/** The stamps that come with the app, drawn for it by `scripts/make_stamps.py`. [word] is what is on the stamp. */
enum class StampArt(private val file: String, val word: String) {
    APPROVED("approuve", "Approuvé"),
    PAID("paye", "Payé"),
    RECEIVED("recu", "Reçu"),
    COPY("copie", "Copie"),
    URGENT("urgent", "Urgent");

    /** Stands where a stamp of the user's own has the name of its picture. */
    val id: String get() = "art:$file"
    val asset: String get() = "stamps/$file.svg"

    companion object {
        fun of(id: String): StampArt? = entries.firstOrNull { it.id == id }
    }
}

/**
 * Draws stamps, on the screen and into the saved file alike. The app's own are drawn as outlines, never as a
 * picture, so they stay sharp however far a page is zoomed in to.
 */
class StampPress @Inject constructor(@param:ApplicationContext private val context: Context) {

    private class Drawing(val outline: Path, val width: Float, val height: Float, val paint: Paint)

    private val drawings = ConcurrentHashMap<StampArt, Drawing>()

    /** The ink of a stamp of the app's own, as wide in pixels as the key says. */
    private val masks = object : LruCache<Pair<StampArt, Int>, Bitmap>(MASK_BYTES) {
        override fun sizeOf(key: Pair<StampArt, Int>, value: Bitmap) = value.allocationByteCount
    }

    fun aspectRatio(art: StampArt): Float = drawing(art).let { it.width / it.height }

    /**
     * [picture] is the stamp's own, for one that is not [StampArt]; nothing is drawn while it is missing.
     * [scale] is how many pixels a point of the page takes on the screen.
     */
    fun draw(canvas: Canvas, stamp: PdfEdit.Stamp, picture: Bitmap?, scale: Float = 1f) {
        val box = stamp.box
        canvas.withRotation(stamp.rotationDegrees, box.center.x, box.center.y) {
            val art = StampArt.of(stamp.imageId)
            when {
                art != null -> draw(this, art, box, scale)
                picture != null -> drawBitmap(picture, null, RectF(box.left, box.top, box.right, box.bottom), PICTURE)
            }
        }
    }

    fun draw(canvas: Canvas, art: StampArt, box: Rect, scale: Float = 1f) {
        val drawing = drawing(art)
        // The GPU leaves the edge of an outline with this many holes in steps, so the screen gets it as a mask.
        if (canvas.isHardwareAccelerated) {
            val mask = maskOf(art, drawing, box.width * scale)
            canvas.drawBitmap(mask, null, RectF(box.left, box.top, box.right, box.bottom), drawing.paint)
            return
        }
        canvas.withTranslation(box.left, box.top) {
            scale(box.width / drawing.width, box.height / drawing.height)
            drawPath(drawing.outline, drawing.paint)
        }
    }

    /** At least as wide as the [width] in pixels it is shown at, in steps, so that a pinch draws only a few. */
    private fun maskOf(art: StampArt, drawing: Drawing, width: Float): Bitmap {
        val across = generateSequence(MASK_WIDTHS.first) { it * 2 }.first { it >= width || it >= MASK_WIDTHS.last }
        return masks[art to across] ?: run {
            val scale = across / drawing.width
            val mask = createBitmap(across, ceil(drawing.height * scale).toInt(), Bitmap.Config.ALPHA_8)
            Canvas(mask).apply { scale(scale, scale) }.drawPath(drawing.outline, Paint(Paint.ANTI_ALIAS_FLAG))
            mask.also { masks.put(art to across, it) }
        }
    }

    private fun drawing(art: StampArt): Drawing = drawings.getOrPut(art) {
        val svg = context.assets.open(art.asset).use { it.readBytes().decodeToString() }
        fun part(pattern: String) =
            checkNotNull(Regex(pattern).find(svg)) { "${art.asset} has no $pattern" }.groupValues
        val (_, width, height) = part("viewBox=\"0 0 (\\d+) (\\d+)\"")
        val outline = PathParser().parsePathString(part(" d=\"([^\"]+)\"")[1]).toPath().asAndroidPath()
        // Traced from the bottom up, as the file's own transform says.
        outline.transform(Matrix().apply { setScale(1f, -1f); postTranslate(0f, height.toFloat()) })
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            color = part("fill=\"(#[0-9A-Fa-f]{6})\"")[1].toColorInt()
            // Print shows through stamp ink.
            alpha = INK_ALPHA
        }
        Drawing(outline, width.toFloat(), height.toFloat(), paint)
    }

    private companion object {
        const val INK_ALPHA = 230
        const val MASK_BYTES = 12 shl 20
        val MASK_WIDTHS = 256..2048
        val PICTURE = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    }
}
