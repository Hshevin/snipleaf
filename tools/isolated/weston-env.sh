#!/bin/sh
set -eu
if [ -z "${PINLEAF_PRIVATE_BUS:-}" ]; then
    exec >"/host/evidence/${scenario}.log" 2>&1
    export PINLEAF_PRIVATE_BUS=1
    exec dbus-run-session -- /bin/sh /host/run.sh
fi
. /host/environment.sh
update-mime-database /usr/share/mime >/host/evidence/mime.log 2>&1
gcc -O2 /host/portal.c -o test-portal $(pkg-config --cflags --libs gio-2.0)
cp /host/pinleaf.kexe .
chmod +x pinleaf.kexe
./test-portal >"/host/evidence/${scenario}-portal.log" 2>&1 &
service=$!
weston --backend=x11-backend.so --socket=pinleaf-wayland --width=1024 --height=640 --use-pixman --no-config --idle-time=0 >/host/evidence/compositor.log 2>&1 &
compositor=$!
sleep 2
kill -0 "$compositor"
target=$(xwininfo -root -tree | awk '/Weston Compositor - screen0/ {print $1; exit}')
test -n "$target"
xdotool windowactivate --sync "$target"
xdotool mousemove 360 250
xdotool getwindowgeometry "$target"
wayland() { XDG_SESSION_TYPE=wayland WAYLAND_DISPLAY=pinleaf-wayland GDK_BACKEND=wayland "$@"; }
