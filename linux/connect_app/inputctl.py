"""Uzaktan fare/klavye. X11'de xdotool, Wayland'de uinput (python-evdev)."""
import os
import shutil
import subprocess
import time

KEYS = {  # protokol adı -> (xdotool adı, evdev adı)
    "enter": ("Return", "KEY_ENTER"), "backspace": ("BackSpace", "KEY_BACKSPACE"),
    "tab": ("Tab", "KEY_TAB"), "esc": ("Escape", "KEY_ESC"),
    "left": ("Left", "KEY_LEFT"), "right": ("Right", "KEY_RIGHT"),
    "up": ("Up", "KEY_UP"), "down": ("Down", "KEY_DOWN"),
    "f5": ("F5", "KEY_F5"), "b": ("b", "KEY_B"),
}
BUTTONS = {"left": (1, "BTN_LEFT"), "middle": (2, "BTN_MIDDLE"), "right": (3, "BTN_RIGHT")}


def _clamp(value, limit=500) -> int:
    return max(-limit, min(limit, int(value)))


class XdotoolBackend:
    name = "xdotool (X11)"

    def _run(self, *args):
        subprocess.run(["xdotool", *args], check=True, timeout=5)

    def move(self, dx, dy):
        self._run("mousemove_relative", "--", str(dx), str(dy))

    def button(self, button, action):
        verb = {"click": "click", "down": "mousedown", "up": "mouseup"}[action]
        self._run(verb, str(BUTTONS[button][0]))

    def scroll(self, dy):
        if dy:
            self._run("click", "--repeat", str(min(abs(dy), 10)), "5" if dy > 0 else "4")

    def key(self, key):
        self._run("key", KEYS[key][0])

    def text(self, text):
        self._run("type", "--clearmodifiers", "--", text)


class UInputBackend:
    name = "uinput"

    def __init__(self, paste=None):
        from evdev import UInput, ecodes as e
        self.e = e
        self.paste = paste  # metni panoya koyan geri çağrı
        keys = [getattr(e, v[1]) for v in KEYS.values()]
        keys += [getattr(e, v[1]) for v in BUTTONS.values()]
        keys += [e.KEY_LEFTCTRL, e.KEY_V]
        self.ui = UInput({e.EV_KEY: keys, e.EV_REL: [e.REL_X, e.REL_Y, e.REL_WHEEL]},
                         name="Connect sanal giriş")

    def _emit(self, kind, code, value):
        self.ui.write(kind, code, value)
        self.ui.syn()

    def move(self, dx, dy):
        self.ui.write(self.e.EV_REL, self.e.REL_X, dx)
        self._emit(self.e.EV_REL, self.e.REL_Y, dy)

    def button(self, button, action):
        code = getattr(self.e, BUTTONS[button][1])
        if action in ("down", "click"):
            self._emit(self.e.EV_KEY, code, 1)
        if action in ("up", "click"):
            self._emit(self.e.EV_KEY, code, 0)

    def scroll(self, dy):
        self._emit(self.e.EV_REL, self.e.REL_WHEEL, -_clamp(dy, 10))

    def key(self, key):
        code = getattr(self.e, KEYS[key][1])
        self._emit(self.e.EV_KEY, code, 1)
        self._emit(self.e.EV_KEY, code, 0)

    def text(self, text):
        # Klavye düzeninden bağımsız Unicode için pano + Ctrl+V.
        if not self.paste:
            raise RuntimeError("Metin yazmak için pano gerekli")
        self.paste(text)
        time.sleep(0.08)
        e = self.e
        for code, value in ((e.KEY_LEFTCTRL, 1), (e.KEY_V, 1), (e.KEY_V, 0), (e.KEY_LEFTCTRL, 0)):
            self._emit(e.EV_KEY, code, value)


def make_backend(paste=None):
    """(arka uç, hata mesajı) döndürür."""
    wayland = os.environ.get("XDG_SESSION_TYPE") == "wayland" or "WAYLAND_DISPLAY" in os.environ
    if not wayland and os.environ.get("DISPLAY") and shutil.which("xdotool"):
        return XdotoolBackend(), ""
    try:
        return UInputBackend(paste), ""
    except Exception as exc:  # modül yok ya da /dev/uinput izni yok
        return None, f"Uzaktan giriş kullanılamıyor: {exc}"


def handle(backend, msg: dict):
    t = msg["t"]
    if t == "input_move":
        backend.move(_clamp(msg["dx"]), _clamp(msg["dy"]))
    elif t == "input_button" and msg["button"] in BUTTONS and msg["action"] in ("click", "down", "up"):
        backend.button(msg["button"], msg["action"])
    elif t == "input_scroll":
        backend.scroll(_clamp(msg["dy"], 10))
    elif t == "input_key" and msg["key"] in KEYS:
        backend.key(msg["key"])
    elif t == "input_text":
        text = "".join(c for c in str(msg["text"])[:1000] if c.isprintable())
        if text:
            backend.text(text)
