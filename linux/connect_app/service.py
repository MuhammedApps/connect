"""Arayüzden bağımsız servis: TCP sunucusu, oturumlar, eşleştirme ve özellikler."""
import json
import os
import socket
import ssl
import threading
from urllib.parse import urlparse

from . import files, inputctl, media, protocol
from .config import Config
from .connection import Connection
from .discovery import Discovery

MAX_SESSIONS = 16
MAX_INCOMING = 8


def is_web_url(url: str) -> bool:
    parsed = urlparse(url)
    return parsed.scheme in ("http", "https") and bool(parsed.netloc) and len(url) <= 4096


class Session:
    def __init__(self, service, conn: Connection, fp: bytes, address: str):
        self.service = service
        self.config = service.config
        self.conn = conn
        self.fp = fp.hex()
        self.fp_raw = fp
        self.address = address
        self.name = "Bilinmeyen cihaz"
        self.device_id = ""
        self.ready = False            # hello alındı
        self.battery = None           # (yüzde, şarjda mı)
        self.notifications = {}
        self.code = None
        self._commit = self._nonce = None
        self._local_ok = self._remote_ok = False
        self.incoming = {}
        self.outgoing = {}
        self._tid = 0
        self._lock = threading.Lock()

    @property
    def paired(self) -> bool:
        return self.config.paired(self.fp) is not None

    def emit(self, event, **data):
        self.service.emit(event, session=self, **data)

    def send(self, msg: dict):
        try:
            self.conn.send(msg)
        except ConnectionError:
            pass

    # --- eşleştirme ---
    def confirm_pair(self):
        if self.code:
            self._local_ok = True
            self.send({"t": "pair_confirm"})
            self._finish_pair()

    def reject_pair(self):
        self.send({"t": "pair_reject"})
        self._reset_pair()

    def unpair(self):
        self.config.unpair(self.fp)
        self.send({"t": "unpair"})
        self.emit("devices")

    def _reset_pair(self):
        self.code = self._commit = self._nonce = None
        self._local_ok = self._remote_ok = False
        self.emit("pair_end")

    def _finish_pair(self):
        if self._local_ok and self._remote_ok:
            self.config.pair(self.fp, self.name, self.device_id)
            self._reset_pair()
            self.emit("devices")

    def _pairing(self, t: str, msg: dict):
        if t == "pair_request" and not self.paired and self._commit is None:
            self._commit = str(msg["commit"])
            self._nonce = os.urandom(32)
            self.send({"t": "pair_nonce", "nonce": self._nonce.hex()})
        elif t == "pair_reveal" and self._commit and self.code is None:
            nonce_a = bytes.fromhex(msg["nonce"])
            if protocol.commitment(nonce_a, self.fp_raw) != self._commit:
                self.reject_pair()
                return
            self.code = protocol.pair_code(self.fp_raw, self.service.fp, nonce_a, self._nonce)
            self.emit("pair_code", code=self.code)
        elif t == "pair_confirm" and self.code:
            self._remote_ok = True
            self._finish_pair()
        elif t == "pair_reject":
            self._reset_pair()

    # --- gelen çerçeveler ---
    def on_frame(self, kind: int, payload: bytes):
        if kind == protocol.KIND_CHUNK:
            if self.paired:
                self._chunk(payload)
            return
        if kind != protocol.KIND_JSON:
            return
        try:
            msg = json.loads(payload)
            t = msg["t"]
            if t == "ping":
                self.send({"t": "pong"})
            elif t == "hello":
                self.name = str(msg["name"])[:64]
                self.device_id = str(msg["id"])[:64]
                if msg.get("paired") is False and self.paired:
                    self.config.unpair(self.fp)
                self.ready = True
                self.service.drop_duplicates(self)
                self.emit("devices")
            elif t.startswith("pair_"):
                self._pairing(t, msg)
            elif self.paired:
                self._feature(t, msg)
        except (ValueError, KeyError, TypeError, AttributeError) as exc:
            self.emit("log", message=f"Geçersiz mesaj yok sayıldı: {exc!r}")

    def _feature(self, t: str, msg: dict):
        if t == "unpair":
            self.config.unpair(self.fp)
            self.emit("devices")
        elif t == "battery":
            self.battery = (max(0, min(100, int(msg["level"]))), bool(msg["charging"]))
            self.emit("devices")
        elif t == "clipboard":
            self.emit("clipboard", text=str(msg["text"])[:200_000])
        elif t == "link":
            if is_web_url(str(msg["url"])):
                self.emit("link", url=str(msg["url"]))
        elif t == "notification":
            note = {k: str(msg.get(k, ""))[:2000] for k in ("key", "app", "title", "text", "category")}
            note["can_reply"] = bool(msg.get("can_reply"))
            is_new = self.notifications.get(note["key"]) != note
            self.notifications.pop(note["key"], None)
            self.notifications[note["key"]] = note
            while len(self.notifications) > 50:
                self.notifications.pop(next(iter(self.notifications)))
            if is_new:
                self.emit("notification", note=note)
        elif t == "notification_removed":
            if self.notifications.pop(str(msg["key"]), None):
                self.emit("notifications")
        elif t.startswith("input_"):
            self.service.remote_input(self, msg)
        elif t == "media_get":
            self.service.media_request(self, None, None)
        elif t == "media":
            self.service.media_request(self, str(msg["action"]), msg.get("value"))
        elif t.startswith("file_"):
            self._file(t, msg)
        elif t == "error":
            self.emit("log", message=str(msg["message"])[:300])

    # --- dosyalar ---
    def _file(self, t: str, msg: dict):
        tid = int(msg["tid"])
        if t == "file_offer":
            try:
                if len(self.incoming) >= MAX_INCOMING or tid in self.incoming:
                    raise ValueError("Çok fazla eşzamanlı aktarım")
                self.incoming[tid] = files.Incoming(self.config.download_dir(),
                                                    msg["name"], int(msg["size"]))
                self.send({"t": "file_accept", "tid": tid})
            except (ValueError, OSError) as exc:
                self.send({"t": "file_reject", "tid": tid, "reason": str(exc)})
        elif t == "file_end" and tid in self.incoming:
            item = self.incoming.pop(tid)
            try:
                path = item.finish(str(msg["sha256"]))
                self.send({"t": "file_done", "tid": tid, "ok": True})
                self.emit("file_received", path=str(path))
            except (ValueError, OSError) as exc:
                item.abort()
                self.send({"t": "file_done", "tid": tid, "ok": False, "error": str(exc)})
        elif t in ("file_accept", "file_reject", "file_done") and tid in self.outgoing:
            item = self.outgoing[tid]
            if t == "file_accept":
                item.accepted.set()
                return
            item.ok = t == "file_done" and bool(msg.get("ok"))
            item.accepted.set()
            del self.outgoing[tid]
            self.emit("file_sent", path=str(item.path), ok=item.ok,
                      error=str(msg.get("error") or msg.get("reason") or ""))

    def _chunk(self, payload: bytes):
        tid = int.from_bytes(payload[:4], "big")
        item = self.incoming.get(tid)
        if not item:
            return
        try:
            item.write(payload[4:])
            self.emit("progress", name=item.path.name, done=item.done, total=item.size, sending=False)
        except (ValueError, OSError) as exc:
            self.incoming.pop(tid).abort()
            self.send({"t": "file_done", "tid": tid, "ok": False, "error": str(exc)})

    def send_file(self, path):
        if not self.paired:
            return
        item = files.Outgoing(path)
        with self._lock:
            self._tid += 1
            tid = self._tid
        self.outgoing[tid] = item

        def work():
            try:
                self.conn.send({"t": "file_offer", "tid": tid, "name": item.path.name,
                                "size": item.size})
                if not item.accepted.wait(30):
                    raise ValueError("Karşı taraf yanıt vermedi")
                if tid not in self.outgoing:
                    return  # reddedildi
                item.stream(self.conn, tid, lambda done, total: self.emit(
                    "progress", name=item.path.name, done=done, total=total, sending=True))
            except (ValueError, OSError) as exc:
                self.outgoing.pop(tid, None)
                self.emit("file_sent", path=str(item.path), ok=False, error=str(exc))

        threading.Thread(target=work, daemon=True).start()

    def closed(self):
        for item in self.incoming.values():
            item.abort()
        self.incoming.clear()
        for item in self.outgoing.values():
            item.accepted.set()


