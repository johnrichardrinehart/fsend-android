# shellcheck shell=bash
# Usage: fsend-android-sign UNSIGNED_APK SIGNED_APK
#
# Sign the fsend-android APK. If a release keystore exists at
# ${FSEND_ANDROID_KEYSTORE:-${XDG_DATA_HOME:-~/.local/share}/fsend-android/release.p12}
# with FSEND_ANDROID_KEYSTORE_PASSWORD (or release.pass), sign with that PKCS12
# key (alias fsend-android). Otherwise sign with the local Android debug
# keystore and create it on first use so repeated installs share one signature.

if [[ $# -ne 2 ]]; then
  echo "usage: fsend-android-sign UNSIGNED_APK SIGNED_APK" >&2
  exit 2
fi

key_dir="${XDG_DATA_HOME:-$HOME/.local/share}/fsend-android"
release_ks="${FSEND_ANDROID_KEYSTORE:-$key_dir/release.p12}"
release_pw="${FSEND_ANDROID_KEYSTORE_PASSWORD:-}"
if [[ -z $release_pw && -f "$key_dir/release.pass" ]]; then
  release_pw="$(<"$key_dir/release.pass")"
fi

if [[ -f $release_ks && -n $release_pw ]]; then
  FSEND_ANDROID_KEYSTORE_PASSWORD="$release_pw" "$APKSIGNER" sign \
    --ks "$release_ks" --ks-type PKCS12 --ks-key-alias fsend-android \
    --ks-pass env:FSEND_ANDROID_KEYSTORE_PASSWORD \
    --out "$2" "$1"
else
  debug_ks="${FSEND_ANDROID_DEBUG_KEYSTORE:-$HOME/.android/debug.keystore}"
  if [[ ! -f $debug_ks ]]; then
    mkdir -p "$(dirname "$debug_ks")"
    keytool -genkeypair -noprompt \
      -keystore "$debug_ks" -storepass android \
      -alias androiddebugkey -keypass android \
      -keyalg RSA -keysize 2048 -validity 10000 \
      -dname "CN=Android Debug,O=Android,C=US"
  fi
  "$APKSIGNER" sign \
    --ks "$debug_ks" --ks-pass pass:android \
    --ks-key-alias androiddebugkey --key-pass pass:android \
    --out "$2" "$1"
fi

"$APKSIGNER" verify --print-certs "$2" | grep -E 'SHA-256 digest' | head -1
