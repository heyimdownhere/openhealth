#!/usr/bin/env bash
# Build OpenHealth and install it on the phone over adb (USB or wireless debugging).
#   ./install.sh            release build (small, optimized)
#   ./install.sh debug      debug build: separate app "OpenHealth Debug" (app.openhealth.debug), debug key
#   ./install.sh test       run the unit tests only
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-$HOME/tools/jdk}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
ADB="${ADB:-$(command -v adb || echo "$HOME/tools/platform-tools/adb")}"
MODE="${1:-release}"

if [ "$MODE" = test ]; then exec ./gradlew --console=plain testDebugUnitTest; fi

if [ "$MODE" = debug ]; then
  ./gradlew --console=plain assembleDebug
  APK=app/build/outputs/apk/debug/app-debug.apk
  PKG=app.openhealth.debug   # installs next to the real app as "OpenHealth Debug"
else
  ./gradlew --console=plain assembleRelease
  APK=app/build/outputs/apk/release/app-release.apk
  PKG=app.openhealth
fi
ls -lh "$APK"
# Release builds come with a baseline profile (.dm): installing it alongside the APK lets
# Android compile the app ahead of time, as a Play install would. Plain install otherwise.
DM="app/build/outputs/apk/release/baselineProfiles/0/app-release.dm"
if [ "$MODE" != debug ] && [ -f "$DM" ]; then
  INSTALL=("$ADB" install-multiple -r "$APK" "$DM")
else
  INSTALL=("$ADB" install -r "$APK")
fi
if ! OUT=$("${INSTALL[@]}" 2>&1); then
  echo "$OUT"
  if grep -q UPDATE_INCOMPATIBLE <<<"$OUT"; then
    echo "The installed app is signed with a different key. Don't uninstall (that deletes its data):"
    echo "sign this build with APK key rotation (apksigner rotate, then sign with --next-signer and"
    echo "--lineage) so it installs over the old one. See ~/projects/design/PUBLISHING.md,"
    echo "\"Changing an app's signing key: rotate, don't reinstall\"."
  fi
  exit 1
fi
"$ADB" shell am start -n "$PKG/app.openhealth.MainActivity" >/dev/null
echo "Installed and launched $PKG."
