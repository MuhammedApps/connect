"""Açık ve koyu tema."""
from string import Template

COLORS = {
    "dark": dict(bg="#081120", side="#0D1B2A", card="#121F38", border="#1F3154",
                 text="#FFFFFF", muted="#8FA6C8", accent="#0A74FF", soft="#152C55"),
    "light": dict(bg="#EEF5FF", side="#FFFFFF", card="#FFFFFF", border="#CFE0F7",
                  text="#0D1B2A", muted="#55698A", accent="#0066FF", soft="#E0EDFF"),
}

QSS = Template("""
QWidget { color: $text; font-size: 14px; }
QMainWindow, QDialog, QMessageBox, #page { background: $bg; }
#side { background: $side; border-right: 1px solid $border; }
#brand { font-size: 22px; font-weight: 800; }
#muted { color: $muted; font-size: 12px; }
#title { font-size: 18px; font-weight: 700; }
#card { background: $card; border: 1px solid $border; border-radius: 16px; }
QPushButton { background: $soft; border: 1px solid $border; border-radius: 10px; padding: 9px 16px; }
QPushButton:hover { border-color: $accent; }
QPushButton:disabled { color: $muted; }
QPushButton#primary { background: $accent; color: white; border: none; font-weight: 600; }
QPushButton#nav { background: transparent; border: none; text-align: left; padding: 11px 14px; }
QPushButton#nav:checked { background: $soft; color: $accent; font-weight: 700; }
QPushButton#tile { background: $card; border-radius: 16px; text-align: left; padding: 18px;
                   font-weight: 600; min-height: 48px; }
QLineEdit, QPlainTextEdit, QComboBox, QListWidget {
    background: $card; border: 1px solid $border; border-radius: 10px; padding: 7px; }
QProgressBar { background: $soft; border: none; border-radius: 4px; max-height: 8px; }
QProgressBar::chunk { background: $accent; border-radius: 4px; }
QScrollArea { border: none; background: $bg; }
""")


def stylesheet(name: str) -> str:
    return QSS.substitute(COLORS.get(name, COLORS["dark"]))
