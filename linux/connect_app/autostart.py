"""Oturum açılışında başlatma (XDG autostart: Plasma, GNOME, XFCE)."""
import os
import sys
from pathlib import Path


def _file() -> Path:
    base = os.environ.get("XDG_CONFIG_HOME") or str(Path.home() / ".config")
    return Path(base) / "autostart" / "connect.desktop"


def _quote(text: str) -> str:
    for char in ('\\', '"', '`', '$'):
        text = text.replace(char, "\\" + char)
    return '"' + text.replace("%", "%%") + '"'


def enabled() -> bool:
    return _file().exists()


def set_enabled(on: bool):
    path = _file()
    if not on:
        path.unlink(missing_ok=True)
        return
    root = Path(__file__).resolve().parent.parent
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("[Desktop Entry]\nType=Application\nName=Connect\n"
                    f"Exec=env {_quote('PYTHONPATH=' + str(root))} {_quote(sys.executable)} "
                    "-m connect_app --hidden\nIcon=connect\nTerminal=false\n", encoding="utf-8")
