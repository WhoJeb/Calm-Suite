#!/bin/zsh
# usage: render.sh file.html width height
CH=~/Library/Caches/ms-playwright/chromium_headless_shell-1255/chrome-headless-shell-mac-arm64/chrome-headless-shell
f=$1; out=${f%.html}.png
$CH --headless --disable-gpu --hide-scrollbars --force-device-scale-factor=2 --window-size=$2,$3 --virtual-time-budget=2000 --screenshot="$PWD/$out" "file://$PWD/$f" 2>/dev/null >/dev/null
echo "$out"
