#!/bin/bash
# Copia la página de descarga de PUNCH IN a la web. Uso: bash ~/punchin/instalar-punchin.sh
set -e
ORIG="$(cd "$(dirname "$0")" && pwd)"
DEST=/var/www/500world/punchin
sudo mkdir -p "$DEST"
sudo cp "$ORIG"/index.html "$ORIG"/version.json "$ORIG"/icono.png "$ORIG"/PUNCH-IN.apk "$DEST"/
sudo chmod 644 "$DEST"/*
grep -q "vnd.android.package-archive" /etc/nginx/mime.types && echo "MIME del APK: ok" || echo "AVISO: falta el tipo MIME del APK en nginx"
echo "Listo: https://500world.es/punchin/  (versión $(grep -o '"versionName": "[^"]*"' "$DEST"/version.json))"
