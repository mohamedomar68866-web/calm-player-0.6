start_app; sleep 6
media(){ adb shell dumpsys media_session | grep -A14 calm-soundcloud | grep -o 'state=PlaybackState {state=[A-Z0-9_()]*' | head -1; }
opent(){ adb shell "am start -W -n $ACT -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT '$1'" >/dev/null; sleep 16; shot $2; }
opent https://w.soundcloud.com/player/?url=https%3A//api.soundcloud.com/tracks/2453403378 22-second; sleep 20; log "after 36 s without a tap: $(media)"
adb shell input tap 296 145; sleep 14; shot 24-saved; log "after the download: $(media)"
log "files: $(adb shell ls -lR /sdcard/Download | tr '\n' ' ')"
adb logcat -d > $OUT/logcat.txt
grep -iE 'calm|GeckoConsole|console\.|JavaScript|uncaught' $OUT/logcat.txt | grep -viE 'gralloc|EGL|AccessibilityNode|Avrcp|InterruptionState|MediaTimeout|NotifEntry|PLAY_PROGRESS|NOPE' | tail -500 | cut -c1-700
