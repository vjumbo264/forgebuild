#!/bin/bash
# Publishes the failing part of logs as annotations (readable through the REST API).
for f in "$@"; do
  [ -f "$f" ] || continue
  body=$({ grep -E 'EVTEST|^e: |error:|FAIL|Failure|Exception|What went wrong|wrong:|Caused by|Error' "$f" | head -40; echo ...; tail -25 "$f"; } | cut -c1-300 | sed 's/%/%25/g' | awk '{printf "%s%%0A",$0}')
  echo "::error title=$(basename "$f")::${body:0:60000}"
done
