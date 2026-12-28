# Source only after environment.sh, with the application running over the guest's 1280×800 test card.
# Exercise physical hit targets in addition to the shared editor's unit tests.
click_at() { xdotool mousemove "$1" "$2" click 1; sleep .18; }

inspect_clipboard() {
    sleep .5
    if [ "$1" = wine ]; then
        wine /host/clipboard.exe
        cp /host/evidence/win-last.png "/host/evidence/$1-$2.png"
    else
        xclip -selection clipboard -t image/png -o >"/host/evidence/$1-$2.png"
    fi
}

exercise_editor() {
    test -e /host/pinleaf-isolated && test "$PINLEAF_XVFB" = :93 || exit 80
    # Wine creates its own tray window over the card. Capture the actual guest desktop
    # independently with GDK before the Win32 hotkey, including that window.
    if [ "$1" = wine ]; then shot wine-full-source; fi
    keys ctrl+alt+a
    window 'Pinleaf .*截图'
    drag 1279 799 0 0
    shot "$1-full-selection"
    keys Return
    inspect_clipboard "$1" full

    keys ctrl+alt+a
    window 'Pinleaf .*截图'
    drag 196 122 926 594
    drag 340 220 389 200
    keys shift+Right Right
    drag 986 574 1007 619
    keys ctrl+Right ctrl+Down
    shot "$1-adjusted"
    click_at 735 653
    click_at 700 703
    click_at 860 703
    shot "$1-style"
    click_at 633 653
    xdotool mousemove 381 234 mousedown 1
    for pair in '405 195' '442 240' '485 178' '528 228' '565 161'; do
        xdotool mousemove $pair
        sleep .09
    done
    xdotool mouseup 1
    sleep .25
    click_at 701 653
    drag 465 372 804 473
    click_at 779 653
    shot "$1-brush"
    click_at 813 653
    click_at 531 653
    shot "$1-mosaic"
    xdotool mousemove 489 512 click --repeat 2 --delay 68 1
    inspect_clipboard "$1" edited
    if xdotool search --onlyvisible --name 'Pinleaf .*截图'; then exit 9; fi
    echo "PASS $1 edge drag, handles, keys, palette, brush, mosaic and double click"

    for kind in corner strip; do
        keys ctrl+alt+a
        window 'Pinleaf .*截图'
        if [ "$kind" = corner ]; then
            drag 1276 796 1279 799
            expected_position=1236,756
            expected_size=44x44
        else
            drag 1277 200 1279 620
            expected_position=1256,200
            expected_size=24x420
        fi
        shot "$1-$kind-selection"
        keys p
        window 'Pinleaf .*贴图'
        xdotool getwindowgeometry "$target" | tee position
        shot "$1-$kind-pin"
        grep -q "Position: $expected_position " position
        grep -q "Geometry: $expected_size" position
        keys ctrl+c
        inspect_clipboard "$1" "$kind-export"
        keys Escape
    done
    echo "PASS $1 corner and thin draggable windows"
}
