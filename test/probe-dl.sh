start_app; sleep 6
opent(){ adb shell "am start -W -n $ACT -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT '$1'" >/dev/null; sleep 16; shot $2; }
opent https://soundcloud.com/nasa/houston-we-have-a-podcast-chapea-2-back-on-earth 20-open
adb shell input tap 296 145; sleep 14; shot 21-tapped; texts tapped; check "asks for the sign-in" 'wait_text secure.soundcloud.com'
tap_text 'إلغاء'; sleep 3
opent https://w.soundcloud.com/player/?url=https%3A//api.soundcloud.com/tracks/2453403378 22-second
adb shell input tap 296 145; sleep 2; shot 23-saving; sleep 6; shot 24-saved
log "files: $(adb shell ls -lR /sdcard/Download | tr '\n' ' ')"
adb logcat -d > $OUT/logcat.txt
grep -iE 'calm|GeckoConsole|console\.|JavaScript|uncaught' $OUT/logcat.txt | grep -viE 'gralloc|EGL|AccessibilityNode|Avrcp|InterruptionState|MediaTimeout|NotifEntry|PLAY_PROGRESS|AudioContext' | tail -500 | cut -c1-700
