#!/usr/bin/env bash
# Signiert beide APKs mit dem geheimen Schlüssel (Umgebung: SIGN_KEY = Pfad zur .p12, SIGN_PW = Passwort).
# Die Handy-App trägt zusätzlich den Nachweis des Schlüsselwechsels (wechsel.lineage), damit sie sich ab
# Android 9 über die alte Version installieren lässt. Der alte Schlüssel ist öffentlich bekannt und dient
# nur noch als Brücke; nach dem Update nimmt das Handy allein mit ihm signierte Pakete nicht mehr an.
set -euo pipefail
cd "$(dirname "$0")"
BT=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
export SIGN_PW
ALT=(--ks app/tourenplan.p12 --ks-type pkcs12 --ks-key-alias tourenplan --ks-pass "pass:$(sed -n 's/.*storePassword *"\([^"]*\)".*/\1/p;s/.*storePassword *'"'"'\([^'"'"']*\)'"'"'.*/\1/p' app/build.gradle)")
NEU=(--ks "$SIGN_KEY" --ks-type pkcs12 --ks-key-alias tourenplan --ks-pass env:SIGN_PW)
OUT=${1:-.}
mkdir -p "$OUT"
"$BT/zipalign" -f 4 tv/build/outputs/apk/release/tv-release-unsigned.apk /tmp/tv-ausgerichtet.apk
"$BT/apksigner" sign "${NEU[@]}" --out "$OUT/TourenplanTV.apk" /tmp/tv-ausgerichtet.apk
"$BT/apksigner" sign "${ALT[@]}" --next-signer "${NEU[@]}" --lineage wechsel.lineage --rotation-min-sdk-version 28 \
  --out "$OUT/Tourenplan.apk" app/build/outputs/apk/release/app-release.apk
"$BT/apksigner" verify "$OUT/TourenplanTV.apk"
"$BT/apksigner" verify "$OUT/Tourenplan.apk"
rm -f "$OUT"/*.idsig
