#!/bin/sh
set -eu
exec >/host/evidence/win-scale.log 2>&1
. /host/environment.sh
. /host/wine.sh
wine_dpi 192
cp /host/pinleaf.exe /host/card.png .
./screen show card.png &
window 'Pinleaf chart'
wine ./pinleaf.exe --capture >/host/evidence/win-scale-runtime.log 2>&1 &
pid=$!
window 'Pinleaf .*截图'
drag 256 102 1008 620
shot wine-2x
keys Return
sleep .55
wine /host/clipboard.exe
cp /host/evidence/win-last.png /host/evidence/wine-2x-plain.png
keys ctrl+alt+v
window 'Pinleaf .*贴图 1'
xdotool getwindowgeometry "$target"
shot wine-2x-paste
keys Escape
xdotool mousemove 200 100
wine ./pinleaf.exe
sleep .65
shot wine-2x-menu
size=$(xwininfo -root -tree | awk '/pinleaf.exe.*\+200\+100/ {print $(NF-1);exit}')
echo "popup $size"
height=$(echo "$size" | sed -E 's/^[0-9]+x([0-9]+)\+.*/\1/')
xdotool mousemove 300 "$((100+height-18))" click 1
sleep 1.3
if kill -0 "$pid" 2>/dev/null; then echo 'still running'; exit 7; fi
wait "$pid"
echo 'PASS Wine 192'
wineserver -k || :
