package com.skeler.scanely.core.pdf

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.skeler.scanely.R
import com.skeler.scanely.core.text.math.MathMark
import com.skeler.scanely.core.text.math.MathPicture
import com.skeler.scanely.core.text.math.MathWidths

/** Draws laid out equations on any canvas: the screen's or a PDF page's. Each thread has its own brushes. */
class MathPainter private constructor(context: Context) : MathWidths {
    private val glyphs = paint(ResourcesCompat.getFont(context.applicationContext, R.font.stix_two_math))
    private val writing = paint(Typeface.SERIF)
    private val lines = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun measure(text: String): Float {
        writing.textSize = MEASURED_SIZE
        return writing.measureText(text) / MEASURED_SIZE
    }

    /** [x] and [baseline] are where the equation starts, [em] the size of its letters. */
    fun draw(canvas: Canvas, picture: MathPicture, x: Float, baseline: Float, em: Float, color: Int) {
        glyphs.color = color
        writing.color = color
        lines.color = color
        picture.marks.forEach { mark ->
            when (mark) {
                is MathMark.Glyphs -> canvas.text(
                    mark.text,
                    x + mark.x * em,
                    baseline + mark.y * em,
                    mark.size * em,
                    glyphs
                )
                is MathMark.Writing ->
                    canvas.text(mark.text, x + mark.x * em, baseline + mark.y * em, mark.size * em, writing)
                is MathMark.Rule -> {
                    val left = x + mark.x * em
                    val top = baseline + mark.y * em
                    lines.style = Paint.Style.FILL
                    canvas.drawRect(left, top, left + mark.width * em, top + mark.height * em, lines)
                }
                is MathMark.Stroke -> {
                    lines.strokeWidth = mark.width * em
                    canvas.drawLine(
                        x + mark.x * em,
                        baseline + mark.y * em,
                        x + mark.toX * em,
                        baseline + mark.toY * em,
                        lines
                    )
                }
            }
        }
    }

    private fun Canvas.text(text: String, x: Float, y: Float, size: Float, paint: Paint) {
        paint.textSize = size
        drawText(text, x, y, paint)
    }

    private fun paint(typeface: Typeface?) =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
            this.typeface = typeface
        }

    companion object {
        private const val MEASURED_SIZE = 100f
        private val painters = ThreadLocal<MathPainter>()

        fun of(context: Context): MathPainter =
            painters.get() ?: MathPainter(context).also(painters::set)
    }
}
