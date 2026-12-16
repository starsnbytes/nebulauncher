#!/usr/bin/env bash
# Renders art/icons/*.svg to the 256px PNGs the launcher installs into the guest
# (the drawer only loads PNG icons), and the agent logos and Files' and the editor's icons again as
# resources (and Voice's): their activities' icons, which Recents shows. Needs rsvg-convert, from librsvg.
set -euo pipefail
cd "$(dirname "$0")/.."
out=app/src/main/assets/icons
mkdir -p "$out"
for svg in art/icons/*.svg; do
    rsvg-convert -w 256 -h 256 "$svg" -o "$out/$(basename "$svg" .svg).png"
done
res=app/src/main/res/drawable-nodpi
mkdir -p "$res"
for svg in art/icons/agent-*.svg art/icons/files.svg art/icons/editor.svg art/icons/voice.svg; do
    name=$(basename "$svg" .svg)
    rsvg-convert -w 192 -h 192 "$svg" -o "$res/${name//-/_}.png"
done
