"""Çerçeveleme ve eşleştirme kodu (bkz. protocol/PROTOCOL.md)."""
import hashlib
import json
import struct

VERSION = 1
UDP_PORT = 47800
TCP_PORT = 47801
MAX_FRAME = 1 << 20
CHUNK = 64 * 1024
KIND_JSON = 0
KIND_CHUNK = 1


class ProtocolError(Exception):
    pass


def frame(kind: int, payload: bytes) -> bytes:
    if len(payload) + 1 > MAX_FRAME:
        raise ProtocolError("çerçeve çok büyük")
    return struct.pack(">IB", len(payload) + 1, kind) + payload


def encode(msg: dict) -> bytes:
    return frame(KIND_JSON, json.dumps(msg, ensure_ascii=False).encode())


class Decoder:
    def __init__(self):
        self.buf = bytearray()

    def feed(self, data: bytes):
        self.buf += data
        while len(self.buf) >= 4:
            (length,) = struct.unpack_from(">I", self.buf)
            if length < 1 or length > MAX_FRAME:
                raise ProtocolError("geçersiz çerçeve uzunluğu")
            if len(self.buf) < 4 + length:
                return
            kind = self.buf[4]
            payload = bytes(self.buf[5:4 + length])
            del self.buf[:4 + length]
            yield kind, payload


def commitment(nonce_a: bytes, fp_a: bytes) -> str:
    return hashlib.sha256(nonce_a + fp_a).hexdigest()


def pair_code(fp_a: bytes, fp_b: bytes, nonce_a: bytes, nonce_b: bytes) -> str:
    digest = hashlib.sha256(b"connect-pair-v1" + fp_a + fp_b + nonce_a + nonce_b).digest()
    return f"{int.from_bytes(digest[:8], 'big') % 1_000_000:06d}"
