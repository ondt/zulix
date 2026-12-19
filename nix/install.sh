# Usage: zulix-install [apk]. Without an APK, builds the release APK of the checkout it runs in.
# ANDROID_SERIAL picks the phone when several are attached.
set -euo pipefail

package=dev.ondt.zulix
signer=fb6171fbddddd72943858301a833168fdca3ae2cc7e843fc66419ea91d66f63c

if [ $# -ge 1 ]; then
  apk=$1
else
  root=$(git rev-parse --show-toplevel 2>/dev/null) || {
    echo "Run this from inside the Zulix checkout, or give it an APK." >&2
    exit 1
  }
  cd "$root"
  gradle -q --console=plain :app:assembleRelease
  apk=$root/app/build/outputs/apk/release/app-release.apk
fi

# A build signed with another key can't install over the app on the phone without losing the login.
if ! "$BUILD_TOOLS/apksigner" verify --print-certs "$apk" | grep -q "$signer"; then
  echo "$apk is not signed with the Zulix key. Put the key at ~/.android/debug.keystore and build again." >&2
  exit 1
fi

# Without --user, adb installs for every user on the phone, work profiles included.
adb install -r --user current "$apk"
adb shell am start --user current -n "$package/.MainActivity" >/dev/null
