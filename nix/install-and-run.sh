# Installs an APK for the phone's current user, restarts the app and follows its log.
# Usage: install-and-run <apk>. ANDROID_SERIAL picks the phone when several are attached.
set -euo pipefail

apk=$1
signer=e7ae820100df595435a33b9a4292d2de8d33d10d92219119343f880440b47edb

# The debug build is dev.ondt.zulix.debug, with the same activity class. This one is always enabled,
# unlike the launcher's aliases of it, which are the app icons.
package=$(aapt2 dump badging "$apk" 2>/dev/null | sed -n "s/^package: name='\([^']*\)'.*/\1/p" || true)
if [ -z "$package" ]; then
  echo "$apk is not an APK." >&2
  exit 1
fi

if ! apksigner verify --print-certs "$apk" 2>/dev/null | grep -q "$signer"; then
  echo "$apk is not signed with the dev key (keystore/dev.keystore) from this checkout, so it can't install over the app" >&2
  echo "on the phone. Build it from this checkout." >&2
  exit 1
fi

# A release build goes in with its Baseline Profile as a .dm file, as Play delivers it, so Android
# compiles the profile while installing. Otherwise that waits until profileinstaller has handed it
# over at the first start and the phone has been idle for a while. Debuggable builds aren't compiled
# ahead of time anyway. Android 9 and later read .dm files.
files=("$apk")
if ! aapt2 dump badging "$apk" 2>/dev/null | grep -q '^application-debuggable'; then
  sdk=$(adb shell getprop ro.build.version.sdk 2>/dev/null | tr -d '\r' || true)
  format=""
  if [[ $sdk =~ ^[0-9]+$ ]]; then
    if [ "$sdk" -ge 31 ]; then format=v0_1_5_s; elif [ "$sdk" -ge 28 ]; then format=v0_1_0_p; fi
  fi
  if [ -n "$format" ]; then
    dm_dir=$(mktemp -d)
    # adb pairs the .dm file with the APK of the same name.
    dm=$dm_dir/$(basename "$apk" .apk).dm
    if profgen extractProfile --apk "$apk" --output-dex-metadata "$dm" --profile-format "$format" >/dev/null 2>&1; then
      files+=("$dm")
    else
      echo "Couldn't extract the Baseline Profile; Android compiles it later instead." >&2
    fi
  fi
fi
install=(install)
[ ${#files[@]} -gt 1 ] && install=(install-multiple)

# Without --user, adb installs for every user on the phone, work profiles included.
# A copy left in one of those keeps its signature after the main profile uninstalls the app.
output=$(adb "${install[@]}" -r --user current "${files[@]}" 2>&1) && installed=1 || installed=""
[ -z "${dm_dir:-}" ] || rm -rf "$dm_dir"
if [ -z "$installed" ]; then
  if grep -q INSTALL_FAILED_UPDATE_INCOMPATIBLE <<<"$output"; then
    users=$(adb shell pm list users 2>/dev/null | tr -d '\r' || true)
    found=""
    while read -r id; do
      name=$(sed -n "s/.*UserInfo{$id:\([^:]*\):.*/\1/p" <<<"$users" | sed 's/^ *//; s/ *$//')
      found+="    user $id${name:+ ($name)}"$'\n'
    done < <(adb shell dumpsys package "$package" 2>/dev/null | tr -d '\r' |
      sed -n 's/^ *User \([0-9][0-9]*\): .*installed=true.*/\1/p')
    {
      echo "Install refused: the phone already has $package signed with a different key."
      if [ -n "$found" ]; then
        echo "It is installed for:"
        printf '%s' "$found"
      else
        echo "It may be kept as uninstalled with its data, or sit in a profile adb can't see."
      fi
      echo "Remove it from every profile with:"
      echo "    adb uninstall $package"
      echo "This deletes the app's data in those profiles, the login included."
    } >&2
  else
    printf '%s\n' "$output" >&2
    echo "Installing $apk failed." >&2
  fi
  exit 1
fi
printf '%s\n' "$output"

adb shell am force-stop --user current "$package"
adb shell am start --user current -n "$package/dev.ondt.zulix.ZulixActivity" >/dev/null

# pidof would also match a copy running in another profile, so match the current user's uid prefix.
user=$(adb shell am get-current-user | tr -d '\r')
pid=""
for _ in $(seq 50); do
  # awk reads to the end: exiting early would kill tr with SIGPIPE, and pipefail would end the script.
  pid=$(adb shell ps -A -o PID=,USER=,NAME= | tr -d '\r' |
    awk -v name="$package" -v prefix="u${user}_" '!pid && $3 == name && index($2, prefix) == 1 { pid = $1 } END { print pid }')
  [ -n "$pid" ] && break
  sleep 0.1
done
if [ -z "$pid" ]; then
  echo "The app did not start." >&2
  exit 1
fi
exec adb logcat -v color --pid="$pid"
