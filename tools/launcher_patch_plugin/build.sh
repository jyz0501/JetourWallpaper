#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
PROJECT="$(cd "$ROOT/../.." && pwd)"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-C:/Users/Administrator/AppData/Local/Android/Sdk}}"
if [ -d "$SDK/build-tools/34.0.0" ]; then
  BT="$SDK/build-tools/34.0.0"
else
  BT="$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)"
fi
JAR="$SDK/platforms/android-34/android.jar"
SIGN="$PROJECT/sign"
DIST="$PROJECT/dist"
BUILD="$ROOT/build"
VERSION="${1:-1.0.4}"
DATE="$(date +%Y%m%d)"
OUT="$DIST/LauncherPatchPlugin_${VERSION}_${DATE}_AOSP-Platform.apk"

tool() {
  if [ -f "$BT/$1.bat" ]; then echo "$BT/$1.bat"
  elif [ -f "$BT/$1.exe" ]; then echo "$BT/$1.exe"
  else echo "$BT/$1"; fi
}
if command -v cygpath >/dev/null 2>&1; then
  topath() { cygpath -m "$1"; }
else
  topath() { printf '%s' "$1"; }
fi
PYTHON="$(command -v python || command -v python3)"

AAPT="$(tool aapt)"
D8="$(tool d8)"
ZIPALIGN="$(tool zipalign)"
APKSIGNER="$(tool apksigner)"

mkdir -p "$DIST"
rm -rf "$BUILD" && mkdir -p "$BUILD/obj" "$BUILD/dex"

"$AAPT" package -f -M "$(topath "$ROOT/AndroidManifest.xml")" \
  -S "$(topath "$ROOT/res")" \
  -I "$(topath "$JAR")" -F "$(topath "$BUILD/unsigned.apk")"

javac -source 8 -target 8 -bootclasspath "$(topath "$JAR")" \
  -d "$BUILD/obj" "$ROOT"/src/com/qianxian/launcherpatch/plugin/*.java

CLASSES=()
for f in "$BUILD/obj/com/qianxian/launcherpatch/plugin/"*.class; do
  CLASSES+=("$(topath "$f")")
done
"$D8" --min-api 26 --lib "$(topath "$JAR")" \
  --output "$(topath "$BUILD/dex")" "${CLASSES[@]}"

"$PYTHON" -c "
import zipfile
src=r'$(topath "$BUILD/unsigned.apk")'
dst=r'$(topath "$BUILD/with_dex.apk")'
dex=r'$(topath "$BUILD/dex/classes.dex")'
with zipfile.ZipFile(src) as zi, zipfile.ZipFile(dst,'w') as zo:
    for it in zi.infolist(): zo.writestr(it, zi.read(it.filename))
    zo.write(dex,'classes.dex')
"

cd "$BUILD"
"$ZIPALIGN" -f 4 with_dex.apk aligned.apk
"$APKSIGNER" sign \
  --key "$(topath "$SIGN/platform.pk8")" \
  --cert "$(topath "$SIGN/platform.x509.pem")" \
  --out "$(topath "$OUT")" \
  aligned.apk
echo "Built $OUT"
