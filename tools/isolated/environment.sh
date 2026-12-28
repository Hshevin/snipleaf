# Source only in Pinleaf's private Debian guest. Never send input to a pre-existing X display.
set -eu
test -e /host/debian.tar && test -e /host/pinleaf-isolated || exit 80
. /host/wine-env
export DISPLAY=:93 PINLEAF_XVFB=:93 LANG=C.UTF-8 LC_ALL=C.UTF-8
export XDG_CONFIG_HOME=/tmp/config HOME=/root
mkdir -p /tmp/pinleaf /host/evidence
cd /tmp/pinleaf
test ! -e /tmp/.X11-unix/X93 || exit 81
Xvfb "$DISPLAY" -screen 0 1280x800x24 -nolisten tcp >/host/evidence/xvfb.log 2>&1 &
xserver=$!
sleep .8
kill -0 "$xserver"
openbox >/host/evidence/wm.log 2>&1 &
sleep .7
if [ -e /host/screen ] && [ ! /host/screen.c -nt /host/screen ]; then cp /host/screen .; chmod +x screen
else
    gcc -O2 /host/screen.c -o screen $(pkg-config --cflags --libs gtk+-3.0)
    cp screen /host/
fi
window() {
    i=0
    while :; do
        target=$(xdotool search --onlyvisible --name "$1" 2>/dev/null | tail -1)
        if [ -n "$target" ]; then break; fi
        i=$((i+1))
        if [ "$i" -gt 95 ]; then echo "Missing $1" >&2; xwininfo -root -tree; exit 6; fi
        sleep .1
    done
    echo "$1 $target"
    xdotool windowactivate --sync "$target"
    sleep .3
}
shot() {
    sleep .38
    GDK_SCALE=1 ./screen save "/host/evidence/$1.png"
}
keys() { xdotool key --delay 125 "$@"; sleep .25; }
drag() {
    xdotool mousemove "$1" "$2" mousedown 1
    sleep .15
    xdotool mousemove "$3" "$4"
    sleep .14
    xdotool mouseup 1
    sleep .27
}
