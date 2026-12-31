start_app; sleep 6
opent(){ adb shell "am start -W -n $ACT -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT '$1'" >/dev/null; sleep 16; shot $2; }
opent https://w.soundcloud.com/player/?url=https%3A//api.soundcloud.com/tracks/2453403378 22-second
adb shell input tap 296 145; sleep 2; shot 23-saving; sleep 14; shot 24-saved; log "heard: $(state | grep -o '"t.\{0,3\}:[0-9]*' | tail -3 | tr '\n' ' ')"
log "files: $(adb shell ls -lR /sdcard/Download | tr '\n' ' ')"
log "media after: $(adb shell dumpsys media_session | grep -A14 calm-soundcloud | grep -o "state=PlaybackState {state=[A-Z0-9_()]*" | head -1)"
adb shell input tap 27 138; sleep 6; adb shell input tap 296 145; sleep 12; shot 26-paused-then-download
log "files 2: $(adb shell ls -lR /sdcard/Download | tr '\n' ' ')"; log "media paused: $(adb shell dumpsys media_session | grep -A14 calm-soundcloud | grep -o "state=PlaybackState {state=[A-Z0-9_()]*" | head -1)"
adb logcat -d > $OUT/logcat.txt
grep -iE 'calm|GeckoConsole|console\.|JavaScript|uncaught' $OUT/logcat.txt | grep -viE 'gralloc|EGL|AccessibilityNode|Avrcp|InterruptionState|MediaTimeout|NotifEntry|PLAY_PROGRESS|AudioContext' | tail -500 | cut -c1-700
