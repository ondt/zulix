# Starts the Zulix emulator unless it already runs, then installs the debug app on it and follows its log.
# Usage: emulator [emulator options]. The options only apply when this starts the emulator.
# Expects ANDROID_HOME to hold the emulator, SYSTEM_IMAGE to name its system image package and
# GLVND_LIB to hold libGL.so.1.
set -euo pipefail

name=zulix
# Away from 5554, where other emulators start.
port=5582
serial=emulator-$port
state=${XDG_STATE_HOME:-$HOME/.local/state}/zulix/emulator
log=$state/emulator.log
# It could name another SDK than ANDROID_HOME.
unset ANDROID_SDK_ROOT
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
  # Without an X display, the emulator runs without a window. Its Qt only speaks X, so a Wayland
  # desktop needs Xwayland. Pass -no-window to run without one anyway.
  window=""
  if [ -n "${DISPLAY:-}" ]; then window=1; fi
  gpu_given=""
  no_window_given=""
  for arg in "$@"; do
    case $arg in
      -no-window) no_window_given=1 window="" ;;
      -gpu) gpu_given=1 ;;
    esac
  done
  opts=()
  if [ -z "$window" ] && [ -z "$no_window_given" ]; then
    if [ -n "${WAYLAND_DISPLAY:-}" ]; then
      echo "No X display (the emulator's window needs Xwayland), so the emulator runs without a window." >&2
    fi
    opts+=(-no-window)
  fi
  # Only for the emulator, not for zulix-debug below.
  envs=()

  if vulkaninfo --summary 2>/dev/null | grep -qE 'PHYSICAL_DEVICE_TYPE_(DISCRETE|INTEGRATED)_GPU'; then
    if [ -n "$window" ]; then
      # -gpu host draws through GLX, which loads libGL.so.1. NixOS has none in the library path, so
      # add libglvnd's, which finds the drivers in /run/opengl-driver.
      envs+=("LD_LIBRARY_PATH=$GLVND_LIB${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}")
    else
      # GLX needs a display. With ANDROID_EGL_ON_EGL the emulator's host side uses its bundled ANGLE
      # as EGL instead, and ANGLE draws through Vulkan. It breaks drawing into a window, though.
      envs+=(ANDROID_EGL_ON_EGL=1)
    fi
    gpu=host
  else
    # SwiftShader renders on the CPU, so it needs no GPU drivers.
    gpu=swiftshader_indirect
  fi
  # Pass -gpu to choose another renderer.
  if [ -z "$gpu_given" ]; then opts+=(-gpu "$gpu"); fi

  echo "Starting the emulator. Its log is $log."
  # Its own session, so Ctrl-C on the app log below leaves it running.
  setsid env "${envs[@]}" emulator -avd "$name" -port "$port" "${opts[@]}" "$@" >"$log" 2>&1 </dev/null &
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
