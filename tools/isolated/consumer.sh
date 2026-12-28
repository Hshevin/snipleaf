#!/bin/sh
set -eu
exec >/host/evidence/consumer.log 2>&1
. /host/environment.sh
cp /host/consumer.kexe .
chmod +x consumer.kexe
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
