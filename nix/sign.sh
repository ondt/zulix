# Signs an unsigned release APK with the Zulix key and checks the result.
# Usage: sign <unsigned apk> <signed apk>. The key is $ZULIX_KEYSTORE, by default ~/.android/debug.keystore.
set -euo pipefail

unsigned=$1
out=$2
signer=fb6171fbddddd72943858301a833168fdca3ae2cc7e843fc66419ea91d66f63c
keystore=${ZULIX_KEYSTORE:-$HOME/.android/debug.keystore}

if [ ! -f "$keystore" ]; then
  echo "No signing key at $keystore. Put the Zulix key there or set ZULIX_KEYSTORE." >&2
  exit 1
fi
mkdir -p "$(dirname "$out")"
# apksigner needs 4-byte alignment and 16 KiB pages for the native libraries.
zipalign -c -P 16 4 "$unsigned"
apksigner sign --ks "$keystore" --ks-key-alias androiddebugkey --ks-pass pass:android --key-pass pass:android \
  --v4-signing-enabled false --out "$out" "$unsigned"
# An APK signed with another key doesn't install over the app.
if ! apksigner verify --print-certs "$out" | grep -q "$signer"; then
  rm -f "$out"
  echo "$keystore is not the Zulix key: the signed APK would not install over the app on the phone." >&2
  exit 1
fi
aapt2 dump badging "$out" | grep '^package'
echo "Signed: $out"
