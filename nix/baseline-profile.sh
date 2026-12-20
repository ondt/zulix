# Generates the Baseline and Startup Profile on a headless emulator of its own, which it boots from
# a wiped state and shuts down at the end, also on failure or Ctrl-C. Other emulators and phones stay
# untouched: its own AVD and state directory, its own port pair, and ANDROID_SERIAL so Gradle uses
# only this one.
# Expects EMULATOR_SDK to hold the emulator and SYSTEM_IMAGE to name its system image package,
# TEST_SERVER to start the local test server, and root to be the checkout.
set -euo pipefail

name=zulix-baseline
# Away from 5554, where other emulators start, and from 5582, where `nix run .#emulator` listens.
port=5584
serial=emulator-$port
state=${XDG_STATE_HOME:-$HOME/.local/state}/zulix/baseline-emulator
log=$state/emulator.log
avd_home=$state/avd

if [ ! -w /dev/kvm ]; then
  echo "The emulator needs KVM, and /dev/kvm is missing or not writable for $(id -un)." >&2
  exit 1
fi
if adb -s "$serial" get-state >/dev/null 2>&1; then
  echo "Another emulator already listens on port $port ($serial). Stop it first: adb -s $serial emu kill" >&2
  exit 1
fi

# A plain start always restores freshly seeded content.
creds=$("$TEST_SERVER" start)
server=$(sed -n 's/^url=//p' <<<"$creds")
email=$(sed -n 's/^email=//p' <<<"$creds")
password=$(sed -n 's/^password=//p' <<<"$creds")

# A fresh AVD on every run, so nothing from an earlier run changes the profiles.
rm -rf "$avd_home"
mkdir -p "$avd_home" "$state/android-user"
echo no | ANDROID_HOME=$EMULATOR_SDK ANDROID_AVD_HOME=$avd_home ANDROID_USER_HOME=$state/android-user \
  "$EMULATOR_SDK/cmdline-tools/latest/bin/avdmanager" --silent create avd \
  --name "$name" --package "$SYSTEM_IMAGE" --device pixel_7

pid=""
stop_emulator() {
  if [ -z "$pid" ]; then return; fi
  echo "Stopping the baseline emulator."
  adb -s "$serial" emu kill >/dev/null 2>&1 || true
  for _ in $(seq 30); do
    kill -0 "$pid" 2>/dev/null || break
    sleep 1
  done
  # The emulator runs in its own session, so this reaches its child processes too.
  kill -KILL -- "-$pid" 2>/dev/null || true
  pid=""
}
trap stop_emulator EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

echo "Starting the baseline emulator ($serial). Its log is $log."
# SwiftShader renders on the CPU, so it needs no display and no GPU drivers.
setsid env ANDROID_HOME="$EMULATOR_SDK" ANDROID_AVD_HOME="$avd_home" ANDROID_USER_HOME="$state/android-user" \
  "$EMULATOR_SDK/emulator/emulator" -avd "$name" -port "$port" \
  -no-window -no-audio -no-boot-anim -no-snapshot -wipe-data -gpu swiftshader_indirect \
  >"$log" 2>&1 </dev/null &
pid=$!

booted=""
for _ in $(seq 300); do
  if ! kill -0 "$pid" 2>/dev/null; then
    tail -n 20 "$log" >&2
    echo "The baseline emulator exited. Its log is $log." >&2
    exit 1
  fi
  if [ "$(adb -s "$serial" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; then
    booted=1
    break
  fi
  sleep 2
done
if [ -z "$booted" ]; then
  echo "The baseline emulator did not finish booting in 10 minutes. Its log is $log." >&2
  exit 1
fi
echo "The baseline emulator booted after ${SECONDS}s."

# Gradle's connected-device tasks only use the devices ANDROID_SERIAL names.
export ANDROID_SERIAL=$serial
abi=$(adb shell getprop ro.product.cpu.abi | tr -d '\r')
cd "$root"
gradle --console=plain :app:generateBaselineProfile -Pzulix.abi="$abi" \
  -Pandroid.testInstrumentationRunnerArguments.zulixServer="$server" \
  -Pandroid.testInstrumentationRunnerArguments.zulixEmail="$email" \
  -Pandroid.testInstrumentationRunnerArguments.zulixPassword="$password"
