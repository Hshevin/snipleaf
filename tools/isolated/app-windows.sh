#!/bin/sh
set -eu
exec >/host/evidence/app-windows.log 2>&1
. /host/environment.sh
. /host/wine.sh
cp /host/pinleaf.exe /host/card.png .
./screen show card.png &
window 'Pinleaf chart'
shot wine-card
echo private-guest | xclip -selection clipboard
wine ./pinleaf.exe --capture >/host/evidence/win-runtime.log 2>&1 &
pid=$!
window 'Pinleaf .*截图'
drag 256 102 1008 620
shot wine-select
keys a
drag 380 340 658 251
shot wine-arrow
keys p
window 'Pinleaf .*贴图 1'
pin=$target
xdotool getwindowgeometry "$pin"
test "$(xclip -selection clipboard -o)" = private-guest
drag 502 220 340 156
shot wine-pin
xdotool getwindowgeometry "$pin" | tee moved
grep -q "Position: 94,38 " moved
keys ctrl+c
wine /host/clipboard.exe
cp /host/evidence/win-last.png /host/evidence/wine-export.png
keys equal equal Down Down
xdotool getwindowgeometry "$pin"
xprop -id "$pin" _NET_WM_WINDOW_OPACITY
shot wine-zoom
keys ctrl+alt+v
window 'Pinleaf .*贴图 2'
xdotool getwindowgeometry "$target"
shot wine-two
keys Escape
xdotool windowactivate --sync "$pin"
keys Escape
keys ctrl+alt+a
window 'Pinleaf .*截图'
drag 144 166 937 590
keys Escape
wine /host/clipboard.exe
cp /host/evidence/win-last.png /host/evidence/wine-after-cancel.png
cmp /host/evidence/wine-after-cancel.png /host/evidence/wine-export.png
keys ctrl+alt+a
window 'Pinleaf .*截图'
drag 256 102 1008 620
keys Return
sleep .5
wine /host/clipboard.exe
cp /host/evidence/win-last.png /host/evidence/wine-plain.png
. /host/edit.sh
exercise_editor wine
xdotool mousemove 200 100
wine ./pinleaf.exe
sleep .5
shot wine-menu
xwininfo -root -tree | head -35
quit_from_popup
sleep 1.4
shot wine-quit
if kill -0 "$pid" 2>/dev/null; then echo 'still running'; exit 7; fi
wait "$pid"
echo 'PASS Wine'
wineserver -k || :
