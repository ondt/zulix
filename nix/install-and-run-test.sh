# Runs install-and-run.sh against a fake adb, aapt2 and apksigner, since checks have no phone.
# Usage: bash install-and-run-test.sh
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
fake=$(mktemp -d)
trap 'rm -rf "$fake"' EXIT

cat >"$fake/adb" <<'FAKE'
#!/usr/bin/env bash
echo "adb $*" >>"$FAKE_ADB_LOG"
case "$FAKE_ADB_MODE:$*" in
  nodevice:install*) echo "adb: no devices/emulators found"; exit 1 ;;
  mismatch:install*)
    echo "Performing Streamed Install"
    echo "adb: failed to install x.apk: Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: Existing package dev.ondt.zulix signatures do not match newer version; ignoring!]"
    exit 1 ;;
  *:install*) echo "Performing Streamed Install"; echo "Success" ;;
  *"pm list users"*)
    printf 'Users:\r\n\tUserInfo{0:Owner:13} running\r\n\tUserInfo{10: Work :30} running\r\n\tUserInfo{20:Second:10}\r\n' ;;
  *"dumpsys package"*)
    printf '    User 0: ceDataInode=-1 installed=false hidden=false\r\n'
    printf '    User 10: ceDataInode=1000 installed=true hidden=false\r\n'
    printf '    User 20: ceDataInode=0 installed=false hidden=false\r\n' ;;
  *"am get-current-user"*) printf '0\r\n' ;;
  *"ps -A"*)
    printf '  4100 u10_a200 dev.ondt.zulix\r\n'
    printf '  4200 u0_a200 dev.ondt.zulix\r\n'
    printf '  4300 u0_a201 dev.ondt.zulix.debug\r\n'
    # A real process list is long enough to fill the pipe after the match.
    for i in $(seq 2000); do printf '  %d u0_a%d com.example.filler%d\r\n' $((i + 5000)) "$i" "$i"; done ;;
  *logcat*) echo "log follows" ;;
  *) ;;
esac
FAKE
cat >"$fake/aapt2" <<'FAKE'
#!/usr/bin/env bash
case "$FAKE_ADB_MODE" in
  debug) echo "package: name='dev.ondt.zulix.debug' versionCode='116' versionName='0.12.56'" ;;
  *) echo "package: name='dev.ondt.zulix' versionCode='116' versionName='0.12.56'" ;;
esac
FAKE
cat >"$fake/apksigner" <<'FAKE'
#!/usr/bin/env bash
case "$FAKE_ADB_MODE" in
  wrongkey) echo "Signer #1 certificate SHA-256 digest: 0000" ;;
  mismatch)
    # apksigner prints Java stack traces on stderr when it trips over an APK.
    printf 'WARNING: something odd\n\tat com.android.apksig.ApkVerifier.verify(ApkVerifier.java:191)\n' >&2
    echo "Signer #1 certificate SHA-256 digest: fb6171fbddddd72943858301a833168fdca3ae2cc7e843fc66419ea91d66f63c" ;;
  *) echo "Signer #1 certificate SHA-256 digest: fb6171fbddddd72943858301a833168fdca3ae2cc7e843fc66419ea91d66f63c" ;;
esac
FAKE
chmod +x "$fake/adb" "$fake/aapt2" "$fake/apksigner"
export PATH="$fake:$PATH" FAKE_ADB_LOG="$fake/log"

run() {
  : >"$FAKE_ADB_LOG"
  FAKE_ADB_MODE=$1 bash "$here/install-and-run.sh" /tmp/x.apk >"$fake/out" 2>&1 && status=0 || status=$?
  # SHOW=1 prints what the user would see in each case.
  if [ -n "${SHOW:-}" ]; then
    echo "--- $1 (exit $status)"
    cat "$fake/out"
  fi
}
fail() {
  echo "install-and-run test: $1" >&2
  cat "$fake/out" >&2
  exit 1
}

run ok
[ "$status" = 0 ] || fail "success case exited $status"
grep -q -- "install -r --user current /tmp/x.apk" "$FAKE_ADB_LOG" || fail "install not limited to the current user"
grep -q -- "am start --user current -n dev.ondt.zulix/dev.ondt.zulix.MainActivity" "$FAKE_ADB_LOG" || fail "started the wrong activity or user"
grep -q -- "logcat -v color --pid=4200" "$FAKE_ADB_LOG" || fail "followed the wrong process"

run wrongkey
[ "$status" = 1 ] || fail "wrong key exited $status"
grep -q "install" "$FAKE_ADB_LOG" && fail "installed an APK with the wrong key"

run mismatch
[ "$status" = 1 ] || fail "signature mismatch exited $status"
grep -q "user 10 (Work)" "$fake/out" || fail "mismatch did not name the profile"
grep -q "adb uninstall dev.ondt.zulix" "$fake/out" || fail "mismatch did not give the uninstall command"
grep -q "uninstall" "$FAKE_ADB_LOG" && fail "uninstalled on its own"
grep -q "at com.android" "$fake/out" && fail "printed a stack trace"

run debug
[ "$status" = 0 ] || fail "debug build exited $status"
grep -q -- "am start --user current -n dev.ondt.zulix.debug/dev.ondt.zulix.MainActivity" "$FAKE_ADB_LOG" ||
  fail "started the debug build under the wrong name"
grep -q -- "logcat -v color --pid=4300" "$FAKE_ADB_LOG" || fail "followed the release app instead of the debug one"

run nodevice
[ "$status" = 1 ] || fail "missing device exited $status"
grep -q "no devices" "$fake/out" || fail "missing device message lost"

echo "install-and-run: all cases pass"
