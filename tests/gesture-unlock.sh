#!/system/bin/sh
# Android 14 emulator, Swipe lock screen, Metro edge gestures enabled.
# Run with: adb -s emulator-5554 shell sh < tests/gesture-unlock.sh
set -eu

edges() {
    dumpsys window windows | sed -n 's/^ *Window #[0-9]* Window{.* MetroEdge-\([A-Z]*\)}:.*/\1/p' | sort | xargs
}

check_edges() {
    actual=$(edges)
    if [ "$actual" != "$1" ]; then
        echo "FAIL $2: expected [$1], got [$actual]" >&2
        exit 1
    fi
}

[ "$(getprop ro.kernel.qemu)" = 1 ] || { echo "Requires an emulator"; exit 1; }
dumpsys window policy | grep -q '^ *secure=false$' || { echo "Requires Swipe lock"; exit 1; }
ready="BOTTOM LEFT RIGHT"
check_edges "$ready" "before locking"
# Keep HomeActivity in the background so a resume cannot mask missed USER_PRESENT.
am start -W -a android.settings.SETTINGS >/dev/null
input keyevent KEYCODE_SLEEP
sleep 1.5
input keyevent KEYCODE_WAKEUP
sleep 5
dumpsys window policy | grep -q '^ *showing=true$' || { echo "Expected lock screen"; exit 1; }
check_edges "" "while locked"
wm dismiss-keyguard
sleep 2
dumpsys window policy | grep -q '^ *showing=false$' || { echo "Still locked"; exit 1; }
dumpsys window | grep 'mCurrentFocus=.*com.android.settings/' >/dev/null || { echo "Expected Settings"; exit 1; }
check_edges "$ready" "after unlocking into Settings"
echo "PASS: no locked overlays, all three gestures restored after unlock"
