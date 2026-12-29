#!/bin/sh
scenario=weston-pins
. /host/weston-env.sh
set -x
XDG_SESSION_TYPE=wayland WAYLAND_DISPLAY=pinleaf-wayland GDK_BACKEND=wayland ./screen underlay under-click &
under=$!
sleep 1
XDG_SESSION_TYPE=wayland WAYLAND_DISPLAY=pinleaf-wayland GDK_BACKEND=wayland ./pinleaf.kexe --capture >/host/evidence/weston-pins-runtime.log 2>&1 &
pid=$!
sleep 2
drag 305 180 950 550
keys p
sleep .8
shot weston-tool
geometry=$(./screen locate sunset)
set -- $geometry
left=$1
top=$2
width=$3
# Move the top left corner inward and allow the compositor to negotiate a size.
drag "$((left+2))" "$((top+2))" "$((left+102))" "$((top+59))"
sleep .4
shot weston-tool-shrunk
geometry=$(./screen locate sunset)
set -- $geometry
test "$3" -lt "$((width - 60))"
test "$3" -gt "$((width - 140))"
test ! -e under-click
# Real click on the pin first, then the same point with passthrough enabled.
xdotool mousemove "$(($1+54))" "$(($2+70))" click 1
sleep .45
test ! -e under-click
keys x
xdotool click 1
sleep .7
test -e under-click
wait "$under"
kill "$pid" "$compositor" "$service"
echo "PASS Wayland compositor resize and real click through"