class Service:
    def __init__(self, config: Config, on_event=None, tcp_port=protocol.TCP_PORT,
                 udp_port=protocol.UDP_PORT, paste=None):
        self.config = config
        self.on_event = on_event or (lambda event, **data: None)
        self.fp = config.fingerprint()
        self.sessions: list[Session] = []
        self.lock = threading.Lock()
        self.paste = paste
        self._input = None
        self.stopped = False
        self.context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        self.context.minimum_version = ssl.TLSVersion.TLSv1_2
        # CA doğrulaması yok: güven parmak izi sabitlemesiyle kurulur.
        self.context.check_hostname = False
        self.context.verify_mode = ssl.CERT_NONE
        self.context.load_cert_chain(config.cert_path, config.key_path)
        self.server = socket.create_server(("0.0.0.0", tcp_port))
        self.tcp_port = self.server.getsockname()[1]
        self.discovery = Discovery(config, self.tcp_port, udp_port)

    def emit(self, event, **data):
        self.on_event(event, **data)

    def start(self):
        threading.Thread(target=self._accept, daemon=True).start()
        self.discovery.start()

    def stop(self):
        self.stopped = True
        self.discovery.stop()
        try:
            self.server.shutdown(socket.SHUT_RDWR)
        except OSError:
            pass
        self.server.close()
        for s in list(self.sessions):
            s.conn.close()

    def _accept(self):
        while not self.stopped:
            try:
                raw, addr = self.server.accept()
            except OSError:
                return
            if len(self.sessions) >= MAX_SESSIONS:
                raw.close()
                continue
            threading.Thread(target=self._serve, args=(raw, addr[0]), daemon=True).start()

    def _serve(self, raw: socket.socket, address: str):
        try:
            raw.settimeout(10)
            tls = self.context.wrap_socket(raw)  # TCP'yi kabul ettik ama TLS istemcisiyiz
            cert = tls.getpeercert(binary_form=True)
            if not cert:
                raise ssl.SSLError("karşı sertifika yok")
        except (OSError, ssl.SSLError) as exc:
            raw.close()
            self.emit("log", message=f"TLS hatası ({address}): {exc}")
            return
        import hashlib
        session = Session(self, Connection(tls), hashlib.sha256(cert).digest(), address)
        with self.lock:
            self.sessions.append(session)
        session.send({"t": "hello", "v": protocol.VERSION, "id": self.config.get("id"),
                      "name": self.config.get("name"), "dtype": "desktop",
                      "paired": session.paired})
        try:
            session.conn.run(session.on_frame)
        except (OSError, ssl.SSLError, protocol.ProtocolError) as exc:
            self.emit("log", message=f"Bağlantı koptu: {exc}")
        finally:
            session.closed()
            with self.lock:
                self.sessions.remove(session)
            self.emit("pair_end", session=session)
            self.emit("devices", session=session)

    def drop_duplicates(self, new: Session):
        for s in list(self.sessions):
            if s is not new and s.fp == new.fp:
                new.notifications = s.notifications
                s.conn.close()

    def connected(self):
        return [s for s in list(self.sessions) if s.ready and not s.conn.closed]

    def input_backend(self):
        if self._input is None:
            self._input = inputctl.make_backend(self.paste)
        return self._input

    def remote_input(self, session: Session, msg: dict):
        if not self.config.get("remote_input"):
            if msg["t"] != "input_move":
                session.send({"t": "error",
                              "message": "Bilgisayarda uzaktan giriş kapalı (Ayarlar)."})
            return
        backend, error = self.input_backend()
        if not backend:
            session.send({"t": "error", "message": error})
            return
        try:
            inputctl.handle(backend, msg)
        except Exception as exc:
            session.send({"t": "error", "message": f"Giriş uygulanamadı: {exc}"})

    def media_request(self, session: Session, action, value):
        def work():
            if action:
                media.action(action, value)
            session.send(media.state())

        threading.Thread(target=work, daemon=True).start()
