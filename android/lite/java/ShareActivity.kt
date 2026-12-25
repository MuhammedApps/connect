package com.muhammedapps.connect

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import com.muhammedapps.connect.core.Protocol
import com.muhammedapps.connect.core.Session

/** "Paylaş" menüsünden gelen fotoğraf, video, dosya ve bağlantılar. */
class ShareActivity : Activity() {
    private var dialog: AlertDialog? = null
    private var shown: List<Session>? = null
    private val listener: () -> Unit = { showDevices() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ConnectService.start(this)
        Connect.listeners.add(listener)
        showDevices()
    }

    override fun onDestroy() {
        Connect.listeners.remove(listener)
        dialog?.setOnCancelListener(null)
        dialog?.dismiss()
        super.onDestroy()
    }

    private fun showDevices() {
        if (isFinishing) return
        val devices = Connect.paired()
        if (devices == shown) return
        shown = devices
        dialog?.dismiss()
        val builder = AlertDialog.Builder(this)
            .setTitle(if (devices.isEmpty()) "Bağlı bilgisayar aranıyor…" else "Nereye gönderilsin?")
            .setNegativeButton("Vazgeç") { _, _ -> finish() }
            .setOnCancelListener { finish() }
        if (devices.isNotEmpty()) {
            builder.setItems(devices.map { it.peerName }.toTypedArray()) { _, i ->
                share(devices[i])
            }
        }
        dialog = builder.show()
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
            val value = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
            if (value.isNotEmpty()) {
                val link = (value.startsWith("http://") || value.startsWith("https://")) &&
                        !value.contains(' ') && !value.contains('\n')
                Connect.send(session, if (link) Protocol.message("link", "url" to value)
                else Protocol.message("clipboard", "text" to value.take(200_000)))
            }
        }
        finish()
    }
}
