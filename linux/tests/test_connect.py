"""Birim testleri ve Android çekirdeği (Kotlin) ile gerçek TLS üzerinden uçtan uca testler.

Kotlin testleri için CONNECT_HARNESS_CP ortam değişkeni gerekir (tests/run.sh ayarlar).
"""
import json
import os
import queue
import shutil
import socket
import subprocess
import threading
import time

import pytest

from connect_app import autostart, files, inputctl, media, protocol
from connect_app.config import Config
from connect_app.service import Service, is_web_url


def test_decoder_handles_fragmentation_and_limits():
    data = protocol.encode({"t": "ping"}) + protocol.encode({"t": "pong"})
    decoder = protocol.Decoder()
    frames = [f for i in range(len(data)) for f in decoder.feed(data[i:i + 1])]
    assert [json.loads(p)["t"] for _, p in frames] == ["ping", "pong"]
    with pytest.raises(protocol.ProtocolError):
        list(protocol.Decoder().feed(b"\xff\xff\xff\xff\x00"))


@pytest.mark.parametrize("bad", ["../../etc/passwd", "..\\..\\x", "/abs/y", ".bashrc", "", "a\0b"])
def test_safe_name(bad):
    name = files.safe_name(bad)
    assert name and "/" not in name and "\\" not in name and not name.startswith(".")


def test_incoming_rejects_bad_data(tmp_path):
    item = files.Incoming(tmp_path, "a.txt", 3)
    with pytest.raises(ValueError):
        item.write(b"1234")
    item.write(b"123")
    with pytest.raises(ValueError):
        item.finish("0" * 64)
    assert list(tmp_path.iterdir()) == []


def test_url_filter():
    assert is_web_url("https://example.com/a")
    for bad in ("file:///etc/passwd", "javascript:alert(1)", "http://", "smb://x/y"):
        assert not is_web_url(bad)


def test_discovery_answers_probe(tmp_path):
    service = Service(Config(tmp_path), tcp_port=0, udp_port=0)
    service.start()
    try:
        client = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        client.settimeout(3)
        client.sendto(b'{"app":"connect","v":1,"probe":true}',
                      ("127.0.0.1", service.discovery.udp_port))
        reply = json.loads(client.recv(2048))
        assert reply["port"] == service.tcp_port and reply["id"] == service.config.get("id")
        client.close()
    finally:
        service.stop()


def test_autostart_entry(tmp_path, monkeypatch):
    monkeypatch.setenv("XDG_CONFIG_HOME", str(tmp_path))
    autostart.set_enabled(True)
    text = (tmp_path / "autostart" / "connect.desktop").read_text()
    assert autostart.enabled() and "-m connect_app --hidden" in text
    autostart.set_enabled(False)
    assert not autostart.enabled()


def test_media_commands(tmp_path, monkeypatch):
    log = tmp_path / "log"
    for tool in ("playerctl", "wpctl"):
        script = tmp_path / tool
        script.write_text(f'#!/bin/sh\necho {tool} "$@" >> "{log}"\n')
        script.chmod(0o755)
    monkeypatch.setenv("PATH", f"{tmp_path}:{os.environ['PATH']}")
    media.action("play_pause")
    media.action("previous")
    media.action("set_volume", 250)
    media.action("rm -rf")
    assert log.read_text().splitlines() == [
        "playerctl play-pause", "playerctl previous",
        "wpctl set-volume @DEFAULT_AUDIO_SINK@ 100%"]


CP = os.environ.get("CONNECT_HARNESS_CP")
kotlin = pytest.mark.skipif(not CP, reason="Kotlin test istemcisi derlenmemiş")


