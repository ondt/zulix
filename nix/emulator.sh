# Starts the Zulix emulator unless it already runs, then installs the debug app on it and follows its log.
# Usage: emulator [emulator options]. The options only apply when this starts the emulator.
# Expects ANDROID_HOME to hold the emulator and SYSTEM_IMAGE to name its system image package.
set -euo pipefail

name=zulix
# Away from 5554, where other emulators start.
port=5582
serial=emulator-$port
state=${XDG_STATE_HOME:-$HOME/.local/state}/zulix/emulator
log=$state/emulator.log
export ANDROID_AVD_HOME=$state/avd ANDROID_USER_HOME=$state/android-user

running() {
  [ "$(adb -s "$serial" emu avd name 2>/dev/null | head -n 1 | tr -d '\r')" = "$name" ]
}

if ! running; then
  if [ ! -w /dev/kvm ]; then
    echo "The emulator needs KVM, and /dev/kvm is missing or not writable for $(id -un)." >&2
    exit 1
  fi

  if [ ! -f "$ANDROID_AVD_HOME/$name.ini" ]; then
    mkdir -p "$ANDROID_AVD_HOME" "$ANDROID_USER_HOME"
    echo no | avdmanager --silent create avd --name "$name" --package "$SYSTEM_IMAGE" --device pixel_7
    # Lets the host keyboard type into the emulator.
    echo hw.keyboard=yes >>"$ANDROID_AVD_HOME/$name.avd/config.ini"
  fi

  # The emulator's own Vulkan loader doesn't look in NixOS's driver directory, so list the drivers.
  icds=(/run/opengl-driver/share/vulkan/icd.d/*.json)
  if [ -z "${VK_DRIVER_FILES:-}" ] && [ -e "${icds[0]}" ]; then
    VK_DRIVER_FILES=$(
      IFS=:
      echo "${icds[*]}"
    )
    export VK_DRIVER_FILES
  fi
  if vulkaninfo --summary 2>/dev/null | grep -qE 'PHYSICAL_DEVICE_TYPE_(DISCRETE|INTEGRATED)_GPU'; then
    # Renders on the GPU without a display: -gpu host would need GLX, but with ANDROID_EGL_ON_EGL
    # the emulator's host side uses its bundled ANGLE as EGL instead, and ANGLE draws through Vulkan.
    export ANDROID_EGL_ON_EGL=1
    gpu=(-gpu host)
  else
    # SwiftShader renders on the CPU, so it needs no GPU drivers.
    gpu=(-gpu swiftshader_indirect)
  fi
  # Pass -gpu to choose another renderer.
  for arg in "$@"; do
    if [ "$arg" = -gpu ]; then gpu=(); fi
  done

  echo "Starting the emulator. Its log is $log."
  # Its own session, so Ctrl-C on the app log below leaves it running.
  setsid emulator -avd "$name" -port "$port" "${gpu[@]}" "$@" >"$log" 2>&1 </dev/null &
  pid=$!

  booted=""
  for _ in $(seq 300); do
    if ! kill -0 "$pid" 2>/dev/null; then
      tail -n 20 "$log" >&2
      echo "The emulator exited. Its log is $log." >&2
      exit 1
    fi
    if [ "$(adb -s "$serial" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; then
      booted=1
      break
    fi
    sleep 2
  done
  if [ -z "$booted" ]; then
    echo "The emulator did not finish booting in 10 minutes. Its log is $log." >&2
    exit 1
  fi
fi

echo "Stop the emulator with: adb -s $serial emu kill"
ANDROID_SERIAL=$serial exec zulix-debug
