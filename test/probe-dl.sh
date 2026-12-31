start_app; sleep 6
opent(){ adb shell "am start -W -n $ACT -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT $1" >/dev/null; sleep 16; shot $2; texts $2; }
opent https://soundcloud.com/nasa/houston-we-have-a-podcast-chapea-2-back-on-earth 20-open
XY=$(dump | python3 -c 'import re,sys
for m in re.finditer(r"<node [^>]*>",sys.stdin.read()):
    n=m[0]
    if re.search(r"(text|content-desc)=.Download",n):
        b=list(map(int,re.findall(r"\d+",re.search(r"bounds=\"([^\"]*)",n)[1]))); print((b[0]+b[2])//2,(b[1]+b[3])//2); break'); log "download at: $XY"
[ -n "$XY" ] && adb shell input tap $XY; sleep 25; shot 21-tapped; texts tapped
log "files: $(adb shell ls -lR /sdcard/Download | tr '\n' ' ')"
opent https://soundcloud.com/coldplay/how-you-see-the-world-no-2-1 22-closed
adb logcat -d > $OUT/logcat.txt
grep -iE 'calm|GeckoConsole|console\.|JavaScript|uncaught' $OUT/logcat.txt | grep -viE 'gralloc|EGL|AccessibilityNode|Avrcp|InterruptionState|MediaTimeout|NotifEntry|PLAY_PROGRESS|AudioContext' | tail -500 | cut -c1-700
