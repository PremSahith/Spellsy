package com.spellc

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsetsController
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.spellc.Sketch.INK
import com.spellc.Sketch.MUTED

/** Setup screen in a hand-drawn sketchbook style: a short intro, a 4-step checklist, how-to and style memory. */
class MainActivity : Activity() {

    private val dp by lazy { resources.displayMetrics.density }
    private fun px(v: Int) = (v * dp).toInt()

    /** One checklist row whose check mark, subtitle and key box are refreshed by [updateStatus]. */
    private class Step(val check: TextView, val note: TextView, var actions: View? = null)

    private lateinit var keyStep: Step
    private lateinit var accessStep: Step
    private lateinit var micStep: Step
    private lateinit var groqStep: Step
    private lateinit var styleNote: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val page = column().apply { setPadding(px(22), px(20), px(22), px(28)) }
        page.addView(header())
        page.addView(hero())

        page.addView(sectionTitle("Set up in 4 steps"))
        page.addView(card().apply {
            keyStep = keyRow(this, "Add your Gemini key", "Free from Google AI Studio. It stays on this phone.",
                Gemini.GEMINI_KEY, "Google", Gemini::keyWorks, "https://aistudio.google.com/apikey")
            divider(this)
            accessStep = row(this, "Turn on Spellsy",
                "Accessibility → Downloaded apps → Spellsy. Switch greyed out? Tap App info → ⋮ → Allow restricted settings.").also {
                it.actions = buttons(
                    inkButton("Open settings", primary = true) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                    inkButton("App info") {
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                    }).also(::addView)
            }
            divider(this)
            micStep = row(this, "Allow the microphone", "So you can speak a message instead of typing it.").also {
                it.actions = buttons(inkButton("Allow") { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1) }).also(::addView)
            }
            divider(this)
            groqStep = keyRow(this, "Groq backup (optional)", "Used only when Gemini is busy. Skip it if you like.",
                Gemini.GROQ_KEY, "Groq", Gemini::groqKeyWorks, "https://console.groq.com/keys")
        })

        page.addView(sectionTitle("How to use it"))
        page.addView(card().apply {
            for ((n, line) in listOf("Open a chat in WhatsApp or LinkedIn and type", "Tap the ✨ tab above your message box",
                    "Tap the suggestion. Done!").withIndex()) {
                addView(LinearLayout(this@MainActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, px(4), 0, px(4))
                    addView(Sketch.caveat(TextView(this@MainActivity), 26f).apply {
                        text = "${n + 1}"; setTextColor(Sketch.ACCENT); minWidth = px(28)
                    })
                    addView(Sketch.caveat(TextView(this@MainActivity), 21f, bold = false).apply { text = line; setTextColor(INK) })
                })
            }
            addView(Sketch.newsreader(TextView(this@MainActivity), 15f).apply {
                text = "Leave the box empty to get reply ideas, or tap the mic on the card to speak."
                setTextColor(MUTED)
                setPadding(0, px(8), 0, 0)
            })
        })

        page.addView(sectionTitle("Your style"))
        page.addView(card().apply {
            styleNote = Sketch.newsreader(TextView(this@MainActivity), 16f).apply { setTextColor(INK) }
            addView(styleNote)
            addView(buttons(inkButton("Reset my style") { Gemini.forgetPicks(this@MainActivity); updateStatus() })
                .apply { setPadding(0, px(12), 0, px(2)) })
        })

        page.addView(Sketch.caveat(TextView(this), 18f, bold = false).apply {
            text = "Spellsy · your words, just better"
            setTextColor(MUTED)
            gravity = Gravity.CENTER
            setPadding(0, px(28), 0, 0)
        })

        setContentView(ScrollView(this).apply {
            background = Sketch.Grid(24 * dp)
            addView(page)
            // Android 15+ draws apps edge to edge: keep text out from under the clock and gesture bar.
            setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars())
                v.setPadding(0, bars.top, 0, bars.bottom)
                insets
            }
        })
        // Light bars must be set after setContentView: before it the decor view doesn't exist yet.
        window.statusBarColor = Sketch.PAPER
        window.navigationBarColor = Sketch.PAPER
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.setSystemBarsAppearance(
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
    }

    private fun updateStatus() {
        val gemini = Gemini.savedKey(this).isNotEmpty()
        val groq = Gemini.savedKey(this, Gemini.GROQ_KEY).isNotEmpty()
        val on = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?.contains("$packageName/") == true
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        mark(keyStep, gemini, "Key saved.")
        mark(accessStep, on, "Spellsy is on.")
        mark(micStep, mic, "Microphone allowed.")
        mark(groqStep, groq, "Backup key saved.")
        val picks = Gemini.recentPicks(this).size
        styleNote.text = if (picks == 0) "Spellsy learns how you write from the suggestions you pick. Nothing learned yet."
            else "Learned your style from $picks of your picks. They stay on this phone."
    }

    /** Done steps get a green check, a short note, and their buttons tucked away. */
    private fun mark(step: Step, done: Boolean, doneNote: String) {
        Sketch.check(step.check, done)
        if (done) step.note.text = doneNote
        step.note.setTextColor(if (done) Sketch.GREEN else MUTED)
        step.actions?.visibility = if (done) View.GONE else View.VISIBLE
    }

    // ---- pieces ----

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun header() = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(ImageView(this@MainActivity).apply {
            setImageResource(R.drawable.ic_sparkle)
            imageTintList = ColorStateList.valueOf(Sketch.PAPER)
            setPadding(px(6), px(6), px(6), px(6))
            background = GradientDrawable().apply { setColor(0xFF0F6E56.toInt()); cornerRadius = 10 * dp }
            layoutParams = LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(10) }
        })
        addView(Sketch.caveat(TextView(this@MainActivity), 32f).apply { text = "Spellsy"; setTextColor(INK) })
    }

    private fun hero() = column().apply {
        setPadding(0, px(28), 0, px(4))
        addView(LinearLayout(this@MainActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(Sketch.caveat(TextView(this@MainActivity), 48f).apply { text = "Write it "; setTextColor(INK) })
            addView(Sketch.caveat(TextView(this@MainActivity), 48f).apply {
                text = "right"
                setTextColor(Sketch.RED)
                setPadding(px(14), px(2), px(14), px(2))
                background = Sketch.PenCircle(3 * dp)
            })
        })
        addView(Sketch.caveat(TextView(this@MainActivity), 24f, bold = false).apply {
            text = "without leaving the chat."
            setTextColor(Sketch.ACCENT)
        })
        addView(Sketch.newsreader(TextView(this@MainActivity), 17f).apply {
            text = "Spellsy fixes grammar, tone and phrasing right inside WhatsApp and LinkedIn. Set it up once below."
            setTextColor(MUTED)
            setPadding(0, px(12), 0, 0)
        })
    }

    private fun sectionTitle(title: String) = LinearLayout(this).apply {
        setPadding(0, px(32), 0, px(12))
        addView(Sketch.caveat(TextView(this@MainActivity), 28f).apply {
            text = title
            setTextColor(INK)
            setPadding(px(6), 0, px(6), 0)
            background = Sketch.Highlighter()
        })
    }

    private fun card() = column().apply {
        setPadding(px(18), px(14), px(22), px(20))
        background = Sketch.inkBox(this@MainActivity, Sketch.PAPER)
    }

    private fun divider(parent: LinearLayout) = parent.addView(View(this).apply {
        background = Sketch.dashedLine(this@MainActivity)
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, px(18))
    })

    /** Check mark + title + note; action views are added below it by the caller. */
    private fun row(parent: LinearLayout, title: String, note: String): Step {
        val check = TextView(this)
        val noteView = Sketch.newsreader(TextView(this), 15f).apply { text = note; setTextColor(MUTED) }
        parent.addView(LinearLayout(this).apply {
            setPadding(0, px(6), 0, px(4))
            addView(check, LinearLayout.LayoutParams(px(26), px(26)).apply { marginEnd = px(12); topMargin = px(4) })
            addView(column().apply {
                addView(Sketch.caveat(TextView(this@MainActivity), 23f).apply { text = title; setTextColor(INK) })
                addView(noteView)
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        })
        return Step(check, noteView)
    }

    /** A step with a key box, Save and "Get a free key"; Save checks the key with its provider first. */
    private fun keyRow(
        parent: LinearLayout, title: String, note: String, name: String, provider: String,
        works: (String) -> Boolean, getKeyUrl: String,
    ): Step {
        val step = row(parent, title, note)
        val input = EditText(this).apply {
            hint = "Paste your $provider key"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
            setTextColor(INK)
            setHintTextColor(0xFF9AA0A6.toInt())
            Sketch.newsreader(this, 16f)
            setPadding(px(14), px(10), px(14), px(14))
            background = Sketch.inkBox(this@MainActivity, Sketch.PAPER, radius = 10f, shadow = 3f)
        }
        val box = column().apply {
            setPadding(px(38), px(8), 0, 0)
            addView(input)
            addView(LinearLayout(this@MainActivity).apply {
                setPadding(0, px(10), 0, 0)
                addView(inkButton("Save", primary = true) { saveKey(input.text.toString().trim(), name, step.note, provider, works) })
                addView(inkButton("Get a free key") { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(getKeyUrl))) })
            })
        }
        parent.addView(box)
        return Step(step.check, step.note, box)
    }

    private fun buttons(vararg views: View) = LinearLayout(this).apply {
        setPadding(px(38), px(10), 0, px(2))
        views.forEach(::addView)
    }

    private fun inkButton(label: String, primary: Boolean = false, onTap: () -> Unit) =
        Sketch.caveat(TextView(this), 20f).apply {
            text = label
            setTextColor(if (primary) Sketch.PAPER else INK)
            gravity = Gravity.CENTER
            setPadding(px(16), px(4), px(20), px(8))
            minHeight = px(48)
            background = Sketch.inkBox(this@MainActivity, if (primary) INK else Sketch.PAPER, radius = 10f, shadow = 3f)
            foreground = Sketch.ripple(this@MainActivity, GradientDrawable().apply { cornerRadius = 10 * dp; setColor(-1) })
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = px(10) }
            isClickable = true
            setOnClickListener { onTap() }
        }

    /** Check the key with its provider before saving, so a typo shows up here and not mid-chat. */
    private fun saveKey(key: String, name: String, out: TextView, provider: String, works: (String) -> Boolean) {
        if (key.isEmpty()) { out.text = "Paste a key first."; return }
        out.text = "Checking key…"
        Thread {
            val ok = runCatching { works(key) }
            runOnUiThread {
                when {
                    ok.isFailure -> out.text = "Couldn't reach $provider. Check your internet and try again."
                    ok.getOrThrow() -> { Gemini.saveKey(this, key, name); updateStatus() }
                    else -> out.text = "$provider rejected this key. Copy it again and paste it here."
                }
            }
        }.start()
    }
}
