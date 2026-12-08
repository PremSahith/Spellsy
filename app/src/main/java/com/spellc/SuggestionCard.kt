package com.spellc

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Colors for light and dark mode, matched to the app the user is typing in. */
data class Palette(
    val surface: Int, val text: Int, val muted: Int, val border: Int,
    val accent: Int, val accentBg: Int, val chip: Int, val ripple: Int,
    val selectedText: Int, // text on accentBg; plain text in dark mode where the accent is too dim
) {
    companion object {
        private fun p(surface: Long, text: Long, muted: Long, accent: Long, accentBg: Long, chip: Long, dark: Boolean) =
            Palette(surface.toInt(), text.toInt(), muted.toInt(), if (dark) 0x33FFFFFF else 0x1F000000,
                accent.toInt(), accentBg.toInt(), chip.toInt(), if (dark) 0x33FFFFFF else 0x1F000000,
                if (dark) text.toInt() else accent.toInt())

        // WhatsApp-style greens.
        private val WA_LIGHT = p(0xFFFFFFFF, 0xFF111B21, 0xFF667781, 0xFF008069, 0xFFD9FDD3, 0xFFF0F2F5, false)
        private val WA_DARK = p(0xFF202C33, 0xFFE9EDEF, 0xFF8696A0, 0xFF00A884, 0xFF005C4B, 0xFF2A3942, true)
        // LinkedIn-style blues.
        private val LI_LIGHT = p(0xFFFFFFFF, 0xFF1F1F1F, 0xFF666666, 0xFF0A66C2, 0xFFE8F1FB, 0xFFF3F2EF, false)
        private val LI_DARK = p(0xFF1B1F23, 0xFFE8E8E8, 0xFFA0A4A8, 0xFF71B7FB, 0xFF1D3A5A, 0xFF38434F, true)
        // Neutral fallback.
        private val LIGHT = p(0xFFFFFFFF, 0xFF1F1F1F, 0xFF5F6368, 0xFF0B57D0, 0xFFE8F0FE, 0xFFF1F3F4, false)
        private val DARK = p(0xFF2D2E31, 0xFFE8EAED, 0xFF9AA0A6, 0xFFA8C7FA, 0xFF243A5E, 0xFF3C4043, true)

        fun of(ctx: Context, app: String?): Palette {
            val dark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            return when {
                app?.startsWith("com.whatsapp") == true -> if (dark) WA_DARK else WA_LIGHT
                app == "com.linkedin.android" -> if (dark) LI_DARK else LI_LIGHT
                else -> if (dark) DARK else LIGHT
            }
        }
    }
}

/**
 * "Before and after" card: your text struck through, one suggestion below it,
 * then Fix / Tone chips and next, mic and close buttons. Pure view code; the service drives it.
 */
