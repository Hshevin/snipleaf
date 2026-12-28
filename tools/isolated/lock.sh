#!/bin/sh
# A signal toggles an in-memory boolean on a private bus. The guest and host are never actually locked.
set -eu
if [ -z "${PINLEAF_PRIVATE_BUS:-}" ]; then
    exec >/host/evidence/lock.log 2>&1
    export PINLEAF_PRIVATE_BUS=1
    exec dbus-run-session -- /bin/sh /host/run.sh
fi
. /host/environment.sh
gcc -O2 /host/portal.c -o test-portal $(pkg-config --cflags --libs gio-2.0)
cp /host/pinleaf.kexe .
chmod +x pinleaf.kexe
log=/host/evidence/lock-host.log
PINLEAF_TEST_GUARD=1 ./test-portal >"$log" 2>&1 &
service=$!
sleep .5
grep 'Private guard ready' "$log"
toggle_guard() { kill -USR1 "$service"; sleep .5; }
no_capture() {
    if xdotool search --onlyvisible --name 'Pinleaf .*截图'; then exit 9; fi
    test "$(xclip -selection clipboard -o)" = unchanged
}
echo unchanged | xclip -selection clipboard
export XDG_SESSION_TYPE=wayland
./pinleaf.kexe --capture >/host/evidence/lock-app.log 2>&1 &
pid=$!
sleep .9
grep 'GetActive 1' "$log"
if grep -q 'Interactive request' "$log"; then exit 10; fi
no_capture
shot lock-blocked
keys Return
toggle_guard
./pinleaf.kexe --capture
sleep .6
grep 'Interactive request 1' "$log"
toggle_guard
grep 'Pending request closed' "$log"
no_capture
toggle_guard
./pinleaf.kexe --capture
window 'Pinleaf .*截图'
drag 256 102 1008 620
toggle_guard
no_capture
window '^Pinleaf$'
keys alt+F4
wait "$pid"
test "$(grep -c 'Interactive request' "$log")" -eq 2
test "$(grep -c 'Pending request closed' "$log")" -eq 1
echo 'PASS locked before request, while pending and while editing'
