#!/bin/sh
set -eu
exec >/host/evidence/gtk-save.log 2>&1
. /host/environment.sh
update-mime-database /usr/share/mime >/host/evidence/mime.log 2>&1
cp /host/pinleaf.kexe /host/card.png .
chmod +x pinleaf.kexe
./screen show card.png &
window 'Pinleaf chart'
echo untouched | xclip -selection clipboard
./pinleaf.kexe --capture >/host/evidence/gtk-save-runtime.log 2>&1 &
pid=$!
window 'Pinleaf .*截图'
drag 256 102 1008 620
keys r
drag 350 202 622 492
keys ctrl+z
shot gtk-undo
keys ctrl+shift+z s
window '另存为 PNG'
shot gtk-picker
keys Escape
window 'Pinleaf .*截图'
shot gtk-savecancel
keys ctrl+s
window '另存为 PNG'
keys ctrl+l
xdotool type --delay 20 '/tmp/pinleaf/saved'
keys Return
sleep 1
shot gtk-saved
ls -la
cp saved.png /host/evidence/gtk-saved.png
test "$(xclip -selection clipboard -o)" = untouched
window '^Pinleaf$'
keys alt+F4
wait "$pid"
echo 'PASS GTK save'
