#!/bin/sh
# This program only runs in Pinleaf's disposable VM.
set -eu
exec >/host/evidence/upgrade.log 2>&1
. /host/environment.sh
. /host/edit.sh
cp /host/pinleaf.exe /host/pinleaf.kexe /host/card.png .
chmod +x pinleaf.kexe
./screen show card.png &
window 'Pinleaf chart'
chart=$target

upgrade() {
    window 'Pinleaf .*截图'
    drag 160 110 780 610
    keys r
    drag 320 260 620 466
    keys e g
    shot "$1-picker-open"
    keys Tab ctrl+a
    xdotool type --delay 75 802052a4
    keys Return
    shot "$1-ink-picker"
    keys Return ctrl+z
    shot "$1-ink-undo"
    keys ctrl+y g
    # Changing the slider but dismissing the panel must preserve the accepted value.
    drag 888 423 949 423
    keys Escape
    shot "$1-ink-kept"
    keys p
    window 'Pinleaf .*贴图 1'
    shot "$1-ink-pin"
    keys ctrl+c
    inspect_clipboard "$1" ink
    shot "$1-ink-settled"
    keys shift+Escape
    printf 'Pinleaf  /  03\n静候山间最后一束光。' > note
    xclip -selection clipboard -t UTF8_STRING -i < note
    sleep .55
    keys ctrl+alt+v
    window 'Pinleaf .*贴图 2'
    shot "$1-text-pin"
    xclip -selection clipboard -t UTF8_STRING -o > after
    cmp note after
    keys ctrl+c
    inspect_clipboard "$1" text
    keys shift+Escape
    echo "PASS $1 ink and text"
}

set -x
./pinleaf.kexe --capture >/host/evidence/upgrade-gtk.log 2>&1 &
pid=$!
upgrade gtk
for type in html files; do
    if [ "$type" = html ]; then
        printf '<b>Pinleaf</b>' | xclip -selection clipboard -t text/html -i
    else
        printf 'file:///private-synthetic/a%%20b.png\r\nfile:///no-such-file\r\n' | xclip -selection clipboard -t text/uri-list -i
    fi
    sleep .45
    keys ctrl+alt+v
    window 'Pinleaf .*贴图'
    shot "gtk-$type-pin"
    keys ctrl+c
    inspect_clipboard gtk "$type"
    keys shift+Escape
done
window '^Pinleaf$'
keys alt+F4
wait "$pid"
. /host/wine.sh
xdotool windowactivate --sync "$chart"
sleep .5
wine ./pinleaf.exe --capture >/host/evidence/upgrade-wine.log 2>&1 &
pid=$!
upgrade wine
for type in html files; do
    PINLEAF_CARD_TEST="$type" wine /host/clipboard.exe
    keys ctrl+alt+v
    window 'Pinleaf .*贴图'
    shot "wine-$type-pin"
    keys ctrl+c
    inspect_clipboard wine "$type"
    keys shift+Escape
done
xdotool mousemove 200 100
wine ./pinleaf.exe
sleep .75
quit_from_popup
wait "$pid"
wineserver -k || :
echo "PASS upgrade"
