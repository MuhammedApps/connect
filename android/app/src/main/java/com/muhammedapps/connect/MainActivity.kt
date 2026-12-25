package com.muhammedapps.connect

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.muhammedapps.connect.core.Protocol
import com.muhammedapps.connect.core.Session
import com.muhammedapps.connect.ui.ConnectTheme
import com.muhammedapps.connect.ui.Icons
import com.muhammedapps.connect.ui.MediaScreen
import com.muhammedapps.connect.ui.PresentationScreen
import com.muhammedapps.connect.ui.RemoteScreen
import com.muhammedapps.connect.ui.observeConnect

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ConnectService.start(this)
        setContent {
            var theme by remember {
                mutableStateOf(Connect.prefs(this).getString("theme", "system")!!)
            }
            ConnectTheme(theme) {
                App(theme) {
                    theme = it
                    Connect.prefs(this).edit().putString("theme", it).apply()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        Connect.changed() // sistem ayarlarından dönünce izin durumunu yenile
    }
}

@Composable
private fun App(theme: String, setTheme: (String) -> Unit) {
    observeConnect()
    var tab by rememberSaveable { mutableStateOf("home") }
    var selected by rememberSaveable { mutableStateOf("") }
    val devices = Connect.paired()
    val session = devices.firstOrNull { it.fingerprint == selected } ?: devices.firstOrNull()

    BackHandler(tab != "home") { tab = "home" }
    Scaffold(bottomBar = {
        NavigationBar {
            listOf(Triple("home", "Ana Sayfa", Icons.home),
                Triple("devices", "Cihazlar", Icons.devices),
                Triple("settings", "Ayarlar", Icons.settings)).forEach { (key, title, icon) ->
                NavigationBarItem(tab == key, { tab = key }, { Icon(icon, null) },
                    label = { Text(title) })
            }
        }
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Connect", fontSize = 28.sp, style = MaterialTheme.typography.headlineMedium)
            Text("MUHAMMED APPS", color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelSmall)
            when (tab) {
                "home" -> Home(session, devices, { selected = it }) { tab = it }
                "devices" -> Devices()
                "settings" -> SettingsScreen(theme, setTheme)
                "remote" -> session?.let { RemoteScreen(it) }
                "media" -> session?.let { MediaScreen(it) }
                "slides" -> session?.let { PresentationScreen(it) }
            }
            if (tab in listOf("remote", "media", "slides") && session == null) tab = "home"
        }
    }

    Connect.sessions.values.firstOrNull { it.pairCode != null }?.let { PairDialog(it) }
}

@Composable
private fun PairDialog(s: Session) {
    val code = s.pairCode ?: return
    var confirmed by remember(code) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Kodu karşılaştırın") },
        text = {
            Column {
                Text("${code.take(3)} ${code.drop(3)}", fontSize = 36.sp,
                    color = MaterialTheme.colorScheme.primary)
                Text(if (confirmed) "Bilgisayarın onayı bekleniyor…"
                else "${s.peerName} ekranında aynı kod görünüyor mu?")
            }
        },
        confirmButton = {
            Button({ confirmed = true; Connect.background { s.confirmPair() } },
                enabled = !confirmed) { Text("Kodlar aynı") }
        },
        dismissButton = {
            TextButton({ Connect.background { s.rejectPair() } }) { Text("İptal") }
        },
    )
}

@Composable
fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content)
    }
}

@Composable
private fun Tile(title: String, subtitle: String, icon: ImageVector, modifier: Modifier,
                 onClick: () -> Unit) {
    Card(onClick, modifier.heightIn(min = 112.dp), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Home(session: Session?, devices: List<Session>, select: (String) -> Unit,
                 open: (String) -> Unit) {
    observeConnect()
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (session != null) sendUris(context, session, uris)
    }
    if (session == null) {
        Panel {
            Text("Bağlı bilgisayar yok", style = MaterialTheme.typography.titleLarge)
            Text("Bilgisayarda Connect'i açın, aynı Wi-Fi ağına bağlanın ve Cihazlar " +
                    "sekmesinden eşleştirin.")
            Button({ open("devices") }) { Text("Cihazlara Git") }
        }
        return
    }
    if (devices.size > 1) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            devices.forEach {
                FilterChip(it === session, { select(it.fingerprint) }, { Text(it.peerName) })
            }
        }
    }
    Panel {
        Text(session.peerName, style = MaterialTheme.typography.titleLarge)
        Text("${session.host} · ● Bağlandı", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    val tiles = listOf<Pair<Triple<String, String, ImageVector>, () -> Unit>>(
        Triple("Dosyalar", "Fotoğraf, video, belge gönder", Icons.file) to
                { picker.launch(arrayOf("*/*")) },
        Triple("Pano", "Telefondaki panoyu gönder", Icons.clip) to
                { sendClipboard(context, session, false) },
        Triple("Bağlantı", "Panodaki adresi gönder", Icons.link) to
                { sendClipboard(context, session, true) },
        Triple("Bildirimler", if (NotificationRelay.enabled(context) &&
            NotificationRelay.granted(context)) "Aktarım açık" else "Aktarım kapalı", Icons.bell) to
                { open("settings") },
        Triple("Uzaktan Giriş", "Fare ve klavye", Icons.touch) to { open("remote") },
        Triple("Medya Kontrol", "Müzik ve ses", Icons.media) to { open("media") },
        Triple("Sunum", "Slaytları yönet", Icons.slides) to { open("slides") },
    )
    tiles.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            pair.forEach { (info, action) ->
                Tile(info.first, info.second, info.third, Modifier.weight(1f), action)
            }
            if (pair.size == 1) Column(Modifier.weight(1f)) {}
        }
    }
    Connect.transfers.entries.forEach { (name, percent) ->
        Panel {
            Text("$name · %$percent")
            LinearProgressIndicator({ percent / 100f }, Modifier.fillMaxWidth())
        }
    }
}

