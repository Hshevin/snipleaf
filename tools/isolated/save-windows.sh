#!/bin/sh
set -eu
exec >/host/evidence/wine-save.log 2>&1
. /host/environment.sh
. /host/wine.sh
cp /host/pinleaf.exe /host/card.png .
./screen show card.png &
window 'Pinleaf chart'
wine ./pinleaf.exe --capture >/host/evidence/wine-save-runtime.log 2>&1 &
pid=$!
window 'Pinleaf .*截图'
drag 256 102 1008 620
keys r
drag 350 202 622 492
keys ctrl+z
shot wine-undo
keys ctrl+shift+z s
window '另存为 PNG'
shot wine-picker
keys Escape
window 'Pinleaf .*截图'
shot wine-savecancel
keys ctrl+s
window '另存为 PNG'
keys ctrl+a
xdotool type --delay 45 'Z:\tmp\pinleaf\saved'
shot wine-savepath
keys Return
sleep .6
shot wine-saved
ls -la
cp saved.png /host/evidence/wine-saved.png
xdotool mousemove 200 100
wine ./pinleaf.exe
sleep .7
xdotool mousemove 295 240 click 1
sleep 1.2
if kill -0 "$pid" 2>/dev/null; then echo 'still running'; exit 7; fi
wait "$pid"
echo 'PASS Wine save'
wineserver -k || :
