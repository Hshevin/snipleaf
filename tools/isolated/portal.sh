#!/bin/sh
set -eu
if [ -z "${PINLEAF_PRIVATE_BUS:-}" ]; then
    exec >/host/evidence/portal.log 2>&1
    export PINLEAF_PRIVATE_BUS=1
    exec dbus-run-session -- /bin/sh /host/run.sh
fi
. /host/environment.sh
update-mime-database /usr/share/mime >/host/evidence/mime.log 2>&1
gcc -O2 /host/portal.c -o test-portal $(pkg-config --cflags --libs gio-2.0)
cp /host/pinleaf.kexe .
chmod +x pinleaf.kexe
./test-portal >/host/evidence/portal-host.log 2>&1 &
service=$!
sleep .5
export XDG_SESSION_TYPE=wayland
./pinleaf.kexe --capture >/host/evidence/portal-app.log 2>&1 &
pid=$!
window 'Pinleaf .*截图'
drag 256 102 1008 620
shot portal-selection
keys Return
sleep .45
xclip -selection clipboard -t image/png -o >/host/evidence/portal-plain.png
window '^Pinleaf$'
launcher=$target
./pinleaf.kexe --capture
sleep 1
echo 'Portal cancelled'
if xdotool search --onlyvisible --name 'Pinleaf .*截图'; then exit 9; fi
xclip -selection clipboard -t image/png -o >/host/evidence/portal-cancel.png
cmp /host/evidence/portal-plain.png /host/evidence/portal-cancel.png
# XWayland uses the portal for screen access and the foreground X11 clipboard on explicit paste.
printf 'XWayland clipboard card' | xclip -selection clipboard -t UTF8_STRING -i
./pinleaf.kexe --paste
window 'Pinleaf .*贴图'
shot portal-text
keys shift+Escape
test "$(xclip -selection clipboard -o)" = 'XWayland clipboard card'
for name in denied invalid; do
    ./pinleaf.kexe --capture
    sleep 1
    shot "portal-$name"
    keys Return
done
kill "$service"
sleep .4
./pinleaf.kexe --capture
sleep 1
shot portal-missing
keys Return
xdotool windowactivate --sync "$launcher"
keys alt+F4
wait "$pid"
grep 'Interactive request 4' /host/evidence/portal-host.log
echo 'PASS portal'
