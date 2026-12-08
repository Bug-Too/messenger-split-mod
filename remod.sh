#!/bin/bash
# Re-apply the split-layout mod to an official Messenger APK and install it over adb.
#
#   ./remod.sh /path/to/official-messenger.apk     one APK file
#   ./remod.sh /path/to/folder-with-split-apks     base.apk + split_*.apk
#   ./remod.sh --from-device                       pull the OFFICIAL Messenger installed on the tablet
#
# Add --no-install to only build (output: messenger-split-out/).
# Add --replace to uninstall the installed Messenger first (wipes its login and local data);
#   needed only when the installed copy is the official one, not a previous mod.
#
# Needs: adb, apktool, a JDK, and Android build-tools + a platform under $SDK.
# Keep mod.jks next to this script: updates only install over the mod if signed with the same key.
set -euo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
SDK=${ANDROID_SDK:-/opt/homebrew/share/android-commandlinetools}
PKG=com.facebook.orca
MAIN_CLASS=com/facebook/messenger/neue/MainActivity

SRC="" INSTALL=1 REPLACE=0
for a in "$@"; do
  case "$a" in
    --no-install) INSTALL=0 ;;
    --replace) REPLACE=1 ;;
    *) SRC="$a" ;;
  esac
done
[ -n "$SRC" ] || { sed -n '2,14p' "$0"; exit 1; }

die() { echo "ERROR: $*" >&2; exit 1; }
for t in adb apktool java javac keytool zip unzip; do command -v $t >/dev/null || die "$t not found"; done
BT=$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -1) || true
PLAT=$(ls -d "$SDK"/platforms/android-* 2>/dev/null | sort -V | tail -1) || true
[ -x "$BT/d8" ] && [ -x "$BT/apksigner" ] && [ -x "$BT/zipalign" ] || die "Android build-tools not found under $SDK"
[ -f "$PLAT/android.jar" ] || die "android.jar not found under $SDK/platforms"
[ -f "$HERE/SplitMod.java" ] || die "SplitMod.java must sit next to this script"

WORK=$(mktemp -d "${TMPDIR:-/tmp}/remod.XXXXXX")
trap 'rm -rf "$WORK"' EXIT
mkdir "$WORK/in"

echo "==> Collecting APK(s)"
if [ "$SRC" = "--from-device" ]; then
  for p in $(adb shell pm path $PKG | tr -d '\r' | sed 's/^package://'); do
    adb pull "$p" "$WORK/in/$(basename "$p")" >/dev/null
  done
elif [ -d "$SRC" ]; then
  cp "$SRC"/*.apk "$WORK/in/"
else
  cp "$SRC" "$WORK/in/base.apk"
fi
BASE="$WORK/in/base.apk"
[ -f "$BASE" ] || BASE=$(ls -S "$WORK"/in/*.apk | head -1)
[ -f "$BASE" ] || die "no APK found"

echo "==> Decoding $(basename "$BASE") (about a minute)"
apktool d -r -f "$BASE" -o "$WORK/sm" >"$WORK/decode.log" 2>&1 || { tail -5 "$WORK/decode.log"; die "apktool decode failed"; }
[ -z "$(find "$WORK/sm" -maxdepth 2 -type d -name splitmod)" ] || die "this APK is already modded; give me the official one"
MAIN=$(find "$WORK/sm" -path "*/$MAIN_CLASS.smali" | head -1)
[ -n "$MAIN" ] || die "MainActivity not found; Messenger changed its main screen class"
grep -q 'onWindowFocusChanged(Z)V' "$MAIN" && die "MainActivity already defines onWindowFocusChanged; the hook needs a manual update"
SUPER=$(sed -n 's/^\.super L\(.*\);/\1/p' "$MAIN")

echo "==> Patching MainActivity (super: $SUPER)"
cat >>"$MAIN" <<EOF

.method public onWindowFocusChanged(Z)V
    .locals 0

    invoke-super {p0, p1}, L$SUPER;->onWindowFocusChanged(Z)V

    invoke-static {p0}, Lsplitmod/SplitMod;->attach(Landroid/app/Activity;)V

    return-void
.end method
EOF

