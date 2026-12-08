package com.spellc

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Setup screen: tells the user whether the service is on and opens the right settings pages. */
class MainActivity : Activity() {

    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dp = resources.displayMetrics.density.toInt()
        status = TextView(this).apply { textSize = 18f }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24 * dp, 64 * dp, 24 * dp, 24 * dp)
            addView(status)
            addView(TextView(this@MainActivity).apply {
                text = "\n1. Tap \"Accessibility settings\", find spellC under Downloaded apps, turn it on.\n" +
                    "2. If the switch is greyed out: tap \"App info\", then ⋮ → Allow restricted settings, and try again.\n" +
                    "3. Tap \"Allow microphone\" so you can speak messages.\n" +
                    "4. Open WhatsApp, type a message (or leave it empty to speak), tap the ✨ tab.\n"
            })
            addView(Button(this@MainActivity).apply {
                text = "Accessibility settings"
                setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            })
            addView(Button(this@MainActivity).apply {
                text = "Allow microphone"
                setOnClickListener { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1) }
            })
            addView(Button(this@MainActivity).apply {
                text = "App info"
                setOnClickListener {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                }
            })
        })
    }

    override fun onResume() {
        super.onResume()
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?.contains("$packageName/") == true
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        status.text = (if (enabled) "✅ spellC is ON" else "⚠️ spellC is OFF") +
            (if (mic) "\n✅ Microphone allowed" else "\n⚠️ Microphone not allowed")
    }
}