class SuggestionCard(
    private val ctx: Context,
    private val c: Palette,
    toneLabels: List<String>,
    onUse: () -> Unit,
    onNext: () -> Unit,
    onMic: () -> Unit,
    onClose: () -> Unit,
    private val onTone: (String?) -> Unit,
) {
    private val dp = ctx.resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()

    private val original = TextView(ctx).apply {
        textSize = 13f
        setTextColor(c.muted)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }
    private val suggestion = TextView(ctx).apply { textSize = 16f; setLineSpacing(0f, 1.15f) }
    private val shimmer = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(bar(1f)); addView(bar(0.6f))
    }
    private val shimmerAnim = ObjectAnimator.ofFloat(shimmer, View.ALPHA, 1f, 0.35f).apply {
        duration = 700
        repeatMode = ValueAnimator.REVERSE
        repeatCount = ValueAnimator.INFINITE
    }
    private val box = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(px(14), px(12), px(14), px(12))
        background = ripple(rounded(c.accentBg, 14f).apply { setStroke(px(1), c.accent and 0x66FFFFFF) })
        contentDescription = "Use this suggestion"
        setOnClickListener { onUse() }
        addView(suggestion); addView(shimmer)
    }
    private val hint = TextView(ctx).apply {
        textSize = 12f
        setTextColor(c.muted)
        gravity = Gravity.END
        setPadding(0, px(6), px(2), 0)
    }
    private val fixChip = chip("Fix") { onTone(null) }
    private val toneChip = chip("Tone") { tonePicker.visibility = if (tonePicker.visibility == View.GONE) View.VISIBLE else View.GONE }
    private val tonePicker: HorizontalScrollView = HorizontalScrollView(ctx).apply {
        isHorizontalScrollBarEnabled = false
        visibility = View.GONE
        setPadding(0, px(8), 0, 0)
        addView(LinearLayout(ctx).apply { for (label in toneLabels) addView(chip(label) { onTone(label) }) })
    }

    private val card = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(px(14), px(12), px(10), px(8))
        background = rounded(c.surface, 20f).apply { setStroke(px(1), c.border) }
        elevation = 8 * dp
        addView(original, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = px(8); marginEnd = px(4) })
        addView(box, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { marginEnd = px(4) })
        addView(hint, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(fixChip); addView(toneChip)
            addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
            addView(icon(R.drawable.ic_refresh, "Next suggestion", onNext))
            addView(icon(R.drawable.ic_mic, "Speak instead", onMic))
            addView(icon(R.drawable.ic_close, "Close", onClose))
        })
        addView(tonePicker)
    }

    /** Outer frame leaves room for the card's shadow inside the overlay window. */
    val root: View = FrameLayout(ctx).apply {
        setPadding(px(8), px(8), px(8), px(8))
        clipToPadding = false
        addView(card)
    }

    fun setTone(label: String?) {
        tonePicker.visibility = View.GONE
        select(fixChip, label == null)
        select(toneChip, label != null)
        (toneChip.getChildAt(0) as TextView).text = label ?: "Tone"
    }

    /** A plain label in place of the struck-through text, e.g. "Reply ideas". */
    fun showHeading(text: String) {
        original.text = text
        original.paintFlags = original.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
    }

    fun showOriginal(text: String) {
        original.text = text
        original.paintFlags = original.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
    }

    fun showListening(partial: String?) {
        original.paintFlags = original.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
        original.text = partial ?: "Listening… speak now"
        showLoading("Listening…")
    }

    fun showLoading(label: String = "Writing…") {
        suggestion.visibility = View.GONE
        shimmer.visibility = View.VISIBLE
        if (!shimmerAnim.isStarted) shimmerAnim.start()
        hint.text = label
    }

    fun showMessage(msg: String) {
        stopShimmer()
        suggestion.visibility = View.VISIBLE
        suggestion.setTextColor(c.muted)
        suggestion.text = msg
        hint.text = ""
    }

    fun showSuggestion(text: String, index: Int, total: Int, by: String) {
        stopShimmer()
        suggestion.visibility = View.VISIBLE
        suggestion.setTextColor(c.text)
        suggestion.text = text
        hint.text = "Tap to use · ${index + 1} of $total · $by"
    }

    fun animateIn() {
        root.alpha = 0f
        root.translationY = 24 * dp
        root.animate().alpha(1f).translationY(0f).setDuration(180).setInterpolator(DecelerateInterpolator()).start()
    }

    fun dispose() = stopShimmer()

    private fun stopShimmer() {
        shimmerAnim.cancel()
        shimmer.alpha = 1f
        shimmer.visibility = View.GONE
    }

    // ---- small view helpers ----

    private fun rounded(color: Int, radius: Float) =
        GradientDrawable().apply { setColor(color); cornerRadius = radius * dp }

    private fun ripple(content: GradientDrawable?) =
        RippleDrawable(ColorStateList.valueOf(c.ripple), content, content ?: rounded(0xFFFFFFFF.toInt(), 20f))

    private fun bar(widthFraction: Float) = View(ctx).apply {
        background = rounded(c.accent and 0x33FFFFFF, 6f)
        val width = (ctx.resources.displayMetrics.widthPixels * 0.7f * widthFraction).toInt()
        layoutParams = LinearLayout.LayoutParams(width, px(12)).apply { bottomMargin = px(6) }
    }

    private fun chip(label: String, onTap: () -> Unit) = LinearLayout(ctx).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = px(36)
        setPadding(px(12), 0, px(10), 0)
        addView(TextView(ctx).apply { text = label; textSize = 13f })
        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = px(6) }
        setOnClickListener { onTap() }
        select(this, false)
    }.also { if (label == "Tone") it.addView(ImageView(ctx).apply {
        setImageResource(R.drawable.ic_expand)
        imageTintList = ColorStateList.valueOf(c.muted)
        layoutParams = LinearLayout.LayoutParams(px(18), px(18))
    }) }

    private fun select(chip: LinearLayout, on: Boolean) {
        chip.background = ripple(rounded(if (on) c.accentBg else c.chip, 18f))
        (chip.getChildAt(0) as TextView).setTextColor(if (on) c.selectedText else c.text)
    }

    private fun icon(res: Int, label: String, onTap: () -> Unit) = ImageView(ctx).apply {
        setImageResource(res)
        imageTintList = ColorStateList.valueOf(c.muted)
        setPadding(px(10), px(10), px(10), px(10))
        layoutParams = LinearLayout.LayoutParams(px(44), px(44))
        background = ripple(null)
        contentDescription = label
        setOnClickListener { onTap() }
    }
}
