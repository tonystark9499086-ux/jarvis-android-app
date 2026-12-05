package com.example.jarvis

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Locale
import kotlin.random.Random

/**
 * Hands-free Jarvis: hamesha sunta rehta hai. "Jarvis" bolo -> command lo -> jawab bolo.
 * Incoming call par khud poochta hai: "Utha lu ya kaat du?"
 */
class JarvisService : Service() {

    companion object {
        @Volatile var instance: JarvisService? = null
    }

    private enum class Mode { WAKE, COMMAND, CALL }

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var sr: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var cpuWakeLock: PowerManager.WakeLock? = null
    private lateinit var actions: PhoneActions
    private lateinit var brain: JarvisBrain

    private var mode = Mode.WAKE
    private var speaking = false
    private var busy = false
    private var stopped = false
    private var callTries = 0
    private var lastAnnounce = 0L
    private var lastInteraction = System.currentTimeMillis()
    private var lastSuggest = 0L

    // Har 45 min me check: kabhi kabhi khud se ek suggestion
    private val suggestRunnable = object : Runnable {
        override fun run() {
            maybeSuggest()
            main.postDelayed(this, 45 * 60 * 1000L)
        }
    }

    private val wake = Regex(
        "jarvis|jarvish|jaarvis|zarvis|jarwis|जार्विस|जारविस|जार्विश|जर्विस|जारवीस",
        RegexOption.IGNORE_CASE
    )

