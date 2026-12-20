#!/usr/bin/env bash
# Starts our own server on this Mac with a certificate and invite code made on the spot, for the app's connection tests.
# Prints KBOARD_TEST_* lines: server.sh <work dir>
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
mkdir -p "$1"; work=$(cd "$1" && pwd)
pass=$(openssl rand -hex 16) invite=$(openssl rand -hex 6) port=8443
keytool -genkeypair -alias kboard -keyalg EC -groupname secp256r1 -sigalg SHA256withECDSA -validity 30 -dname "CN=localhost" \
  -ext "SAN=dns:localhost" -storetype PKCS12 -keystore "$work/keystore.p12" -storepass "$pass" -keypass "$pass" > /dev/null 2>&1
pin=$(keytool -exportcert -alias kboard -keystore "$work/keystore.p12" -storepass "$pass" -rfc 2> /dev/null \
  | openssl x509 -pubkey -noout | openssl pkey -pubin -outform DER | openssl dgst -sha256 -binary | openssl base64 -A)
printf '%s\n' "bind=0.0.0.0" "port=$port" "tls.keystore=$work/keystore.p12" "tls.keystore_password=$pass" "tls.key_alias=kboard" \
  "db.path=$work/kboard.db" "join.invite_code=$invite" "rate.join_burst=50" "rate.join_per_hour=500" > "$work/server.conf"
nohup "$(ls "$root"/server/build/install/*/bin/* | grep -v .bat)" --config "$work/server.conf" > "$work/server.txt" 2>&1 < /dev/null &
for _ in $(seq 60); do curl -sk "https://localhost:$port/api/v1/health" > /dev/null && break; sleep 1; done
curl -sk "https://localhost:$port/api/v1/health" | grep -q '"auth"' || { cat "$work/server.txt" >&2; exit 1; }
printf '%s\n' "KBOARD_TEST_PORT=$port" "KBOARD_TEST_PIN=$pin" "KBOARD_TEST_INVITE=$invite"
