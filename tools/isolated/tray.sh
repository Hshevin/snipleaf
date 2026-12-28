#!/bin/sh
set -eu
exec >/host/evidence/tray.log 2>&1
. /host/environment.sh
update-mime-database /usr/share/mime >/host/evidence/mime.log 2>&1
cp /host/pinleaf.kexe .
chmod +x pinleaf.kexe
gcc -O2 /host/tray.c -o tray $(pkg-config --cflags --libs gtk+-3.0 x11)
./tray &
window 'Guest tray'
tray=$target
./pinleaf.kexe >/host/evidence/gtk-tray-runtime.log 2>&1 &
pid=$!
sleep 1
shot tray-first
keys Escape
xdotool mousemove --window "$tray" 18 18 click 1
window 'Pinleaf .*截图'
drag 255 159 912 510
shot tray-screen
keys Escape
xclip -selection clipboard -t image/png -i </host/card.png
xdotool mousemove --window "$tray" 18 18 click 2
window 'Pinleaf .*贴图'
shot tray-clipboard
keys shift+Escape
xdotool mousemove --window "$tray" 18 18 click 3
sleep .3
shot tray-menu
keys Home Down Down Right
shot tray-pairs
keys Home Down Return
cat "$XDG_CONFIG_HOME/io.github.hshevin.pinleaf/preferences.ini"
grep -q 'profile=1' "$XDG_CONFIG_HOME/io.github.hshevin.pinleaf/preferences.ini"
keys ctrl+alt+a
sleep .4
if xdotool search --onlyvisible --name 'Pinleaf .*截图'; then exit 8; fi
keys ctrl+shift+a
window 'Pinleaf .*截图'
keys Escape
xdotool mousemove --window "$tray" 18 18 click 3
sleep .3
shot tray-rebound
keys End Up Up Right
shot tray-options
keys Home Return
config="$XDG_CONFIG_HOME/io.github.hshevin.pinleaf/desktop-v2"
grep -q '^0 1 false false$' "$config"
xdotool mousemove --window "$tray" 18 18 click 3
sleep .3
keys End Up Up Right Home Down Right
shot tray-replay-settings
keys Home Down Down Return
grep -q '^5 1 false false$' "$config"
xdotool mousemove --window "$tray" 18 18 click 3
sleep .3
keys End Return
sleep .35
if kill -0 "$pid" 2>/dev/null; then echo "still running"; exit 7; fi
wait "$pid"
echo "PASS tray"
