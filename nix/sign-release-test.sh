# Runs sign-release.sh with the real SDK tools on a tiny APK and throwaway keys made on the spot.
# Usage: bash sign-release-test.sh <dev.keystore>. Needs aapt2, zipalign, apksigner, keytool, script
# (util-linux) and ANDROID_HOME, as in the check app.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
dev_keystore=$(realpath "$1")
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

android_jar=$(echo "$ANDROID_HOME"/platforms/android-*/android.jar)
cat >"$work/AndroidManifest.xml" <<'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="dev.ondt.zulix.signtest" />
XML
aapt2 link -I "$android_jar" --manifest "$work/AndroidManifest.xml" --min-sdk-version 26 -o "$work/raw.apk"
zipalign -P 16 4 "$work/raw.apk" "$work/unsigned.apk"
# The input carries the dev key's signature, like the APK from `nix build`.
apksigner sign --ks "$dev_keystore" --ks-key-alias zulix-dev --ks-pass pass:zulix-dev --key-pass pass:zulix-dev \
  --alignment-preserved true --v1-signing-enabled false --v4-signing-enabled false --out "$work/dev-signed.apk" "$work/unsigned.apk"
echo "# a mapping" >"$work/mapping.txt"

new_key() {
  keytool -genkeypair -keystore "$work/$1" -storetype PKCS12 -storepass test-pass \
    -alias "$2" -keyalg RSA -keysize 2048 -validity 1 -dname CN=test 2>/dev/null
}
new_key prod.p12 "my key"
new_key two.p12 first
new_key two.p12 second
# Only somebody's certificate, no key.
keytool -exportcert -keystore "$work/prod.p12" -storepass test-pass -alias "my key" -file "$work/cert" 2>/dev/null
keytool -importcert -noprompt -keystore "$work/cert.p12" -storetype PKCS12 -storepass test-pass \
  -alias cert -file "$work/cert" 2>/dev/null
echo "not a key" >"$work/junk.p12"
head -c 1000 "$work/prod.p12" >"$work/cut.p12"
base64=$(base64 -w0 "$work/prod.p12")

# Stand-ins that write down the arguments of the real tools, which anybody can see in the process list.
mkdir "$work/bin" "$work/cwd" "$work/tmp"
for tool in keytool apksigner; do
  printf '#!%s\nprintf "%%s\\n" "$*" >>"%s"\nexec "%s" "$@"\n' "$BASH" "$work/args" "$(command -v $tool)" >"$work/bin/$tool"
  chmod +x "$work/bin/$tool"
done

# Sets command: sign-release.sh with the given variables, then "--" and its arguments.
prepare() {
  name=$1
  shift
  local vars=()
  while [ "$1" != -- ]; do
    vars+=("$1")
    shift
  done
  shift
  rm -rf "$work/cwd/out"
  : >"$work/out"
  : >"$work/args"
  # env -i: nothing from the caller's environment, a prod key above all, leaks in. The ceiling keeps git from
  # finding a checkout around the temporary folder, so that the output lands in cwd/out.
  command=(env -i -C "$work/cwd" PATH="$work/bin:$PATH" HOME="$work" TMPDIR="$work/tmp" GIT_CEILING_DIRECTORIES="$work"
    ZULIX_APK="$work/dev-signed.apk" ZULIX_VERSION=9.9.9 ZULIX_MAPPING="$work/mapping.txt" "${vars[@]}"
    bash "$here/sign-release.sh" "$@")
}
fail() {
  echo "sign-release test, $name: $1" >&2
  cat "$work/out" >&2
  exit 1
}
# What holds however a run ends.
finish() {
  if [ -n "${SHOW:-}" ]; then
    echo "--- $name (exit $status)"
    cat "$work/out"
  fi
  [ -z "$(ls -A "$work/tmp")" ] || fail "left temporary files behind"
  if grep -qF -e test-pass -e wrong-pass -e "$base64" "$work/out"; then fail "printed a secret"; fi
  if grep -qF -e test-pass -e wrong-pass -e "$base64" "$work/args"; then fail "put a secret in the process list"; fi
  if grep -qE "^\s+at |Exception in thread" "$work/out"; then fail "printed a Java stack trace"; fi
  if [ "$status" != 0 ] && [ -e "$work/cwd/out" ]; then fail "wrote output in spite of the error"; fi
}
run() {
  prepare "$@"
  "${command[@]}" </dev/null >"$work/out" 2>&1 && status=0 || status=$?
  finish
}
# The same on a pseudo-terminal. Types each of the answers when the next prompt (it ends in ": ") shows.
run_tty() {
  local pid answer prompts=0 tries
  prepare "$@"
  printf '%q ' "${command[@]}" >"$work/command"
  rm -f "$work/keyboard"
  mkfifo "$work/keyboard"
  SHELL=$BASH script -qefc "$BASH $work/command" "$work/out" <"$work/keyboard" >/dev/null 2>&1 &
  pid=$!
  exec 3>"$work/keyboard"
  for answer in "${answers[@]}"; do
    prompts=$((prompts + 1))
    tries=0
    until [ "$(grep -oE '(Password of [^:]*|sign with): ' "$work/out" | wc -l)" -ge "$prompts" ]; do
      tries=$((tries + 1))
      [ "$tries" -lt 300 ] || fail "did not ask question $prompts"
      sleep 0.1
    done
    printf '%s\n' "$answer" >&3
  done
  wait "$pid" && status=0 || status=$?
  exec 3>&-
  finish
}
succeeds() {
  [ "$status" = 0 ] || fail "exited $status"
  grep -q "^Signed $work/cwd/out/zulix-9.9.9.apk" "$work/out" || fail "did not print the output path"
  cmp -s "$work/mapping.txt" "$work/cwd/out/zulix-9.9.9-mapping.txt" || fail "did not put the R8 mapping next to the APK"
}
# The error is one line with the given text.
refuses() {
  [ "$status" = 1 ] || fail "exited $status"
  grep -qF -- "$1" "$work/out" || fail "did not say: $1"
  [ "$(wc -l <"$work/out")" = 1 ] || fail "said more than one line"
}
password=ZULIX_KEYSTORE_PASSWORD=test-pass
wrong=ZULIX_KEYSTORE_PASSWORD=wrong-pass

