package com.muhammedapps.connect

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.widget.Toast
import com.muhammedapps.connect.core.FileSink
import com.muhammedapps.connect.core.Identity
import com.muhammedapps.connect.core.Protocol
import com.muhammedapps.connect.core.Session
import com.muhammedapps.connect.core.SessionListener
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import kotlin.concurrent.thread

/** Keşif, bağlantılar ve telefon özellikleri. Ön plan servisi olarak çalışır. */
class ConnectService : Service(), SessionListener {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var identity: Identity
    @Volatile private var running = true
    private var discoverySocket: DatagramSocket? = null
    private var multicast: WifiManager.MulticastLock? = null
    private var player: MediaPlayer? = null
    private var previousVolume = -1
    @Volatile private var battery: Pair<Int, Boolean>? = null

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (level < 0 || scale <= 0) return
            val value = level * 100 / scale to
                    (intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
            if (value != battery) {
                battery = value
                Connect.background { Connect.paired().forEach { sendBattery(it) } }
                Connect.changed()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        Compat.channel(manager, "status", "Bağlantı durumu", Compat.IMPORTANCE_LOW)
        Compat.channel(manager, "events", "Gelenler", Compat.IMPORTANCE_HIGH)
        // Servis türü manifestten alınır.
        startForeground(1, status())
        identity = Identity.load(filesDir)
        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        multicast = (applicationContext.getSystemService(WIFI_SERVICE) as WifiManager)
            .createMulticastLock("connect").apply { acquire() }
        thread { discover() }
        thread { reconnect() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CONNECT -> {
                val host = intent.getStringExtra("host") ?: return START_STICKY
                open(host, intent.getIntExtra("port", Connect.TCP_PORT))
            }
            ACTION_STOP_RING -> ring(false)
            ACTION_STOP -> stopSelf()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        discoverySocket?.close()
        multicast?.release()
        unregisterReceiver(batteryReceiver)
        ring(false)
        val open = Connect.sessions.values.toList()
        Connect.background { open.forEach { it.close() } }
        Connect.discovered.clear()
        Connect.changed()
        super.onDestroy()
    }

    // --- keşif ve yeniden bağlanma ---
    private fun discover() {
        val probe = """{"app":"connect","v":1,"probe":true}""".toByteArray()
        try {
            val socket = DatagramSocket(null)
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(Protocol.UDP_PORT))
            socket.broadcast = true
            socket.soTimeout = 2000
            discoverySocket = socket
            var lastProbe = 0L
            val buffer = ByteArray(2048)
            while (running) {
                if (System.currentTimeMillis() - lastProbe > 5000) {
                    lastProbe = System.currentTimeMillis()
                    try {
                        socket.send(DatagramPacket(probe, probe.size,
                            InetAddress.getByName("255.255.255.255"), Protocol.UDP_PORT))
                    } catch (_: IOException) {
                    }
                    val stale = Connect.discovered.values.filter { lastProbe - it.seen > 15_000 }
                    if (stale.isNotEmpty()) {
                        stale.forEach { Connect.discovered.remove(it.id) }
                        Connect.changed()
                    }
                }
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    socket.receive(packet)
                    val json = JSONObject(String(packet.data, 0, packet.length))
                    if (json.optString("app") != "connect" || !json.has("port")) continue
                    val pc = Pc(json.getString("id").take(64), json.getString("name").take(64),
                        packet.address.hostAddress ?: continue, json.getInt("port"),
                        System.currentTimeMillis())
                    if (Connect.discovered.put(pc.id, pc)?.host != pc.host) Connect.changed()
                } catch (_: SocketTimeoutException) {
                } catch (_: org.json.JSONException) {
                }
            }
        } catch (_: IOException) {
            // Port alınamadı veya servis kapandı: elle IP ile bağlanma yine çalışır.
        }
    }

    private fun reconnect() {
        while (running) {
            for (value in Connect.hosts(this).all.values) {
                val parts = (value as? String)?.split("|") ?: continue
                if (parts.size != 3) continue
                val found = Connect.discovered[parts[2]]
                open(found?.host ?: parts[0], found?.port ?: parts[1].toIntOrNull() ?: continue)
            }
            Thread.sleep(8000)
        }
    }

    @Synchronized
    private fun open(host: String, port: Int) {
        val key = "$host:$port"
        if (!running || Connect.sessions.containsKey(key)) return
        val session = Session(identity, Connect.deviceId(this), Connect.deviceName(this),
            Connect.store(this), host, port, this)
        Connect.sessions[key] = session
        thread { session.run() }
        Connect.changed()
    }

    // --- oturum olayları ---
    override fun onState(session: Session) {
        if (session.closed) {
            Connect.sessions.remove("${session.host}:${session.port}", session)
        } else if (session.paired) {
            val id = Connect.discovered.values.firstOrNull { it.host == session.host }?.id ?: "-"
            Connect.hosts(this).edit()
                .putString(session.fingerprint, "${session.host}|${session.port}|$id").apply()
            Connect.background { sendBattery(session) }
        }
        getSystemService(NotificationManager::class.java).notify(1, status())
        Connect.changed()
    }

    override fun onPairCode(session: Session, code: String) = Connect.changed()

