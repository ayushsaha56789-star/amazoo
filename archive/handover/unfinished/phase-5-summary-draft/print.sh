#!/bin/bash
# bash print.sh <folder name>
# Puts the Phase 5 Summary together in p5/<folder name>/: the page with its emoji drawn as pictures, the pictures, and
# the printed PDF, then scans the PDF (it must show 0 Type3, 0 Shading, 0 Pattern) and draws every page with pdf.js.
# Start it only with more than 2.3 GB free and no browser tests running.
set -e
S=/c/Users/vidhi/AppData/Local/Temp/claude/ce7e7168e461f259/68b50b91-efae-43e4-9281-2f85386d42b1/scratchpad
P=$S/p5
OUT=$P/$1
W() { cygpath -w "$1"; }
[ -n "$1" ] || { echo "give a folder name"; exit 1; }
[ ! -e "$OUT" ] || { echo "$OUT is there already: give a new folder name"; exit 1; }
mkdir -p "$OUT/src" "$OUT/pages"
cat "$P/head.html" "$P/body.html" > "$OUT/src/phase-5-summary.html"
cp -r "$P/phase-5-pictures" "$OUT/"
node "$S/tools/emoji-pics.mjs" "$(W $S/hand/fe)" "$(W $OUT/src/phase-5-summary.html)" "$(W $OUT)"
"/c/Program Files/Google/Chrome/Application/chrome.exe" --headless=new --disable-gpu --no-pdf-header-footer \
  --user-data-dir="$(W $S/chrome)" --print-to-pdf="$(W $OUT/phase-5-summary.pdf)" \
  "file:///$(cygpath -m $OUT/phase-5-summary.html)" 2>/dev/null
python -E -P "$S/tools/pdfscan.py" "$(W $OUT/phase-5-summary.pdf)"
cd "$S" && node tools/pdfjs-test.mjs "$(W $S/hand/fe)" "$(W /c/Users/vidhi/.vscode/extensions/tomoki1207.pdf-1.2.2/lib)" \
  "$(W $OUT/phase-5-summary.pdf)" "$(W $OUT/pages)" webview
ls "$OUT/pages"
node "$S/tools/pdftext.cjs" "$(W /c/Users/vidhi/.vscode/extensions/tomoki1207.pdf-1.2.2/lib)" "$(W $OUT/phase-5-summary.pdf)" "$(W $OUT/text.txt)"
python -E -P "$S/tools/privacy.py" "$(W $OUT/text.txt)" "$(W $OUT/phase-5-summary.html)"
