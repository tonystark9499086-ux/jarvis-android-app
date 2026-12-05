package com.example.jarvis

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateListOf

object ChatLog {
    val items = mutableStateListOf<Pair<Boolean, String>>()
    private val main = Handler(Looper.getMainLooper())
    fun add(mine: Boolean, text: String) { main.post { items.add(mine to text) } }
}
