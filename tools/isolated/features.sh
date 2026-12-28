# Run only in a private throwaway guest with controlled content and isolated preferences.
test -e /host/pinleaf-isolated && test "$PINLEAF_XVFB" = :93 || exit 80
. /host/edit.sh
next_capture() {
    if [ "$prefix" = wine ]; then wine ./pinleaf.exe --capture
    else keys ctrl+alt+a
    fi
}
color_text() {
    out="/host/evidence/$prefix-$1.txt"
    if [ "$prefix" = wine ]; then
        PINLEAF_COLOR_TEST=yes wine /host/clipboard.exe
        cp /host/evidence/win-color.txt "$out"
    else
        xclip -selection clipboard -o > "$out"
    fi
    cat "$out"; echo
}
geometry() {
    xdotool getwindowgeometry "$target" | tee position
    grep -q "Geometry: $1" position
}
no_pin() {
    sleep .45
    if xdotool search --onlyvisible --name 'Pinleaf .*贴图'; then shot "$prefix-unexpected-pin"; exit 9; fi
}
set -x
cp /host/card.png .
./screen show card.png &
window 'Pinleaf chart'
chart=$target
mkdir -p "$config"
# Only in the disposable user profile, opt in to replay and restart, keep focus on blur.
printf '5 1 false true' >"$config/desktop-v2"
launch_app
window 'Pinleaf .*截图'
overlay=$target
xdotool windowactivate --sync "$chart"
sleep .5
xdotool windowactivate --sync "$overlay"
xdotool mousemove 512 322
keys c
color_text capture
keys Shift_L c
color_text rgb
shot "$prefix-color"
xdotool mousemove 311 172 mousedown 1
sleep .13
xdotool mousemove 913 573
keys a w
xdotool mouseup 1
sleep .26
keys Right ctrl+Left
# (311,172)-(912,572) -> (312,172)-(912,572)
shot "$prefix-precise"
keys ctrl+shift+s
sleep .55
saved=$(find /root -type f -name 'Pinleaf *.png' -print -quit)
test -n "$saved"
cp "$saved" /host/evidence/"$prefix"-quick.png
next_capture
window 'Pinleaf .*截图'
drag 120 140 222 260
keys comma
shot "$prefix-replay"
keys period
shot "$prefix-live"
keys comma Return
inspect_clipboard "$prefix" playback
next_capture
window 'Pinleaf .*截图'
drag 312 172 912 572
xdotool mousemove 520 280 click 2
window 'Pinleaf .*贴图 1'
geometry 600x400
drag 502 220 340 156
geometry 600x400
grep -q 'Position: 150,108 ' position
drag 340 156 502 220
geometry 600x400
grep -q 'Position: 312,172 ' position
keys 2 3
shot "$prefix-turn"
geometry 400x600
keys ctrl+c
inspect_clipboard "$prefix" transpose
xdotool mousemove --window "$target" 150 200 keydown Alt_L
shot "$prefix-lens"
keys c
xdotool keyup Alt_L
color_text pin
xdotool mousemove --window "$target" 130 187 click 3
shot "$prefix-pin-menu"
keys Escape
xdotool mousemove --window "$target" 130 187 keydown Shift_L click --repeat 2 --delay 85 1 keyup Shift_L
shot "$prefix-thumb"
geometry 80x120
grep -q 'Position: 572,312 ' position
xdotool mousemove --window "$target" 40 40 click 2
sleep .45
geometry 400x600
grep -q 'Position: 412,72 ' position
keys ctrl+alt+h
no_pin
keys ctrl+alt+h
window 'Pinleaf .*贴图 1'
geometry 400x600
grep -q 'Position: 412,72 ' position
keys ctrl+w
no_pin
keys ctrl+alt+v
window 'Pinleaf .*贴图 1'
geometry 400x600
grep -q 'Position: 412,72 ' position
keys ctrl+alt+h
no_pin
quit_app
ls -l "$config"
test -f "$config/open-pins-v2"
launch_app
window 'Pinleaf .*截图'
keys Escape
no_pin
test ! -f "$config/pin-0.png"
keys ctrl+alt+h
window 'Pinleaf .*贴图 1'
geometry 400x600
keys ctrl+c
inspect_clipboard "$prefix" restored
xdotool mousemove --window "$target" 120 128 click --repeat 2 --delay 85 1
no_pin
keys ctrl+alt+v
window 'Pinleaf .*贴图 1'
geometry 400x600
keys shift+Escape
no_pin
next_capture
window 'Pinleaf .*截图'
drag 180 130 985 626
keys l
click_at 320 390
click_at 456 326
click_at 580 340
keys Tab
xdotool click 3
keys ctrl+z ctrl+y
drag 456 326 456 241
keys t
click_at 640 270
xdotool type A
keys Return
keys e ctrl+a
xdotool type B
keys Return
shot "$prefix-label"
drag 650 247 710 284
shot "$prefix-rotated"
keys Return
inspect_clipboard "$prefix" new-art
quit_app
test ! -f "$config/open-pins-v2"
echo "PASS $prefix transforms, inspection, shortcuts, replay, recovery, persistence, annotations"
