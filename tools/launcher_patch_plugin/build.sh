#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
PROJECT="$(cd "$ROOT/../.." && pwd)"
SDK="C:/Users/Administrator/AppData/Local/Android/Sdk"
BT="$SDK/build-tools/34.0.0"
JAR="$SDK/platforms/android-34/android.jar"
SIGN="$PROJECT/sign"
DIST="$PROJECT/dist"
BUILD="$ROOT/build"
VERSION="${1:-1.0.0}"
DATE="$(date +%Y%m%d)"
OUT="$DIST/LauncherPatchPlugin_${VERSION}_${DATE}_AOSP-Platform.apk"

rm -rf "$BUILD" && mkdir -p "$BUILD/obj" "$BUILD/dex"

"$BT/aapt.exe" package -f -M "$(cygpath -m "$ROOT/AndroidManifest.xml")" \
  -S "$(cygpath -m "$ROOT/res")" \
  -I "$(cygpath -m "$JAR")" -F "$(cygpath -m "$BUILD/unsigned.apk")"

javac -source 8 -target 8 -bootclasspath "$JAR" \
  -d "$BUILD/obj" "$ROOT"/src/com/qianxian/launcherpatch/*.java

CLASSES=()
for f in "$BUILD/obj/com/qianxian/launcherpatch/"*.class; do
  CLASSES+=("$(cygpath -m "$f")")
done
"$BT/d8.bat" --min-api 26 --lib "$(cygpath -m "$JAR")" \
  --output "$(cygpath -m "$BUILD/dex")" "${CLASSES[@]}"

python -c "
import zipfile
src=r'$(cygpath -m "$BUILD/unsigned.apk")'
dst=r'$(cygpath -m "$BUILD/with_dex.apk")'
dex=r'$(cygpath -m "$BUILD/dex/classes.dex")'
with zipfile.ZipFile(src) as zi, zipfile.ZipFile(dst,'w') as zo:
    for it in zi.infolist(): zo.writestr(it, zi.read(it.filename))
    zo.write(dex,'classes.dex')
"

cd "$BUILD"
"$BT/zipalign.exe" -f 4 with_dex.apk aligned.apk
"$BT/apksigner.bat" sign \
  --key "$(cygpath -m "$SIGN/platform.pk8")" \
  --cert "$(cygpath -m "$SIGN/platform.x509.pem")" \
  --out "$(cygpath -m "$OUT")" \
  aligned.apk
echo "Built $OUT"
