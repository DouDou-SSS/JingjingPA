#!/bin/sh
# No device access. Uses local speech and a disposable temporary Harness profile.
set -eu
cd "$(dirname "$0")/.."
export PYTHONDONTWRITEBYTECODE=1
export PA_CHROMIUM="${PA_CHROMIUM:-/Applications/Google Chrome.app/Contents/MacOS/Google Chrome}"
python3 -B -m unittest discover -s tests -v
python3 -B -m unittest discover -s android -v
node tests/whale-state.mjs
node android/mascot/whale/test.cjs
node android/mascot/whale/editor/test.cjs android/assets/mascot
node android/mascot/test-particles.cjs
node android/clock-editor/test-clock.cjs
python3 -Bu tests/native.py
