package com.spellc

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast

/** Shows a floating tab while typing in a target app; tapping it opens a before/after suggestion card. */
class SpellService : AccessibilityService() {

    private val targets = setOf("com.whatsapp", "com.whatsapp.w4b", "com.linkedin.android")
    private val tones = mapOf("Casual" to "casual", "Formal" to "formal", "Polite" to "polite",
        "Short" to "short and to the point", "Polished" to "polished and well-written")

    private val wm by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
    private val main = Handler(Looper.getMainLooper())
    private val dp by lazy { resources.displayMetrics.density }
    private fun px(v: Int) = (v * dp).toInt()

    private var tab: View? = null
    private var card: SuggestionCard? = null
    private var original = ""
    private var chatLines = emptyList<String>()
    private var tone: String? = null // tone label, null = just fix
    private var options = emptyList<String>()
    private var answeredBy = ""
    private var index = 0
    private var requestId = 0
    private var recognizer: SpeechRecognizer? = null
    private var currentApp: String? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        refresh()
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) onTypedWhileCardOpen()
    }

    /** If the user keeps typing while the card is open, its suggestion is stale: say so instead of applying it. */
    private fun onTypedWhileCardOpen() {
        val c = card ?: return
        if (recognizer != null) return // speaking, not typing
        val now = currentText()
        if (now == original || now.isBlank()) return
        original = now
        requestId++ // drop any reply for the old text
        options = emptyList()
        c.showOriginal(now)
        c.showMessage("Message changed. Tap here to update.")
    }

    private fun currentText(): String =
        focusedInput()?.let { if (it.isShowingHintText) "" else it.text?.toString() }.orEmpty()

    override fun onInterrupt() {}

    override fun onDestroy() {
        hideTab(); hideCard(); hideUndo()
        super.onDestroy()
    }

    /** Show the tab only while typing in a target app, and keep it sitting just above the message box. */
    private fun refresh() {
        // Judge by the app in front, not the event source, so keyboard events don't make the tab flicker.
        val app = rootInActiveWindow?.packageName?.toString()
        if (app !in targets || focusedInput() == null || !keyboardOpen()) { hideTab(); hideCard(); hideUndo(); return }
        currentApp = app
        if (card != null) return
        val y = aboveInputY()
        val view = tab ?: return showTab(y)
        val params = view.layoutParams as WindowManager.LayoutParams
        if (params.y != y) { params.y = y; wm.updateViewLayout(view, params) }
    }

    private fun keyboardOpen() = windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }

    private fun focusedInput(): AccessibilityNodeInfo? =
        findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }

    /** Distance from the bottom of the screen to just above the message box. */
    private fun aboveInputY(): Int {
        val box = Rect().also { r -> focusedInput()?.getBoundsInScreen(r) ?: return px(320) }
        val screenHeight = if (Build.VERSION.SDK_INT >= 30) wm.maximumWindowMetrics.bounds.height()
            else resources.displayMetrics.heightPixels
        return screenHeight - box.top + px(4)
    }

    // Overlays never take focus (or the keyboard would close) and use whole-screen coordinates.
    private fun overlayParams(width: Int, gravity: Int, y: Int) = WindowManager.LayoutParams(
        width, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).also {
        it.gravity = gravity
        it.y = y
        if (Build.VERSION.SDK_INT >= 30) it.fitInsetsTypes = 0
    }

    // ---- tab ----

    private fun showTab(y: Int) {
        val palette = Palette.of(this, currentApp)
        val view = ImageView(this).apply {
            setImageResource(R.drawable.ic_sparkle)
            imageTintList = ColorStateList.valueOf(0xFFFFFFFF.toInt())
            setPadding(px(9), px(9), px(7), px(9))
            background = GradientDrawable().apply {
                setColor(palette.accent)
                cornerRadii = floatArrayOf(18 * dp, 18 * dp, 0f, 0f, 0f, 0f, 18 * dp, 18 * dp)
            }
            elevation = 4 * dp
            alpha = 0.95f
            contentDescription = "Rewrite message"
            setOnClickListener { onTabTap() }
        }
        wm.addView(view, overlayParams(px(36), Gravity.BOTTOM or Gravity.END, y))
        tab = view
    }

    private fun hideTab() {
        tab?.let { wm.removeView(it) }
        tab = null
    }

    private fun onTabTap() {
        if (focusedInput() == null) return toast("Tap the message box first")
        val text = currentText()
        original = text
        tone = null
        chatLines = chatContext() // read before our card covers the screen
        showCard()
        // Empty box: suggest replies to the chat; with no chat to reply to, listen instead.
        if (text.isBlank() && chatLines.isEmpty()) listen() else request()
    }

    // ---- card ----

    private fun showCard() {
        val c = SuggestionCard(this, Palette.of(this, currentApp), tones.keys.toList(),
            onUse = ::useSuggestion,
            onNext = ::nextSuggestion,
            onMic = ::listen,
            onClose = { hideCard(); refresh() },
            onTone = { label -> tone = label; card?.setTone(label); request() },
        )
        c.setTone(null)
        hideTab()
        wm.addView(c.root, overlayParams(WindowManager.LayoutParams.MATCH_PARENT,
            Gravity.BOTTOM, aboveInputY() - px(8)))
        c.animateIn()
        card = c
    }

    private fun hideCard() {
        requestId++ // drop any reply still in flight
        stopListening()
        card?.let { it.dispose(); wm.removeView(it.root) }
        card = null
    }

    private fun useSuggestion() {
        val pick = options.getOrNull(index) ?: return request() // tapping an error retries
        val before = currentText()
        val replaced = replaceText(pick)
        if (replaced) Gemini.rememberPick(this, pick)
        hideCard()
        refresh()
        if (replaced) showUndo(before)
    }

    // ---- undo ----

    private var undo: View? = null
    private val autoHideUndo = Runnable { hideUndo() }

    /** A small "Replaced · Undo" pill for a few seconds after a suggestion is used. */
    private fun showUndo(before: String) {
        hideUndo()
        val palette = Palette.of(this, currentApp)
        val view = TextView(this).apply {
            text = android.text.SpannableStringBuilder("Replaced   ").apply {
                val start = length
                append("Undo")
                setSpan(android.text.style.ForegroundColorSpan(palette.selectedText), start, length, 0)
                setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), start, length, 0)
            }
            textSize = 14f
            setTextColor(palette.text)
            setPadding(px(18), px(10), px(18), px(10))
            background = GradientDrawable().apply {
                setColor(palette.surface); cornerRadius = 20 * dp; setStroke(px(1), palette.border)
            }
            elevation = 6 * dp
            contentDescription = "Undo replacement"
            setOnClickListener { replaceText(before); hideUndo() }
        }
        wm.addView(view, overlayParams(WindowManager.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, aboveInputY() + px(4)))
        undo = view
        main.postDelayed(autoHideUndo, 4000)
    }

    private fun hideUndo() {
        main.removeCallbacks(autoHideUndo)
        undo?.let { wm.removeView(it) }
        undo = null
    }

    /** Cycle through the 3 suggestions; after the last one, fetch a fresh set. */
    private fun nextSuggestion() {
        if (options.isEmpty() || index == options.lastIndex) return request()
        index++
        card?.showSuggestion(options[index], index, options.size, answeredBy)
    }

    private fun request() {
        val c = card ?: return
        if (original.isBlank() && chatLines.isEmpty()) return c.showMessage("Type a message or tap the mic to speak.")
        stopListening()
        val id = ++requestId
        val text = original
        val t = tone?.let(tones::get)
        val ctx = chatLines
        val picks = Gemini.recentPicks(this)
        val key = Gemini.savedKey(this)
        val groqKey = Gemini.savedKey(this, Gemini.GROQ_KEY)
        options = emptyList()
        if (text.isBlank()) c.showHeading("Reply ideas") else c.showOriginal(text)
        c.showLoading()
        Thread {
            val result = runCatching { Gemini.rewrite(key, text, t, ctx, groqKey, picks) }
            main.post {
                val card = card
                if (id != requestId || card == null) return@post
                result.fold({
                    options = it.options
                    answeredBy = it.by
                    index = 0
                    card.showSuggestion(options[0], 0, options.size, answeredBy)
                }) { card.showMessage(errorText(it)) }
            }
        }.start()
    }

    /** Puts [fixed] in the message box; returns false if it had to fall back to the clipboard. */
    private fun replaceText(fixed: String): Boolean {
        val node = focusedInput()
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, fixed)
        }
        if (node != null && node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return true
        // Fallback when the app refuses the replacement: user pastes once instead.
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText("Spellsy", fixed))
        toast("Couldn't replace. Copied, long-press to paste.")
        return false
    }

    private fun errorText(e: Throwable) = when (e) {
        is java.net.UnknownHostException, is java.net.ConnectException -> "No internet. Tap here to retry."
        else -> e.message ?: "Something went wrong. Tap here to retry."
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    // ---- chat context ----

    private val timestamp = Regex("""^\d{1,2}[:.]\d{2}(\s?[ap]\.?m\.?)?$""", RegexOption.IGNORE_CASE)

    /**
     * Last visible messages as "Me: …" / "Them: …", read from the biggest scrolling list on screen.
     * shortcut: guesses who sent a message by bubble position (right side = me), which fits
     * WhatsApp and LinkedIn; upgrade to per-app view ids if a layout change breaks it.
     */
    private fun chatContext(): List<String> {
        val root = rootInActiveWindow ?: return emptyList()
        val list = biggestScrollable(root) ?: return emptyList()
        val width = resources.displayMetrics.widthPixels
        val lines = mutableListOf<String>()
        collectText(list) { text, bounds ->
            val mine = (width - bounds.right) < bounds.left // closer to the right edge
            lines += (if (mine) "Me: " else "Them: ") + text
        }
        return lines.takeLast(10)
    }

    private fun biggestScrollable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestArea = 0
        fun walk(n: AccessibilityNodeInfo) {
            if (n.isScrollable) {
                val r = Rect().also(n::getBoundsInScreen)
                if (r.width() * r.height() > bestArea) { best = n; bestArea = r.width() * r.height() }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let(::walk)
        }
        walk(node)
        return best
    }

    private fun collectText(node: AccessibilityNodeInfo, add: (String, Rect) -> Unit) {
        val text = node.text?.toString()?.trim().orEmpty()
        if (text.isNotEmpty() && !node.isEditable && !timestamp.matches(text)) {
            add(text, Rect().also(node::getBoundsInScreen))
        }
        for (i in 0 until node.childCount) node.getChild(i)?.let { collectText(it, add) }
    }

    // ---- voice ----

    private fun listen() {
        val c = card ?: return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            return c.showMessage("Microphone is off. Open the Spellsy app and tap \"Allow microphone\".")
        if (!SpeechRecognizer.isRecognitionAvailable(this))
            return c.showMessage("No speech recognition service on this phone.")
        requestId++ // drop any rewrite still in flight
        options = emptyList()
        stopListening()
        c.showListening(null)
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onPartialResults(results: Bundle) {
                    firstResult(results)?.let { card?.showListening(it) }
                }

                override fun onResults(results: Bundle) {
                    stopListening()
                    val card = card ?: return
                    val spoken = firstResult(results)
                    if (spoken.isNullOrBlank()) return card.showMessage("Didn't catch that. Tap the mic to try again.")
                    original = spoken
                    request()
                }

                override fun onError(error: Int) {
                    stopListening()
                    card?.showMessage(when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                            "Didn't catch that. Tap the mic to try again."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                            "Microphone blocked. Open the Spellsy app and tap \"Allow microphone\"."
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                            "No internet for speech. Check your connection."
                        else -> "Mic error $error. Tap the mic to try again."
                    })
                }

                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true))
        }
    }

    private fun firstResult(b: Bundle) =
        b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()

    private fun stopListening() {
        recognizer?.destroy()
        recognizer = null
    }
}
