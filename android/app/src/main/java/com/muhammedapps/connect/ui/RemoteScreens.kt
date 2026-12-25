package com.muhammedapps.connect.ui

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.muhammedapps.connect.Connect
import com.muhammedapps.connect.Panel
import com.muhammedapps.connect.core.Protocol
import com.muhammedapps.connect.core.Session
import kotlinx.coroutines.delay

private fun key(session: Session, name: String) =
    Connect.send(session, Protocol.message("input_key", "key" to name))

private fun click(session: Session, button: String) = Connect.send(
    session, Protocol.message("input_button", "button" to button, "action" to "click"))

@Composable
private fun KeyRow(session: Session, keys: List<Pair<String, String>>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        keys.forEach { (name, title) ->
            OutlinedButton({ key(session, name) }, Modifier.weight(1f)) { Text(title) }
        }
    }
}

@Composable
fun RemoteScreen(session: Session) {
    var text by remember { mutableStateOf("") }
    Panel {
        Text("Uzaktan Giriş", style = MaterialTheme.typography.titleLarge)
        Text("Bilgisayarda Ayarlar'dan uzaktan girişe izin verilmelidir.",
            style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(
                Modifier.weight(1f).height(240.dp)
                    .pointerInput(session) {
                        detectTapGestures(onTap = { click(session, "left") },
                            onLongPress = { click(session, "right") })
                    }
                    .pointerInput(session) {
                        var x = 0f
                        var y = 0f
                        detectDragGestures { change, amount ->
                            change.consume()
                            x += amount.x / density * 1.6f
                            y += amount.y / density * 1.6f
                            val dx = x.toInt()
                            val dy = y.toInt()
                            if (dx != 0 || dy != 0) {
                                x -= dx
                                y -= dy
                                Connect.send(session,
                                    Protocol.message("input_move", "dx" to dx, "dy" to dy))
                            }
                        }
                    },
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text("Dokun: tıkla\nBasılı tut: sağ tık")
                }
            }
            Surface(
                Modifier.width(48.dp).height(240.dp).pointerInput(session) {
                    var total = 0f
                    detectVerticalDragGestures { change, amount ->
                        change.consume()
                        total += amount / density
                        val steps = (total / 24f).toInt()
                        if (steps != 0) {
                            total -= steps * 24f
                            Connect.send(session,
                                Protocol.message("input_scroll", "dy" to -steps))
                        }
                    }
                },
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
            ) { Box(contentAlignment = Alignment.Center) { Text("↕") } }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ click(session, "left") }, Modifier.weight(1f)) { Text("Sol Tık") }
            Button({ click(session, "right") }, Modifier.weight(1f)) { Text("Sağ Tık") }
        }
    }
    Panel {
        OutlinedTextField(text, { text = it.take(1000) }, Modifier.fillMaxWidth(),
            label = { Text("Bilgisayara yazılacak metin") })
        Button({
            Connect.send(session, Protocol.message("input_text", "text" to text))
            text = ""
        }, enabled = text.isNotEmpty()) { Text("Yaz") }
        KeyRow(session, listOf("esc" to "Esc", "tab" to "Tab", "backspace" to "⌫", "enter" to "⏎"))
        KeyRow(session, listOf("left" to "←", "up" to "↑", "down" to "↓", "right" to "→"))
    }
}

@Composable
fun PresentationScreen(session: Session) {
    Panel {
        Text("Sunum Kontrolü", style = MaterialTheme.typography.titleLarge)
        Button({ key(session, "right") }, Modifier.fillMaxWidth().height(140.dp)) {
            Text("Sonraki →", style = MaterialTheme.typography.headlineSmall)
        }
        KeyRow(session, listOf("left" to "← Önceki"))
        KeyRow(session, listOf("f5" to "Başlat (F5)", "b" to "Karart", "esc" to "Bitir"))
    }
}

@Composable
fun MediaScreen(session: Session) {
    LaunchedEffect(session) {
        while (true) {
            Connect.send(session, Protocol.message("media_get"))
            delay(3000)
        }
    }
    observeConnect()
    val state = Connect.media[session.fingerprint]
    val volume = state?.optInt("volume", -1) ?: -1
    var slider by remember(volume) { mutableFloatStateOf(volume.coerceAtLeast(0).toFloat()) }
    fun action(name: String) =
        Connect.send(session, Protocol.message("media", "action" to name))

    Panel {
        Text("Medya Kontrol", style = MaterialTheme.typography.titleLarge)
        Text(state?.optString("title").orEmpty().ifEmpty { "Çalan medya yok" },
            style = MaterialTheme.typography.titleMedium)
        Text(state?.optString("artist").orEmpty())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            OutlinedButton({ action("previous") }) { Text("⏮") }
            Button({ action("play_pause") }) {
                Text(if (state?.optString("status") == "Playing") "⏸" else "▶")
            }
            OutlinedButton({ action("next") }) { Text("⏭") }
        }
        if (volume >= 0) {
            Text("Ses: %${slider.toInt()}")
            Slider(slider, { slider = it }, valueRange = 0f..100f, onValueChangeFinished = {
                Connect.send(session, Protocol.message("media",
                    "action" to "set_volume", "value" to slider.toInt()))
            })
        }
    }
}
