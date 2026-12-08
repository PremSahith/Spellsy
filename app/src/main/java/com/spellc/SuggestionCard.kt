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

/** Colors for light and dark mode, picked to match the phone's setting. */
data class Palette(
    val surface: Int, val text: Int, val muted: Int, val border: Int,
    val accent: Int, val accentBg: Int, val chip: Int, val ripple: Int,
) {
    companion object {
        private val LIGHT = Palette(0xFFFFFFFF.toInt(), 0xFF1F1F1F.toInt(), 0xFF5F6368.toInt(), 0x1F000000,
            0xFF0B57D0.toInt(), 0xFFE8F0FE.toInt(), 0xFFF1F3F4.toInt(), 0x1F000000)
        private val DARK = Palette(0xFF2D2E31.toInt(), 0xFFE8EAED.toInt(), 0xFF9AA0A6.toInt(), 0x33FFFFFF,
            0xFFA8C7FA.toInt(), 0xFF243A5E.toInt(), 0xFF3C4043.toInt(), 0x33FFFFFF)

        fun of(ctx: Context) =
            if ((ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES) DARK else LIGHT
    }
}

/**
 * "Before and after" card: your text struck through, one suggestion below it,
 * then Fix / Tone chips and next, mic and close buttons. Pure view code; the service drives it.
 */
class SuggestionCard(
    private val ctx: Context,
    toneLabels: List<String>,
    onUse: () -> Unit,
    onNext: () -> Unit,
    onMic: () -> Unit,
    onClose: () -> Unit,
    private val onTone: (String?) -> Unit,
) {
    private val c = Palette.of(ctx)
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

    fun showSuggestion(text: String, index: Int, total: Int) {
        stopShimmer()
        suggestion.visibility = View.VISIBLE
        suggestion.setTextColor(c.text)
        suggestion.text = text
        hint.text = "Tap to use · ${index + 1} of $total"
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
        (chip.getChildAt(0) as TextView).setTextColor(if (on) c.accent else c.text)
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
