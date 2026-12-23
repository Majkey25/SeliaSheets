#!/bin/sh
# Android 10 images can start the app runtime before the emulator sets its heap size.
# Every app then gets a 16 MB heap. Restarting the runtime applies the size that is now set.
set -eu

# The connection can still drop right after the first boot.
attempt=1
until adb root; do
  [ "$attempt" -lt 10 ] || exit 1
  attempt=$((attempt + 1))
  sleep 2
done
adb wait-for-device
adb shell 'setprop sys.boot_completed 0; stop; start'
adb shell 'until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 1; done'
adb shell input keyevent 82
