"""Tek iş parçacıklı TLS G/Ç döngüsü (SSL nesnesi iş parçacıkları arasında paylaşılmaz)."""
import collections
import select
import socket
import ssl
import threading
import time

from . import protocol

PING_EVERY = 10
TIMEOUT = 35
QUEUE_LIMIT = 4 * 1024 * 1024


class Connection:
    def __init__(self, sock: ssl.SSLSocket):
        self.sock = sock
        self.sock.setblocking(False)
        self.queue = collections.deque()
        self.queued = 0
        self.cond = threading.Condition()
        self.wake_r, self.wake_w = socket.socketpair()
        self.wake_r.setblocking(False)
        self.wake_w.setblocking(False)
        self.closed = False
        self.io_thread = None

    def _put(self, data: bytes):
        with self.cond:
            # Gönderim yavaşsa dosya iş parçacığı bekler; G/Ç döngüsü asla beklemez.
            while (self.queued > QUEUE_LIMIT and not self.closed
                   and threading.current_thread() is not self.io_thread):
                self.cond.wait(1)
            if self.closed:
                raise ConnectionError("bağlantı kapalı")
            self.queue.append(data)
            self.queued += len(data)
        self._wake()

    def _wake(self):
        try:
            self.wake_w.send(b"x")
        except OSError:
            pass

    def send(self, msg: dict):
        self._put(protocol.encode(msg))

    def send_chunk(self, tid: int, data: bytes):
        self._put(protocol.frame(protocol.KIND_CHUNK, tid.to_bytes(4, "big") + data))

    def close(self):
        self.closed = True
        self._wake()

    def run(self, on_frame):
        self.io_thread = threading.current_thread()
        decoder = protocol.Decoder()
        out = bytearray()
        last_rx = last_ping = time.monotonic()
        try:
            while not self.closed:
                want_write = bool(out or self.queue)
                timeout = 0 if self.sock.pending() else 1
                readable, _, _ = select.select([self.sock, self.wake_r],
                                               [self.sock] if want_write else [], [], timeout)
                if self.wake_r in readable:
                    self.wake_r.recv(4096)
                if self.sock in readable or self.sock.pending():
                    try:
                        data = self.sock.recv(65536)
                        if not data:
                            break
                        last_rx = time.monotonic()
                        for kind, payload in decoder.feed(data):
                            on_frame(kind, payload)
                    except (ssl.SSLWantReadError, ssl.SSLWantWriteError):
                        pass
                if not out:
                    with self.cond:
                        if self.queue:
                            out += self.queue.popleft()
                            self.queued -= len(out)
                            self.cond.notify_all()
                if out:
                    try:
                        sent = self.sock.send(out[:16384])
                        del out[:sent]
                    except (ssl.SSLWantReadError, ssl.SSLWantWriteError):
                        pass
                now = time.monotonic()
                if now - last_ping > PING_EVERY:
                    last_ping = now
                    self.send({"t": "ping"})
                if now - last_rx > TIMEOUT:
                    break
            # Kapatmadan önce bekleyen kısa mesajları (ör. unpair) boşalt.
            if self.closed and (out or self.queue):
                self.sock.settimeout(2)
                self.sock.sendall(bytes(out) + b"".join(self.queue))
        finally:
            self.closed = True
            with self.cond:
                self.cond.notify_all()
            for s in (self.sock, self.wake_r, self.wake_w):
                try:
                    s.close()
                except OSError:
                    pass
