#!/usr/bin/env bash
# Prints small copies of the screenshots in $1 into the log, for whoever can read the log and not the attached files.
for f in "$1"/*.png; do [ -f "$f" ] || continue; echo "SHOT $(basename "$f" .png) $(convert "$f" -resize 400x900 -quality 55 jpg:- | base64 -w0)"; done
