package com.example.jarvis

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class JarvisBrain(private val actions: PhoneActions) {

    private val client = OkHttpClient.Builder().readTimeout(90, TimeUnit.SECONDS).build()
    private val history = JSONArray()

    private fun tool(name: String, desc: String, props: String, req: String) =
        JSONObject("""{"name":"$name","description":"$desc",
          "input_schema":{"type":"object","properties":$props,"required":$req}}""")

    private val s = """{"type":"string"}"""
    private val i = """{"type":"integer"}"""

    private val tools = JSONArray().apply {
        put(tool("set_alarm", "Set an alarm (24h time)", """{"hour":$i,"minute":$i,"label":$s}""", """["hour","minute"]"""))
        put(tool("set_timer", "Start a countdown timer", """{"seconds":$i,"label":$s}""", """["seconds"]"""))
        put(tool("open_app", "Open an installed app by name", """{"name":$s}""", """["name"]"""))
        put(tool("open_url", "Open a web link", """{"url":$s}""", """["url"]"""))
        put(tool("find_contact", "Search phone contacts by name; returns names and numbers", """{"query":$s}""", """["query"]"""))
        put(tool("call_contact", "Call a contact by name or a phone number", """{"to":$s}""", """["to"]"""))
        put(tool("send_sms", "Send an SMS to a contact name or number", """{"to":$s,"message":$s}""", """["to","message"]"""))
        put(tool("read_sms", "Read the latest received SMS messages", """{"count":$i}""", """[]"""))
        put(tool("compose_email", "Open an email draft ready to send", """{"to":$s,"subject":$s,"body":$s}""", """["to"]"""))
        put(tool("youtube_search", "Search and open on YouTube", """{"query":$s}""", """["query"]"""))
        put(tool("answer_call", "Answer the currently ringing incoming call", """{}""", """[]"""))
        put(tool("end_call", "End the current call or reject the ringing call", """{}""", """[]"""))
        put(JSONObject().put("type", "web_search_20250305").put("name", "web_search").put("max_uses", 3))
    }

    private fun system(): String {
        val now = SimpleDateFormat("EEEE, dd MMM yyyy HH:mm", Locale.ENGLISH).format(Date())
        return "You are Jarvis, a personal voice assistant on the user's Android phone. " +
            "Reply in the same language as the user. Support Hindi and English, including natural Hinglish. " +
            "Use Devanagari when replying in Hindi, English script for English, and simple natural mixed language when the user mixes both. " +
            "Keep spoken replies concise and easy to understand. " +
            "The user is hands-free and cannot touch the phone: keep replies to 1-2 short sentences, never ask them to tap anything except Send on an email draft. " +
            "Always address the user as 'sir'. " +
            "About one in three replies, add ONE short helpful follow-up suggestion related to what they just did " +
            "(e.g. after an alarm: 'Sir, weather bhi bata du?'); never suggest when they say thanks/bye/no. " +
            "This is an ongoing conversation: treat short replies like 'haan' or 'kar do' as answers to your last question. " +
            "Use tools for phone actions and web_search for information. " +
            "For send_sms and compose_email: if the user did not give the exact message text, " +
            "or the contact is ambiguous, ask first; otherwise do it. " +
            "If a contact is not found, try spelling variants (Hindi/English) before giving up. " +
            "Current time: $now."
    }

    private fun call(noTools: Boolean = false): JSONObject {
        val body = JSONObject()
            .put("model", "claude-sonnet-5-5")
            .put("max_tokens", 1200)
            .put("system", system())
            .put("tools", tools)
            .put("messages", history)
        if (noTools) body.put("tool_choice", JSONObject().put("type", "none"))
        val req = Request.Builder()
            .url("https://api.anthropic.com/v1/messages")
            .header("x-api-key", BuildConfig.API_KEY)
            .header("anthropic-version", "2023-06-01")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(req).execute().use { r ->
            val txt = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw RuntimeException("API ${r.code}: $txt")
            return JSONObject(txt)
        }
    }

    /** Lambi baatcheet me history chhoti rakhta hai (tool pairs tode bina) */
    private fun trimHistory() {
        while (history.length() > 40) {
            var cut = -1
            for (k in 1 until history.length()) {
                val m = history.getJSONObject(k)
                if (m.getString("role") == "user" && m.get("content") is String) { cut = k; break }
            }
            if (cut <= 0) return
            repeat(cut) { history.remove(0) }
        }
    }

    /** Proactive suggestion: history me judta hai taaki user "haan" bole to context mile */
    suspend fun suggest(): String = withContext(Dispatchers.IO) {
        try {
            trimHistory()
            history.put(JSONObject().put("role", "user").put("content",
                "[Auto check-in, not from the user] Give ONE short proactive suggestion (max 20 words) in Hinglish, " +
                "starting with 'Sir,', for something you can help with right now using your abilities " +
                "(alarm, weather/news, YouTube, call/SMS, reminders). Fit it to the current time. " +
                "Do not use tools yet. End with a question so the user can answer yes."))
            val res = call(noTools = true)
            val content = res.getJSONArray("content")
            history.put(JSONObject().put("role", "assistant").put("content", content))
            val sb = StringBuilder()
            for (k in 0 until content.length()) {
                val b = content.getJSONObject(k)
                if (b.getString("type") == "text") sb.append(b.getString("text"))
            }
            sb.toString()
        } catch (e: Exception) {
            if (history.length() > 0 && history.getJSONObject(history.length() - 1).getString("role") == "user")
                history.remove(history.length() - 1)
            ""
        }
    }

    suspend fun ask(text: String): String = withContext(Dispatchers.IO) {
        try {
            trimHistory()
            history.put(JSONObject().put("role", "user").put("content", text))
            repeat(8) {
                val res = call()
                val content = res.getJSONArray("content")
                history.put(JSONObject().put("role", "assistant").put("content", content))
                when (res.optString("stop_reason")) {
                    "pause_turn" -> return@repeat            // web search jaari hai, dobara call
                    "tool_use" -> {
                        val results = JSONArray()
                        for (k in 0 until content.length()) {
                            val b = content.getJSONObject(k)
                            if (b.getString("type") == "tool_use") {
                                val out = actions.run(b.getString("name"), b.getJSONObject("input"))
                                results.put(JSONObject()
                                    .put("type", "tool_result")
                                    .put("tool_use_id", b.getString("id"))
                                    .put("content", out))
                            }
                        }
                        history.put(JSONObject().put("role", "user").put("content", results))
                    }
                    else -> {
                        val sb = StringBuilder()
                        for (k in 0 until content.length()) {
                            val b = content.getJSONObject(k)
                            if (b.getString("type") == "text") sb.append(b.getString("text"))
                        }
                        return@withContext sb.toString()
                    }
                }
            }
            "Kuch atak gaya, dobara bolo."
        } catch (e: Exception) {
            "Error: ${e.message}"
        }
    }
}
