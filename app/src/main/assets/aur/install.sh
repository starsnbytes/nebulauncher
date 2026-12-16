#!/bin/sh
set -e
pkg="$1"
case "$pkg" in
    '' | -* | *[!a-z0-9@._+-]*) echo "invalid package name: $pkg" >&2; exit 2 ;;
esac

pacman -Syu --noconfirm --needed base-devel git

yay -S --noconfirm --needed --answerdiff None --answerclean None --answeredit None --removemake --cleanafter "aur/$pkg"

rm -rf /var/cache/pacman/pkg/* /home/builder/.cache/yay
