package com.example.jarvis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.telephony.TelephonyManager
import java.util.Locale

class CallReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val svc = JarvisService.instance
        when (i.getStringExtra(TelephonyManager.EXTRA_STATE)) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                val number = i.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER).orEmpty()
                if (svc != null) {
                    if (number.isNotEmpty()) svc.onIncomingCall(PhoneActions(c).nameFor(number))
                    else Handler(Looper.getMainLooper()).postDelayed({ svc.onIncomingCall("Unknown number") }, 1500)
                } else if (number.isNotEmpty()) announceOnly(c, PhoneActions(c).nameFor(number))
            }
            TelephonyManager.EXTRA_STATE_OFFHOOK -> svc?.onCallAnswered()
            TelephonyManager.EXTRA_STATE_IDLE -> svc?.onCallEnded()
        }
    }

    /** Jarvis band ho to bhi bas naam bol deta hai */
    private fun announceOnly(c: Context, who: String) {
        val pending = goAsync()
        var tts: TextToSpeech? = null
        tts = TextToSpeech(c.applicationContext) { st ->
            if (st == TextToSpeech.SUCCESS) {
                tts?.language = Locale("hi", "IN")
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onError(id: String?) { pending.finish() }
                    override fun onDone(id: String?) { tts?.shutdown(); pending.finish() }
                })
                tts?.speak("$who ka call aa raha hai", TextToSpeech.QUEUE_FLUSH, null, "call")
            } else pending.finish()
        }
    }
}
