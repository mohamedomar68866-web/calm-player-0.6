#!/usr/bin/env bash
# Prints small copies of the screenshots in $1 into the log, for whoever can read the log and not the attached files.
python3 -m pip install -q --break-system-packages pillow >/dev/null 2>&1
python3 - "$1" <<'P'
import base64, glob, io, os, sys
from PIL import Image
for f in sorted(glob.glob(sys.argv[1] + '/*.png')):
    try:
        i = Image.open(f).convert('RGB'); i.thumbnail((420, 900)); b = io.BytesIO(); i.save(b, 'JPEG', quality=60)
        print('SHOT', os.path.basename(f)[:-4], base64.b64encode(b.getvalue()).decode())
    except Exception as e: print('NOTE no picture', f, e)
P