class Phone:
    def __init__(self, port, directory):
        self.proc = subprocess.Popen(["java", "-cp", CP, "HarnessKt", str(port), str(directory)],
                                     stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
        self.lines = queue.Queue()
        threading.Thread(target=lambda: [self.lines.put(x.rstrip("\n").split("\t"))
                                         for x in self.proc.stdout], daemon=True).start()

    def cmd(self, text):
        self.proc.stdin.write(text + "\n")
        self.proc.stdin.flush()

    def send(self, **msg):
        self.cmd("send " + json.dumps(msg))

    def expect(self, kind, match=lambda f: True, timeout=15):
        end = time.time() + timeout
        while time.time() < end:
            try:
                line = self.lines.get(timeout=0.2)
            except queue.Empty:
                continue
            if line[0] == kind and match(line[1:]):
                return line[1:]
        raise AssertionError(f"beklenen satır gelmedi: {kind}")

    def close(self):
        self.proc.kill()
        self.proc.wait()


class Desktop:
    def __init__(self, directory):
        self.config = Config(directory / "pc")
        self.config.set("download_dir", str(directory / "downloads"))
        self.events = queue.Queue()
        self.service = Service(self.config, lambda e, **d: self.events.put((e, d)),
                               tcp_port=0, udp_port=0)
        self.service.start()

    def expect(self, name, timeout=15):
        end = time.time() + timeout
        while time.time() < end:
            try:
                event, data = self.events.get(timeout=0.2)
            except queue.Empty:
                continue
            if event == name:
                return data
        raise AssertionError(f"beklenen olay gelmedi: {name}")


def wait_for(condition, timeout=10):
    end = time.time() + timeout
    while not condition():
        assert time.time() < end, "zaman aşımı"
        time.sleep(0.05)


def pair(pc, phone):
    phone.expect("state", lambda f: f[0] == "true")
    phone.cmd("pair")
    data = pc.expect("pair_code")
    assert phone.expect("code")[0] == data["code"]
    session = data["session"]
    phone.cmd("confirm")
    session.confirm_pair()
    phone.expect("state", lambda f: f[1] == "true")
    wait_for(lambda: session.paired)
    return session


@pytest.fixture
def pc(tmp_path):
    desktop = Desktop(tmp_path)
    yield desktop
    desktop.service.stop()


@kotlin
def test_unpaired_device_is_ignored(pc, tmp_path):
    phone = Phone(pc.service.tcp_port, tmp_path / "phone")
    try:
        phone.expect("state", lambda f: f[0] == "true")
        phone.send(t="clipboard", text="yetkisiz")
        phone.send(t="file_offer", tid=1, name="x", size=1)
        time.sleep(1)
        names = []
        while not pc.events.empty():
            names.append(pc.events.get()[0])
        assert "clipboard" not in names
        assert not (tmp_path / "downloads").exists()
    finally:
        phone.close()


@kotlin
def test_pair_features_files_reconnect_unpair(pc, tmp_path):
    phone = Phone(pc.service.tcp_port, tmp_path / "phone")
    try:
        session = pair(pc, phone)
        phone.send(t="battery", level=87, charging=True)
        wait_for(lambda: session.battery == (87, True))
        phone.send(t="clipboard", text="Merhaba dünya ğüşiöç")
        assert pc.expect("clipboard")["text"] == "Merhaba dünya ğüşiöç"
        phone.send(t="link", url="https://example.com")
        assert pc.expect("link")["url"] == "https://example.com"
        phone.send(t="notification", key="k1", app="Mesajlar", title="Ali", text="Selam",
                   category="msg", can_reply=True)
        assert pc.expect("notification")["note"]["title"] == "Ali"
        session.send({"t": "notification_reply", "key": "k1", "text": "Geliyorum"})
        assert "Geliyorum" in phone.expect("msg")[0]
        session.send({"t": "ring", "on": True})
        assert "ring" in phone.expect("msg")[0]
        # uzaktan giriş varsayılan olarak kapalı
        phone.send(t="input_key", key="enter")
        assert "kapal" in phone.expect("msg", lambda f: "error" in f[0])[0]
        phone.send(t="media_get")
        assert "media_state" in phone.expect("msg", lambda f: "media" in f[0])[0]

        # telefon -> bilgisayar
        blob = os.urandom(5 * 1024 * 1024 + 123)
        source = tmp_path / "Fotoğraf ğ.bin"
        source.write_bytes(blob)
        phone.cmd(f"file {source}")
        received = pc.expect("file_received", 30)["path"]
        assert open(received, "rb").read() == blob
        assert phone.expect("file")[1] == "true"
        # bilgisayar -> telefon
        session.send_file(source)
        assert phone.expect("file", timeout=30)[1] == "true"
        assert pc.expect("file_sent", 30)["ok"]
        assert (tmp_path / "phone" / f"recv-{source.name}").read_bytes() == blob
    finally:
        phone.close()

    wait_for(lambda: not pc.service.connected())
    phone = Phone(pc.service.tcp_port, tmp_path / "phone")
    try:
        phone.expect("state", lambda f: f[:2] == ["true", "true"])  # yeniden onay gerekmez
        wait_for(lambda: pc.service.connected())
        pc.service.connected()[0].unpair()
        phone.expect("state", lambda f: f[1] == "false")
        assert pc.config.data["paired"] == {}
    finally:
        phone.close()


@kotlin
def test_two_phones(pc, tmp_path):
    a = Phone(pc.service.tcp_port, tmp_path / "a")
    b = Phone(pc.service.tcp_port, tmp_path / "b")
    try:
        first = pair(pc, a)
        second = pair(pc, b)
        assert first.fp != second.fp and len(pc.config.data["paired"]) == 2
        assert len(pc.service.connected()) == 2
    finally:
        a.close()
        b.close()


@pytest.mark.skipif(not (os.environ.get("DISPLAY") and shutil.which("xdotool")),
                    reason="X11 ekranı yok")
def test_xdotool_backend_moves_pointer():
    def position():
        out = subprocess.run(["xdotool", "getmouselocation"], capture_output=True, text=True).stdout
        return tuple(int(p.split(":")[1]) for p in out.split()[:2])

    backend = inputctl.XdotoolBackend()
    subprocess.run(["xdotool", "mousemove", "100", "100"], check=True)
    inputctl.handle(backend, {"t": "input_move", "dx": 25, "dy": -10})
    assert position() == (125, 90)


@kotlin
@pytest.mark.skipif(not (os.environ.get("DISPLAY") and shutil.which("xdotool")),
                    reason="X11 ekranı yok")
def test_phone_moves_pointer_only_when_allowed(pc, tmp_path, monkeypatch):
    monkeypatch.delenv("WAYLAND_DISPLAY", raising=False)
    monkeypatch.setenv("XDG_SESSION_TYPE", "x11")

    def position():
        out = subprocess.run(["xdotool", "getmouselocation"], capture_output=True, text=True).stdout
        return tuple(int(p.split(":")[1]) for p in out.split()[:2])

    phone = Phone(pc.service.tcp_port, tmp_path / "phone")
    try:
        pair(pc, phone)
        subprocess.run(["xdotool", "mousemove", "300", "300"], check=True)
        phone.send(t="input_move", dx=40, dy=20)
        time.sleep(0.5)
        assert position() == (300, 300)
        pc.config.set("remote_input", True)
        phone.send(t="input_move", dx=40, dy=20)
        wait_for(lambda: position() == (340, 320))
    finally:
        phone.close()
