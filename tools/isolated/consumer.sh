#!/bin/sh
set -eu
exec >/host/evidence/consumer.log 2>&1
. /host/environment.sh
cp /host/consumer.kexe .
chmod +x consumer.kexe
echo consumer-only | xclip -selection clipboard
for s in 1 2; do
    echo "GTK $s"
    GDK_SCALE="$s" ./consumer.kexe --synthetic --twice --output="/host/evidence/gtk-out-$s.png" &
    pid=$!
    window 'Pinleaf .*截图'
    xdotool getwindowgeometry "$target"
    drag 160 96 1040 624
    keys a
    drag 356 270 654 441
    keys t
    xdotool mousemove 390 214 click 1
    sleep .18
    xdotool type --delay 52 'Pinleaf'
    shot "gtk-text-$s"
    keys Return
    shot "gtk-region-$s"
    keys Return
    sleep .55
    window 'Pinleaf .*截图'
    keys Escape
    wait "$pid"
done
./consumer.kexe --synthetic --twice --cancel --output=/tmp/pinleaf/cancelled.png > early.log
test "$(grep -c '^result [12] Cancelled' early.log)" = 2
./consumer.kexe --synthetic --output=/tmp/pinleaf/cancelled.png > closed.log &
pid=$!
window 'Pinleaf .*截图'
drag 102 92 654 432
keys alt+F4
wait "$pid"
test "$(grep -c '^result 1 Cancelled' closed.log)" = 1
test ! -e cancelled.png
test "$(xclip -selection clipboard -o)" = consumer-only
echo 'PASS GTK immediate cancellation twice, window close, unchanged clipboard, no cancelled export'
