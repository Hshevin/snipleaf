#!/bin/sh
set -eu
exec >/host/evidence/win-consumer.log 2>&1
. /host/environment.sh
. /host/wine.sh
cp /host/consumer.exe .
echo consumer-only | xclip -selection clipboard
for dpi in 96 192; do
    echo "Wine $dpi"
    if [ "$dpi" = 192 ]; then wine_dpi "$dpi"; fi
    wine ./consumer.exe --synthetic --twice "--output=Z:\\host\\evidence\\win-out-$dpi.png" &
    pid=$!
    window 'Pinleaf .*截图'
    xdotool getwindowgeometry "$target"
    drag 160 96 1040 624
    keys a
    drag 356 270 654 441
    keys t
    xdotool mousemove 390 214 click 1
    sleep .25
    xdotool type --delay 75 'Pinleaf'
    shot "win-text-$dpi"
    keys Return
    shot "win-region-$dpi"
    keys Return
    sleep .94
    window 'Pinleaf .*截图'
    keys Escape
    wait "$pid"
done
wine ./consumer.exe --synthetic --twice --cancel '--output=Z:\tmp\pinleaf\cancelled.png' > early.log
test "$(grep -c '^result [12] Cancelled' early.log)" = 2
wine ./consumer.exe --synthetic '--output=Z:\tmp\pinleaf\cancelled.png' > closed.log &
pid=$!
window 'Pinleaf .*截图'
drag 102 92 654 432
keys alt+F4
wait "$pid"
test "$(grep -c '^result 1 Cancelled' closed.log)" = 1
test ! -e cancelled.png
test "$(xclip -selection clipboard -o)" = consumer-only
echo 'PASS Wine immediate cancellation twice, window close, unchanged clipboard, no cancelled export'
wineserver -k || :
