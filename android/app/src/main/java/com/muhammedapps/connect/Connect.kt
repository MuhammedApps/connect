package com.muhammedapps.connect

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.muhammedapps.connect.core.PairStore
import com.muhammedapps.connect.core.Session
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

data class Pc(val id: String, val name: String, val host: String, val port: Int, val seen: Long)

/** Servis ile arayüzün paylaştığı durum. */
object Connect {
    const val TCP_PORT = 47801

    val sessions = ConcurrentHashMap<String, Session>()
    val discovered = ConcurrentHashMap<String, Pc>()
    val media = ConcurrentHashMap<String, JSONObject>()
    val transfers = ConcurrentHashMap<String, Int>()

    /** Arayüz bunu okuyarak yeniden çizilir. */
    @Volatile var version = 0
        private set
    val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())
    private val sender = Executors.newSingleThreadExecutor()

    fun changed() {
        main.post {
            version++
            listeners.forEach { it() }
        }
    }

    /** Mesajları sırayla, arka planda gönderir. */
    fun background(block: () -> Unit) = sender.execute(block)

    fun paired(): List<Session> = sessions.values.filter { it.paired }.sortedBy { it.peerName }

    fun send(session: Session, message: JSONObject) = background { session.send(message) }

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences("connect", Context.MODE_PRIVATE)

    fun deviceId(context: Context): String {
        val prefs = prefs(context)
        return prefs.getString("id", null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("id", it).apply()
        }
    }

    fun deviceName(context: Context): String =
        prefs(context).getString("name", null) ?: Build.MODEL

    fun store(context: Context) = object : PairStore {
        private val pairs = context.applicationContext
            .getSharedPreferences("paired", Context.MODE_PRIVATE)

        override fun isPaired(fingerprint: String) = pairs.contains(fingerprint)
        override fun add(fingerprint: String, name: String) {
            pairs.edit().putString(fingerprint, name).apply()
        }

        override fun remove(fingerprint: String) {
            pairs.edit().remove(fingerprint).apply()
            context.applicationContext.getSharedPreferences("hosts", Context.MODE_PRIVATE)
                .edit().remove(fingerprint).apply()
        }
    }

    /** Eşleşmiş bilgisayarların son adresi: parmak izi -> "adres|port|id". */
    fun hosts(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences("hosts", Context.MODE_PRIVATE)
}
