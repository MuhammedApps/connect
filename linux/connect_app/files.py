"""Dosya alma ve gönderme."""
import hashlib
import os
import shutil
import threading
from pathlib import Path

from . import protocol


def safe_name(name: str) -> str:
    name = str(name).replace("\\", "/").split("/")[-1]
    name = "".join(c for c in name if c.isprintable()).strip().lstrip(".")
    while len(name.encode()) > 200:
        stem, ext = os.path.splitext(name)
        name = stem[:-1] + ext if stem else name[:-1]
    return name or "dosya"


def unique_path(directory: Path, name: str) -> Path:
    path = directory / name
    stem, ext = os.path.splitext(name)
    n = 1
    while path.exists() or path.with_name(path.name + ".part").exists():
        path = directory / f"{stem} ({n}){ext}"
        n += 1
    return path


class Incoming:
    def __init__(self, directory: Path, name: str, size: int):
        directory.mkdir(parents=True, exist_ok=True)
        if size < 0 or size > shutil.disk_usage(directory).free:
            raise ValueError("Diskte yeterli yer yok")
        self.path = unique_path(directory, safe_name(name))
        self.part = self.path.with_name(self.path.name + ".part")
        self.size = size
        self.done = 0
        self.hash = hashlib.sha256()
        self.file = open(self.part, "xb")

    def write(self, data: bytes):
        if self.done + len(data) > self.size:
            raise ValueError("Bildirilenden fazla veri")
        self.file.write(data)
        self.hash.update(data)
        self.done += len(data)

    def finish(self, sha256: str) -> Path:
        self.file.close()
        if self.done != self.size or self.hash.hexdigest() != sha256:
            self.abort()
            raise ValueError("Dosya doğrulanamadı")
        self.part.replace(self.path)
        return self.path

    def abort(self):
        self.file.close()
        self.part.unlink(missing_ok=True)


class Outgoing:
    def __init__(self, path: Path):
        self.path = Path(path)
        self.size = self.path.stat().st_size
        self.accepted = threading.Event()
        self.ok = False

    def stream(self, conn, tid: int, progress):
        digest = hashlib.sha256()
        sent = 0
        with open(self.path, "rb") as f:
            while sent < self.size:
                data = f.read(min(protocol.CHUNK, self.size - sent))
                if not data:
                    raise ValueError("Dosya gönderilirken değişti")
                digest.update(data)
                conn.send_chunk(tid, data)
                sent += len(data)
                progress(sent, self.size)
        conn.send({"t": "file_end", "tid": tid, "sha256": digest.hexdigest()})
