#!/usr/bin/env bash
# Lists the Omarchy files the launcher downloads (configs, theme templates, bash setup), with their sizes
# (omarchy-files.txt), so it fetches those alone instead of the whole repo, and refreshes the default preset's
# colors (Omarchy's Tokyo Night) and wallpaper (liftoff, from omarchy-themes-backgrounds).
# Uses the commit the app pins (OmarchyRelease.RELEASE) and BACKGROUNDS_REF below.
set -euo pipefail
cd "$(dirname "$0")/.."
release=app/src/main/kotlin/dev/nebulauncher/preset/OmarchyRelease.kt
ref=$(sed -n 's/.*const val RELEASE = "\([0-9a-f]*\)".*/\1/p' "$release")
bgref=9296ce85bd77913e15ec20176d72e6d57d698295
[ -n "$ref" ] || { echo "RELEASE not found in $release" >&2; exit 1; }
preset=app/src/main/assets/presets/default
files=app/src/main/assets/omarchy-files.txt
templates="foot.ini btop.theme claude.json pi.json"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir "$tmp/omarchy" "$tmp/backgrounds"
curl -fsSL "https://codeload.github.com/omacom/omarchy/tar.gz/$ref" | tar xz -C "$tmp/omarchy" --strip-components=1
curl -fsSL "https://codeload.github.com/omacom/omarchy-themes-backgrounds/tar.gz/$bgref" | tar xz -C "$tmp/backgrounds" --strip-components=1
{
  echo "# The files the launcher downloads from Omarchy, by scripts/fetch-preset-colors.sh: size and path."
  echo "ref $ref"
  (cd "$tmp/omarchy" && find $(printf 'default/themed/%s.tpl ' $templates) default/bash config/btop config/starship.toml \
    config/tmux etc/fastfetch icon.txt -type f | while IFS= read -r f; do echo "$(wc -c < "$f" | tr -d ' ') $f"; done) | LC_ALL=C sort -k2
} > "$files"
mkdir -p "$preset/backgrounds"
cp "$tmp/omarchy/themes/tokyo-night/colors.toml" "$preset/colors.toml"
cp "$tmp/backgrounds/tokyo-night/0-liftoff.webp" "$preset/backgrounds/1-liftoff.webp"
echo "$(($(wc -l < "$files") - 2)) files to download"
