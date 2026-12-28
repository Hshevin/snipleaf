#!/bin/sh
set -eu
exec >/host/evidence/features-windows.log 2>&1
. /host/environment.sh
. /host/wine.sh
cp /host/pinleaf.exe .
prefix=wine
config="$WINEPREFIX/drive_c/users/root/AppData/Local/Pinleaf"
launch_app() { wine ./pinleaf.exe --capture >>/host/evidence/features-wine-runtime.log 2>&1 & pid=$!; }
quit_app() {
    xdotool mousemove 200 100
    wine ./pinleaf.exe
    sleep .75
    quit_from_popup
    sleep 1.5
    if kill -0 "$pid" 2>/dev/null; then echo 'still running'; exit 7; fi
    wait "$pid"
}
. /host/features.sh
wineserver -k || :
