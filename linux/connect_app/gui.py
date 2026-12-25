"""PySide6 arayüzü."""
import os
import sys
from pathlib import Path

from PySide6.QtCore import QLockFile, QObject, QSize, Qt, QUrl, Signal
from PySide6.QtGui import QDesktopServices, QIcon, QPixmap
from PySide6.QtWidgets import (QApplication, QButtonGroup, QCheckBox, QComboBox, QFileDialog,
                               QFrame, QGridLayout, QHBoxLayout, QLabel, QLineEdit, QMainWindow,
                               QMenu, QMessageBox, QPlainTextEdit, QProgressBar, QPushButton,
                               QScrollArea, QStackedWidget, QSystemTrayIcon, QVBoxLayout, QWidget)

from . import __version__, autostart, theme
from .config import Config
from .service import Service, is_web_url

ICON = str(Path(__file__).parent / "assets" / "connect.svg")
PAGES = ["Genel Bakış", "Dosyalar", "Pano", "Bildirimler", "Cihazlar", "Ayarlar", "Hakkında"]


# Özgün çizgi simgeleri (24x24)
SHAPES = {
    "home": "M4 11 L12 4 L20 11 M6 10 V20 H18 V10",
    "file": "M7 3 H14 L19 8 V21 H7 Z M14 3 V8 H19",
    "clip": "M7 5 H17 V21 H7 Z M10 3 H14 V7 H10 Z M10 12 H14 M10 16 H14",
    "bell": "M6 17 V11 A6 6 0 0 1 18 11 V17 M4 17 H20 M10 20 H14",
    "devices": "M3 5 H15 V15 H3 Z M6 19 H12 M17 9 H21 V20 H17 Z",
    "settings": "M4 7 H20 M4 17 H20 M9 4 V10 M15 14 V20",
    "info": "M12 3 A9 9 0 1 1 11.9 3 M12 11 V17 M12 7 V7.5",
    "folder": "M3 6 H9 L11 8 H21 V19 H3 Z",
    "ring": "M7 3 H17 V21 H7 Z M3 8 V16 M21 8 V16",
    "link": "M10 14 L14 10 M8 11 L5 14 A3.5 3.5 0 0 0 10 19 L13 16 M11 8 L14 5 A3.5 3.5 0 0 1 19 10 L16 13",
}


def icon(name):
    svg = ('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" '
           'stroke="#0A84FF" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">'
           f'<path d="{SHAPES[name]}"/></svg>')
    pixmap = QPixmap()
    pixmap.loadFromData(svg.replace("<svg ", '<svg width="64" height="64" ').encode(), "SVG")
    return QIcon(pixmap)


class Bridge(QObject):
    event = Signal(str, object)
    paste = Signal(str)


def label(text, name=None):
    widget = QLabel(text)
    widget.setTextFormat(Qt.PlainText)  # uzak cihazdan gelen metin HTML sayılmaz
    widget.setWordWrap(True)
    if name:
        widget.setObjectName(name)
    return widget


def button(text, slot, name=None):
    widget = QPushButton(text)
    if name:
        widget.setObjectName(name)
    widget.clicked.connect(lambda _=False: slot())
    return widget


def card(*widgets):
    frame = QFrame()
    frame.setObjectName("card")
    layout = QVBoxLayout(frame)
    layout.setContentsMargins(16, 14, 16, 14)
    for widget in widgets:
        if isinstance(widget, QWidget):
            layout.addWidget(widget)
        else:
            layout.addLayout(widget)
    return frame


def row(*widgets):
    layout = QHBoxLayout()
    for widget in widgets:
        if widget is None:
            layout.addStretch()
        else:
            layout.addWidget(widget)
    return layout


def clear(layout):
    while layout.count():
        item = layout.takeAt(0)
        if item.widget():
            item.widget().hide()
            item.widget().deleteLater()
        elif item.layout():
            clear(item.layout())
            item.layout().deleteLater()


