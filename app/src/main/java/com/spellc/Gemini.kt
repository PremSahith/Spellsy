package com.spellc

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Asks Gemini for 3 rewrites of a chat message. Blocking: call it off the main thread. */
object Gemini {
    const val MODEL = "gemini-3.5-flash-lite"

    private const val SYSTEM = """You fix chat messages the user is about to send on WhatsApp or LinkedIn.
Fix grammar, spelling and awkward phrasing. Keep the meaning, keep it short and natural like a real text message,
do not add new facts, greetings or sign-offs the user did not write. Write in English.
The message may be dictated by voice: drop filler words (uh, um, like, so, basically) and false starts.
If recent chat lines are given, use them only to understand what the user is replying to; never rewrite them.
Return exactly 3 different versions as a JSON array of strings."""

    fun rewrite(text: String, tone: String?, context: List<String> = emptyList()): List<String> {
        val key = BuildConfig.GEMINI_API_KEY
        if (key.isBlank()) throw IOException("No API key. Add GEMINI_API_KEY to local.properties and rebuild.")

        val toneLine = if (tone == null) "Keep the user's own tone." else "Make the tone: $tone."
        // Keep only the newest ~1500 chars of chat so the request stays small and fast.
        val chat = if (context.isEmpty()) "" else
            "Recent chat (\"Me\" is the user):\n${context.joinToString("\n").takeLast(1500)}\n\n"
        val body = JSONObject()
            .put("system_instruction", parts(SYSTEM))
            .put("contents", JSONArray().put(parts("$chat$toneLine\n\nMessage:\n$text").put("role", "user")))
            .put("generationConfig", JSONObject()
                .put("responseMimeType", "application/json")
                .put("responseSchema", JSONObject().put("type", "ARRAY").put("items", JSONObject().put("type", "STRING"))))

        val conn = URL("https://generativelanguage.googleapis.com/v1beta/models/$MODEL:generateContent")
            .openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 10_000
            conn.readTimeout = 20_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("x-goog-api-key", key)
            conn.outputStream.use { it.write(body.toString().toByteArray()) }

            val code = conn.responseCode
            val reply = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code == 429) throw IOException("Free limit reached for now. Try again in a minute.")
            if (code == 503) throw IOException("Gemini is busy right now. Tap a tone to retry.")
            if (code !in 200..299) throw IOException("Gemini error $code: ${errorMessage(reply)}")
            return parseOptions(reply)
        } finally {
            conn.disconnect()
        }
    }

    private fun parts(text: String) =
        JSONObject().put("parts", JSONArray().put(JSONObject().put("text", text)))

    private fun errorMessage(reply: String) =
        runCatching { JSONObject(reply).getJSONObject("error").getString("message") }.getOrDefault(reply.take(200))

    fun parseOptions(reply: String): List<String> {
        val text = JSONObject(reply).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
        val arr = JSONArray(text)
        return (0 until arr.length()).map { arr.getString(it).trim() }.filter { it.isNotEmpty() }.take(3)
            .ifEmpty { throw IOException("Gemini returned no suggestions.") }
    }
}
