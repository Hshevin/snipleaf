#!/bin/sh
set -eu
if [ -z "${PINLEAF_PRIVATE_BUS:-}" ]; then
    exec >/host/evidence/weston.log 2>&1
    export PINLEAF_PRIVATE_BUS=1
    exec dbus-run-session -- /bin/sh /host/run.sh
fi
. /host/environment.sh
update-mime-database /usr/share/mime >/host/evidence/mime.log 2>&1
gcc -O2 /host/portal.c -o test-portal $(pkg-config --cflags --libs gio-2.0)
cp /host/pinleaf.kexe .
chmod +x pinleaf.kexe
./test-portal >/host/evidence/weston-portal.log 2>&1 &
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
XDG_SESSION_TYPE=wayland WAYLAND_DISPLAY=pinleaf-wayland GDK_BACKEND=wayland ./pinleaf.kexe --capture >/host/evidence/weston-pinleaf.log 2>&1 &
pid=$!
sleep 2
shot weston-before
drag 305 180 950 550
keys a
drag 390 366 712 292
shot weston-select
keys p
sleep .5
shot weston-pin
keys Escape
shot weston-escape
# A fresh test service hands over the full card. A separate Wayland client verifies that the
# selection survives destruction of the overlay, without relying on an X11 clipboard bridge.
grep 'Interactive request 1' /host/evidence/weston-portal.log
kill "$service"
wait "$service" || :
./test-portal >/host/evidence/weston-portal-copy.log 2>&1 &
service=$!
sleep .6
wayland ./pinleaf.kexe --capture
sleep 1.2
keys ctrl+a
shot weston-full
keys Return
sleep .45
wayland ./screen receive /host/evidence/weston-clipboard.png &
receiver=$!
sleep 1
xdotool mousemove 460 287 click 1
keys Return
wait "$receiver"
wayland ./pinleaf.kexe --paste
sleep .6
shot weston-paste-focus
keys Return
shot weston-paste
keys Escape
shot weston-paste-closed
wayland ./pinleaf.kexe --paste
sleep .6
keys Escape
shot weston-paste-cancel
kill "$pid" "$compositor" "$service"
grep 'Interactive request 1' /host/evidence/weston-portal-copy.log
echo 'PASS Weston'
