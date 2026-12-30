#!/usr/bin/env bash
# Screenshots of index.html: 4 phones per row at 1720 px. Usage: bash capturar.sh
cd "$(dirname "$0")"; U="file:///$(cygpath -m "$PWD")/index.html"
for t in light dark; do
  "/c/Program Files/Google/Chrome/Application/chrome.exe" --headless=new --user-data-dir="$(cygpath -m "${TMPDIR:-/tmp}")/shot-$t" --hide-scrollbars --allow-file-access-from-files --virtual-time-budget=2000 --window-size=1760,3680 --screenshot="$(cygpath -m "$PWD")/capturas/todo-$t.png" "$U?theme=$t" 2>/dev/null &
done; wait
