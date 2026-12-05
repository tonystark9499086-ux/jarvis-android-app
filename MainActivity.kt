package com.example.jarvis

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { JarvisScreen() } }
    }
}

private val PERMS = arrayOf(
    Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS,
    Manifest.permission.CALL_PHONE, Manifest.permission.ANSWER_PHONE_CALLS,
    Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG,
    Manifest.permission.SEND_SMS, Manifest.permission.READ_SMS,
    Manifest.permission.POST_NOTIFICATIONS
)

@Composable
fun JarvisScreen() {
    val ctx = LocalContext.current
    var running by remember { mutableStateOf(JarvisService.instance != null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    fun micOk() = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

    LaunchedEffect(Unit) { permission.launch(PERMS) }

    val prefs = ctx.getSharedPreferences("jarvis", Context.MODE_PRIVATE)
    var suggest by remember { mutableStateOf(prefs.getBoolean("suggest", true)) }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("JARVIS", style = MaterialTheme.typography.headlineMedium)
            Text(if (running) "Chalu hai. Bas bolo: \"Jarvis ...\"" else "Band hai")

            Button(
                onClick = {
                    if (running) {
                        ctx.stopService(Intent(ctx, JarvisService::class.java)); running = false
                    } else if (!micOk()) permission.launch(PERMS)
                    else {
                        ContextCompat.startForegroundService(ctx, Intent(ctx, JarvisService::class.java))
                        running = true
                    }
                },
                Modifier.fillMaxWidth().height(56.dp)
            ) { Text(if (running) "Jarvis BAND karo" else "Jarvis CHALU karo") }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${ctx.packageName}")))
                }, Modifier.weight(1f)) { Text("1. Overlay allow") }
                OutlinedButton(onClick = {
                    ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }, Modifier.weight(1f)) { Text("2. Battery: No limit") }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Kabhi kabhi suggestion do", Modifier.weight(1f))
                Switch(checked = suggest, onCheckedChange = {
                    suggest = it
                    prefs.edit().putBoolean("suggest", it).apply()
                })
            }

            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(ChatLog.items) { (mine, msg) ->
                    Row(Modifier.fillMaxWidth(),
                        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                        Card { Text(msg, Modifier.padding(10.dp)) }
                    }
                }
            }
        }
    }
}
