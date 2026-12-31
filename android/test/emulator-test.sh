#!/usr/bin/env bash
# Runs the test build on an Android emulator: offline mode with no network, and data kept across mode switches.
# Used by .github/workflows/android-test.yml. Screenshots and results go to ./out.
set -u
PKG=io.github.mohamedomar68866.calmplayer.debug
ACT=$PKG/io.github.calmplayer.MainActivity
APK=${1:-android/app/build/outputs/apk/debug/app-debug.apk}
OUT=out; mkdir -p $OUT
FAILS=0
log(){ echo "$*" | tee -a $OUT/results.txt; }
check(){ if eval "$2"; then log "PASS $1"; else log "FAIL $1"; FAILS=$((FAILS+1)); fi; }
shot(){ adb exec-out screencap -p > "$OUT/$1.png"; }
state(){ adb exec-out run-as $PKG cat files/page-state.json 2>/dev/null; }
state_at(){ state | python3 -c 'import json,sys
try: print(json.load(sys.stdin)["at"])
except Exception: print(0)'; }
# (a busy screen can make a dump fail, and then the file still holds the screen before it: so it's removed first)
dump(){ local i; for i in 1 2 3 4; do adb shell "rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml" >/dev/null 2>&1; adb exec-out "cat /sdcard/ui.xml 2>/dev/null" | grep '<node' && return; done; }
# taps the middle of the first thing on screen whose text has $1
tap_text(){
  local xy
  xy=$(dump | python3 -c '
import re,sys
want=sys.argv[1]; x=sys.stdin.read()
for m in re.finditer(r"<node [^>]*>", x):
    n=m.group(0)
    t=re.search(r"text=\"([^\"]*)\"",n); d=re.search(r"content-desc=\"([^\"]*)\"",n)
    if want in ((t.group(1) if t else "")+" "+(d.group(1) if d else "")):
        b=list(map(int,re.findall(r"\d+",re.search(r"bounds=\"([^\"]*)\"",n).group(1))))
        print((b[0]+b[2])//2,(b[1]+b[3])//2); break
' "$1")
  [ -n "$xy" ] || return 1
  adb shell input tap $xy; return 0
}
net(){ # on|off
  if [ "$1" = off ]; then adb shell cmd connectivity airplane-mode enable; adb shell svc wifi disable; adb shell svc data disable
  else adb shell cmd connectivity airplane-mode disable; adb shell svc wifi enable; adb shell svc data enable; fi
  sleep 6
}
# (ping can't be used: the test machines block it)
online(){ ! adb shell dumpsys connectivity | grep -m1 'Active default network' | grep -q none; }
# what the screen says, for the log
texts(){ echo "[screen $1]"; dump | grep -o 'text="[^"]*"' | grep -v 'text=""' | head -40; }
# waits until the page saved to the app after mark $1 (so the page ran and talked to the app)
wait_saved(){ local i; for i in $(seq 1 60); do [ "$(state_at)" -gt "$1" ] && return 0; sleep 2; done; return 1; }
start_app(){ adb shell am force-stop $PKG; adb shell am start -W -n $ACT >/dev/null; local i; for i in $(seq 1 45); do dump | grep -q 'أوفلاين' && return 0; sleep 2; done; return 1; }

adb install -r -g "$APK" || { log "FAIL install"; exit 1; }
log "versionCode: $(adb shell dumpsys package $PKG | grep -o 'versionCode=[0-9]*' | head -1)"

# what the app already holds before the first open: a note on a video (stands for the user's data)
SEED='{"at":1000,"data":{"calm-notes":"{\"seedvid0001\":\"SEEDNOTE-123\"}"}}'
adb shell "run-as $PKG sh -c 'mkdir -p files && echo $(printf %s "$SEED" | base64 -w0) | base64 -d > files/page-state.json'"
check "test data placed in the app" '[ "$(state_at)" = 1000 ]'

echo "--- 1: no network, open offline"
net off
check "network is really off" '! online'
check "start screen shows" 'start_app'
shot 01-start-screen
tap_text 'أوفلاين'
check "offline page opened and talked to the app with no network" 'wait_saved 1000'
sleep 4; shot 02-offline-no-network; texts offline
check "the app still has the saved note" 'state | grep -q SEEDNOTE-123'
A1=$(state_at)
dump > $OUT/02-screen.xml
check "the page shows the switch button" 'grep -q "افتح أونلاين" $OUT/02-screen.xml'

echo "--- 2: network back, switch to online from the button inside the page"
net on
check "network is on" 'online'
if tap_text 'افتح أونلاين'; then log "tapped the in-page button"; else
  log "in-page button not visible to the test tools; switching from the start screen instead"
  start_app; tap_text 'أونلاين'; fi
check "online page opened and saved to the app" 'wait_saved $A1'
sleep 6; shot 03-online; texts online
check "the note survived the switch to online" 'state | grep -q SEEDNOTE-123'
A2=$(state_at)

echo "--- 3: no network again, back to offline"
net off
start_app; tap_text 'أوفلاين'
check "offline again saved to the app" 'wait_saved $A2'
sleep 4; shot 04-offline-again; texts offline-again
check "the note survived switching back" 'state | grep -q SEEDNOTE-123'
dump > $OUT/04-screen.xml

echo "--- 4: online with no network opens the copy saved last time (the Dec 12 fix)"
start_app; tap_text 'أونلاين'
ok=1; for i in $(seq 1 30); do t=$(dump); echo "$t" | grep -q 'إنت في الوضع الأونلاين' && { ok=0; break; }; echo "$t" | grep -q 'اختار «أوفلاين»' && { ok=2; break; }; sleep 2; done
shot 05-online-no-network; texts online-no-network
check "online opens with no network from the saved copy" '[ $ok = 0 ]'

echo "--- 5: a saved channel, read from YouTube itself through the app's helper"
net on
adb shell am force-stop $PKG
CH='{"at":9000000000000,"data":{"calm-chan-v1":"{\"UCAuUUnT6oDeKwE6v1NGQxug\":{\"id\":\"UCAuUUnT6oDeKwE6v1NGQxug\",\"name\":\"TESTCHANNEL\",\"img\":\"\",\"up\":\"UUAuUUnT6oDeKwE6v1NGQxug\",\"added\":1}}","calm-notes":"{\"seedvid0001\":\"SEEDNOTE-123\"}"}}'
adb shell "run-as $PKG sh -c 'echo $(printf %s "$CH" | base64 -w0) | base64 -d > files/page-state.json'"
wait_text(){ local i; for i in $(seq 1 20); do dump | grep -q "$1" && return 0; sleep 2; done; return 1; }
start_app; tap_text 'أوفلاين'; wait_text 'قنوات محفوظة'; tap_text 'قنوات محفوظة'
check "the saved channel is listed" 'wait_text TESTCHANNEL'
sleep 6; shot 06-channels; texts channels
check "new videos counted through the helper" 'wait_text جديد'
tap_text 'TESTCHANNEL' || tap_text 'TED'
check "the channel shows YouTube's own tabs" 'wait_text "الصفحة الرئيسية"'
sleep 3; shot 07-channel; texts channel
check "and its videos with their views" 'wait_text "مشاهدة"'
# the search box: the page's text field (its hint isn't visible to the test tools)
XY=$(dump | python3 -c '
import re,sys
for m in re.finditer(r"<node [^>]*class=\"android.widget.EditText\"[^>]*>", sys.stdin.read()):
    b=list(map(int,re.findall(r"\d+",re.search(r"bounds=\"([^\"]*)\"",m.group(0)).group(1))))
    if b[3]>b[1]: print((b[0]+b[2])//2,(b[1]+b[3])//2); break
')
log "search box at: $XY"; [ -n "$XY" ] && adb shell input tap $XY; sleep 2; adb shell input text sleep; adb shell input keyevent 66
check "search inside the channel answers" 'wait_text "نتايج البحث"'
sleep 5; shot 08-channel-search; texts channel-search
check "with videos about it" 'wait_text "[Ss]leep.*مشاهدة"'

echo "--- 6: a video of the channel on the online page (only noted: YouTube may refuse to play on a test machine)"
start_app; tap_text 'أونلاين'; wait_text 'قنوات محفوظة'; tap_text 'قنوات محفوظة'; wait_text TED; sleep 4; tap_text TED; wait_text 'مشاهدة'; sleep 2
T1=$(dump | grep -o 'text="[0-9:]* [^"]*مشاهدة[^"]*"' | head -1 | cut -d'"' -f2); log "opening: $T1"; tap_text "$T1"
sleep 30; shot 09-video; texts video
log "NOTE watched: $(state | python3 -c 'import json,sys; h=json.loads(json.load(sys.stdin)["data"]["calm-player-history-v1"] or "{}"); print(json.dumps(list(h.values()),ensure_ascii=False)[:400])')"

echo "--- 7: SoundCloud, from its own site and in its own player"
adb shell am force-stop $PKG
SCS='{"at":9100000000000,"data":{"calm-sc-chan":"{\"s:112904040\":{\"id\":\"s:112904040\",\"name\":\"NASA\",\"img\":\"\",\"added\":1}}","calm-notes":"{\"seedvid0001\":\"SEEDNOTE-123\"}"}}'
adb shell "run-as $PKG sh -c 'echo $(printf %s "$SCS" | base64 -w0) | base64 -d > files/page-state.json'"
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null
heard(){ state | python3 -c 'import json,sys
try: h=json.loads(json.load(sys.stdin)["data"]["calm-player-history-v1"] or "{}")
except Exception: h={}
a=sorted((e for k,e in h.items() if k.startswith("v:s:")),key=lambda e:-e.get("updated",0))
print(int(a[0]["t"]) if a else 0)'; }
media(){ adb shell dumpsys media_session | grep -A14 calm-soundcloud | grep -o 'state=PlaybackState {state=[A-Z0-9_()]*' | head -1; }
start_app; tap_text 'أونلاين'; wait_text 'SoundCloud'; tap_text 'SoundCloud'
check "the SoundCloud tab lists the saved account" 'wait_text NASA'; sleep 2; shot 10-sc-tab
tap_text NASA; check "its tracks with their plays" 'wait_text استماع'; sleep 3; shot 11-sc-account; texts sc-account
T2=$(dump | grep -o 'text="[^"]*استماع[^"]*"' | head -1 | cut -d'"' -f2); log "opening: $T2"; tap_text "$T2"
sleep 25; shot 12-sc-playing; texts sc-playing
H1=$(heard); log "heard: $H1 s"; check "a track plays" '[ "$H1" -gt 3 ]'
tap_text 'التالي'; sleep 45; H0=$(heard); log "the next track, on screen: $H0 s"; shot 12b-sc-next; check "the next button plays on" '[ "$H0" -gt 3 ] && [ "$H0" != "$H1" ]'; H1=$H0
log "media: $(media)"; check "the phone knows it is playing" 'media | grep -qE "PLAYING|=3"'
adb shell input keyevent HOME; sleep 5; adb shell input keyevent 26; sleep 45
H2=$(heard); log "heard with the screen off: $H2 s"; check "it goes on with the screen off" '[ "$H2" -gt $((H1+20)) ]'
adb shell cmd media_session dispatch pause; sleep 6; log "media: $(media)"; check "the lock screen's pause works" 'media | grep -qE "PAUSED|=2"'
adb shell cmd media_session dispatch play; sleep 8; check "and its play" 'media | grep -qE "PLAYING|=3"'
adb shell cmd media_session dispatch next; sleep 45; H3=$(heard); log "after next: $H3 s, $(media)"; check "and its next track" '[ "$H3" -lt "$H2" ] && [ "$H3" -gt 3 ]'
adb shell input keyevent 224; adb shell wm dismiss-keyguard; sleep 2
adb shell cmd statusbar expand-notifications; sleep 3; shot 13-sc-notification; adb shell cmd statusbar collapse; sleep 1
adb shell am start -W -n $ACT >/dev/null; sleep 4; wait_text 'رجوع'; shot 13b-sc-return; tap_text 'رجوع' || { sleep 3; tap_text 'رجوع'; }; sleep 6; log "media after back: $(media)"; check "back stops it" '! media | grep -qE "PLAYING|=3"'; check "and returns to the account" 'wait_text "اللي ماخلصتوش"'
echo "--- 8: a Go+ track without a sign-in, and where the sign-in opens"
adb shell "am start -W -n $ACT -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT https://soundcloud.com/coldplay/how-you-see-the-world-no-2-1" >/dev/null
check "it says it is a preview" 'wait_text "30 ثانية"'; sleep 6; shot 14-sc-go; texts sc-go
# the button itself, not the note under the player that names it
button(){ dump | python3 -c 'import re,sys
m=re.search(r"text=.سجّل دخول SoundCloud. [^>]*bounds=.\[(\d+),(\d+)\]\[(\d+),(\d+)\]",sys.stdin.read())
print((int(m[1])+int(m[3]))//2,(int(m[2])+int(m[4]))//2) if m else None'; }
for i in 1 2 3 4 5; do BXY=$(button); [ -n "$BXY" ] && break; sleep 3; done; log "sign-in button at: $BXY"
check "the player has a sign-in button" '[ -n "$BXY" ]'; adb shell input tap $BXY
check "the sign-in opens in its own window, on SoundCloud's page" 'wait_text secure.soundcloud.com'; sleep 10; shot 15-sc-signin; texts sc-signin
tap_text 'إلغاء'; sleep 3; check "and closes" '! dump | grep -q secure.soundcloud.com'; shot 16-sc-back

echo "--- 9: a track shared to the app plays on by itself, and SoundCloud's own download button"
adb shell "am start -W -n $ACT -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT https://soundcloud.com/nasa/houston-we-have-a-podcast-chapea-2-back-on-earth" >/dev/null
sleep 45; shot 17-sc-shared; log "media after 45 s without a tap: $(media)"; check "a shared track plays on without a tap" 'media | grep -qE "PLAYING|=3"'
adb shell input tap 296 145; check "its download button asks for SoundCloud's sign-in first" 'wait_text secure.soundcloud.com'; sleep 4; shot 18-sc-download
tap_text 'إلغاء'

state > $OUT/page-state.json
adb logcat -d > $OUT/logcat.txt
echo "[app state]"; cat $OUT/page-state.json; echo
echo "[log lines from the app and its pages]"
grep -iE 'calm|GeckoConsole|console\.|JavaScript|uncaught' $OUT/logcat.txt | grep -viE 'gralloc|EGL|AccessibilityNode|Avrcp|InterruptionState|MediaTimeout|NotifEntry' | tail -120 | cut -c1-400
log "failures: $FAILS"
exit $FAILS
