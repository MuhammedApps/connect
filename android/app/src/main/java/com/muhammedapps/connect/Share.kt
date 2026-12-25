package com.muhammedapps.connect

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import com.muhammedapps.connect.core.Session
import java.io.InputStream
import kotlin.concurrent.thread

private class Source(val name: String, val size: Long, val stream: InputStream)

/**
 * Akışlar hemen açılır (paylaşım izni etkinlik kapanınca biter), gönderim arka planda yapılır.
 */
fun sendUris(context: Context, session: Session, uris: List<Uri>) {
    val resolver = context.applicationContext.contentResolver
    val sources = uris.take(100).mapNotNull { uri ->
        try {
            // Yalnızca content:// kabul edilir; file:// ile uygulamanın özel dosyaları istenemez.
            require(uri.scheme == "content")
            var name = "dosya"
            var size = -1L
            resolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val n = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val s = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (n >= 0) name = cursor.getString(n) ?: name
                    if (s >= 0 && !cursor.isNull(s)) size = cursor.getLong(s)
                }
            }
            if (size < 0) resolver.openFileDescriptor(uri, "r")?.use { size = it.statSize }
            require(size >= 0)
            Source(name, size, resolver.openInputStream(uri)!!)
        } catch (_: Exception) {
            Toast.makeText(context, "Dosya okunamadı", Toast.LENGTH_SHORT).show()
            null
        }
    }
    thread {
        sources.forEach { source ->
            source.stream.use { session.sendFile(source.name, source.size, it) }
        }
    }
}
