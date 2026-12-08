package com.spellc

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.widget.TextView

/** Hand-drawn "sketchbook" look for the setup screen: graph paper, ink, highlighter and a red pen circle. */
object Sketch {
    const val INK = 0xFF25282E.toInt()
    const val MUTED = 0xFF5B6270.toInt()
    const val PAPER = 0xFFFFFFFF.toInt()
    const val GRID = 0xFFE3EBF6.toInt()
    const val HIGHLIGHT = 0xFFFFE45C.toInt()
    const val RED = 0xFFD7263D.toInt()
    const val GREEN = 0xFF1E8E5A.toInt()
    const val ACCENT = 0xFFC2185B.toInt()

    private fun Context.px(v: Float) = v * resources.displayMetrics.density

    /** White paper with a light blue grid, like the reference site's background. */
    class Grid(private val step: Float) : Drawable() {
        private val line = Paint().apply { color = GRID; strokeWidth = 2f }
        override fun draw(c: Canvas) {
            c.drawColor(PAPER)
            var x = 0f
            while (x < bounds.width()) { c.drawLine(x, 0f, x, bounds.height().toFloat(), line); x += step }
            var y = 0f
            while (y < bounds.height()) { c.drawLine(0f, y, bounds.width().toFloat(), y, line); y += step }
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.OPAQUE
    }

    /** Yellow marker stroke behind the lower part of the text. */
    class Highlighter : Drawable() {
        private val paint = Paint().apply { color = HIGHLIGHT }
        override fun draw(c: Canvas) {
            val b = bounds
            c.drawRect(b.left.toFloat(), b.top + b.height() * 0.45f, b.right.toFloat(), b.bottom - b.height() * 0.08f, paint)
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /** A red pen loop around a word: slightly tilted and not quite closed, like it was drawn by hand. */
    class PenCircle(private val stroke: Float) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = RED; style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND
        }
        override fun draw(c: Canvas) {
            val r = RectF(bounds).apply { inset(stroke, stroke * 1.5f) }
            c.save()
            c.rotate(-4f, r.centerX(), r.centerY())
            c.drawPath(Path().apply { addArc(r, 200f, 345f) }, paint)
            r.offset(stroke * 0.8f, -stroke * 0.6f)
            c.drawPath(Path().apply { addArc(r, 170f, 60f) }, paint)
            c.restore()
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /** Ink-outlined box with a solid offset shadow, like a sticker on the page. */
    fun inkBox(ctx: Context, fill: Int, radius: Float = 14f, shadow: Float = 4f): Drawable {
        val r = ctx.px(radius)
        val s = ctx.px(shadow).toInt()
        val back = GradientDrawable().apply { setColor(INK); cornerRadius = r }
        val front = GradientDrawable().apply { setColor(fill); cornerRadius = r; setStroke(ctx.px(2f).toInt(), INK) }
        return LayerDrawable(arrayOf(back, front)).apply {
            setLayerInset(0, s, s, 0, 0)
            setLayerInset(1, 0, 0, s, s)
        }
    }

    /** Dashed pencil line between checklist rows. */
    fun dashedLine(ctx: Context): Drawable = GradientDrawable().apply {
        shape = GradientDrawable.LINE
        setStroke(ctx.px(1.5f).toInt(), GRID, ctx.px(6f), ctx.px(4f))
    }

    /** Tap ripple clipped to [mask]'s shape; the mask itself is never drawn. */
    fun ripple(ctx: Context, mask: Drawable) =
        RippleDrawable(ColorStateList.valueOf(0x22000000), null, mask)

    fun caveat(tv: TextView, sizeSp: Float, bold: Boolean = true) = tv.apply {
        typeface = resources.getFont(R.font.caveat)
        fontVariationSettings = if (bold) "'wght' 700" else "'wght' 500"
        textSize = sizeSp
    }

    fun newsreader(tv: TextView, sizeSp: Float) = tv.apply {
        typeface = resources.getFont(R.font.newsreader)
        textSize = sizeSp
        setLineSpacing(0f, 1.25f)
    }

    /** Round check mark: filled green when done, empty ink ring when not. */
    fun check(tv: TextView, done: Boolean) = tv.apply {
        text = if (done) "✓" else ""
        gravity = Gravity.CENTER
        setTextColor(PAPER)
        textSize = 15f
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (done) GREEN else PAPER)
            setStroke(context.px(2f).toInt(), if (done) GREEN else INK)
        }
    }
}
