package com.classic.whatsapp.ui.conversation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** A message a chat or channel should scroll to as soon as it is on screen: (chat id, message id). */
object ChatJump {
    var target by mutableStateOf<Pair<String, String>?>(null)
}

/** Where each chat was left (message id, pixel offset), until the app is started afresh. Absent: at the newest. */
object ScrollMemory {
    val at = HashMap<String, Pair<String, Int>>()
}
