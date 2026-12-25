package com.muhammedapps.connect.core

import org.json.JSONObject
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest

/** Çerçeveleme ve eşleştirme kodu (bkz. protocol/PROTOCOL.md). */
object Protocol {
    const val VERSION = 1
    const val UDP_PORT = 47800
    const val MAX_FRAME = 1 shl 20
    const val CHUNK = 64 * 1024
    const val KIND_JSON = 0
    const val KIND_CHUNK = 1

    class Frame(val kind: Int, val payload: ByteArray)

    fun read(input: DataInputStream): Frame {
        val length = input.readInt()
        if (length < 1 || length > MAX_FRAME) throw IOException("Geçersiz çerçeve uzunluğu")
        val kind = input.readUnsignedByte()
        val payload = ByteArray(length - 1)
        input.readFully(payload)
        return Frame(kind, payload)
    }

    fun write(out: OutputStream, kind: Int, payload: ByteArray) {
        require(payload.size + 1 <= MAX_FRAME)
        val buffer = ByteBuffer.allocate(5 + payload.size)
        buffer.putInt(payload.size + 1).put(kind.toByte()).put(payload)
        out.write(buffer.array())
        out.flush()
    }

    fun message(type: String, vararg fields: Pair<String, Any>): JSONObject {
        val json = JSONObject().put("t", type)
        for ((key, value) in fields) json.put(key, value)
        return json
    }

    fun sha256(vararg parts: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        parts.forEach { digest.update(it) }
        return digest.digest()
    }

    fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }

    fun unhex(text: String) = ByteArray(text.length / 2) {
        text.substring(it * 2, it * 2 + 2).toInt(16).toByte()
    }

    fun pairCode(fpA: ByteArray, fpB: ByteArray, nonceA: ByteArray, nonceB: ByteArray): String {
        val digest = sha256("connect-pair-v1".toByteArray(), fpA, fpB, nonceA, nonceB)
        var rest = 0L
        for (i in 0 until 8) rest = (rest * 256 + (digest[i].toInt() and 0xff)) % 1_000_000
        return rest.toString().padStart(6, '0')
    }
}
