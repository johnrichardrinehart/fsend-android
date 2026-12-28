# shellcheck shell=bash
# Sign the fsend-android APK and install it over adb with runtime permissions
# granted. Set ANDROID_SERIAL to target a specific device.

workdir="$(mktemp -d)"
trap 'rm -rf "$workdir"' EXIT

fsend-android-sign "$FSEND_ANDROID_UNSIGNED_APK" "$workdir/fsend-android.apk"
adb install -r -g "$workdir/fsend-android.apk"
