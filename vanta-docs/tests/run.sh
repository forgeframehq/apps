#!/bin/bash
# Draws a made-up document of every supported kind in headless Chrome and checks the result.
# Needs: node with playwright, Google Chrome at /usr/bin/google-chrome, and the Python packages in make_samples.py.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
[ -f "$here/../app/app/src/main/assets/www/lib/pdf.min.js" ] || "$here/../tools/fetch-libs.sh"
samples="${1:-/tmp/vanta-docs-samples}"
python3 "$here/make_samples.py" "$samples"
mkdir -p "$samples/shots"
NODE_PATH="$(npm root -g)" node "$here/run.js" "$samples" "$samples/shots"