    // Hindi-first bilingual recognition. On newer Android speech services, allow
    // automatic language detection so English commands can also be understood.
    private val recIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "hi-IN")
        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)

    private val listenRunnable = Runnable {
        if (!stopped && !speaking && !busy) {
            try { sr?.startListening(recIntent) } catch (_: Exception) { }
        }
    }

    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int) = START_STICKY

    override fun onCreate() {
        super.onCreate()
        instance = this
        startAsForeground()
        // Keep the CPU awake while the user has explicitly started hands-free
        // listening. This allows recognition to continue with the display off.
        val pm = getSystemService(PowerManager::class.java)
        cpuWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Jarvis:VoiceListening")
            .apply {
                setReferenceCounted(false)
                acquire(8 * 60 * 60 * 1000L) // safety timeout: 8 hours
            }
        actions = PhoneActions(applicationContext)
        brain = JarvisBrain(actions)
        main.postDelayed(suggestRunnable, 30 * 60 * 1000L)

        sr = SpeechRecognizer.createSpeechRecognizer(this).also { r ->
            r.setRecognitionListener(object : RecognitionListener {
                override fun onResults(b: Bundle) {
                    val t = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull().orEmpty()
                    handle(t)
                }
                override fun onError(e: Int) = onRecError(e)
                override fun onReadyForSpeech(p: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(p: Bundle?) {}
                override fun onEvent(t: Int, p: Bundle?) {}
            })
        }

        tts = TextToSpeech(this) { st ->
            if (st == TextToSpeech.SUCCESS) {
                configureVoice("Jarvis taiyaar hai")
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onError(id: String?) = afterSpeech()
                    override fun onDone(id: String?) = afterSpeech()
                })
                ttsReady = true
                say("Jarvis taiyaar hai")
            } else listen()
        }
    }

    override fun onDestroy() {
        stopped = true
        instance = null
        main.removeCallbacksAndMessages(null)
        scope.cancel()
        sr?.destroy()
        tts?.shutdown()
        try { if (cpuWakeLock?.isHeld == true) cpuWakeLock?.release() } catch (_: Exception) { }
        cpuWakeLock = null
        super.onDestroy()
    }

    // ---------- foreground notification ----------
    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("jarvis", "Jarvis", NotificationManager.IMPORTANCE_LOW)
        )
        val n = Notification.Builder(this, "jarvis")
            .setContentTitle("Jarvis chalu hai")
            .setContentText("\"Jarvis\" bolke command do")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else startForeground(1, n)
    }

    // ---------- listen / speak ----------
    private fun listen(delay: Long = 0) {
        main.removeCallbacks(listenRunnable)
        main.postDelayed(listenRunnable, delay)
    }

    /** Deep, calm assistant voice. Android uses the installed TTS engine/voice;
     * pitch and rate are tuned here, while locale follows the script of the reply. */
    private fun configureVoice(text: String) {
        val engine = tts ?: return
        val hasHindiScript = Regex("[\\u0900-\\u097F]").containsMatchIn(text)
        val locale = if (hasHindiScript) Locale("hi", "IN") else Locale("en", "IN")
        val availability = engine.isLanguageAvailable(locale)
        if (availability >= TextToSpeech.LANG_AVAILABLE) {
            engine.language = locale
        } else {
            engine.language = Locale("en", "US")
        }
        engine.setPitch(0.82f)       // lower/deeper tone
        engine.setSpeechRate(0.92f)  // slightly measured delivery
    }

    private fun say(text: String) {
        val clean = text.replace(Regex("[*#_`]"), "").take(3500)
        if (!ttsReady || clean.isBlank()) { afterSpeech(); return }
        speaking = true
        sr?.cancel()
        configureVoice(clean)
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "u" + System.nanoTime())
    }

    private fun afterSpeech() {
        main.post { speaking = false; listen(300) }
    }

    private fun onRecError(e: Int) {
        if (stopped) return
        when (e) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                if (mode == Mode.COMMAND) mode = Mode.WAKE
                if (mode == Mode.CALL) {
                    callTries++
                    if (callTries < 3) { say("Utha lu ya kaat du?"); return }
                    mode = Mode.WAKE
                }
                listen(200)
            }
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> { sr?.cancel(); listen(700) }
            SpeechRecognizer.ERROR_CLIENT -> listen(500)
            else -> listen(2000)
        }
    }

    // ---------- logic ----------
    private fun handle(text: String) {
        if (text.isBlank()) { listen(200); return }
        lastInteraction = System.currentTimeMillis()
        when (mode) {
            Mode.WAKE -> {
                val cmd = afterWake(text)
                when {
                    cmd == null -> listen(100)
                    cmd.isBlank() -> { mode = Mode.COMMAND; say("Yes sir") }
                    else -> process(cmd)
                }
            }
            // Conversation chalu hai: wake word dobara bolne ki zaroorat nahi
            Mode.COMMAND -> {
                if (isEnd(text)) { mode = Mode.WAKE; say("Okay sir") }
                else {
                    val c = afterWake(text) ?: text
                    if (c.isBlank()) say("Yes sir") else process(c)
                }
            }
            Mode.CALL -> decideCall(text)
        }
    }

    private fun afterWake(text: String): String? {
        val m = wake.find(text) ?: return null
        return (text.substring(0, m.range.first) + " " + text.substring(m.range.last + 1)).trim()
    }

    private fun process(cmd: String) {
        busy = true
        ChatLog.add(true, cmd)
        scope.launch {
            val reply = brain.ask(cmd)
            ChatLog.add(false, reply)
            busy = false
            lastInteraction = System.currentTimeMillis()
            if (mode != Mode.CALL) mode = Mode.COMMAND   // follow-up ke liye sunta rahe
            say(reply)
        }
    }

    /** "bas", "thanks", "nahi" jaise chhote jawab = conversation khatam */
    private fun isEnd(text: String): Boolean {
        val words = text.lowercase().replace(Regex("[^\\p{L}\\p{N}' ]"), " ").trim().split(Regex("\\s+"))
        if (words.size > 4) return false
        val padded = " " + words.joinToString(" ") + " "
        val ends = listOf(
            "bas", "thanks", "thank you", "dhanyawad", "shukriya", "stop", "bye", "cancel",
            "nahi", "nahin", "no", "rehne do", "rehne de", "chhodo", "chhod do", "ruk jao", "that's all",
            "बस", "थैंक्स", "धन्यवाद", "शुक्रिया", "नहीं", "रहने दो", "छोड़ो", "रुक जाओ"
        )
        return ends.any { padded.contains(" $it ") }
    }

    /** Kabhi kabhi khud se suggestion: subah 8 se raat 10 baje ke beech, idle hone par, call me nahi */
    private fun maybeSuggest() {
        val prefs = getSharedPreferences("jarvis", MODE_PRIVATE)
        if (!prefs.getBoolean("suggest", true)) return
        val now = System.currentTimeMillis()
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val am = getSystemService(AudioManager::class.java)
        if (mode != Mode.WAKE || busy || speaking) return
        if (hour !in 8..21) return
        if (am.mode != AudioManager.MODE_NORMAL) return          // call chal raha ya ring ho raha
        if (now - lastInteraction < 25 * 60 * 1000L) return
        if (now - lastSuggest < 90 * 60 * 1000L) return
        if (Random.nextInt(100) >= 60) return
        lastSuggest = now
        busy = true
        scope.launch {
            val s = brain.suggest()
            busy = false
            if (s.isNotBlank() && mode == Mode.WAKE) {
                ChatLog.add(false, s)
                mode = Mode.COMMAND                               // user "haan" bole to aage badhe
                say(s)
            } else listen()
        }
    }

    private fun decideCall(text: String) {
        val t = text.lowercase()
        val no = listOf("kaat", "kat ", "cut", "reject", "nahi", "nahin", "mat", "decline", "band", "no", "नहीं", "काट", "मत")
        val yes = listOf("utha", "uthao", "uthalo", "haan", "han", "ha ", "receive", "answer", "pick", "yes", "ok", "उठा", "हाँ", "हां")
        when {
            no.any { t.contains(it) } -> {
                actions.run("end_call", org.json.JSONObject())
                mode = Mode.WAKE
                say("Theek hai, call kaat diya")
            }
            yes.any { t.contains(it) } -> {
                actions.run("answer_call", org.json.JSONObject())
                mode = Mode.WAKE
                listen(1500)
            }
            else -> {
                callTries++
                if (callTries < 3) say("Utha lu ya kaat du?")
                else { mode = Mode.WAKE; listen(200) }
            }
        }
    }

    // ---------- CallReceiver se ----------
    fun onIncomingCall(who: String) {
        main.post {
            val now = System.currentTimeMillis()
            if (now - lastAnnounce < 4000) return@post
            lastAnnounce = now
            mode = Mode.CALL
            callTries = 0
            say("$who ka call aa raha hai. Utha lu ya kaat du?")
        }
    }

    fun onCallAnswered() {
        main.post {
            tts?.stop()
            speaking = false
            if (mode == Mode.CALL) mode = Mode.WAKE
        }
    }

    fun onCallEnded() {
        main.post {
            if (mode == Mode.CALL) { tts?.stop(); speaking = false; mode = Mode.WAKE }
            listen(800)
        }
    }
}
