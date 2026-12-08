package com.spellc

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/** Asks Gemini (then Groq as a backup) for 3 rewrites of a chat message. Blocking: call it off the main thread. */
object Gemini {
    /** The suggestions plus which AI wrote them, shown on the card. */
    data class Rewrite(val options: List<String>, val by: String)

    // Tried in order: free models are often busy or rate-limited, so fall through to the next.
    private val MODELS = listOf("gemini-3.5-flash-lite", "gemini-flash-lite-latest", "gemini-3.1-flash-lite")
    private const val GROQ_MODEL = "openai/gpt-oss-120b"

    // The main model usually answers in about a second but sometimes stalls for 10s+, and busy backups
    // can take 18s just to say "busy". So after this long, ask the next model too; first answer wins.
    private const val HEDGE_MS = 1500L
    private val pool = Executors.newCachedThreadPool()

    /** A failure worth retrying on another model (busy, over the free limit, server error, too slow). */
    private class Retriable(message: String) : IOException(message)

    private const val SYSTEM = """You help the user write chat messages on WhatsApp or LinkedIn. Write in English.
Usually you fix a message they typed: fix grammar, spelling and awkward phrasing. Keep the meaning, keep it short
and natural like a real text message, and do not add new facts, greetings or sign-offs the user did not write.
The message may be dictated by voice: drop filler words (uh, um, like, so, basically) and false starts.
When asked for reply ideas instead, write short, natural replies to the latest message, without inventing plans or facts.
If recent chat lines are given, use them only to understand the conversation; never rewrite them.
Return exactly 3 different versions, best first: the first is the most natural one the user would most likely send."""

    private const val PREFS = "spellc"
    const val GEMINI_KEY = "gemini_key"
    const val GROQ_KEY = "groq_key"

    /** The user's own keys, pasted in the setup screen and kept in app-private storage. */
    fun savedKey(ctx: Context, name: String = GEMINI_KEY): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(name, null).orEmpty()

    fun saveKey(ctx: Context, key: String, name: String = GEMINI_KEY) =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(name, key.trim()).apply()

    private const val PICKS = "picks"
    private const val MAX_PICKS = 8

    /** Remember a suggestion the user chose, so later ones lean toward their style. Stays on the phone. */
    fun rememberPick(ctx: Context, text: String) {
        val picks = (recentPicks(ctx) + text.take(200)).takeLast(MAX_PICKS)
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(PICKS, JSONArray(picks).toString()).apply()
    }

