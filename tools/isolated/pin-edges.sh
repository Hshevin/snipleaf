#!/bin/sh
# Use only the Pinleaf VM and its isolated X11 display.
set -eu
exec >/host/evidence/pin-edges.log 2>&1
. /host/environment.sh
. /host/edit.sh
cp /host/pinleaf.kexe /host/pinleaf.exe /host/card.png .
chmod +x pinleaf.kexe
./screen show card.png &
window 'Pinleaf chart'
chart=$target

bounds() {
    xdotool getwindowgeometry "$1" | tee bounds
    grep -q "Position: $2 " bounds && grep -q "Geometry: $3" bounds || { shot "$prefix-wrong-frame"; exit 41; }
}
test_pins() {
    window 'Pinleaf .*截图'
    drag 240 160 640 400
    keys p
    window 'Pinleaf .*贴图 1'
    first=$target
    bounds "$first" 240,160 400x240
    drag 638 398 738 458
    bounds "$first" 240,160 500x300
    shot "$prefix-edge"
    xdotool mousemove 242 162 mousedown 1
    sleep .2
    xdotool mousemove 142 102
    sleep .45
    bounds "$first" 140,100 600x360
    keys Escape
    xdotool mouseup 1
    sleep .4
    bounds "$first" 240,160 500x300
    drag 241 318 141 318
    bounds "$first" 140,130 600x360
    keys ctrl+c
    inspect_clipboard "$prefix" edge-copy
    keys ctrl+alt+v
    window 'Pinleaf .*贴图 2'
    second=$target
    xdotool getwindowgeometry "$second" >original
    cp original "/host/evidence/$prefix-through-geometry.txt"
    keys x
    shot "$prefix-through-hint"
    # The timed reminder must leave a clean, still click-through pin.
    sleep 1.65
    shot "$prefix-through-clean"
    # The lower pin must receive the real press even where both windows overlap.
    drag 550 380 510 360
    bounds "$first" 100,110 600x360
    xdotool getwindowgeometry "$second" >still
    cmp original still
    shot "$prefix-through"
    xdotool windowactivate --sync "$second"
    keys Escape
    xdotool getwindowgeometry "$second" >still
    cmp original still
    # With the top pin raised and interactive again, the same drag moves it alone.
    drag 550 380 590 400
    bounds "$first" 100,110 600x360
    xdotool getwindowgeometry "$second" | tee restored
    if cmp -s original restored; then exit 42; fi
    keys x
    keys ctrl+alt+h
    if xdotool search --onlyvisible --name 'Pinleaf .*贴图'; then exit 43; fi
    keys ctrl+alt+h
    window 'Pinleaf .*贴图 2'
    drag 590 400 550 380
    xdotool getwindowgeometry "$target" | tail -2 >reopened
    tail -2 original | cmp - reopened
    keys shift+Escape
    window 'Pinleaf .*贴图 1'
    bounds "$target" 100,110 600x360
    keys 0
    bounds "$target" 200,170 400x240
    first=$target
    keys x
    # Leave the pin without keyboard focus. Only the resident menu can restore it now.
    # Activating the fullscreen X11 test chart would put it above all Wine windows.
    # The launcher / Wine tray popup itself takes focus away from the pin.
    if [ "$prefix" = gtk ]; then
        window '^Pinleaf$'
        xdotool windowmove "$target" 810 280
        sleep .3
        width=$(xdotool getwindowgeometry --shell "$target" | sed -n 's/^WIDTH=//p')
        xdotool mousemove --window "$target" "$((width-34))" 24 click 1
        shot gtk-restore-menu
        keys End Up Up Up Up Return
    else
        xdotool mousemove 810 200
        wine ./pinleaf.exe
        sleep .65
        shot wine-restore-menu
        height=$(xwininfo -root -tree | awk '/pinleaf.exe.*\+810\+200/ {print $(NF-1); exit}' |
            sed -E 's/^[0-9]+x([0-9]+)\+.*/\1/')
        test "$height" -gt 155
        xdotool mousemove 865 "$((200+height-89))" click 1
    fi
    sleep .5
    drag 340 270 400 330
    bounds "$first" 260,230 400x240
    keys shift+Escape
    echo "PASS $prefix edge, corner, cancel, native passthrough, recovery, rebinding, reset"
}
set -x
prefix=gtk
./pinleaf.kexe --capture >/host/evidence/pin-edges-gtk.log 2>&1 &
pid=$!
test_pins
window '^Pinleaf$'
keys alt+F4
wait "$pid"
. /host/wine.sh
prefix=wine
xdotool windowactivate --sync "$chart"
sleep .4
wine ./pinleaf.exe --capture >/host/evidence/pin-edges-wine.log 2>&1 &
pid=$!
test_pins
xdotool mousemove 200 100
wine ./pinleaf.exe
sleep .8
quit_from_popup
wait "$pid"
wineserver -k || :
