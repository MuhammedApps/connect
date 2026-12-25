"""UDP keşfi: düzenli yayın + sorgulara yanıt."""
import json
import socket
import threading
import time

from . import protocol


class Discovery(threading.Thread):
    def __init__(self, config, tcp_port: int, udp_port: int = protocol.UDP_PORT):
        super().__init__(daemon=True)
        self.config = config
        self.tcp_port = tcp_port
        self.stopped = threading.Event()
        self.sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self.sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
        self.sock.bind(("0.0.0.0", udp_port))
        self.sock.settimeout(1)
        self.udp_port = self.sock.getsockname()[1]

    def announcement(self) -> bytes:
        return json.dumps({"app": "connect", "v": protocol.VERSION, "id": self.config.get("id"),
                           "name": self.config.get("name"), "port": self.tcp_port}).encode()

    def run(self):
        last = 0.0
        while not self.stopped.is_set():
            if time.monotonic() - last >= 3:
                last = time.monotonic()
                try:
                    self.sock.sendto(self.announcement(), ("255.255.255.255", protocol.UDP_PORT))
                except OSError:
                    pass  # ağ yok
            try:
                data, addr = self.sock.recvfrom(2048)
                msg = json.loads(data)
                if msg.get("app") == "connect" and msg.get("probe") is True:
                    self.sock.sendto(self.announcement(), addr)
            except (OSError, ValueError, AttributeError):
                pass
        self.sock.close()

    def stop(self):
        self.stopped.set()