    fun recentPicks(ctx: Context): List<String> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(PICKS, null) ?: return emptyList()
        return runCatching { JSONArray(raw).let { a -> (0 until a.length()).map(a::getString) } }.getOrDefault(emptyList())
    }

    fun forgetPicks(ctx: Context) =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(PICKS).apply()

    /** True if Groq accepts the key. Blocking: call it off the main thread. */
    fun groqKeyWorks(key: String): Boolean {
        val conn = URL("https://api.groq.com/openai/v1/models").openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            conn.setRequestProperty("Authorization", "Bearer $key")
            conn.setRequestProperty("User-Agent", "Spellsy")
            conn.responseCode == 200
        } finally {
            conn.disconnect()
        }
    }

    /** True if Google accepts the key. Blocking: call it off the main thread. */
    fun keyWorks(key: String): Boolean {
        val conn = URL("https://generativelanguage.googleapis.com/v1beta/models/${MODELS[0]}")
            .openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            conn.setRequestProperty("x-goog-api-key", key)
            conn.responseCode == 200
        } finally {
            conn.disconnect()
        }
    }

    /** Fixes [text], or suggests replies to the chat when [text] is blank. */
    fun rewrite(
        key: String, text: String, tone: String?, context: List<String> = emptyList(),
        groqKey: String = "", picks: List<String> = emptyList(),
    ): Rewrite {
        if (key.isBlank() && groqKey.isBlank())
            throw IOException("No API key yet. Open the Spellsy app and paste your Gemini key.")

        val toneLine = if (tone == null) "Keep the user's own tone." else "Make the tone: $tone."
        // Keep only the newest ~1500 chars of chat so the request stays small and fast.
        val chat = if (context.isEmpty()) "" else
            "Recent chat (\"Me\" is the user):\n${context.joinToString("\n").takeLast(1500)}\n\n"
        // Past picks go in the system text: in the user turn the model echoes them back as answers.
        val system = if (picks.isEmpty()) SYSTEM else SYSTEM +
            "\n\nThe user's writing style, from messages they sent before (copy the style only, never these words or ideas):\n" +
            picks.joinToString("\n") { "- $it" }
        val task = if (text.isBlank()) "Give 3 reply ideas the user could send next." else "Message:\n$text"
        val prompt = "$chat$toneLine\n\n$task"
        val body = JSONObject()
            .put("system_instruction", parts("$system\nReply as a JSON array of strings."))
            .put("contents", JSONArray().put(parts(prompt).put("role", "user")))
            .put("generationConfig", JSONObject()
                .put("responseMimeType", "application/json")
                .put("responseSchema", JSONObject().put("type", "ARRAY").put("items", JSONObject().put("type", "STRING"))))

        // Order: the main Gemini model, then Groq (fast, rarely busy), then the other Gemini models.
        val attempts = buildList<Pair<String, () -> List<String>>> {
            if (key.isNotBlank()) add("Gemini" to { call(MODELS[0], key, body) })
            if (groqKey.isNotBlank()) add("Groq" to { callGroq(groqKey, system, prompt) })
            if (key.isNotBlank()) MODELS.drop(1).forEach { m -> add("Gemini" to { call(m, key, body) }) }
        }
        return race(attempts)
    }

    /**
     * Runs the attempts in order, but whenever the running ones take longer than [HEDGE_MS], or one
     * fails as busy/slow, the next one starts too. The first answer wins; the rest are cancelled.
     */
    private fun race(attempts: List<Pair<String, () -> List<String>>>): Rewrite {
        val done = ExecutorCompletionService<Rewrite>(pool)
        val started = mutableListOf<Future<Rewrite>>()
        var next = 0
        var running = 0
        var last: IOException = Retriable("Gemini is busy right now. Tap here to retry.")

        fun startNext() {
            if (next >= attempts.size) return
            val (by, run) = attempts[next++]
            started += done.submit(Callable { Rewrite(run(), by) })
            running++
        }

        try {
            startNext()
            while (running > 0) {
                val finished = done.poll(HEDGE_MS, TimeUnit.MILLISECONDS)
                if (finished == null) { startNext(); continue }  // still waiting: ask the next model as well
                running--
                try {
                    return finished.get()
                } catch (e: ExecutionException) {
                    last = when (val cause = e.cause) {
                        is Retriable -> cause
                        is java.net.SocketTimeoutException -> Retriable("AI is slow right now. Tap here to retry.")
                        is org.json.JSONException -> Retriable("The AI returned no suggestions. Tap here to retry.")
                        is IOException -> throw cause  // a real error (bad key, no internet): say so now
                        else -> throw IOException(cause?.message ?: "Something went wrong.", cause)
                    }
                    startNext()
                }
            }
            throw last
        } finally {
            started.forEach { it.cancel(true) }
        }
    }

    /** Groq's OpenAI-style chat API; JSON mode needs an object, so the 3 versions come back under "options". */
    private fun callGroq(key: String, system: String, prompt: String): List<String> {
        val body = JSONObject()
            .put("model", GROQ_MODEL)
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", "$system\nReply as JSON: {\"options\": [\"...\", \"...\", \"...\"]}"))
                .put(JSONObject().put("role", "user").put("content", prompt)))
            .put("response_format", JSONObject().put("type", "json_object"))
        val conn = URL("https://api.groq.com/openai/v1/chat/completions").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 10_000
            conn.readTimeout = 12_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Authorization", "Bearer $key")
            conn.setRequestProperty("User-Agent", "Spellsy")
            conn.outputStream.use { it.write(body.toString().toByteArray()) }

            val code = conn.responseCode
            val reply = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code == 429) throw Retriable("Free limit reached for now. Try again in a minute.")
            if (code >= 500) throw Retriable("AI is busy right now. Tap here to retry.")
            if (code !in 200..299) throw IOException("Groq error $code: ${errorMessage(reply)}")
            val content = JSONObject(reply).getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getString("content")
            return strings(JSONObject(content).getJSONArray("options"))
        } finally {
            conn.disconnect()
        }
    }

    private fun call(model: String, key: String, body: JSONObject): List<String> {
        val conn = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            .openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 10_000
            conn.readTimeout = 12_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("x-goog-api-key", key)
            conn.outputStream.use { it.write(body.toString().toByteArray()) }

            val code = conn.responseCode
            val reply = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code == 429) throw Retriable("Free limit reached for now. Try again in a minute.")
            if (code >= 500 || code == 404) throw Retriable("Gemini is busy right now. Tap here to retry.")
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
        return strings(JSONArray(text))
    }

    private fun strings(arr: JSONArray) =
        (0 until arr.length()).map { arr.getString(it).trim() }.filter { it.isNotEmpty() }.take(3)
            .ifEmpty { throw IOException("The AI returned no suggestions.") }
}
