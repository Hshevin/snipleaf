#!/bin/sh
# The single Xvfb output is assigned to an XRandR monitor on the right half of the guest root.
set -eu
exec >/host/evidence/offset.log 2>&1
. /host/environment.sh
cp /host/pinleaf.kexe /host/card.png .
chmod +x pinleaf.kexe
./screen show card.png &
window 'Pinleaf chart'
xrandr --setmonitor LEFT 640/170x800/210+0+0 none
xrandr --setmonitor RIGHT 640/170x800/210+640+0 screen
xrandr --listmonitors
xdotool mousemove 936 265
sleep .45
shot offset-source
for scale in 1 2; do
    echo "GTK offset at scale $scale"
    GDK_SCALE="$scale" ./pinleaf.kexe --capture >"/host/evidence/offset-run-$scale.log" 2>&1 &
    pid=$!
    window 'Pinleaf .*截图'
    xdotool getwindowgeometry "$target" | tee position
    grep -q 'Position: 640,0' position
    grep -q 'Geometry: 640x800' position
    keys ctrl+a
    shot "offset-full-$scale"
    keys Return
    sleep .4
    xclip -selection clipboard -t image/png -o >"/host/evidence/offset-frame-$scale.png"
    window '^Pinleaf$'
    launcher=$target
    xdotool mousemove 935 265
    keys ctrl+alt+a
    window 'Pinleaf .*截图'
    drag 758 150 1168 552
    shot "offset-selected-$scale"
    keys p
    window 'Pinleaf .*贴图 1'
    xdotool getwindowgeometry "$target" | tee position
    grep -q 'Position: 758,150' position
    grep -q 'Geometry: 410x402' position
    shot "offset-pin-$scale"
    keys ctrl+c
    xclip -selection clipboard -t image/png -o >"/host/evidence/offset-export-$scale.png"
    keys Escape
    if [ "$scale" = 2 ]; then
        xdotool mousemove 939 382
        keys ctrl+alt+a
        window 'Pinleaf .*截图'
        drag 758 150 1168 552
        # Xvfb's virtual monitor metadata alone does not issue a display change to GDK.
        # Change the actual output mode as well, so the GTK client sees the new layout.
        xrandr --delmonitor RIGHT
        xrandr --delmonitor LEFT
        xrandr --newmode "960x600" 46.5 960 1000 1100 1240 600 603 609 624 -HSync +Vsync
        xrandr --addmode screen 960x600
        xrandr --output screen --mode 960x600 --fb 960x600
        xrandr --current
        sleep .75
        if xdotool search --onlyvisible --name 'Pinleaf .*截图'; then exit 9; fi
        xclip -selection clipboard -t image/png -o > /host/evidence/offset-cancel.png
        cmp /host/evidence/offset-cancel.png /host/evidence/offset-export-2.png
    fi
    xdotool windowactivate --sync "$launcher"
    keys alt+F4
    wait "$pid"
done
echo 'PASS offset and layout change'
