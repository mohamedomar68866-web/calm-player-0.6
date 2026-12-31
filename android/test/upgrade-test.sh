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

wait_text(){ local i; for i in $(seq 1 20); do dump | grep -q "$1" && return 0; sleep 2; done; return 1; }
adb install -r -g old.apk || exit 1
start_app; tap_text 'أونلاين'; check "the old app opens the new page" 'wait_text "قنوات محفوظة"'; sleep 6; shot 1-old
check "with no SoundCloud in it" '! dump | grep -q "text=\"SoundCloud\""'
adb install -r -g "$APK" || { log "FAIL install over the old one"; exit 1; }
start_app; tap_text 'أونلاين'; check "after the update SoundCloud shows" 'wait_text "text=\"SoundCloud\""'; shot 2-new
tap_text 'SoundCloud'; sleep 2
XY=$(dump | python3 -c '
import re,sys
a=[list(map(int,re.findall(r"\d+",re.search(r"bounds=\"([^\"]*)\"",m.group(0)).group(1)))) for m in re.finditer(r"<node [^>]*class=\"android.widget.EditText\"[^>]*>", sys.stdin.read())]
a=[b for b in a if b[3]>b[1]]
if a: b=a[-1]; print((b[0]+b[2])//2,(b[1]+b[3])//2)
')
adb shell input tap $XY; sleep 2; adb shell input text nasa; adb shell input keyevent 66
check "and an account is added by its name, through the updated helper" 'wait_text "اتحفظ"'; sleep 3; shot 3-added; texts added
log "failures: $FAILS"; exit $FAILS
