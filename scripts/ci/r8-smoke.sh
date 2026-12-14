#!/usr/bin/env bash
# Проверка минифицированной сборки (R8) на эмуляторе: те же правила, что у release.
# Импорт сервера через «Поделиться», подключение VPN (ядро Xray через JNI), сохранение
# состояния (kotlinx.serialization) и повторный запуск. Любой ClassNotFound/NoSuchMethod — провал.
set -euo pipefail
cd "$(dirname "$0")/../.."
PKG=app.nexo.vpn
APK=$(ls app/build/outputs/apk/r8check/*x86_64*.apk | head -1)
OUT=ci-out
mkdir -p "$OUT"

# Найти элемент в дереве доступности и нажать на его центр. $1 — регулярка по атрибутам узла.
tap() {
  for _ in $(seq 1 45); do
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
    local node bounds
    node=$(adb exec-out cat /sdcard/ui.xml 2>/dev/null | grep -oE "<node [^>]*$1[^>]*>" | head -1 || true)
    bounds=$(echo "$node" | grep -oE 'bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | grep -oE '[0-9]+' | tr '\n' ' ' || true)
    if [ -n "$bounds" ]; then
      read -r x1 y1 x2 y2 <<< "$bounds"
      adb shell input tap $(( (x1 + x2) / 2 )) $(( (y1 + y2) / 2 ))
      return 0
    fi
    sleep 1
  done
  echo "✗ на экране не найден элемент: $1"
  adb exec-out screencap -p > "$OUT/r8-screen.png" || true
  echo "Тексты на экране:"
  adb exec-out cat /sdcard/ui.xml 2>/dev/null | grep -oE '(text|content-desc)="[^"]+"' | sort -u | head -40 || true
  echo "Активность: $(adb shell dumpsys activity activities | grep -m1 -E 'mResumedActivity|topResumedActivity' || true)"
  adb logcat -d | grep -E "AndroidRuntime|FATAL|app.nexo" | tail -30 || true
  return 1
}

screen_has() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
  adb exec-out cat /sdcard/ui.xml 2>/dev/null | grep -qE "$1"
}

# Ошибки только из процессов Nexo: на эмуляторе свои ошибки пишут и другие приложения (Google Play services)
check_no_crash() {
  local pids
  pids=$(adb logcat -d | grep -oE "Start proc [0-9]+:$PKG" | grep -oE "[0-9]+" | sort -u | tr '\n' ' ')
  if adb logcat -d -v threadtime | awk -v pids=" $pids " 'index(pids, " " $3 " ")' \
      | grep -E "FATAL EXCEPTION|ClassNotFoundException|NoSuchMethodError|NoSuchFieldError|UnsatisfiedLinkError|ExceptionInInitializerError|SerializationException"; then
    echo "✗ минифицированная сборка упала"
    adb logcat -d > "$OUT/r8-logcat.txt"
    exit 1
  fi
  if adb logcat -d | grep -q "Process: $PKG"; then
    echo "✗ минифицированная сборка упала"; adb logcat -d | grep -A20 "Process: $PKG"; exit 1
  fi
}

echo "→ установка $APK"
adb uninstall "$PKG" >/dev/null 2>&1 || true
adb install -r "$APK"
adb shell appops set "$PKG" ACTIVATE_VPN allow
API=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
if [ "$API" -ge 33 ]; then adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS; fi
adb logcat -c

echo "→ импорт сервера через «Поделиться»"
LINK=$(head -1 "$OUT/e2e-links.txt")
adb shell am start -W -a android.intent.action.SEND -t text/plain \
  --es android.intent.extra.TEXT "'$LINK'" -n "$PKG/.ui.MainActivity" >/dev/null
tap 'text="Импортировать"'
sleep 2
check_no_crash

echo "→ подключение VPN"
dump_state() {
  echo "Тексты на экране:"
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
  adb exec-out cat /sdcard/ui.xml 2>/dev/null | grep -oE '(text|content-desc)="[^"]+"' | sort -u | head -40 || true
  echo "Журнал Nexo:"
  adb logcat -d | grep -E "NexoVpn|GoLog|Nexo|VpnService|AndroidRuntime" | tail -40 || true
}
started=""
for attempt in 1 2; do
  tap 'content-desc="Подключить"'
  for _ in $(seq 1 45); do
    if adb logcat -d | grep -qE "Starting core successfully|Started successfully|Xray [0-9.]+ started"; then started=1; break; fi
    if adb logcat -d | grep -q "NexoVpn.*start failed"; then echo "✗ ядро не запустилось"; dump_state; exit 1; fi
    sleep 1
  done
  [ -n "$started" ] && break
  echo "… ядро не запустилось за 45 с (попытка $attempt)"
  dump_state
done
[ -n "$started" ] || { echo "✗ ядро не запустилось"; exit 1; }
screen_has 'text="Подключено"' || { echo "✗ статус «Подключено» не показан"; exit 1; }
check_no_crash

echo "→ отключение и повторный запуск (сохранённое состояние читается)"
tap 'content-desc="Подключить"'
sleep 3
adb shell am force-stop "$PKG"
adb shell am start -W -n "$PKG/.ui.MainActivity" >/dev/null
sleep 3
screen_has 'text="vless-tcp"' || { echo "✗ после перезапуска сервер не найден"; exit 1; }
check_no_crash
adb shell am force-stop "$PKG"
echo "✓ минифицированная сборка работает"
