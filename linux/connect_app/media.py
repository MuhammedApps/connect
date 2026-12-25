"""MPRIS medya kontrolü (playerctl) ve sistem sesi (wpctl / pactl)."""
import re
import shutil
import subprocess


def _run(*args) -> str:
    try:
        return subprocess.run(args, capture_output=True, text=True, timeout=3).stdout.strip()
    except (OSError, subprocess.SubprocessError):
        return ""


def volume() -> int:
    """0-100; bilinmiyorsa -1."""
    if shutil.which("wpctl"):
        m = re.search(r"Volume:\s*([\d.]+)", _run("wpctl", "get-volume", "@DEFAULT_AUDIO_SINK@"))
        if m:
            return round(float(m.group(1)) * 100)
    m = re.search(r"(\d+)%", _run("pactl", "get-sink-volume", "@DEFAULT_SINK@"))
    return int(m.group(1)) if m else -1


def set_volume(value: int):
    value = max(0, min(100, int(value)))
    if shutil.which("wpctl"):
        _run("wpctl", "set-volume", "@DEFAULT_AUDIO_SINK@", f"{value}%")
    else:
        _run("pactl", "set-sink-volume", "@DEFAULT_SINK@", f"{value}%")


def action(name: str, value=None):
    if name == "set_volume":
        set_volume(value)
    elif name in ("play_pause", "next", "previous"):
        _run("playerctl", name.replace("_", "-"))


def state() -> dict:
    meta = _run("playerctl", "metadata", "--format", "{{status}}\t{{artist}}\t{{title}}")
    status, artist, title = (meta.split("\t") + ["", "", ""])[:3] if meta else ("", "", "")
    return {"t": "media_state", "status": status, "artist": artist, "title": title,
            "volume": volume()}
