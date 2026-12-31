#!/usr/bin/env bash
# For the test build only: the online site's page is answered with this commit's index.html, so what is tested is what is
# about to be published. Run before building the test version; it changes files that are never committed.
set -eu
D=android/app/src/main/assets/calmext
cp index.html $D/test-index.html
python3 - "$D" <<'P'
import json, sys
d = sys.argv[1]; m = json.load(open(d + '/manifest.json')); m['permissions'].append('https://mohamedomar68866-web.github.io/*'); json.dump(m, open(d + '/manifest.json', 'w'))
open(d + '/bg.js', 'a').write("""
browser.webRequest.onBeforeRequest.addListener((d) => {
  if (/\\/sw\\.js/.test(d.url)) return { cancel: true };
  if (d.type !== 'main_frame') return {};
  const f = browser.webRequest.filterResponseData(d.requestId);
  f.onstop = async () => { f.write(await (await fetch(browser.runtime.getURL('test-index.html'))).arrayBuffer()); f.close(); };
  return {};
}, { urls: ['https://mohamedomar68866-web.github.io/calm-player-0.6/*'] }, ['blocking']);
""")
P
