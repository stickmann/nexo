#!/usr/bin/env bash
# Поднимает тестовое окружение для e2e-тестов на машине CI:
#   * Xray-сервер с 6 входами (VLESS TCP, VLESS REALITY Vision, VMess WS, Trojan TLS, Shadowsocks, VLESS gRPC);
#   * HTTP-сервер 127.0.0.1:8000 (маркер и подписка).
# Эмулятор видит эту машину по адресу 10.0.2.2.
# Пишет ссылки в ci-out/e2e-links.txt и base64url-строку для аргумента тестов в ci-out/e2e-links.b64.
set -euo pipefail
cd "$(dirname "$0")/../.."
OUT="$PWD/ci-out"
mkdir -p "$OUT"

UUID="a3482e88-686a-4a58-8126-99c9df64b7bf"
PASS="nexo-e2e-pass"
# Ключи REALITY только для тестов
REALITY_PRIVATE="0FmzEfc-LdjrHq4CA22gCOSbpwZMjuqxfTdsccnX4FI"
REALITY_PUBLIC="7l0YAsIDxOT5S5wJhtGdWLZiXJyMGh91R_tXxC-p3Ag"
SHORT_ID="6ba85179e30d4fc2"
HOST="10.0.2.2"

echo "→ Xray-core"
curl -fsSL --retry 3 -o "$OUT/xray.zip" https://github.com/XTLS/Xray-core/releases/latest/download/Xray-linux-64.zip
unzip -oq "$OUT/xray.zip" -d "$OUT/xray"
"$OUT/xray/xray" version | head -1

echo "→ TLS-сертификат для Trojan"
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 7 \
  -keyout "$OUT/key.pem" -out "$OUT/cert.pem" -subj "/CN=nexo.test" 2>/dev/null
CERT_SHA256=$(openssl x509 -in "$OUT/cert.pem" -outform der | sha256sum | cut -d' ' -f1)

cat > "$OUT/server.json" <<JSON
{
  "log": { "loglevel": "debug", "access": "$OUT/xray-access.log", "error": "$OUT/xray-error.log" },
  "inbounds": [
    { "tag": "vless-tcp", "port": 10001, "protocol": "vless",
      "settings": { "clients": [ { "id": "$UUID" } ], "decryption": "none" } },
    { "tag": "vless-reality", "port": 10002, "protocol": "vless",
      "settings": { "clients": [ { "id": "$UUID", "flow": "xtls-rprx-vision" } ], "decryption": "none" },
      "streamSettings": { "network": "tcp", "security": "reality",
        "realitySettings": { "dest": "www.microsoft.com:443", "serverNames": [ "www.microsoft.com" ],
          "privateKey": "$REALITY_PRIVATE", "shortIds": [ "$SHORT_ID" ] } } },
    { "tag": "vmess-ws", "port": 10003, "protocol": "vmess",
      "settings": { "clients": [ { "id": "$UUID" } ] },
      "streamSettings": { "network": "ws", "wsSettings": { "path": "/ws" } } },
    { "tag": "trojan-tls", "port": 10004, "protocol": "trojan",
      "settings": { "clients": [ { "password": "$PASS" } ] },
      "streamSettings": { "network": "tcp", "security": "tls",
        "tlsSettings": { "certificates": [ { "certificateFile": "$OUT/cert.pem", "keyFile": "$OUT/key.pem" } ] } } },
    { "tag": "shadowsocks", "port": 10005, "protocol": "shadowsocks",
      "settings": { "method": "chacha20-ietf-poly1305", "password": "$PASS", "network": "tcp,udp" } },
    { "tag": "vless-grpc", "port": 10006, "protocol": "vless",
      "settings": { "clients": [ { "id": "$UUID" } ], "decryption": "none" },
      "streamSettings": { "network": "grpc", "grpcSettings": { "serviceName": "nexo" } } }
  ],
  "outbounds": [
    { "tag": "direct", "protocol": "freedom" },
    { "tag": "to-target", "protocol": "freedom",
      "settings": { "redirect": "127.0.0.1:8000", "finalRules": [ { "action": "allow", "ip": [ "127.0.0.1/32" ] } ] } }
  ],
  "routing": { "rules": [ { "type": "field", "ip": [ "198.18.0.1" ], "outboundTag": "to-target" } ] }
}
JSON

b64url() { base64 -w0 | tr '+/' '-_' | tr -d '='; }
VMESS_JSON="{\"v\":\"2\",\"ps\":\"vmess-ws\",\"add\":\"$HOST\",\"port\":\"10003\",\"id\":\"$UUID\",\"aid\":\"0\",\"scy\":\"auto\",\"net\":\"ws\",\"type\":\"none\",\"host\":\"\",\"path\":\"/ws\",\"tls\":\"\"}"
SS_USER=$(printf '%s' "chacha20-ietf-poly1305:$PASS" | b64url)

cat > "$OUT/e2e-links.txt" <<LINKS
vless://$UUID@$HOST:10001?type=tcp&encryption=none#vless-tcp
vless://$UUID@$HOST:10002?type=tcp&security=reality&pbk=$REALITY_PUBLIC&sid=$SHORT_ID&sni=www.microsoft.com&fp=chrome&flow=xtls-rprx-vision&encryption=none#vless-reality
vmess://$(printf '%s' "$VMESS_JSON" | base64 -w0)
trojan://$PASS@$HOST:10004?security=tls&sni=nexo.test&pcs=$CERT_SHA256#trojan-tls
ss://$SS_USER@$HOST:10005#shadowsocks
vless://$UUID@$HOST:10006?type=grpc&serviceName=nexo&encryption=none#vless-grpc
LINKS
b64url < "$OUT/e2e-links.txt" > "$OUT/e2e-links.b64"

echo "→ запуск серверов"
nohup "$OUT/xray/xray" run -c "$OUT/server.json" > "$OUT/xray-stdout.log" 2>&1 &
nohup python3 scripts/ci/test_http_server.py "$OUT/e2e-links.txt" > "$OUT/http.log" 2>&1 &

for port in 10001 10002 10003 10004 10005 10006 8000; do
  for _ in $(seq 1 30); do
    (echo > /dev/tcp/127.0.0.1/$port) 2>/dev/null && break
    sleep 0.5
  done
  (echo > /dev/tcp/127.0.0.1/$port) 2>/dev/null || { echo "порт $port не открылся"; cat "$OUT/xray-stdout.log"; exit 1; }
done
curl -fsS http://127.0.0.1:8000/ | grep -q nexo-e2e-ok
echo "✓ тестовое окружение готово"
cat "$OUT/e2e-links.txt"
