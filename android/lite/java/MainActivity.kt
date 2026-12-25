package com.muhammedapps.connect

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.muhammedapps.connect.core.Protocol
import com.muhammedapps.connect.core.Session

/** Harici kütüphanesiz arayüz (android/build.sh ile üretilen APK). */
class MainActivity : Activity() {
    private var tab = "home"
    private var selected = ""
    private var address = ""
    private var seeking = false
    private var pairDialog: AlertDialog? = null
    private var pairShown: String? = null
    private lateinit var content: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private val listener: () -> Unit = { onChanged() }
    private val mediaPoll = object : Runnable {
        override fun run() {
            if (tab != "media") return
            current()?.let { Connect.send(it, Protocol.message("media_get")) }
            handler.postDelayed(this, 3000)
        }
    }

    private var dark = true
    private val accent = Color.parseColor("#0A84FF")
    private val page get() = Color.parseColor(if (dark) "#081120" else "#EEF5FF")
    private val card get() = Color.parseColor(if (dark) "#121F38" else "#FFFFFF")
    private val soft get() = Color.parseColor(if (dark) "#152C55" else "#E0EDFF")
    private val text get() = Color.parseColor(if (dark) "#FFFFFF" else "#0D1B2A")
    private val muted get() = Color.parseColor(if (dark) "#8FA6C8" else "#55698A")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tab = savedInstanceState?.getString("tab") ?: "home"
        ConnectService.start(this)
        build()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("tab", tab)
    }

    override fun onResume() {
        super.onResume()
        Connect.listeners.add(listener)
        render()
        showPairing()
        if (tab == "media") handler.post(mediaPoll)
    }

    override fun onPause() {
        Connect.listeners.remove(listener)
        handler.removeCallbacks(mediaPoll)
        super.onPause()
    }

    override fun onDestroy() {
        pairDialog?.dismiss()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (tab != "home") show("home") else finish()
    }

    // --- yapı ---
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int) = GradientDrawable().apply {
        setColor(color)
        setCornerRadius(dp(18).toFloat())
    }

    private fun build() {
        val mode = Connect.prefs(this).getString("theme", "system")
        dark = if (mode == "system") resources.configuration.uiMode and
                Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        else mode == "dark"
        window.statusBarColor = Color.parseColor("#081120")
        window.navigationBarColor = Color.parseColor("#081120")
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(page)
        }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        root.addView(ScrollView(this).apply { addView(content) },
            LinearLayout.LayoutParams(-1, 0, 1f))
        val bar = LinearLayout(this).apply { setBackgroundColor(card) }
        listOf("home" to "Ana Sayfa", "devices" to "Cihazlar", "settings" to "Ayarlar")
            .forEach { (key, title) ->
                bar.addView(button(title, false) { show(key) }, LinearLayout.LayoutParams(0, -2, 1f))
            }
        root.addView(bar)
        setContentView(root)
        render()
    }

    private fun show(key: String) {
        currentFocus?.clearFocus()
        tab = key
        handler.removeCallbacks(mediaPoll)
        render()
        if (key == "media") handler.post(mediaPoll)
    }

    private fun onChanged() {
        showPairing()
        // Yazı yazılırken, sürgü kaydırılırken ve dokunmatik yüzeyde ekran yenilenmez.
        val busy = currentFocus is EditText || seeking ||
                (tab in listOf("remote", "slides") && current() != null)
        if (!busy) render()
    }

    private fun current(): Session? {
        val devices = Connect.paired()
        return devices.firstOrNull { it.fingerprint == selected } ?: devices.firstOrNull()
    }

    private fun render() {
        content.removeAllViews()
        label(content, "Connect", 28, text, true)
        label(content, "MUHAMMED APPS", 11, accent, true)
        val session = current()
        if (tab in listOf("remote", "media", "slides") && session == null) tab = "home"
        when (tab) {
            "home" -> home(session)
            "devices" -> devices()
            "settings" -> settings()
            "remote" -> remote(session!!)
            "media" -> media(session!!)
            "slides" -> slides(session!!)
        }
    }

    // --- bileşenler ---
    private fun label(parent: ViewGroup, value: String, size: Int = 14, color: Int = text,
                      bold: Boolean = false): TextView {
        val view = TextView(this)
        view.text = value
        view.textSize = size.toFloat()
        view.setTextColor(color)
        if (bold) view.setTypeface(view.typeface, Typeface.BOLD)
        view.setPadding(0, dp(2), 0, dp(2))
        parent.addView(view)
        return view
    }

    private fun button(value: String, primary: Boolean = true, action: () -> Unit) =
        Button(this).apply {
            this.text = value
            setAllCaps(false)
            setTextColor(if (primary) Color.WHITE else this@MainActivity.text)
            background = rounded(if (primary) accent else soft)
            stateListAnimator = null
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { action() }
        }

    private fun margins(width: Int = -1, height: Int = -2) =
        LinearLayout.LayoutParams(width, height).apply { setMargins(dp(3), dp(6), dp(3), dp(6)) }

    private fun panel(fill: LinearLayout.() -> Unit) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(card)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        box.fill()
        content.addView(box, margins())
    }

    private fun LinearLayout.add(view: View) = addView(view, margins())

    private fun LinearLayout.buttons(vararg items: Pair<String, () -> Unit>) {
        val row = LinearLayout(this@MainActivity)
        items.forEach { (title, action) ->
            row.addView(button(title, false, action), margins(0).apply { weight = 1f })
        }
        addView(row)
    }

    private fun field(value: String, hint: String, change: (String) -> Unit) =
        EditText(this).apply {
            setText(value)
            this.hint = hint
            setTextColor(this@MainActivity.text)
            setHintTextColor(muted)
            setSingleLine()
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) = change(s.toString())
            })
        }

    private fun toast(value: String) = Toast.makeText(this, value, Toast.LENGTH_SHORT).show()

    // --- sayfalar ---
    private fun tile(title: String, detail: String, icon: Int, action: () -> Unit) =
        button("$title\n$detail", false, action).apply {
            background = rounded(card)
            textSize = 13f
            gravity = Gravity.CENTER
            setCompoundDrawablesWithIntrinsicBounds(0, icon, 0, 0)
            setPadding(dp(8), dp(14), dp(8), dp(14))
        }

    private fun home(session: Session?) {
        if (session == null) {
            panel {
                label(this, "Bağlı bilgisayar yok", 20, text, true)
                label(this, "Bilgisayarda Connect'i açın, aynı Wi-Fi ağına bağlanın ve " +
                        "Cihazlar sekmesinden eşleştirin.", 14, muted)
                add(button("Cihazlara Git") { show("devices") })
            }
            return
        }
        val devices = Connect.paired()
        if (devices.size > 1) {
            devices.forEach { d ->
                content.addView(button(d.peerName, d === session) {
                    selected = d.fingerprint
                    render()
                }, margins())
            }
        }
        panel {
            label(this, session.peerName, 20, text, true)
            label(this, "${session.host} · ● Bağlandı", 13, muted)
        }
        val relay = NotificationRelay.enabled(this) && NotificationRelay.granted(this)
        val tiles = listOfNotNull(
            tile("Dosyalar", "Gönder", R.drawable.ic_t_file) { pickFiles() },
            tile("Pano", "Telefondan gönder", R.drawable.ic_t_clip) { clipboard(session, false) },
            tile("Bağlantı", "Panodaki adres", R.drawable.ic_t_link) { clipboard(session, true) },
            if (NotificationRelay.available(this)) tile("Bildirimler",
                if (relay) "Aktarım açık" else "Aktarım kapalı",
                R.drawable.ic_t_bell) { show("settings") } else null,
            tile("Uzaktan Giriş", "Fare ve klavye", R.drawable.ic_t_touch) { show("remote") },
            tile("Medya", "Müzik ve ses", R.drawable.ic_t_media) { show("media") },
            tile("Sunum", "Slaytlar", R.drawable.ic_t_slides) { show("slides") },
        )
        tiles.chunked(2).forEach { pair ->
            val row = LinearLayout(this)
            pair.forEach { row.addView(it, margins(0, -1).apply { weight = 1f }) }
            if (pair.size == 1) row.addView(View(this), margins(0).apply { weight = 1f })
            content.addView(row)
        }
        Connect.transfers.entries.forEach { (name, percent) ->
            panel { label(this, "$name · %$percent") }
        }
    }

    private fun pickFiles() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        startActivityForResult(intent, PICK)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK || resultCode != RESULT_OK || data == null) return
        val uris = mutableListOf<Uri>()
        val clip = data.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) uris.add(clip.getItemAt(i).uri)
        } else {
            data.data?.let { uris.add(it) }
        }
        val session = current()
        if (session == null) toast("Bağlantı yok") else sendUris(this, session, uris)
    }

    private fun clipboard(session: Session, asLink: Boolean) {
        val value = getSystemService(ClipboardManager::class.java)
            .primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
        val valid = value.isNotEmpty() &&
                (!asLink || value.startsWith("http://") || value.startsWith("https://"))
        if (valid) {
            Connect.send(session, if (asLink) Protocol.message("link", "url" to value)
            else Protocol.message("clipboard", "text" to value.take(200_000)))
        }
        toast(if (valid) "Gönderildi" else if (asLink) "Panoda web adresi yok" else "Pano boş")
    }

    private fun devices() {
        val sessions = Connect.sessions.values.toList()
        sessions.filter { it.ready }.forEach { s ->
            panel {
                label(this, s.peerName, 17, text, true)
                label(this, "${s.host} · " + if (s.paired) "Eşleşmiş" else "Eşleşmemiş", 13, muted)
                if (s.paired) {
                    add(button("Eşleşmeyi Kaldır", false) {
                        Connect.background { s.unpair(); s.close() }
                    })
                } else {
                    add(button("Eşleştir") { Connect.background { s.requestPair() } })
                }
            }
        }
        val others = Connect.discovered.values.filter { pc -> sessions.none { it.host == pc.host } }
        others.forEach { pc ->
            panel {
                label(this, pc.name, 17, text, true)
                label(this, "${pc.host} · Ağda bulundu", 13, muted)
                add(button("Bağlan") { ConnectService.connect(this@MainActivity, pc.host, pc.port) })
            }
        }
        if (sessions.isEmpty() && others.isEmpty()) {
            label(content, "Ağda bilgisayar aranıyor…", 14, muted)
        }
        panel {
            label(this, "IP adresiyle bağlan")
            add(field(address, "192.168.1.10") { address = it.trim() })
            add(button("Bağlan", false) {
                currentFocus?.clearFocus()
                if (address.isNotEmpty()) {
                    ConnectService.connect(this@MainActivity, address, Connect.TCP_PORT)
                }
            })
        }
    }

    private fun check(title: String, checked: Boolean, change: (Boolean) -> Unit) =
        CheckBox(this).apply {
            text = title
            setTextColor(this@MainActivity.text)
            isChecked = checked
            setOnCheckedChangeListener { _, value -> change(value) }
        }

    private fun settings() {
        val prefs = Connect.prefs(this)
        panel {
            label(this, "Telefon adı", 13, muted)
            add(field(Connect.deviceName(this@MainActivity), "Ad") {
                if (it.isNotBlank()) prefs.edit().putString("name", it.take(64)).apply()
            })
            label(this, "Tema", 13, muted)
            val choose = { mode: String ->
                prefs.edit().putString("theme", mode).apply()
                build()
            }
            buttons("Sistem" to { choose("system") }, "Açık" to { choose("light") },
                "Koyu" to { choose("dark") })
        }
        panel {
            val relay = NotificationRelay.enabled(this@MainActivity)
            if (NotificationRelay.available(this@MainActivity)) {
                add(check("Bildirim aktarımı (SMS ve arama dahil)", relay) {
                    if (it) askNotificationConsent()
                    else prefs.edit().putBoolean("notifications", false).apply()
                })
            } else {
                label(this, "Bu sürümde bildirim, SMS ve arama aktarımı yoktur.", 13, muted)
            }
            if (relay && !NotificationRelay.granted(this@MainActivity)) {
                add(button("Sistem iznini aç", false) { listenerSettings() })
            }
            add(check("Telefon açılınca çalıştır", prefs.getBoolean("autostart", false)) {
                prefs.edit().putBoolean("autostart", it).apply()
            })
        }
        panel {
            label(this, "İzinler", 16, text, true)
            label(this, "• Ağ ve Wi-Fi: bilgisayarı bulmak ve şifreli bağlanmak için.\n" +
                    "• Ön plan servisi: arka planda bağlı kalmak için.\n" +
                    "• Bildirim gösterme: bağlantı, gelen dosya ve telefonu bul için.\n" +
                    (if (NotificationRelay.available(this@MainActivity))
                        "• Bildirim erişimi (isteğe bağlı): bildirimleri aktarmak için.\n"
                    else "") +
                    "Rehber, SMS, telefon, konum, kamera ve genel depolama izni istenmez.", 13, muted)
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(POST) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                add(button("Bildirim göstermeye izin ver") {
                    requestPermissions(arrayOf(POST), 1)
                })
            }
        }
        content.addView(button("Bağlantı servisini durdur", false) {
            startService(Intent(this, ConnectService::class.java)
                .setAction(ConnectService.ACTION_STOP))
        }, margins())
    }

    private fun askNotificationConsent() {
        AlertDialog.Builder(this)
            .setTitle("Bildirim erişimi")
            .setMessage("Açarsanız bildirimlerin başlık ve metni (mesajlar, Android gizlemezse " +
                    "tek kullanımlık kodlar dahil) eşleşmiş bilgisayarlarınıza şifreli olarak " +
                    "gönderilir. İnternete hiçbir şey gönderilmez.")
            .setPositiveButton("Kabul ediyorum") { _, _ ->
                Connect.prefs(this).edit().putBoolean("notifications", true).apply()
                if (!NotificationRelay.granted(this)) listenerSettings()
                render()
            }
            .setNegativeButton("Vazgeç") { _, _ -> render() }
            .setOnCancelListener { render() }
            .show()
    }

    private fun listenerSettings() =
        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))

    private fun key(session: Session, name: String): () -> Unit =
        { Connect.send(session, Protocol.message("input_key", "key" to name)) }

    private fun click(session: Session, button: String) = Connect.send(session,
        Protocol.message("input_button", "button" to button, "action" to "click"))

    private fun remote(session: Session) {
        var typed = ""
        panel {
            label(this, "Uzaktan Giriş", 20, text, true)
            label(this, "Bilgisayarda Ayarlar'dan izin verilmelidir. Dokun: tıkla · Basılı tut: " +
                    "sağ tık · İki parmak: kaydır", 13, muted)
            addView(touchpad(session), margins(-1, dp(260)))
            buttons("Sol Tık" to { click(session, "left"); Unit },
                "Sağ Tık" to { click(session, "right"); Unit })
        }
        panel {
            val input = field("", "Bilgisayara yazılacak metin") { typed = it }
            add(input)
            add(button("Yaz") {
                if (typed.isNotEmpty()) {
                    Connect.send(session,
                        Protocol.message("input_text", "text" to typed.take(1000)))
                    input.setText("")
                }
            })
            buttons("Esc" to key(session, "esc"), "Tab" to key(session, "tab"),
                "⌫" to key(session, "backspace"), "⏎" to key(session, "enter"))
            buttons("←" to key(session, "left"), "↑" to key(session, "up"),
                "↓" to key(session, "down"), "→" to key(session, "right"))
        }
    }

    private fun touchpad(session: Session): View {
        val pad = TextView(this).apply {
            text = "Dokunmatik yüzey"
            gravity = Gravity.CENTER
            setTextColor(muted)
            background = rounded(soft)
        }
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            private var x = 0f
            private var y = 0f
            private var wheel = 0f

            override fun onDown(e: MotionEvent) = true

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                click(session, "left")
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                click(session, "right")
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent,
                                  distanceX: Float, distanceY: Float): Boolean {
                val density = resources.displayMetrics.density
                if (e2.pointerCount > 1) {
                    wheel += distanceY / density
                    val steps = (wheel / 24f).toInt()
                    if (steps != 0) {
                        wheel -= steps * 24f
                        Connect.send(session, Protocol.message("input_scroll", "dy" to steps))
                    }
                    return true
                }
                x -= distanceX / density * 1.6f
                y -= distanceY / density * 1.6f
                val dx = x.toInt()
                val dy = y.toInt()
                if (dx != 0 || dy != 0) {
                    x -= dx
                    y -= dy
                    Connect.send(session, Protocol.message("input_move", "dx" to dx, "dy" to dy))
                }
                return true
            }
        })
        pad.setOnTouchListener { view, event ->
            view.parent.requestDisallowInterceptTouchEvent(true)
            detector.onTouchEvent(event)
        }
        return pad
    }

    private fun slides(session: Session) {
        panel {
            label(this, "Sunum Kontrolü", 20, text, true)
            addView(button("Sonraki →") { key(session, "right")() }, margins(-1, dp(140)))
            buttons("← Önceki" to key(session, "left"))
            buttons("Başlat (F5)" to key(session, "f5"), "Karart" to key(session, "b"),
                "Bitir" to key(session, "esc"))
        }
    }

    private fun media(session: Session) {
        val state = Connect.media[session.fingerprint]
        val volume = state?.optInt("volume", -1) ?: -1
        fun send(action: String): () -> Unit =
            { Connect.send(session, Protocol.message("media", "action" to action)) }
        panel {
            label(this, "Medya Kontrol", 20, text, true)
            label(this, state?.optString("title").orEmpty().ifEmpty { "Çalan medya yok" }, 17)
            label(this, state?.optString("artist").orEmpty(), 14, muted)
            buttons("⏮" to send("previous"),
                (if (state?.optString("status") == "Playing") "⏸" else "▶") to send("play_pause"),
                "⏭" to send("next"))
            if (volume >= 0) {
                val title = label(this, "Ses: %$volume")
                val bar = SeekBar(this@MainActivity)
                bar.max = 100
                bar.progress = volume
                bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(b: SeekBar, value: Int, fromUser: Boolean) {
                        title.text = "Ses: %$value"
                    }

                    override fun onStartTrackingTouch(b: SeekBar) {
                        seeking = true
                    }

                    override fun onStopTrackingTouch(b: SeekBar) {
                        seeking = false
                        Connect.send(session, Protocol.message("media",
                            "action" to "set_volume", "value" to b.progress))
                    }
                })
                add(bar)
            }
        }
    }

    private fun showPairing() {
        val session = Connect.sessions.values.firstOrNull { it.pairCode != null }
        val code = session?.pairCode
        if (code == pairShown) return
        pairDialog?.dismiss()
        pairDialog = null
        pairShown = code
        if (session == null || code == null) return
        pairDialog = AlertDialog.Builder(this)
            .setTitle("Kodu karşılaştırın")
            .setMessage("${code.take(3)} ${code.drop(3)}\n\n${session.peerName} ekranında aynı " +
                    "kod görünüyorsa onaylayın, sonra bilgisayarda da onaylayın.")
            .setPositiveButton("Kodlar aynı") { _, _ ->
                Connect.background { session.confirmPair() }
            }
            .setNegativeButton("İptal") { _, _ -> Connect.background { session.rejectPair() } }
            .setCancelable(false)
            .show()
    }

    private companion object {
        const val PICK = 7
        const val POST = "android.permission.POST_NOTIFICATIONS"
    }
}
