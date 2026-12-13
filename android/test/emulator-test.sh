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
dump(){ adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb exec-out cat /sdcard/ui.xml 2>/dev/null; }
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

state > $OUT/page-state.json
adb logcat -d > $OUT/logcat.txt
echo "[app state]"; cat $OUT/page-state.json; echo
echo "[log lines from the app and its pages]"
grep -iE 'calm|GeckoConsole|console\.|JavaScript|uncaught' $OUT/logcat.txt | grep -viE 'gralloc|EGL' | tail -60
log "failures: $FAILS"
exit $FAILS