    override fun onMessage(session: Session, message: JSONObject) {
        when (message.getString("t")) {
            "ring" -> main.post { ring(message.optBoolean("on")) }
            "clipboard" -> main.post {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(
                    ClipData.newPlainText("Connect", message.optString("text")))
                toast("${session.peerName} panoyu gönderdi")
            }
            "link" -> {
                val uri = Uri.parse(message.optString("url"))
                if (uri.scheme == "http" || uri.scheme == "https") {
                    alert(10, "Bağlantı: açmak için dokunun", uri.toString(),
                        PendingIntent.getActivity(this, uri.hashCode(),
                            Intent(Intent.ACTION_VIEW, uri), PendingIntent.FLAG_IMMUTABLE))
                }
            }
            "notification_reply" ->
                NotificationRelay.reply(this, message.optString("key"), message.optString("text"))
            "media_state" -> {
                Connect.media[session.fingerprint] = message
                Connect.changed()
            }
            "error" -> main.post { toast(message.optString("message")) }
        }
    }

    private fun sendBattery(session: Session) {
        val (level, charging) = battery ?: return
        session.send(Protocol.message("battery", "level" to level, "charging" to charging))
    }

    // --- dosyalar ---
    override fun onFileOffer(session: Session, name: String, size: Long): FileSink {
        val clean = name.substringAfterLast('/').substringAfterLast('\\')
            .filter { !it.isISOControl() }.trimStart('.').takeLast(120).ifEmpty { "dosya" }
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put("_display_name", clean)
                put("relative_path", Environment.DIRECTORY_DOWNLOADS + "/Connect")
                put("is_pending", 1)
            }
            val uri = contentResolver.insert(Compat.downloads, values)
                ?: throw IOException("Dosya oluşturulamadı")
            val out = contentResolver.openOutputStream(uri) ?: throw IOException("Açılamadı")
            return object : FileSink {
                override val stream: OutputStream = out
                override fun commit() {
                    out.close()
                    contentResolver.update(uri,
                        ContentValues().apply { put("is_pending", 0) }, null, null)
                }

                override fun abort() {
                    out.close()
                    contentResolver.delete(uri, null, null)
                }
            }
        }
        // Android 8/9: depolama izni istemeden uygulamaya özel klasör.
        val dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir
        var target = File(dir, clean)
        var n = 1
        while (target.exists()) target = File(dir, "${n++}-$clean")
        val out = target.outputStream()
        return object : FileSink {
            override val stream: OutputStream = out
            override fun commit() = out.close()
            override fun abort() {
                out.close()
                target.delete()
            }
        }
    }

    override fun onFileResult(session: Session, name: String, ok: Boolean,
                              sending: Boolean, error: String) {
        Connect.transfers.remove(name)
        Connect.changed()
        val title = when {
            !ok -> "Aktarım başarısız"
            sending -> "Gönderildi"
            Build.VERSION.SDK_INT >= 29 -> "Dosya alındı (İndirilenler/Connect)"
            else -> "Dosya alındı (uygulama klasörü)"
        }
        alert(name.hashCode(), title, if (ok) name else "$name: $error", null)
    }

    override fun onProgress(session: Session, name: String, done: Long, total: Long,
                            sending: Boolean) {
        val percent = if (total == 0L) 100 else (done * 100 / total).toInt()
        if (Connect.transfers.put(name, percent) != percent) Connect.changed()
    }

    // --- telefonu bul ---
    private fun ring(on: Boolean) {
        val audio = getSystemService(AudioManager::class.java)
        player?.release()
        player = null
        main.removeCallbacksAndMessages(RING)
        val manager = getSystemService(NotificationManager::class.java)
        manager.cancel(11)
        if (previousVolume >= 0) {
            try {
                audio.setStreamVolume(AudioManager.STREAM_ALARM, previousVolume, 0)
            } catch (_: SecurityException) {
            }
            previousVolume = -1
        }
        if (!on) return
        try {
            previousVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
            audio.setStreamVolume(AudioManager.STREAM_ALARM,
                audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
        } catch (_: SecurityException) {
        }
        try {
            player = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM).build())
                setDataSource(this@ConnectService,
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM))
                isLooping = true
                prepare()
                start()
            }
        } catch (e: Exception) {
            toast("Zil çalınamadı: ${e.message}")
        }
        main.postAtTime({ ring(false) }, RING, android.os.SystemClock.uptimeMillis() + 60_000)
        alert(11, "Telefonunuz aranıyor", "Durdurmak için dokunun",
            PendingIntent.getService(this, 1,
                Intent(this, ConnectService::class.java).setAction(ACTION_STOP_RING),
                PendingIntent.FLAG_IMMUTABLE))
    }

    // --- bildirimler ---
    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun status(): Notification {
        val names = Connect.paired().joinToString { it.peerName }
        return Compat.builder(this, "status")
            .setSmallIcon(R.drawable.ic_connect)
            .setContentTitle("Connect")
            .setContentText(if (names.isEmpty()) "Cihaz aranıyor" else "Bağlı: $names")
            .setContentIntent(PendingIntent.getActivity(this, 0,
                Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true)
            .build()
    }

    private fun alert(id: Int, title: String, text: String, intent: PendingIntent?) {
        val builder = Compat.builder(this, "events")
            .setSmallIcon(R.drawable.ic_connect)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
        if (intent != null) builder.setContentIntent(intent)
        getSystemService(NotificationManager::class.java).notify(id, builder.build())
    }

    companion object {
        const val ACTION_CONNECT = "connect"
        const val ACTION_STOP_RING = "stop_ring"
        const val ACTION_STOP = "stop"
        private val RING = Any()

        fun start(context: Context, intent: Intent = Intent(context, ConnectService::class.java)) {
            Compat.startForegroundService(context, intent)
        }

        fun connect(context: Context, host: String, port: Int) = start(context,
            Intent(context, ConnectService::class.java).setAction(ACTION_CONNECT)
                .putExtra("host", host).putExtra("port", port))
    }
}
