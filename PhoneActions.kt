package com.example.jarvis

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.PhoneLookup
import android.telecom.TelecomManager
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@SuppressLint("MissingPermission")
class PhoneActions(private val ctx: Context) {

    private fun go(i: Intent) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    }

    private fun has(p: String) =
        ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    /** Naam ya number se (naam, number) list nikalta hai */
    private fun resolve(q: String): List<Pair<String, String>> {
        val digits = q.filter { it.isDigit() || it == '+' }
        if (digits.count { it.isDigit() } >= 5) return listOf(q to digits)
        if (!has(Manifest.permission.READ_CONTACTS)) return emptyList()
        val out = mutableListOf<Pair<String, String>>()
        ctx.contentResolver.query(
            Phone.CONTENT_URI,
            arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER),
            "${Phone.DISPLAY_NAME} LIKE ?", arrayOf("%$q%"), null
        )?.use { c ->
            while (c.moveToNext() && out.size < 6) out.add(c.getString(0) to c.getString(1))
        }
        return out.distinctBy { it.second.filter { ch -> ch.isDigit() }.takeLast(10) }
    }

    fun nameFor(number: String): String {
        if (!has(Manifest.permission.READ_CONTACTS)) return number
        val uri = Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        ctx.contentResolver.query(uri, arrayOf(PhoneLookup.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) return it.getString(0)
        }
        return number
    }

    private fun pick(q: String): Pair<Pair<String, String>?, String?> {
        val m = resolve(q)
        return when {
            m.isEmpty() -> null to "Contact '$q' nahi mila. Spelling/dusra naam try karo."
            m.map { it.first }.distinct().size > 1 || m.size > 1 ->
                null to "Kai matches mile: " + m.joinToString { "${it.first} (${it.second})" } + ". User se poocho kaun sa."
            else -> m[0] to null
        }
    }

    fun run(name: String, a: JSONObject): String = try {
        when (name) {
            "set_alarm" -> {
                go(Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, a.getInt("hour"))
                    .putExtra(AlarmClock.EXTRA_MINUTES, a.getInt("minute"))
                    .putExtra(AlarmClock.EXTRA_MESSAGE, a.optString("label", "Jarvis"))
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true))
                "Alarm set ho gaya"
            }
            "set_timer" -> {
                go(Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, a.getInt("seconds"))
                    .putExtra(AlarmClock.EXTRA_MESSAGE, a.optString("label", "Jarvis"))
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true))
                "Timer start ho gaya"
            }
            "open_app" -> {
                val want = a.getString("name").lowercase()
                val pm = ctx.packageManager
                val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val hit = pm.queryIntentActivities(main, 0)
                    .firstOrNull { it.loadLabel(pm).toString().lowercase().contains(want) }
                val launch = hit?.let { pm.getLaunchIntentForPackage(it.activityInfo.packageName) }
                if (launch != null) { go(launch); "App khul gaya" } else "App nahi mila"
            }
            "open_url" -> {
                go(Intent(Intent.ACTION_VIEW, Uri.parse(a.getString("url"))))
                "Link khul gaya"
            }
            "find_contact" -> {
                val m = resolve(a.getString("query"))
                if (m.isEmpty()) "Koi contact nahi mila" else m.joinToString("\n") { "${it.first}: ${it.second}" }
            }
            "call_contact" -> {
                val (hit, err) = pick(a.getString("to"))
                if (hit == null) err!! else {
                    val uri = Uri.parse("tel:" + Uri.encode(hit.second))
                    if (has(Manifest.permission.CALL_PHONE)) go(Intent(Intent.ACTION_CALL, uri))
                    else go(Intent(Intent.ACTION_DIAL, uri))
                    "${hit.first} ko call laga raha hu"
                }
            }
            "send_sms" -> {
                val (hit, err) = pick(a.getString("to"))
                if (hit == null) err!!
                else if (!has(Manifest.permission.SEND_SMS)) "SMS permission nahi hai"
                else {
                    val sm = ctx.getSystemService(SmsManager::class.java)
                    val parts = sm.divideMessage(a.getString("message"))
                    sm.sendMultipartTextMessage(hit.second, null, parts, null, null)
                    "SMS ${hit.first} ko bhej diya"
                }
            }
            "read_sms" -> {
                if (!has(Manifest.permission.READ_SMS)) "SMS permission nahi hai"
                else {
                    val n = a.optInt("count", 3).coerceIn(1, 10)
                    val fmt = SimpleDateFormat("dd MMM HH:mm", Locale.ENGLISH)
                    val sb = StringBuilder()
                    ctx.contentResolver.query(
                        Uri.parse("content://sms/inbox"),
                        arrayOf("address", "body", "date"), null, null, "date DESC LIMIT $n"
                    )?.use { c ->
                        while (c.moveToNext())
                            sb.append("${nameFor(c.getString(0))} (${fmt.format(Date(c.getLong(2)))}): ${c.getString(1)}\n")
                    }
                    if (sb.isEmpty()) "Inbox khali hai" else sb.toString()
                }
            }
            "compose_email" -> {
                go(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
                    .putExtra(Intent.EXTRA_EMAIL, arrayOf(a.getString("to")))
                    .putExtra(Intent.EXTRA_SUBJECT, a.optString("subject"))
                    .putExtra(Intent.EXTRA_TEXT, a.optString("body")))
                "Email draft khul gaya, bas Send dabana hai"
            }
            "youtube_search" -> {
                val q = a.getString("query")
                val yt = Intent(Intent.ACTION_SEARCH).setPackage("com.google.android.youtube")
                    .putExtra("query", q)
                try { go(yt) } catch (e: Exception) {
                    go(Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q))))
                }
                "YouTube par '$q' khol diya"
            }
            "answer_call" -> {
                if (!has(Manifest.permission.ANSWER_PHONE_CALLS)) "Permission nahi hai"
                else {
                    ctx.getSystemService(TelecomManager::class.java).acceptRingingCall()
                    "Call utha liya"
                }
            }
            "end_call" -> {
                if (!has(Manifest.permission.ANSWER_PHONE_CALLS)) "Permission nahi hai"
                else if (Build.VERSION.SDK_INT < 28) "Ye Android version support nahi karta"
                else {
                    val ok = ctx.getSystemService(TelecomManager::class.java).endCall()
                    if (ok) "Call kaat diya" else "Koi call nahi chal raha"
                }
            }
            else -> "Unknown action"
        }
    } catch (e: Exception) {
        "Failed: ${e.message}"
    }
}
