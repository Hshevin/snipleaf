#!/bin/sh
set -eu
exec >/host/evidence/gtk-scale.log 2>&1
. /host/environment.sh
cp /host/pinleaf.kexe /host/card.png .
chmod +x pinleaf.kexe
gcc -O2 /host/conflict.c -o conflict -lX11
./conflict &
holder=$!
./screen show card.png &
window 'Pinleaf chart'
GDK_SCALE=2 ./pinleaf.kexe >/host/evidence/gtk-scale-runtime.log 2>&1 &
pid=$!
window '^Pinleaf$'
launcher=$target
shot gtk-2x-launch
keys ctrl+alt+a
sleep .4
if xdotool search --onlyvisible --name 'Pinleaf .*截图'; then exit 9; fi
keys ctrl+shift+a
window 'Pinleaf .*截图'
drag 256 102 1008 620
shot x11-2x
keys Return
sleep .4
xclip -selection clipboard -t image/png -o >/host/evidence/x11-2x-plain.png
keys ctrl+shift+v
window 'Pinleaf .*贴图'
xdotool getwindowgeometry "$target"
shot x11-2x-paste
# Drag by physical pixels. GTK uses half those coordinates, PMv2 uses them directly.
drag 1012 654 1200 784
xdotool getwindowgeometry "$target" | tee resized
grep -Eq 'Geometry: 940x64[78]' resized
shot x11-2x-resized
keys ctrl+c
. /host/edit.sh
inspect_clipboard x11 2x-resized-copy
keys Escape
xdotool windowactivate --sync "$launcher"
keys alt+F4
wait "$pid"
kill "$holder"
cmp /host/evidence/x11-plain.png /host/evidence/x11-2x-plain.png
echo 'PASS 2x conflict'
