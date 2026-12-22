#!/bin/bash
# Creates a virtual phone with the size of a Galaxy S25 Ultra and waits until it has started.
# usage: ci/start_phone.sh <system image name, e.g. android-36>
set -e
export ANDROID_AVD_HOME="${ANDROID_AVD_HOME:-$HOME/avd}"
mkdir -p "$ANDROID_AVD_HOME"
SM="$ANDROID_HOME/cmdline-tools/latest/bin"
IMAGE="system-images;$1;google_apis;x86_64"

yes | "$SM/sdkmanager" --licenses > /dev/null 2>&1 || true
"$SM/sdkmanager" "emulator" "platform-tools" "platforms;android-36" "build-tools;36.0.0" "$IMAGE" > /tmp/sdk.log 2>&1 \
  || { tail -c 2000 /tmp/sdk.log | tr '\r' '\n'; exit 1; }
echo no | "$SM/avdmanager" create avd --force --name phone --package "$IMAGE" --device pixel_7 > /tmp/avd.log 2>&1 \
  || { cat /tmp/avd.log; exit 1; }

CONFIG="$ANDROID_AVD_HOME/phone.avd/config.ini"
sed -i '/^hw.lcd\.\(width\|height\|density\)/d;/^hw.ramSize/d;/^disk.dataPartition.size/d;/^hw.keyboard/d' "$CONFIG"
printf 'hw.lcd.width=1080\nhw.lcd.height=2340\nhw.lcd.density=420\nhw.ramSize=4096\ndisk.dataPartition.size=6G\nhw.keyboard=yes\n' >> "$CONFIG"

nohup "$ANDROID_HOME/emulator/emulator" -avd phone -no-window -no-audio -no-snapshot -no-boot-anim \
  -gpu swiftshader_indirect -accel on > /tmp/emulator.log 2>&1 &

timeout 600 adb wait-for-device
for _ in $(seq 1 200); do
  [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break
  sleep 3
done
adb shell getprop ro.build.fingerprint
sleep 15
