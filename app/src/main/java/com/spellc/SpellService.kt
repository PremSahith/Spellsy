package com.spellc

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** Shows a floating tab while typing in a target app; tapping it opens a card of rewrites. */
class SpellService : AccessibilityService() {

    private val targets = setOf("com.whatsapp", "com.whatsapp.w4b", "com.linkedin.android")
    private val tones = listOf("Fix" to null, "Casual" to "casual", "Formal" to "formal",
        "Polite" to "polite", "Short" to "short and to the point", "Polished" to "polished and well-written")

    private val wm by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
    private val main = Handler(Looper.getMainLooper())
    private val dp by lazy { resources.displayMetrics.density }

    private var tab: View? = null
    private var card: View? = null
    private lateinit var results: LinearLayout
    private var original = ""
    private var chatLines = emptyList<String>()
    private var tone: String? = null
    private var requestId = 0
    private var recognizer: SpeechRecognizer? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        // Judge by the app in front, not the event source, so keyboard events don't make the tab flicker.
        val app = rootInActiveWindow?.packageName?.toString()
        if (app in targets && focusedInput() != null) showTab() else { hideTab(); hideCard() }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        hideTab(); hideCard()
        super.onDestroy()
    }

    private fun focusedInput(): AccessibilityNodeInfo? =
        findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }

    // Overlays never take focus, or the keyboard would close.
    private fun overlayParams(width: Int, gravity: Int, y: Int) = WindowManager.LayoutParams(
        width, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT,
    ).also { it.gravity = gravity; it.y = y }

    private fun rounded(color: Long, radius: Float = 16f) =
        GradientDrawable().apply { setColor(color.toInt()); cornerRadius = radius * dp }

    private fun px(v: Int) = (v * dp).toInt()

    // ---- tab ----

    private fun showTab() {
        if (tab != null) return
        val view = TextView(this).apply {
            text = "✨"
            textSize = 20f
            setPadding(px(12), px(10), px(10), px(10))
            background = GradientDrawable().apply {
                setColor(0xE06750A4.toInt())
                cornerRadii = floatArrayOf(20 * dp, 20 * dp, 0f, 0f, 0f, 0f, 20 * dp, 20 * dp)
            }
            contentDescription = "Rewrite message"
            setOnClickListener { onTabTap() }
        }
        wm.addView(view, overlayParams(WindowManager.LayoutParams.WRAP_CONTENT,
            Gravity.END or Gravity.CENTER_VERTICAL, px(-120)))
        tab = view
    }

    private fun hideTab() {
        tab?.let { wm.removeView(it) }
        tab = null
    }

    private fun onTabTap() {
        if (card != null) return hideCard()
        val node = focusedInput() ?: return toast("Tap the message box first")
        val text = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
        original = text
        tone = null
        chatLines = chatContext() // read before our card covers the screen
        showCard()
        // Empty box means the user wants to speak instead of type.
        if (text.isBlank()) listen() else request()
    }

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
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            return showMessage("Microphone is off. Open the spellC app and tap \"Allow microphone\".")
        if (!SpeechRecognizer.isRecognitionAvailable(this))
            return showMessage("No speech recognition service on this phone.")
        requestId++ // drop any rewrite still in flight
        stopListening()
        showMessage("🎤 Listening… speak now")
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onPartialResults(results: Bundle) {
                    if (card != null) firstResult(results)?.let { showMessage("🎤 $it") }
                }

                override fun onResults(results: Bundle) {
                    stopListening()
                    if (card == null) return
                    val spoken = firstResult(results)
                    if (spoken.isNullOrBlank()) return showMessage("Didn't catch that. Tap 🎤 to try again.")
                    original = spoken
                    request()
                }

                override fun onError(error: Int) {
                    stopListening()
                    if (card == null) return
                    showMessage(when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                            "Didn't catch that. Tap 🎤 to try again."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                            "Microphone blocked. Open the spellC app and tap \"Allow microphone\"."
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                            "No internet for speech. Check your connection."
                        else -> "Mic error $error. Tap 🎤 to try again."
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

    // ---- card ----

    private fun showCard() {
        val chips = LinearLayout(this)
        chips.addView(chip("🎤") { listen() })
        for ((label, value) in tones) chips.addView(chip(label) { tone = value; request() })
        chips.addView(chip("✕") { hideCard() })

        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val view = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(12), px(12), px(12), px(8))
            background = rounded(0xF0202124)
            addView(HorizontalScrollView(this@SpellService).apply {
                isHorizontalScrollBarEnabled = false
                addView(chips)
            })
            addView(results)
        }
        wm.addView(view, overlayParams(WindowManager.LayoutParams.MATCH_PARENT,
            Gravity.TOP, px(56)).also { it.horizontalMargin = 0.03f })
        card = view
    }

    private fun hideCard() {
        requestId++ // drop any reply still in flight
        stopListening()
        card?.let { wm.removeView(it) }
        card = null
    }

    private fun chip(label: String, onTap: () -> Unit) = TextView(this).apply {
        text = label
        setTextColor(0xFFFFFFFF.toInt())
        setPadding(px(14), px(6), px(14), px(6))
        background = rounded(0xFF3C4043, 20f)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = px(6) }
        setOnClickListener { onTap() }
    }

    private fun request() {
        if (original.isBlank()) return showMessage("Type a message or tap 🎤 to speak.")
        stopListening()
        val id = ++requestId
        val text = original
        val t = tone
        val ctx = chatLines
        showMessage("Thinking…")
        Thread {
            val result = runCatching { Gemini.rewrite(text, t, ctx) }
            main.post {
                if (id != requestId || card == null) return@post
                result.fold(::showOptions) { showMessage(it.message ?: "Something went wrong. Check your internet.") }
            }
        }.start()
    }

    private fun showMessage(msg: String) {
        results.removeAllViews()
        results.addView(TextView(this).apply {
            text = msg
            setTextColor(0xFFBDC1C6.toInt())
            setPadding(px(4), px(12), px(4), px(8))
        })
    }

    private fun showOptions(options: List<String>) {
        results.removeAllViews()
        for (option in options) results.addView(TextView(this).apply {
            text = option
            textSize = 15f
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(px(12), px(10), px(12), px(10))
            background = rounded(0xFF303134, 12f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(8) }
            setOnClickListener { replaceText(option); hideCard() }
        })
        results.addView(TextView(this).apply {
            text = Gemini.MODEL + if (chatLines.isEmpty()) " · no chat context" else " · read ${chatLines.size} chat lines"
            textSize = 10f
            setTextColor(0xFF9AA0A6.toInt())
            setPadding(px(4), px(6), 0, 0)
        })
    }

    private fun replaceText(fixed: String) {
        val node = focusedInput()
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, fixed)
        }
        if (node == null || !node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            // Fallback when the app refuses the replacement: user pastes once instead.
            (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText("spellC", fixed))
            toast("Couldn't replace. Copied, long-press to paste.")
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
