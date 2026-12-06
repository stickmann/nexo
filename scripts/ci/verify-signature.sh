#!/usr/bin/env bash
# Проверяет, что release-APK подписаны ключом релиза (не debug), и печатает отпечаток сертификата.
# Без NEXO_KEYSTORE_FILE (ключ не задан) только сообщает, что APK не подписаны.
set -euo pipefail
BT=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
for apk in "$@"; do
  if [ -z "${NEXO_KEYSTORE_FILE:-}" ]; then echo "без подписи: $apk"; continue; fi
  case "$apk" in *-unsigned.apk) echo "::error::$apk не подписан"; exit 1;; esac
  certs=$("$BT/apksigner" verify --print-certs "$apk")
  echo "$certs" | grep -E "certificate (DN|SHA-256 digest)" | sed "s|^|$(basename "$apk"): |"
  if echo "$certs" | grep -q "CN=Android Debug"; then echo "::error::$apk подписан debug-ключом"; exit 1; fi
done