private fun sendClipboard(context: Context, session: Session, asLink: Boolean) {
    val text = context.getSystemService(ClipboardManager::class.java)
        .primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
    val valid = text.isNotEmpty() &&
            (!asLink || text.startsWith("http://") || text.startsWith("https://"))
    if (valid) {
        Connect.send(session, if (asLink) Protocol.message("link", "url" to text)
        else Protocol.message("clipboard", "text" to text.take(200_000)))
    }
    val message = if (valid) "Gönderildi"
    else if (asLink) "Panoda web adresi yok" else "Pano boş"
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

@Composable
private fun Devices() {
    observeConnect()
    val context = LocalContext.current
    var address by rememberSaveable { mutableStateOf("") }
    val sessions = Connect.sessions.values.toList()
    sessions.filter { it.ready }.forEach { s ->
        Panel {
            Text(s.peerName, style = MaterialTheme.typography.titleMedium)
            Text("${s.host} · " + if (s.paired) "Eşleşmiş" else "Eşleşmemiş")
            if (s.paired) {
                OutlinedButton({
                    Connect.background { s.unpair(); s.close() }
                }) { Text("Eşleşmeyi Kaldır") }
            } else {
                Button({ Connect.background { s.requestPair() } }) { Text("Eşleştir") }
            }
        }
    }
    val others = Connect.discovered.values.filter { pc -> sessions.none { it.host == pc.host } }
    others.forEach { pc ->
        Panel {
            Text(pc.name, style = MaterialTheme.typography.titleMedium)
            Text("${pc.host} · Ağda bulundu")
            Button({ ConnectService.connect(context, pc.host, pc.port) }) { Text("Bağlan") }
        }
    }
    if (sessions.isEmpty() && others.isEmpty()) Text("Ağda bilgisayar aranıyor…")
    Panel {
        Text("IP adresiyle bağlan")
        OutlinedTextField(address, { address = it.trim() }, Modifier.fillMaxWidth(),
            placeholder = { Text("192.168.1.10") }, singleLine = true)
        Button({ ConnectService.connect(context, address, Connect.TCP_PORT) },
            enabled = address.isNotEmpty()) { Text("Bağlan") }
    }
}

@Composable
private fun Toggle(title: String, detail: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title)
            Text(detail, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, change)
    }
}

@Composable
private fun SettingsScreen(theme: String, setTheme: (String) -> Unit) {
    observeConnect()
    val context = LocalContext.current
    val prefs = Connect.prefs(context)
    var name by rememberSaveable { mutableStateOf(Connect.deviceName(context)) }
    var explain by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()) { Connect.changed() }

    Panel {
        OutlinedTextField(name, {
            name = it.take(64)
            if (name.isNotBlank()) prefs.edit().putString("name", name).apply()
        }, Modifier.fillMaxWidth(), label = { Text("Telefon adı") }, singleLine = true)
        Text("Tema")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("system" to "Sistem", "light" to "Açık", "dark" to "Koyu").forEach { (k, v) ->
                FilterChip(theme == k, { setTheme(k) }, { Text(v) })
            }
        }
    }
    Panel {
        val relay = NotificationRelay.enabled(context)
        Toggle("Bildirim aktarımı", "SMS ve arama bildirimleri dahil", relay) {
            if (it) explain = true
            else prefs.edit().putBoolean("notifications", false).apply()
            Connect.changed()
        }
        if (relay && !NotificationRelay.granted(context)) {
            OutlinedButton({ openListenerSettings(context) }) { Text("Sistem iznini aç") }
        }
        Toggle("Başlangıçta çalıştır", "Telefon açılınca bağlantı servisi başlar",
            prefs.getBoolean("autostart", false)) {
            prefs.edit().putBoolean("autostart", it).apply()
            Connect.changed()
        }
    }
    Panel {
        Text("İzinler", style = MaterialTheme.typography.titleMedium)
        Text("• Ağ ve Wi-Fi: bilgisayarı bulmak ve şifreli bağlanmak için.\n" +
                "• Ön plan servisi: arka planda bağlı kalmak için.\n" +
                "• Bildirim gösterme: bağlantı, gelen dosya ve telefonu bul uyarıları için.\n" +
                "• Bildirim erişimi (isteğe bağlı): bildirimleri bilgisayara aktarmak için.\n" +
                "Rehber, SMS, telefon, konum, kamera ve genel depolama izni istenmez.",
            style = MaterialTheme.typography.bodySmall)
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            Button({ permission.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
                Text("Bildirim göstermeye izin ver")
            }
        }
    }
    OutlinedButton({
        context.startService(Intent(context, ConnectService::class.java)
            .setAction(ConnectService.ACTION_STOP))
    }) { Text("Bağlantı servisini durdur") }

    if (explain) {
        AlertDialog(
            onDismissRequest = { explain = false },
            title = { Text("Bildirim erişimi") },
            text = {
                Text("Açarsanız telefonunuza gelen bildirimlerin başlık ve metni (mesajlar ve " +
                        "Android gizlemezse tek kullanımlık kodlar dahil) eşleşmiş bilgisayarlarınıza şifreli " +
                        "olarak gönderilir. İnternete hiçbir şey gönderilmez.")
            },
            confirmButton = {
                Button({
                    explain = false
                    prefs.edit().putBoolean("notifications", true).apply()
                    if (!NotificationRelay.granted(context)) openListenerSettings(context)
                    Connect.changed()
                }) { Text("Kabul ediyorum") }
            },
            dismissButton = { TextButton({ explain = false }) { Text("Vazgeç") } },
        )
    }
}

private fun openListenerSettings(context: Context) =
    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
