"""Kimlik, ayarlar ve eşleşmiş cihazların saklanması."""
import datetime
import json
import os
import socket
import threading
import uuid
from pathlib import Path

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.x509.oid import NameOID

DEFAULTS = {
    "theme": "dark",
    "remote_input": False,     # telefonun fare/klavye olarak kullanılmasına izin
    "clipboard_auto": False,   # Linux panosunu otomatik gönder
    "show_notifications": True,
    "download_dir": "",
}


def default_dir() -> Path:
    base = os.environ.get("XDG_CONFIG_HOME") or str(Path.home() / ".config")
    return Path(base) / "connect"


def _download_dir() -> Path:
    """XDG indirilenler klasörü (Türkçe sistemlerde ~/İndirilenler)."""
    dirs = Path(os.environ.get("XDG_CONFIG_HOME") or Path.home() / ".config") / "user-dirs.dirs"
    try:
        for line in dirs.read_text(encoding="utf-8").splitlines():
            if line.startswith("XDG_DOWNLOAD_DIR="):
                value = line.split("=", 1)[1].strip().strip('"')
                return Path(value.replace("$HOME", str(Path.home()))) / "Connect"
    except OSError:
        pass
    return Path.home() / "Downloads" / "Connect"


class Config:
    def __init__(self, directory: Path | None = None):
        self.dir = Path(directory or default_dir())
        self.dir.mkdir(parents=True, exist_ok=True)
        os.chmod(self.dir, 0o700)
        self.path = self.dir / "config.json"
        self.cert_path = self.dir / "cert.pem"
        self.key_path = self.dir / "key.pem"
        self.lock = threading.RLock()
        try:
            self.data = json.loads(self.path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            self.data = {}
        self.data.setdefault("id", str(uuid.uuid4()))
        self.data.setdefault("name", socket.gethostname())
        self.data.setdefault("paired", {})  # parmak izi -> {name, id}
        for key, value in DEFAULTS.items():
            self.data.setdefault(key, value)
        if not (self.cert_path.exists() and self.key_path.exists()):
            self._make_cert()
        self.save()

    def _make_cert(self):
        key = ec.generate_private_key(ec.SECP256R1())
        name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "connect")])
        cert = (x509.CertificateBuilder().subject_name(name).issuer_name(name)
                .public_key(key.public_key()).serial_number(x509.random_serial_number())
                .not_valid_before(datetime.datetime(2025, 1, 1))
                .not_valid_after(datetime.datetime(2075, 1, 1))
                .sign(key, hashes.SHA256()))
        fd = os.open(self.key_path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "wb") as f:
            f.write(key.private_bytes(serialization.Encoding.PEM,
                                      serialization.PrivateFormat.PKCS8,
                                      serialization.NoEncryption()))
        self.cert_path.write_bytes(cert.public_bytes(serialization.Encoding.PEM))

    def fingerprint(self) -> bytes:
        cert = x509.load_pem_x509_certificate(self.cert_path.read_bytes())
        return cert.fingerprint(hashes.SHA256())

    def save(self):
        with self.lock:
            tmp = self.path.with_suffix(".tmp")
            tmp.write_text(json.dumps(self.data, ensure_ascii=False, indent=2), encoding="utf-8")
            tmp.replace(self.path)

    def get(self, key):
        return self.data[key]

    def set(self, key, value):
        with self.lock:
            self.data[key] = value
            self.save()

    def download_dir(self) -> Path:
        return Path(self.data["download_dir"]) if self.data["download_dir"] else _download_dir()

    def paired(self, fp: str):
        return self.data["paired"].get(fp)

    def pair(self, fp: str, name: str, device_id: str):
        with self.lock:
            self.data["paired"][fp] = {"name": name, "id": device_id}
            self.save()

    def unpair(self, fp: str):
        with self.lock:
            if self.data["paired"].pop(fp, None) is not None:
                self.save()
