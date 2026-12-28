#!/bin/sh
set -eu
exec >/host/evidence/app-linux.log 2>&1
. /host/environment.sh
cp /host/pinleaf.kexe /host/card.png .
chmod +x pinleaf.kexe
./screen show card.png &
window 'Pinleaf chart'
shot x11-card
echo 'private-guest' | xclip -selection clipboard
./pinleaf.kexe >/host/evidence/linux-runtime.log 2>&1 &
pid=$!
window '^Pinleaf$'
launcher=$target
shot launcher
ticks=$(awk '{ print $14 + $15 }' "/proc/$pid/stat")
sleep 2
after=$(awk '{ print $14 + $15 }' "/proc/$pid/stat")
echo "Idle for 2s, process used $((after - ticks)) CPU ticks"
keys ctrl+alt+a
window 'Pinleaf .*截图'
drag 256 102 1008 620
shot x11-region
keys a
drag 380 340 658 251
shot x11-arrow
keys p
window 'Pinleaf .*贴图 1'
pin=$target
xdotool getwindowgeometry "$pin"
test "$(xclip -selection clipboard -o)" = private-guest
drag 502 220 340 156
shot x11-pin
xdotool getwindowgeometry "$pin" | tee moved
grep -q "Position: 94,38 " moved
keys ctrl+c
xclip -selection clipboard -t image/png -o > /host/evidence/x11-export.png
keys equal equal Down Down
xdotool getwindowgeometry "$pin"
xprop -id "$pin" _NET_WM_WINDOW_OPACITY
shot x11-zoom
keys ctrl+alt+v
window 'Pinleaf .*贴图 2'
xdotool getwindowgeometry "$target"
shot x11-two
keys Escape
xdotool windowactivate --sync "$pin"
keys Escape
keys ctrl+alt+a
window 'Pinleaf .*截图'
drag 144 166 937 590
keys Escape
xclip -selection clipboard -t image/png -o >/host/evidence/x11-after-cancel.png
cmp /host/evidence/x11-after-cancel.png /host/evidence/x11-export.png
keys ctrl+alt+a
window 'Pinleaf .*截图'
drag 256 102 1008 620
keys Return
sleep .4
xclip -selection clipboard -t image/png -o >/host/evidence/x11-plain.png
. /host/edit.sh
exercise_editor x11
xdotool windowactivate --sync "$launcher"
keys alt+F4
wait "$pid"
echo "PASS X11"
