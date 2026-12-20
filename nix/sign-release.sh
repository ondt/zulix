# Re-signs the sandbox-built APK, which carries the debug key's signature, with a real release key, outside the
# Nix store. apksigner replaces the existing signature; the check below proves only the real key is left.
# Usage: release-signed [output.apk]. The default output is out/zulix-<version>.apk in the checkout.
# The flake sets ZULIX_APK, ZULIX_MAPPING and ZULIX_VERSION; the key comes from the environment:
#   ZULIX_SIGNING_STORE_FILE or ZULIX_SIGNING_STORE_BASE64 (the keystore itself, base64, for CI)
#   ZULIX_SIGNING_STORE_PASSWORD
#   ZULIX_SIGNING_KEY_ALIAS
#   ZULIX_SIGNING_KEY_PASSWORD (optional: defaults to the store password, as in keytool's PKCS12 keystores)
# A missing password or alias is asked for when stdin is a terminal.
set -euo pipefail

debug_signer=fb6171fbddddd72943858301a833168fdca3ae2cc7e843fc66419ea91d66f63c
input=${ZULIX_APK:?ZULIX_APK is not set}
mapping=${ZULIX_MAPPING:?ZULIX_MAPPING is not set}
version=${ZULIX_VERSION:?ZULIX_VERSION is not set}

if [ $# -gt 1 ] || [[ ${1:-} == -* ]]; then
  echo "Usage: nix run .#release-signed [-- output.apk]" >&2
  exit 1
fi
if [ $# -eq 1 ]; then
  out=$1
else
  root=$(git rev-parse --show-toplevel 2>/dev/null || pwd)
  out=$root/out/zulix-$version.apk
fi

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
chmod 700 "$tmp"

missing() {
  echo "$1 is not set. $2" >&2
  exit 1
}

# Asks on the terminal for a missing value, or fails when nobody can answer (CI, pipes).
ask() {
  local name=$1 prompt=$2 secret=$3 value
  [ -n "${!name:-}" ] && return
  [ -t 0 ] || missing "$name" "Set it in the environment."
  if [ "$secret" = yes ]; then
    read -rsp "$prompt: " value
    echo >&2
  else
    read -rp "$prompt: " value
  fi
  [ -n "$value" ] || missing "$name" "Nothing was entered."
  printf -v "$name" '%s' "$value"
  export "${name?}"
}

if [ -n "${ZULIX_SIGNING_STORE_BASE64:-}" ]; then
  [ -z "${ZULIX_SIGNING_STORE_FILE:-}" ] || {
    echo "Set ZULIX_SIGNING_STORE_FILE or ZULIX_SIGNING_STORE_BASE64, not both." >&2
    exit 1
  }
  store=$tmp/release.keystore
  (umask 077 && printf '%s' "$ZULIX_SIGNING_STORE_BASE64" | base64 -d >"$store") || {
    echo "ZULIX_SIGNING_STORE_BASE64 is not valid base64." >&2
    exit 1
  }
elif [ -n "${ZULIX_SIGNING_STORE_FILE:-}" ]; then
  store=$ZULIX_SIGNING_STORE_FILE
  [ -f "$store" ] || {
    echo "The keystore $store does not exist." >&2
    exit 1
  }
else
  missing ZULIX_SIGNING_STORE_FILE "Point it at the release keystore, or set ZULIX_SIGNING_STORE_BASE64."
fi

ask ZULIX_SIGNING_KEY_ALIAS "Key alias" no
ask ZULIX_SIGNING_STORE_PASSWORD "Keystore password" yes
key_pass=ZULIX_SIGNING_STORE_PASSWORD
[ -z "${ZULIX_SIGNING_KEY_PASSWORD:-}" ] || key_pass=ZULIX_SIGNING_KEY_PASSWORD

# apksigner needs 4-byte alignment and 16 KiB pages for the native libraries.
zipalign -c -P 16 4 "$input"

# Passwords go through the environment, so they never show in the process list.
apksigner sign \
  --ks "$store" --ks-key-alias "$ZULIX_SIGNING_KEY_ALIAS" \
  --ks-pass env:ZULIX_SIGNING_STORE_PASSWORD --key-pass "env:$key_pass" \
  --v4-signing-enabled false \
  --out "$tmp/signed.apk" "$input"

# "Signer #1 certificate ..." or "V3.0 Signer: certificate ...", depending on minSdk.
signer=$(apksigner verify --print-certs "$tmp/signed.apk" | sed -n 's/.*certificate SHA-256 digest: //p' | sort -u)
if [ -z "$signer" ] || [ "$(wc -l <<<"$signer")" != 1 ]; then
  echo "The signed APK does not have exactly one signing certificate." >&2
  exit 1
fi
if [ "$signer" = "$debug_signer" ]; then
  echo "That is the committed debug key (keystore/debug.keystore). A release needs your own key." >&2
  exit 1
fi

mkdir -p "$(dirname "$out")"
mv -f "$tmp/signed.apk" "$out"
# R8's map for retracing crash reports from this APK, next to it.
out_mapping=${out%.apk}-mapping.txt
install -m644 "$mapping" "$out_mapping"
echo "Signed $out"
echo "R8 mapping: $out_mapping"
echo "Signer SHA-256: $signer"