class MainWindow(QMainWindow):
    def __init__(self, config: Config, bridge: Bridge, service: Service):
        super().__init__()
        self.config, self.bridge, self.service = config, bridge, service
        self.selected = None
        self.ringing = set()
        self.drafts = {}
        self.transfers = {}
        self.history = []
        self.last_clipboard = ""
        self.pair_boxes = {}
        self.setWindowTitle("Connect")
        self.setWindowIcon(QIcon(ICON))
        self.resize(980, 660)
        self.setAcceptDrops(True)

        root = QWidget()
        root.setObjectName("page")
        outer = QHBoxLayout(root)
        outer.setContentsMargins(0, 0, 0, 0)
        outer.setSpacing(0)
        side = QFrame()
        side.setObjectName("side")
        side.setFixedWidth(220)
        nav = QVBoxLayout(side)
        logo = QLabel()
        logo.setPixmap(QIcon(ICON).pixmap(48, 48))
        nav.addLayout(row(logo, label("Connect", "brand"), None))
        nav.addWidget(label("MUHAMMED APPS", "muted"))
        nav.addSpacing(16)
        self.stack = QStackedWidget()
        self.nav = QButtonGroup(self)
        self.layouts = {}
        for index, name in enumerate(PAGES):
            item = QPushButton(name)
            item.setObjectName("nav")
            item.setCheckable(True)
            item.setIcon(icon(["home", "file", "clip", "bell", "devices", "settings", "info"][index]))
            self.nav.addButton(item, index)
            nav.addWidget(item)
            body = QWidget()
            body.setObjectName("page")
            self.layouts[name] = QVBoxLayout(body)
            self.layouts[name].setContentsMargins(24, 20, 24, 20)
            self.layouts[name].setSpacing(12)
            scroll = QScrollArea()
            scroll.setWidgetResizable(True)
            scroll.setWidget(body)
            self.stack.addWidget(scroll)
        nav.addStretch()
        self.status = label("", "muted")
        nav.addWidget(self.status)
        self.nav.idClicked.connect(self.show_page)
        outer.addWidget(side)
        outer.addWidget(self.stack)
        self.setCentralWidget(root)

        self.tray = QSystemTrayIcon(QIcon(ICON), self)
        menu = QMenu(self)
        menu.addAction("Connect'i Aç", self.reveal)
        menu.addAction("Panoyu Gönder", self.send_clipboard)
        menu.addSeparator()
        menu.addAction("Çıkış", QApplication.quit)
        self.tray.setContextMenu(menu)
        self.tray.setToolTip("Connect")
        self.tray.activated.connect(
            lambda reason: reason == QSystemTrayIcon.Trigger and self.reveal())
        self.tray.show()

        bridge.event.connect(self.on_event)
        bridge.paste.connect(self.set_clipboard)
        QApplication.clipboard().dataChanged.connect(self.clipboard_changed)
        self.apply_theme()
        self.build_settings()
        self.show_page(0)

    # --- ortak ---
    def apply_theme(self):
        QApplication.instance().setStyleSheet(theme.stylesheet(self.config.get("theme")))

    def reveal(self):
        self.showNormal()
        self.raise_()
        self.activateWindow()

    def closeEvent(self, event):
        if QSystemTrayIcon.isSystemTrayAvailable():
            event.ignore()
            self.hide()
        else:
            event.accept()
            QApplication.quit()

    def notify(self, title, text):
        self.tray.showMessage(title, text, QIcon(ICON), 6000)

    def devices(self):
        return [s for s in self.service.connected() if s.paired]

    def current(self):
        devices = self.devices()
        for session in devices:
            if session.fp == self.selected:
                return session
        return devices[0] if devices else None

    def show_page(self, index):
        self.nav.button(index).setChecked(True)
        self.stack.setCurrentIndex(index)
        self.refresh()

    def refresh(self):
        session = self.current()
        self.status.setText(f"● {len(self.devices())} cihaz bağlı\nv{__version__}")
        name = PAGES[self.stack.currentIndex()]
        builder = {"Genel Bakış": self.build_home, "Dosyalar": self.build_files,
                   "Pano": self.build_clipboard, "Bildirimler": self.build_notifications,
                   "Cihazlar": self.build_devices, "Hakkında": self.build_about}.get(name)
        if builder:
            layout = self.layouts[name]
            focused = QApplication.focusWidget()
            focus_key = focused.property("noteKey") if focused else None
            clear(layout)
            layout.addWidget(label(name, "title"))
            builder(layout, session)
            layout.addStretch()
            for edit in self.stack.currentWidget().findChildren(QLineEdit):
                if focus_key and edit.property("noteKey") == focus_key and not edit.isHidden():
                    edit.setFocus()

    def header(self, layout, session):
        if not session:
            layout.addWidget(card(
                label("Bağlı cihaz yok", "title"),
                label("Telefonda Connect'i açın ve aynı Wi-Fi ağında bu bilgisayarı seçip "
                      f"Eşleştir'e dokunun.\nBilgisayar adı: {self.config.get('name')}", "muted")))
            return False
        devices = self.devices()
        if len(devices) > 1:
            combo = QComboBox()
            for device in devices:
                combo.addItem(device.name, device.fp)
            combo.setCurrentIndex(devices.index(session))
            combo.activated.connect(lambda i: (setattr(self, "selected", combo.itemData(i)),
                                               self.refresh()))
            layout.addWidget(combo)
        battery = "Pil bilgisi bekleniyor"
        if session.battery:
            battery = f"Pil %{session.battery[0]}" + (" · Şarj oluyor" if session.battery[1] else "")
        layout.addWidget(card(label(session.name, "title"),
                              label(f"{session.address} · ● Bağlandı", "muted"), label(battery)))
        return True

    # --- sayfalar ---
    def build_home(self, layout, session):
        if not self.header(layout, session):
            return
        grid = QGridLayout()
        grid.setSpacing(12)
        ringing = session.fp in self.ringing
        tiles = [("Dosya Gönder\nFotoğraf, video, belge", self.pick_files),
                 ("Alınan Dosyalar\nKlasörü aç", self.open_downloads),
                 ("Panoyu Gönder\nBu bilgisayardan telefona", self.send_clipboard),
                 ("Zili Durdur\nTelefon çalıyor" if ringing else "Telefonu Bul\nZil çaldır",
                  self.toggle_ring),
                 (f"Bildirimler\n{len(session.notifications)} bildirim", lambda: self.show_page(3)),
                 ("Bağlantı Gönder\nPanodaki web adresi", self.send_link)]
        for index, (text, slot) in enumerate(tiles):
            tile = button("  " + text.replace("\n", "\n  "), slot, "tile")
            tile.setIcon(icon(["file", "folder", "clip", "ring", "bell", "link"][index]))
            tile.setIconSize(QSize(28, 28))
            grid.addWidget(tile, index // 3, index % 3)
        layout.addLayout(grid)
        recent = list(session.notifications.values())[-3:]
        if recent:
            layout.addWidget(card(label("Son Bildirimler", "title"), *[
                label(f"{n['app']} — {n['title']}: {n['text']}"[:160]) for n in reversed(recent)]))

    def build_files(self, layout, session):
        if not self.header(layout, session):
            return
        layout.addLayout(row(button("Dosya Seç ve Gönder", self.pick_files, "primary"),
                             button("Alınan Klasörünü Aç", self.open_downloads), None))
        layout.addWidget(label("Dosyaları pencereye sürükleyip bırakabilirsiniz.", "muted"))
        for name, (done, total, sending) in list(self.transfers.items())[-10:]:
            bar = QProgressBar()
            bar.setTextVisible(False)
            percent = 100 if total == 0 else done * 100 // total
            bar.setValue(percent)
            layout.addWidget(card(label(f"{'↑' if sending else '↓'} {name} · %{percent}"), bar))

    def build_clipboard(self, layout, session):
        if not self.header(layout, session):
            return
        layout.addLayout(row(button("Panoyu Gönder", self.send_clipboard, "primary"),
                             button("Geçmişi Temizle",
                                    lambda: (self.history.clear(), self.refresh())), None))
        for who, text in reversed(self.history[-10:]):
            layout.addWidget(card(label(who, "muted"), label(text[:500])))

    def build_notifications(self, layout, session):
        if not self.header(layout, session):
            return
        if not session.notifications:
            layout.addWidget(label("Bildirim yok. Telefonda 'Bildirim aktarımı' açık olmalı.",
                                   "muted"))
        for note in reversed(list(session.notifications.values())):
            kind = "📞 Gelen arama · " if note["category"] == "call" else ""
            parts = [label(f"{kind}{note['app']}", "muted"), label(note["title"], "title"),
                     label(note["text"])]
            if note["can_reply"]:
                edit = QLineEdit(self.drafts.get((session.fp, note["key"]), ""))
                edit.setPlaceholderText("Yanıt yaz…")
                edit.setProperty("noteKey", f"{session.fp}:{note['key']}")
                edit.textChanged.connect(
                    lambda t, k=(session.fp, note["key"]): self.drafts.__setitem__(k, t))
                send = lambda s=session, k=note["key"], e=edit: self.reply(s, k, e)
                edit.returnPressed.connect(send)
                parts.append(row(edit, button("Yanıtla", send, "primary")))
            layout.addWidget(card(*parts))

    def build_devices(self, layout, session):
        connected = {s.fp: s for s in self.service.connected()}
        paired = self.config.get("paired")
        if not paired and not connected:
            layout.addWidget(label("Henüz cihaz yok. Eşleştirme telefondan başlatılır.", "muted"))
        for fp in {**paired, **connected}:
            live = connected.get(fp)
            name = live.name if live else paired[fp]["name"]
            state = ("Bağlı" if live else "Çevrimdışı") + (
                " · Eşleşmiş" if fp in paired else " · Eşleşmemiş")
            parts = [label(name, "title"), label(state, "muted"),
                     label(f"Parmak izi: {fp[:32]}…", "muted")]
            if fp in paired:
                parts.append(row(button("Eşleşmeyi Kaldır", lambda f=fp: self.forget(f)), None))
            layout.addWidget(card(*parts))

    def build_settings(self):
        layout = self.layouts["Ayarlar"]
        layout.addWidget(label("Ayarlar", "title"))
        name = QLineEdit(self.config.get("name"))
        name.editingFinished.connect(
            lambda: name.text().strip() and self.config.set("name", name.text().strip()[:64]))
        themes = QComboBox()
        themes.addItem("Koyu", "dark")
        themes.addItem("Açık", "light")
        themes.setCurrentIndex(themes.findData(self.config.get("theme")))
        themes.activated.connect(
            lambda i: (self.config.set("theme", themes.itemData(i)), self.apply_theme()))
        layout.addWidget(card(label("Bilgisayar adı"), name, label("Tema"), themes))
        boxes = []
        for key, text in [("remote_input",
                           "Telefonun fare ve klavyeyi kontrol etmesine izin ver"),
                          ("clipboard_auto", "Kopyaladığımı eşleşmiş cihazlara otomatik gönder"),
                          ("show_notifications", "Telefon bildirimlerini masaüstünde göster")]:
            box = QCheckBox(text)
            box.setChecked(self.config.get(key))
            box.toggled.connect(lambda on, k=key: self.set_option(k, on))
            boxes.append(box)
        start = QCheckBox("Oturum açılışında başlat")
        start.setChecked(autostart.enabled())
        start.toggled.connect(autostart.set_enabled)
        self.input_status = label("", "muted")
        layout.addWidget(card(*boxes, start, self.input_status))
        layout.addStretch()

    def build_about(self, layout, session):
        layout.addWidget(card(label(f"Connect {__version__}", "title"),
                              label("MUHAMMED APPS · MIT Lisansı"),
                              label("Yalnızca yerel ağ · TLS şifreli · Bulut ve hesap yok", "muted")))

    # --- eylemler ---
    def set_option(self, key, on):
        self.config.set(key, on)
        if key == "remote_input":
            text = ""
            if on:
                backend, error = self.service.input_backend()
                text = f"Arka uç: {backend.name}" if backend else error
            self.input_status.setText(text)

    def pick_files(self):
        session = self.current()
        if session:
            paths, _ = QFileDialog.getOpenFileNames(self, "Gönderilecek dosyalar")
            for path in paths:
                session.send_file(path)

    def open_downloads(self):
        directory = self.config.download_dir()
        directory.mkdir(parents=True, exist_ok=True)
        QDesktopServices.openUrl(QUrl.fromLocalFile(str(directory)))

    def dragEnterEvent(self, event):
        if self.current() and any(u.isLocalFile() for u in event.mimeData().urls()):
            event.acceptProposedAction()

    def dropEvent(self, event):
        session = self.current()
        for url in event.mimeData().urls():
            if session and url.isLocalFile() and os.path.isfile(url.toLocalFile()):
                session.send_file(url.toLocalFile())

    def set_clipboard(self, text):
        self.last_clipboard = text
        QApplication.clipboard().setText(text)

    def add_history(self, who, text):
        self.history = (self.history + [(who, text)])[-20:]

    def send_clipboard(self):
        session, text = self.current(), QApplication.clipboard().text()
        if session and text:
            session.send({"t": "clipboard", "text": text[:200_000]})
            self.add_history("Bu bilgisayar", text)
            self.refresh()

    def clipboard_changed(self):
        text = QApplication.clipboard().text()
        if not self.config.get("clipboard_auto") or not text or text == self.last_clipboard:
            return
        self.last_clipboard = text
        for session in self.devices():
            session.send({"t": "clipboard", "text": text[:200_000]})
        self.add_history("Bu bilgisayar", text)

    def send_link(self):
        session, url = self.current(), QApplication.clipboard().text().strip()
        if not session:
            return
        if is_web_url(url):
            session.send({"t": "link", "url": url})
            self.notify("Bağlantı gönderildi", url)
        else:
            self.notify("Gönderilemedi", "Önce bir web adresi (http/https) kopyalayın.")

    def toggle_ring(self):
        session = self.current()
        if session:
            on = session.fp not in self.ringing
            self.ringing.symmetric_difference_update({session.fp})
            session.send({"t": "ring", "on": on})
            self.refresh()

    def reply(self, session, key, edit):
        text = edit.text().strip()
        if text:
            session.send({"t": "notification_reply", "key": key, "text": text})
            self.drafts.pop((session.fp, key), None)
            edit.clear()

    def forget(self, fp):
        for session in self.service.connected():
            if session.fp == fp:
                session.unpair()
        self.config.unpair(fp)
        self.refresh()

    # --- servis olayları (GUI iş parçacığında) ---
    def on_event(self, event, data):
        session = data.get("session")
        if event == "pair_code":
            self.ask_pair(session, data["code"])
        elif event == "pair_end":
            box = self.pair_boxes.pop(session, None)
            if box:
                box.hide()
                box.deleteLater()
        elif event == "clipboard":
            self.set_clipboard(data["text"])
            self.add_history(session.name, data["text"])
        elif event == "link":
            self.ask_link(session.name, data["url"])
        elif event == "notification":
            note = data["note"]
            if self.config.get("show_notifications"):
                title = "Gelen arama" if note["category"] == "call" else note["app"]
                self.notify(title, f"{note['title']}\n{note['text']}")
        elif event == "progress":
            old = self.transfers.get(data["name"])
            self.transfers[data["name"]] = (data["done"], data["total"], data["sending"])
            total = max(data["total"], 1)
            if old and old[0] * 100 // total == data["done"] * 100 // total:
                return  # yüzde değişmediyse yeniden çizme
        elif event == "file_received":
            self.notify("Dosya alındı", Path(data["path"]).name)
        elif event == "file_sent":
            name = Path(data["path"]).name
            self.notify("Dosya gönderildi" if data["ok"] else "Dosya gönderilemedi",
                        name if data["ok"] else f"{name}: {data['error']}")
        elif event == "log":
            print(data["message"], file=sys.stderr)
            return
        if event == "devices":
            self.ringing &= {s.fp for s in self.service.connected()}
        self.refresh()

    def ask_pair(self, session, code):
        self.reveal()
        box = QMessageBox(self)
        box.setWindowTitle("Eşleştirme isteği")
        box.setTextFormat(Qt.PlainText)
        box.setText(f"“{session.name}” eşleşmek istiyor.\n\nDoğrulama kodu: {code[:3]} {code[3:]}\n\n"
                    "Telefonda aynı kodu görüyorsanız onaylayın.")
        yes = box.addButton("Kodlar aynı, eşleştir", QMessageBox.AcceptRole)
        box.addButton("Reddet", QMessageBox.RejectRole)
        box.buttonClicked.connect(
            lambda b: session.confirm_pair() if b is yes else session.reject_pair())
        self.pair_boxes[session] = box
        box.open()

    def ask_link(self, name, url):
        box = QMessageBox(self)
        box.setWindowTitle("Bağlantı alındı")
        box.setTextFormat(Qt.PlainText)
        box.setText(f"{name} bir bağlantı gönderdi:\n{url}")
        open_button = box.addButton("Tarayıcıda Aç", QMessageBox.AcceptRole)
        box.addButton("Kapat", QMessageBox.RejectRole)
        box.buttonClicked.connect(
            lambda b: b is open_button and QDesktopServices.openUrl(QUrl(url)))
        self.notify("Bağlantı alındı", url)
        box.open()


def create(config: Config, **ports):
    bridge = Bridge()
    service = Service(config, lambda event, **data: bridge.event.emit(event, data),
                      paste=bridge.paste.emit, **ports)
    return MainWindow(config, bridge, service), service


def main():
    app = QApplication(sys.argv)
    app.setApplicationName("Connect")
    app.setDesktopFileName("connect")
    app.setQuitOnLastWindowClosed(False)
    config = Config()
    lock = QLockFile(str(config.dir / "lock"))
    if not lock.tryLock(100):
        QMessageBox.information(None, "Connect", "Connect zaten çalışıyor (sistem tepsisine bakın).")
        return 0
    try:
        window, service = create(config)
    except OSError as exc:
        QMessageBox.critical(None, "Connect", f"Ağ bağlantı noktası açılamadı: {exc}")
        return 1
    service.start()
    if "--hidden" not in sys.argv or not QSystemTrayIcon.isSystemTrayAvailable():
        window.show()
    code = app.exec()
    service.stop()
    return code