# Rebuild only the one dex file that holds MainActivity.
SMDIR=$(echo "${MAIN#$WORK/sm/}" | cut -d/ -f1)
if [ "$SMDIR" = smali ]; then DEX=classes.dex; else DEX="${SMDIR#smali_}.dex"; fi
mkdir "$WORK/mini"
cp "$WORK/sm/apktool.yml" "$WORK/sm/AndroidManifest.xml" "$WORK/mini/"
mv "$WORK/sm/$SMDIR" "$WORK/mini/"
echo "==> Reassembling $DEX"
apktool b "$WORK/mini" -o "$WORK/mini.apk" >"$WORK/build.log" 2>&1 || { tail -5 "$WORK/build.log"; die "reassembling $DEX failed"; }
[ -f "$WORK/mini/build/apk/$DEX" ] || die "$DEX was not produced"

echo "==> Compiling the split-layout add-on"
LAST=$(unzip -Z1 "$BASE" | sed -n 's/^classes\([0-9]*\)\.dex$/\1/p' | sort -n | tail -1)
NEWDEX="classes$(( ${LAST:-1} + 1 )).dex"
mkdir -p "$WORK/cls" "$WORK/dex" "$WORK/stage"
javac -nowarn --release 8 -cp "$PLAT/android.jar" -d "$WORK/cls" "$HERE/SplitMod.java" 2>&1 | grep -v '^warning\|^Note\|^[0-9]* warning' || true
"$BT/d8" --min-api 28 --lib "$PLAT/android.jar" --output "$WORK/dex" $(find "$WORK/cls" -name '*.class')
cp "$WORK/dex/classes.dex" "$WORK/stage/$NEWDEX"
cp "$WORK/mini/build/apk/$DEX" "$WORK/stage/$DEX"

echo "==> Repacking and signing"
[ -f "$HERE/mod.jks" ] || keytool -genkeypair -keystore "$HERE/mod.jks" -storepass splitmod -keypass splitmod \
  -alias mod -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=splitmod" >/dev/null 2>&1
OUT="$HERE/messenger-split-out"
rm -rf "$OUT" && mkdir "$OUT"
sign() { # sign <in.apk> <out.apk>
  "$BT/zipalign" -f 4 "$1" "$WORK/aligned.apk"
  "$BT/apksigner" sign --ks "$HERE/mod.jks" --ks-pass pass:splitmod --out "$2" "$WORK/aligned.apk"
  rm -f "$2.idsig"
}
zip -q -d "$BASE" "$DEX" 'META-INF/*.SF' 'META-INF/*.RSA' 'META-INF/*.DSA' 'META-INF/*.EC' 'META-INF/MANIFEST.MF' >/dev/null 2>&1 || true
(cd "$WORK/stage" && zip -q "$BASE" "$DEX" "$NEWDEX")
for f in "$WORK"/in/*.apk; do sign "$f" "$OUT/$(basename "$f")"; done
VER=$(grep -m1 'versionName' "$WORK/sm/apktool.yml" | sed 's/.*: *//' | tr -d "'\"" || true)
echo "    built Messenger ${VER:-?} -> $OUT"

[ $INSTALL = 1 ] || { echo "Done (not installed)."; exit 0; }
adb get-state >/dev/null 2>&1 || die "no device on adb; the build is in $OUT"
if [ $REPLACE = 1 ]; then
  echo "==> Uninstalling the installed Messenger (login and local data are wiped)"
  adb uninstall $PKG >/dev/null || true
fi
echo "==> Installing. Keep the tablet unlocked and tap Install if it asks."
if [ "$(ls "$OUT"/*.apk | wc -l)" -gt 1 ]; then
  RES=$(adb install-multiple -r "$OUT"/*.apk 2>&1 | tail -1)
else
  RES=$(adb install -r "$OUT"/*.apk 2>&1 | tail -1)
fi
echo "    $RES"
case "$RES" in
  *Success*) echo "Done. Open Messenger." ;;
  *UPDATE_INCOMPATIBLE*|*signatures*) die "the installed Messenger is signed with a different key (the official one?). Re-run with --replace to uninstall it first; you will have to log in again." ;;
  *USER_RESTRICTED*) die "the tablet cancelled the install. Unlock it, re-run, and tap Install on the prompt." ;;
  *) die "install failed" ;;
esac
