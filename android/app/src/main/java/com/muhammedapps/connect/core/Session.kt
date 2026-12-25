package com.muhammedapps.connect.core

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread

/** Eşleşmiş cihazların kalıcı kaydı (parmak izi -> ad). */
interface PairStore {
    fun isPaired(fingerprint: String): Boolean
    fun add(fingerprint: String, name: String)
    fun remove(fingerprint: String)
}

/** Alınan dosyanın yazılacağı yer. */
interface FileSink {
    val stream: OutputStream
    fun commit()
    fun abort()
}

interface SessionListener {
    fun onState(session: Session)
    fun onPairCode(session: Session, code: String)
    fun onMessage(session: Session, message: JSONObject)
    fun onFileOffer(session: Session, name: String, size: Long): FileSink
    fun onFileResult(session: Session, name: String, ok: Boolean, sending: Boolean, error: String)
    fun onProgress(session: Session, name: String, done: Long, total: Long, sending: Boolean) {}
}

/**
 * Bir bilgisayarla tek bağlantı. TCP'yi biz açarız, TLS'te ise sunucu rolündeyiz.
 * run() bloklar; diğer yöntemler ağ G/Ç'si yaptığı için arka planda çağrılmalıdır.
 */
class Session(
    private val identity: Identity,
    private val deviceId: String,
    private val deviceName: String,
    private val store: PairStore,
    val host: String,
    val port: Int,
    private val listener: SessionListener,
) {
    private class Incoming(val name: String, val size: Long, val sink: FileSink) {
        var done = 0L
        val digest: MessageDigest = MessageDigest.getInstance("SHA-256")
    }

    private class Outgoing(val name: String) {
        val answered = CountDownLatch(1)
        @Volatile var accepted = false
    }

    @Volatile var peerName = host
        private set
    @Volatile var fingerprint = ""
        private set
    @Volatile var ready = false
        private set
    @Volatile var closed = false
        private set
    @Volatile var pairCode: String? = null
        private set
    val paired: Boolean get() = ready && !closed && store.isPaired(fingerprint)

    private var socket: SSLSocket? = null
    private var peerFingerprint = ByteArray(0)
    private var nonce = ByteArray(0)
    private var pairing = false
    private var localOk = false
    private var remoteOk = false
    private val incoming = ConcurrentHashMap<Int, Incoming>()
    private val outgoing = ConcurrentHashMap<Int, Outgoing>()
    private val nextId = AtomicInteger()
    private val writeLock = Any()

    fun run() {
        try {
            val raw = Socket()
            raw.connect(InetSocketAddress(host, port), 5000)
            val tls = identity.sslContext().socketFactory
                .createSocket(raw, host, port, true) as SSLSocket
            tls.useClientMode = false
            tls.needClientAuth = true
            tls.soTimeout = 10_000
            tls.startHandshake()
            peerFingerprint = Protocol.sha256(tls.session.peerCertificates[0].encoded)
            fingerprint = Protocol.hex(peerFingerprint)
            tls.soTimeout = 35_000
            socket = tls
            if (closed) return
            send(Protocol.message("hello", "v" to Protocol.VERSION, "id" to deviceId,
                "name" to deviceName, "dtype" to "phone",
                "paired" to store.isPaired(fingerprint)))
            thread(isDaemon = true) { pingLoop() }
            val input = DataInputStream(BufferedInputStream(tls.inputStream))
            while (!closed) {
                val frame = Protocol.read(input)
                if (frame.kind == Protocol.KIND_JSON) {
                    handle(JSONObject(String(frame.payload, Charsets.UTF_8)))
                } else if (frame.kind == Protocol.KIND_CHUNK && paired) {
                    chunk(frame.payload)
                }
            }
        } catch (_: Exception) {
            // Kopma, zaman aşımı veya bozuk veri: oturum kapanır, servis yeniden dener.
        } finally {
            close()
            incoming.values.forEach { it.sink.abort() }
            incoming.clear()
            outgoing.values.forEach { it.answered.countDown() }
            listener.onState(this)
        }
    }

    private fun pingLoop() {
        while (!closed) {
            Thread.sleep(10_000)
            if (!closed) send(Protocol.message("ping"))
        }
    }

    fun close() {
        closed = true
        try {
            socket?.close()
        } catch (_: IOException) {
        }
    }

    private fun write(kind: Int, payload: ByteArray): Boolean {
        val out = socket ?: return false
        return try {
            synchronized(writeLock) { Protocol.write(out.outputStream, kind, payload) }
            true
        } catch (_: IOException) {
            close()
            false
        }
    }

    fun send(message: JSONObject) =
        write(Protocol.KIND_JSON, message.toString().toByteArray(Charsets.UTF_8))

    // --- eşleştirme ---
    fun requestPair() {
        if (!ready || paired) return
        nonce = ByteArray(32).also { SecureRandom().nextBytes(it) }
        pairing = true
        pairCode = null
        localOk = false
        remoteOk = false
        val commit = Protocol.hex(Protocol.sha256(nonce, identity.fingerprint))
        send(Protocol.message("pair_request", "commit" to commit))
    }

    fun confirmPair() {
        if (pairCode == null) return
        localOk = true
        send(Protocol.message("pair_confirm"))
        finishPair()
    }

    fun rejectPair() {
        send(Protocol.message("pair_reject"))
        resetPair()
    }

    fun unpair() {
        store.remove(fingerprint)
        send(Protocol.message("unpair"))
        listener.onState(this)
    }

    @Synchronized
    private fun finishPair() {
        if (localOk && remoteOk) {
            store.add(fingerprint, peerName)
            resetPair()
        }
    }

    private fun resetPair() {
        pairing = false
        pairCode = null
        localOk = false
        remoteOk = false
        listener.onState(this)
    }

    private fun handle(message: JSONObject) {
        when (val type = message.getString("t")) {
            "ping" -> send(Protocol.message("pong"))
            "hello" -> {
                peerName = message.getString("name").take(64)
                if (!message.optBoolean("paired", false)) store.remove(fingerprint)
                ready = true
                listener.onState(this)
            }
            "pair_nonce" -> if (pairing && pairCode == null) {
                val other = Protocol.unhex(message.getString("nonce"))
                val code = Protocol.pairCode(identity.fingerprint, peerFingerprint, nonce, other)
                pairCode = code
                send(Protocol.message("pair_reveal", "nonce" to Protocol.hex(nonce)))
                listener.onPairCode(this, code)
            }
            "pair_confirm" -> if (pairCode != null) {
                remoteOk = true
                finishPair()
            }
            "pair_reject" -> resetPair()
            "pong" -> Unit
            else -> if (paired) feature(type, message)
        }
    }

    private fun feature(type: String, message: JSONObject) {
        when (type) {
            "unpair" -> {
                store.remove(fingerprint)
                listener.onState(this)
            }
            "file_offer" -> offer(message)
            "file_end" -> end(message)
            "file_accept", "file_reject" -> outgoing[message.getInt("tid")]?.let {
                it.accepted = type == "file_accept"
                it.answered.countDown()
                if (!it.accepted) {
                    outgoing.remove(message.getInt("tid"))
                    listener.onFileResult(this, it.name, false, true, message.optString("reason"))
                }
            }
            "file_done" -> outgoing.remove(message.getInt("tid"))?.let {
                it.answered.countDown()
                listener.onFileResult(this, it.name, message.getBoolean("ok"), true,
                    message.optString("error"))
            }
            else -> listener.onMessage(this, message)
        }
    }

    // --- dosyalar ---
    private fun done(tid: Int, ok: Boolean, error: String = "") =
        send(Protocol.message("file_done", "tid" to tid, "ok" to ok, "error" to error))

    private fun offer(message: JSONObject) {
        val tid = message.getInt("tid")
        val size = message.getLong("size")
        val name = message.getString("name")
        try {
            require(size >= 0 && incoming.size < 8 && !incoming.containsKey(tid))
            incoming[tid] = Incoming(name, size, listener.onFileOffer(this, name, size))
            send(Protocol.message("file_accept", "tid" to tid))
        } catch (e: Exception) {
            send(Protocol.message("file_reject", "tid" to tid, "reason" to (e.message ?: "reddedildi")))
        }
    }

    private fun chunk(payload: ByteArray) {
        if (payload.size < 4) return
        val tid = ByteBuffer.wrap(payload, 0, 4).int
        val item = incoming[tid] ?: return
        val count = payload.size - 4
        try {
            require(item.done + count <= item.size) { "Bildirilenden fazla veri" }
            item.sink.stream.write(payload, 4, count)
            item.digest.update(payload, 4, count)
            item.done += count
            listener.onProgress(this, item.name, item.done, item.size, false)
        } catch (e: Exception) {
            incoming.remove(tid)
            item.sink.abort()
            done(tid, false, e.message ?: "yazılamadı")
        }
    }

    private fun end(message: JSONObject) {
        val tid = message.getInt("tid")
        val item = incoming.remove(tid) ?: return
        var error = ""
        try {
            val ok = item.done == item.size &&
                    Protocol.hex(item.digest.digest()) == message.getString("sha256")
            require(ok) { "Dosya doğrulanamadı" }
            item.sink.commit()
        } catch (e: Exception) {
            item.sink.abort()
            error = e.message ?: "kaydedilemedi"
        }
        done(tid, error.isEmpty(), error)
        listener.onFileResult(this, item.name, error.isEmpty(), false, error)
    }

    /** Bloklar; arka plan iş parçacığında çağrılmalıdır. */
    fun sendFile(name: String, size: Long, source: InputStream) {
        if (!paired) return
        val tid = nextId.incrementAndGet()
        val item = Outgoing(name)
        outgoing[tid] = item
        try {
            send(Protocol.message("file_offer", "tid" to tid, "name" to name, "size" to size))
            if (!item.answered.await(30, TimeUnit.SECONDS)) throw IOException("Yanıt yok")
            if (!item.accepted) return
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(Protocol.CHUNK)
            var sent = 0L
            while (sent < size) {
                val n = source.read(buffer, 0, minOf(buffer.size.toLong(), size - sent).toInt())
                if (n < 0) throw IOException("Dosya beklenenden kısa")
                digest.update(buffer, 0, n)
                val payload = ByteBuffer.allocate(4 + n).putInt(tid).put(buffer, 0, n).array()
                if (!write(Protocol.KIND_CHUNK, payload)) throw IOException("Bağlantı koptu")
                sent += n
                listener.onProgress(this, name, sent, size, true)
            }
            send(Protocol.message("file_end", "tid" to tid,
                "sha256" to Protocol.hex(digest.digest())))
        } catch (e: IOException) {
            outgoing.remove(tid)
            listener.onFileResult(this, name, false, true, e.message ?: "gönderilemedi")
        }
    }
}
