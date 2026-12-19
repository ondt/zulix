# Installs an APK for the phone's current user, restarts the app and follows its log.
# Usage: install-and-run <apk>. ANDROID_SERIAL picks the phone when several are attached.
set -euo pipefail

apk=$1
signer=fb6171fbddddd72943858301a833168fdca3ae2cc7e843fc66419ea91d66f63c

# The debug build is dev.ondt.zulix.debug, with the same activity class.
package=$(aapt2 dump badging "$apk" 2>/dev/null | sed -n "s/^package: name='\([^']*\)'.*/\1/p" || true)
if [ -z "$package" ]; then
  echo "$apk is not an APK." >&2
  exit 1
fi

if ! apksigner verify --print-certs "$apk" 2>/dev/null | grep -q "$signer"; then
  echo "$apk is not signed with keystore/debug.keystore from this checkout, so it can't install over the app" >&2
  echo "on the phone. Build it from this checkout." >&2
  exit 1
fi

# Without --user, adb installs for every user on the phone, work profiles included.
# A copy left in one of those keeps its signature after the main profile uninstalls the app.
if ! output=$(adb install -r --user current "$apk" 2>&1); then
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
adb shell am start --user current -n "$package/dev.ondt.zulix.MainActivity" >/dev/null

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