run file "$password" -- "$work/prod.p12"
succeeds
certs=$(apksigner verify --print-certs "$work/cwd/out/zulix-9.9.9.apk") || fail "the signed APK does not verify"
dev_digest=$(apksigner verify --print-certs "$work/dev-signed.apk" | sed -n 's/.*certificate SHA-256 digest: //p' | sort -u)
grep -q "$dev_digest" <<<"$certs" && fail "the dev key's signature is still in the re-signed APK"
digest=$(sed -n 's/^Signer SHA-256: //p' "$work/out")
[ ${#digest} = 64 ] || fail "did not print the signer's SHA-256"

run base64 ZULIX_KEYSTORE="$base64" "$password" --
succeeds
grep -q "^Signer SHA-256: $digest" "$work/out" || fail "signed with another key"

run help -- --help
[ "$status" = 0 ] || fail "exited $status"
grep -q "^Usage: nix run .#release-prod -- <key file>" "$work/out" || fail "did not print the usage"

for args in "--output x" "$work/prod.p12 $work/two.p12"; do
  # shellcheck disable=SC2086 # Several arguments on purpose.
  run "wrong use" "$password" -- $args
  [ "$status" = 1 ] || fail "exited $status"
  grep -q "^Usage: " "$work/out" || fail "did not print the usage"
done

run "no key file" "$password" --
refuses "nix run .#release-prod -- ~/keys/zulix.p12"

run both ZULIX_KEYSTORE="$base64" "$password" -- "$work/prod.p12"
refuses "Both the key file $work/prod.p12 and ZULIX_KEYSTORE are given"

run "missing file" "$password" -- "$work/none.p12"
refuses "The key file $work/none.p12 does not exist"

run "folder" "$password" -- "$work"
refuses "$work is not a file"

run "no password" -- "$work/prod.p12"
refuses "ZULIX_KEYSTORE_PASSWORD is not set"

run "wrong password" "$wrong" -- "$work/prod.p12"
refuses "The password in ZULIX_KEYSTORE_PASSWORD is wrong for $work/prod.p12"

for file in junk cut; do
  run "$file file" "$password" -- "$work/$file.p12"
  refuses "$work/$file.p12 is not a key file"
done

run "invalid base64" ZULIX_KEYSTORE="$work/prod.p12" "$password" --
refuses "ZULIX_KEYSTORE is not valid base64"

run "junk in base64" ZULIX_KEYSTORE="$(base64 -w0 "$work/junk.p12")" "$password" --
refuses "ZULIX_KEYSTORE is not a key file"

run "no key" "$password" -- "$work/cert.p12"
refuses "$work/cert.p12 has no key to sign with"

run "several keys" "$password" -- "$work/two.p12"
[ "$status" = 1 ] || fail "exited $status"
grep -qF "1. first" "$work/out" || fail "did not list the first key"
grep -qF "2. second" "$work/out" || fail "did not list the second key"

run "dev key" ZULIX_KEYSTORE_PASSWORD=zulix-dev -- "$dev_keystore"
refuses "committed dev key"

answers=(wrong-pass test-pass)
run_tty "terminal" -- "$work/prod.p12"
succeeds
grep -q "Wrong password, try again" "$work/out" || fail "did not say that the password was wrong"
grep -q "^Signer SHA-256: $digest" "$work/out" || fail "signed with another key"

answers=(wrong-pass wrong-pass wrong-pass)
run_tty "terminal, three wrong passwords" -- "$work/prod.p12"
[ "$status" = 1 ] || fail "exited $status"
grep -q "Wrong password, three times" "$work/out" || fail "did not say why it gave up"

answers=("")
run_tty "terminal, empty password" -- "$work/prod.p12"
[ "$status" = 1 ] || fail "exited $status"
grep -q "No password was entered" "$work/out" || fail "did not say that the password is missing"

answers=(test-pass 7 2)
run_tty "terminal, several keys" -- "$work/two.p12"
succeeds
second=$(keytool -list -keystore "$work/two.p12" -storepass test-pass -alias second 2>/dev/null |
  sed -n 's/.*(SHA-256): //p' | tr -d : | tr '[:upper:]' '[:lower:]')
grep -q "^Signer SHA-256: $second" "$work/out" || fail "did not sign with the chosen key"

answers=()
run_tty "terminal, all variables" ZULIX_KEYSTORE="$base64" "$password" --
succeeds

echo "sign-release: all cases pass"
