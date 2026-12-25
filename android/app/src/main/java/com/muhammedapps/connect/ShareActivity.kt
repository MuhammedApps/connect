package com.muhammedapps.connect

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import com.muhammedapps.connect.core.Protocol
import com.muhammedapps.connect.core.Session
import com.muhammedapps.connect.ui.ConnectTheme
import com.muhammedapps.connect.ui.observeConnect

/** Başka uygulamalardaki "Paylaş" menüsünden gelen fotoğraf, video, dosya ve bağlantılar. */
class ShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ConnectService.start(this)
        setContent {
            ConnectTheme {
                observeConnect()
                val devices = Connect.paired()
                AlertDialog(
                    onDismissRequest = { finish() },
                    title = { Text("Nereye gönderilsin?") },
                    text = {
                        Column {
                            if (devices.isEmpty()) Text("Bağlı bilgisayar aranıyor…")
                            devices.forEach {
                                Button({ share(it) }, Modifier.fillMaxWidth()) { Text(it.peerName) }
                            }
                        }
                    },
                    confirmButton = { TextButton({ finish() }) { Text("Vazgeç") } },
                )
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun share(session: Session) {
        val uris: List<Uri> = if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        } else {
            listOfNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        }
        if (uris.isNotEmpty()) {
            sendUris(this, session, uris)
        } else {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
            if (text.isEmpty()) return finish()
            val link = (text.startsWith("http://") || text.startsWith("https://")) &&
                    !text.contains(' ') && !text.contains('\n')
            Connect.send(session, if (link) Protocol.message("link", "url" to text)
            else Protocol.message("clipboard", "text" to text.take(200_000)))
        }
        finish()
    }
}
