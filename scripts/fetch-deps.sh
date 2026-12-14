#!/usr/bin/env bash
# Скачивает ядро Xray (libv2ray.aar) и geo-базы для правил маршрутизации.
set -euo pipefail
# --retry-all-errors: повторять и при 404 — пока релиз публикуется, файлы на короткое время недоступны
cd "$(dirname "$0")/.."

XRAY_LIB_VERSION="${XRAY_LIB_VERSION:-latest}"
if [ "$XRAY_LIB_VERSION" = "latest" ]; then
  AAR_URL="https://github.com/2dust/AndroidLibXrayLite/releases/latest/download/libv2ray.aar"
else
  AAR_URL="https://github.com/2dust/AndroidLibXrayLite/releases/download/${XRAY_LIB_VERSION}/libv2ray.aar"
fi

mkdir -p app/libs app/src/main/assets
echo "→ libv2ray.aar ($XRAY_LIB_VERSION)"
curl -fL --retry 5 --retry-all-errors --retry-delay 15 -o app/libs/libv2ray.aar "$AAR_URL"

echo "→ geoip.dat / geosite.dat"
curl -fL --retry 5 --retry-all-errors --retry-delay 15 -o app/src/main/assets/geoip.dat \
  https://github.com/Loyalsoldier/v2ray-rules-dat/releases/latest/download/geoip.dat
curl -fL --retry 5 --retry-all-errors --retry-delay 15 -o app/src/main/assets/geosite.dat \
  https://github.com/Loyalsoldier/v2ray-rules-dat/releases/latest/download/geosite.dat

ls -lh app/libs app/src/main/assets
