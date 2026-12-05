#!/bin/bash
# Downloads the open-source rendering libraries (exact versions) from npm into the app's assets.
# They are not kept in the repo. The build workflow and the browser test both run this first.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
out="$here/../app/app/src/main/assets/www/lib"
tmp="$(mktemp -d)"
rm -rf "$out" && mkdir -p "$out/cmaps" "$out/fonts"
cd "$tmp"
for p in pdfjs-dist@3.11.174 docx-preview@0.4.1 jszip@3.10.1 xlsx@0.18.5 marked@4.3.0 pptx-preview@1.0.7; do
  npm pack "$p" --silent >/dev/null
done
get() { tar xzf "$1" -O "package/$2" > "$out/$3"; }
get pdfjs-dist-3.11.174.tgz legacy/build/pdf.min.js pdf.min.js
get pdfjs-dist-3.11.174.tgz legacy/build/pdf.worker.min.js pdf.worker.min.js
tar xzf pdfjs-dist-3.11.174.tgz -C "$out/cmaps" --strip-components=2 --wildcards 'package/cmaps/*.bcmap'
tar xzf pdfjs-dist-3.11.174.tgz -C "$out/fonts" --strip-components=2 package/standard_fonts
get docx-preview-0.4.1.tgz dist/docx-preview.min.js docx-preview.min.js
get jszip-3.10.1.tgz dist/jszip.min.js jszip.min.js
get xlsx-0.18.5.tgz dist/xlsx.full.min.js xlsx.full.min.js
get marked-4.3.0.tgz lib/marked.umd.js marked.umd.js
get pptx-preview-1.0.7.tgz dist/pptx-preview.umd.js pptx-preview.umd.js
rm -rf "$tmp"
du -sh "$out"
