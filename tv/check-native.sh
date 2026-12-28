#!/usr/bin/env bash
# Comprueba las bibliotecas nativas de un APK de Ondara TV:
#  - 32 y 64 bits (armeabi-v7a y arm64-v8a, los ABI de los televisores);
#  - segmentos LOAD alineados a 16 KB (0x4000) en todas las .so;
#  - .so sin comprimir y alineadas a 16 KB dentro del ZIP (zipalign -P 16).
# Uso: tv/check-native.sh [ruta.apk]
set -euo pipefail
APK="${1:-tv/build/outputs/apk/release/tv-release.apk}"
BT="${ANDROID_HOME:-$HOME/Android/Sdk}/build-tools/36.0.0"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
unzip -q "$APK" 'lib/*' -d "$TMP"
fail=0
for abi in armeabi-v7a arm64-v8a; do
  [ -d "$TMP/lib/$abi" ] || { echo "FALTA ABI $abi"; fail=1; }
done
for so in "$TMP"/lib/*/*.so; do
  rel="${so#"$TMP"/}"
  aligns=$(readelf -lW "$so" | awk '$1=="LOAD"{print $NF}' | sort -u | tr '\n' ' ')
  ok=1
  for a in $aligns; do [ $((a)) -ge $((0x4000)) ] || ok=0; done
  if [ $ok = 1 ]; then echo "OK   $rel  LOAD align: $aligns"; else echo "MAL  $rel  LOAD align: $aligns"; fail=1; fi
done
if "$BT/zipalign" -c -P 16 4 "$APK" >/dev/null; then echo "OK   zipalign -P 16"; else echo "MAL  zipalign -P 16"; fail=1; fi
exit $fail
