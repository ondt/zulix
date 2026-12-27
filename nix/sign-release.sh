# Re-signs the sandbox-built APK, which carries the dev key's signature, with the prod key, outside the
# Nix store. apksigner replaces the existing signature; the check below proves only the prod key is left.
# usage() has the interface. `nix run .#release-prod` sets ZULIX_APK, ZULIX_MAPPING and ZULIX_VERSION, the release
# workflow does it for the package sign-release.
# Passwords reach keytool and apksigner through the environment, so they never show in the process list.
set -euo pipefail
# keytool's output is searched below, and the names of keys in it have to survive.
export LC_ALL=C.UTF-8

dev_signer=e7ae820100df595435a33b9a4292d2de8d33d10d92219119343f880440b47edb
input=${ZULIX_APK:?ZULIX_APK is not set}
mapping=${ZULIX_MAPPING:?ZULIX_MAPPING is not set}
version=${ZULIX_VERSION:?ZULIX_VERSION is not set}

usage() {
  cat <<'USAGE'
Usage: nix run .#release-prod -- <key file>

Builds the release APK, signs it with your own key and writes it to
out/zulix-<version>.apk, with the R8 mapping next to it. Asks for the password.

Example: nix run .#release-prod -- ~/keys/zulix.p12

Without questions, for example in CI, set these variables:
  ZULIX_KEYSTORE           the key file as base64, instead of <key file>
  ZULIX_KEYSTORE_PASSWORD  its password (also works with <key file>)
  ZULIX_SIGNER             the SHA-256 of the key's certificate. With another
                           key, nothing is written.
USAGE
}

fail() {
  echo "$1" >&2
  exit 1
}

misuse() {
  printf '%s\n\n' "$1" >&2
  usage >&2
  exit 1
}

for arg in "$@"; do
  case $arg in
    -h | --help)
      usage
      exit
      ;;
    -*) misuse "Unknown option: $arg" ;;
  esac
done
[ $# -le 1 ] || misuse "Give only one key file."

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
chmod 700 "$tmp"

if [ -n "${ZULIX_KEYSTORE:-}" ]; then
  [ $# -eq 0 ] || fail "Both the key file $1 and ZULIX_KEYSTORE are given. Use only one of them."
  source=ZULIX_KEYSTORE
  store=$tmp/prod.keystore
  (umask 077 && printf '%s' "$ZULIX_KEYSTORE" | base64 -d >"$store" 2>/dev/null) ||
    fail "ZULIX_KEYSTORE is not valid base64. Make it with: base64 -w0 <key file>"
  # The tools started below don't need it.
  unset ZULIX_KEYSTORE
elif [ -n "${1:-}" ]; then
  source=$1
  store=$1
  [ -e "$store" ] || fail "The key file $store does not exist."
  [ -f "$store" ] || fail "$store is not a file."
  [ -r "$store" ] || fail "The key file $store can't be read. Check its permissions."
else
  fail "Say which key file to sign with: nix run .#release-prod -- ~/keys/zulix.p12"
fi

# Lists what's in the key file, which also checks the password.
list_keys() {
  listing=$(keytool -list -v -keystore "$store" -storepass:env ZULIX_KEYSTORE_PASSWORD 2>&1)
}

asked=0
while true; do
  if [ -z "${ZULIX_KEYSTORE_PASSWORD:-}" ]; then
    [ -t 0 ] || fail "ZULIX_KEYSTORE_PASSWORD is not set, and there is no terminal to ask for the password."
    asked=$((asked + 1))
    read -rsp "Password of $source: " ZULIX_KEYSTORE_PASSWORD || true
    echo >&2
    [ -n "$ZULIX_KEYSTORE_PASSWORD" ] || fail "No password was entered."
  fi
  export ZULIX_KEYSTORE_PASSWORD
  list_keys && break
  grep -q "password was incorrect" <<<"$listing" ||
    fail "$source is not a key file (PKCS12 or JKS), or it is damaged."
  [ "$asked" -gt 0 ] || fail "The password in ZULIX_KEYSTORE_PASSWORD is wrong for $source."
  [ "$asked" -lt 3 ] || fail "Wrong password, three times."
  echo "Wrong password, try again." >&2
  ZULIX_KEYSTORE_PASSWORD=
done

# Only entries with a private key; certificates of others can be in the file too.
mapfile -t aliases < <(sed -n -e '/^Alias name: /{s///;h}' -e '/^Entry type: PrivateKeyEntry/{x;p}' <<<"$listing")
case ${#aliases[@]} in
  0) fail "$source has no key to sign with." ;;
  1) alias=${aliases[0]} ;;
  *)
    echo "$source has several keys:" >&2
    for i in "${!aliases[@]}"; do
      echo "  $((i + 1)). ${aliases[i]}" >&2
    done
    [ -t 0 ] || fail "Use a key file with only one key, or run this in a terminal to choose."
    alias=
    while [ -z "$alias" ]; do
      read -rp "Number of the key to sign with: " choice || fail "No key was chosen."
      for i in "${!aliases[@]}"; do
        [ "$choice" != "$((i + 1))" ] || alias=${aliases[i]}
      done
    done
    ;;
esac

# apksigner needs 4-byte alignment and 16 KiB pages for the native libraries.
zipalign -c -P 16 4 "$input"

# The padding between the files stays, and there's no v1 signature, for the reasons in apk.nix.
# Without --key-pass, apksigner would ask for the key's password if it's not the file's.
apksigner sign \
  --ks "$store" --ks-key-alias "$alias" \
  --ks-pass env:ZULIX_KEYSTORE_PASSWORD --key-pass env:ZULIX_KEYSTORE_PASSWORD \
  --alignment-preserved true --v1-signing-enabled false --v4-signing-enabled false \
  --out "$tmp/signed.apk" "$input" 2>"$tmp/errors" || {
  if grep -q "Failed to load signer" "$tmp/errors"; then
    fail "The key $alias can't be opened with the password of $source. A separate password for the key isn't supported."
  fi
  # The first line says what's wrong, the rest is a Java stack trace.
  fail "Signing with the key $alias failed: $(head -n 1 "$tmp/errors")"
}

# "Signer #1 certificate ..." or "V3.0 Signer: certificate ...", depending on minSdk.
signer=$(apksigner verify --print-certs "$tmp/signed.apk" | sed -n 's/.*certificate SHA-256 digest: //p' | sort -u)
if [ -z "$signer" ] || [ "$(wc -l <<<"$signer")" != 1 ]; then
  fail "The signed APK does not have exactly one signing certificate."
fi
if [ "$signer" = "$dev_signer" ]; then
  fail "That is the committed dev key (keystore/dev.keystore). A release needs your prod key."
fi
# As keytool prints it, or as apksigner and this script do.
expected=$(tr -d ': \n' <<<"${ZULIX_SIGNER:-}" | tr '[:upper:]' '[:lower:]')
if [ -n "$expected" ] && [ "$signer" != "$expected" ]; then
  fail "The key in $source isn't the one in ZULIX_SIGNER. Its certificate has the SHA-256 $signer."
fi

root=$(git rev-parse --show-toplevel 2>/dev/null || pwd)
out=$root/out/zulix-$version.apk
mkdir -p "$root/out"
mv -f "$tmp/signed.apk" "$out"
# R8's map for retracing crash reports from this APK, next to it.
out_mapping=${out%.apk}-mapping.txt
install -m644 "$mapping" "$out_mapping"
echo "Signed $out"
echo "R8 mapping: $out_mapping"
echo "Signer SHA-256: $signer"
