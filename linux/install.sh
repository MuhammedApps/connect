#!/usr/bin/env bash
# Kullanıcı hesabına kurar (root gerekmez). Kaldırmak için: ./install.sh --remove
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
data="${XDG_DATA_HOME:-$HOME/.local/share}"
app="$data/connect-app"
bin="$HOME/.local/bin/connect-app"
desktop="$data/applications/connect.desktop"
icon="$data/icons/hicolor/scalable/apps/connect.svg"

if [ "${1:-}" = "--remove" ]; then
  rm -rf "$app" "$bin" "$desktop" "$icon" "${XDG_CONFIG_HOME:-$HOME/.config}/autostart/connect.desktop"
  echo "Kaldırıldı. Ayarlar ve eşleşmeler ~/.config/connect içinde duruyor."
  exit 0
fi

rm -rf "$app"
mkdir -p "$app" "$(dirname "$bin")" "$(dirname "$desktop")" "$(dirname "$icon")"
cp -r "$here/connect_app" "$app/"
find "$app" -name __pycache__ -type d -prune -exec rm -rf {} +
cp "$here/connect_app/assets/connect.svg" "$icon"
printf '#!/bin/sh\nPYTHONPATH="%s" exec python3 -m connect_app "$@"\n' "$app" > "$bin"
chmod +x "$bin"
printf '[Desktop Entry]\nType=Application\nName=Connect\nComment=Telefonunuzu bilgisayara bağlayın\nExec="%s"\nIcon=connect\nTerminal=false\nCategories=Network;Utility;\n' "$bin" > "$desktop"
echo "Kuruldu. Uygulama menüsünden 'Connect' ya da: $bin"
