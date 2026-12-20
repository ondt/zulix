# Runs sign-release.sh with the real SDK tools on a tiny APK and a throwaway key made on the spot.
# Usage: bash sign-release-test.sh <debug.keystore>. Needs aapt2, zipalign, apksigner, keytool and
# ANDROID_HOME, as in the check app.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
debug_keystore=$1
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

android_jar=$(echo "$ANDROID_HOME"/platforms/android-*/android.jar)
cat >"$work/AndroidManifest.xml" <<'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="dev.ondt.zulix.signtest" />
XML
aapt2 link -I "$android_jar" --manifest "$work/AndroidManifest.xml" --min-sdk-version 26 -o "$work/raw.apk"
zipalign -P 16 4 "$work/raw.apk" "$work/unsigned.apk"
# The input carries the debug key's signature, like the APK from `nix build`.
apksigner sign --ks "$debug_keystore" --ks-key-alias androiddebugkey --ks-pass pass:android --key-pass pass:android \
  --v4-signing-enabled false --out "$work/debug-signed.apk" "$work/unsigned.apk"
echo "# a mapping" >"$work/mapping.txt"

keytool -genkeypair -keystore "$work/release.p12" -storetype PKCS12 -storepass test-pass \
  -alias zulix -keyalg RSA -keysize 2048 -validity 1 -dname CN=test 2>/dev/null

run() {
  local name=$1
  shift
  # env -i: nothing from the caller's environment, a real key above all, leaks in.
  env -i PATH="$PATH" HOME="$work" TMPDIR="$work" ZULIX_APK="$work/debug-signed.apk" ZULIX_VERSION=9.9.9 \
    ZULIX_MAPPING="$work/mapping.txt" "$@" bash "$here/sign-release.sh" "$work/out-$name.apk" </dev/null >"$work/out" 2>&1 && status=0 || status=$?
  if [ -n "${SHOW:-}" ]; then
    echo "--- $name (exit $status)"
    cat "$work/out"
  fi
}
fail() {
  echo "sign-release test: $1" >&2
  cat "$work/out" >&2
  exit 1
}
key=(ZULIX_SIGNING_KEY_ALIAS=zulix ZULIX_SIGNING_STORE_PASSWORD=test-pass)

run file ZULIX_SIGNING_STORE_FILE="$work/release.p12" "${key[@]}"
[ "$status" = 0 ] || fail "signing with a keystore file exited $status"
certs=$(apksigner verify --print-certs "$work/out-file.apk") || fail "the signed APK does not verify"
debug_digest=$(apksigner verify --print-certs "$work/debug-signed.apk" | sed -n 's/.*certificate SHA-256 digest: //p' | sort -u)
grep -q "$debug_digest" <<<"$certs" && fail "the debug signature is still in the re-signed APK"
grep -q "^Signed $work/out-file.apk" "$work/out" || fail "did not print the output path"
cmp -s "$work/mapping.txt" "$work/out-file-mapping.txt" || fail "did not put the R8 mapping next to the APK"
digest=$(sed -n 's/^Signer SHA-256: //p' "$work/out")
[ ${#digest} = 64 ] || fail "did not print the signer's SHA-256"
grep -q test-pass "$work/out" && fail "printed the password"

run base64 ZULIX_SIGNING_STORE_BASE64="$(base64 -w0 "$work/release.p12")" "${key[@]}"
[ "$status" = 0 ] || fail "signing with a base64 keystore exited $status"
grep -q "^Signer SHA-256: $digest" "$work/out" || fail "the base64 keystore signed with another key"
[ -z "$(find "$work" -mindepth 1 -maxdepth 1 -name 'tmp.*')" ] || fail "left the decoded keystore behind"

run nopass ZULIX_SIGNING_STORE_FILE="$work/release.p12" ZULIX_SIGNING_KEY_ALIAS=zulix
[ "$status" = 1 ] || fail "a missing password without a terminal exited $status"
grep -q "ZULIX_SIGNING_STORE_PASSWORD is not set" "$work/out" || fail "did not name the missing password"

run nostore "${key[@]}"
[ "$status" = 1 ] || fail "a missing keystore exited $status"
grep -q "ZULIX_SIGNING_STORE_FILE is not set" "$work/out" || fail "did not name the missing keystore"

run debug ZULIX_SIGNING_STORE_FILE="$debug_keystore" ZULIX_SIGNING_KEY_ALIAS=androiddebugkey \
  ZULIX_SIGNING_STORE_PASSWORD=android
[ "$status" = 1 ] || fail "signing with the debug key exited $status"
grep -q "committed debug key" "$work/out" || fail "did not say why it refused the debug key"
[ -e "$work/out-debug.apk" ] && fail "wrote a debug-signed release"

echo "sign-release: all cases pass"
