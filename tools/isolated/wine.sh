# Only run after environment.sh, against the guest's throwaway Wine prefix.
test "${PINLEAF_XVFB:-}" = :93 && test "$WINEPREFIX" = /root/wine && test -e /host/pinleaf-isolated || exit 80
wineboot -u >/host/evidence/wineboot.log 2>&1
wineserver -w
cp /usr/share/fonts/truetype/wqy/wqy-zenhei.ttc "$WINEPREFIX/drive_c/windows/Fonts/"
wineserver -p120
wine reg add 'HKLM\SOFTWARE\Microsoft\Windows NT\CurrentVersion\Fonts' /v 'WenQuanYi Zen Hei (TrueType)' /t REG_SZ /d wqy-zenhei.ttc /f
wine reg add 'HKCU\Software\Wine\Fonts\Replacements' /v 'Segoe UI' /t REG_SZ /d 'WenQuanYi Zen Hei' /f
wine reg add 'HKLM\SOFTWARE\Microsoft\Windows NT\CurrentVersion\FontLink\SystemLink' /v 'Segoe UI' /t REG_MULTI_SZ /d 'wqy-zenhei.ttc,WenQuanYi Zen Hei' /f
for face in 'Tahoma' 'MS Shell Dlg' 'MS Shell Dlg 2' 'Microsoft Sans Serif' 'MS Sans Serif'; do
    wine reg add 'HKCU\Software\Wine\Fonts\Replacements' /v "$face" /t REG_SZ /d 'WenQuanYi Zen Hei' /f
    wine reg add 'HKLM\SOFTWARE\Microsoft\Windows NT\CurrentVersion\FontLink\SystemLink' /v "$face" /t REG_MULTI_SZ /d 'wqy-zenhei.ttc,WenQuanYi Zen Hei' /f
done
wine --version
# Anchor to the actual popup frame. Wine does not consistently route keyboard events to a tray popup.
quit_from_popup() {
    size=$(xwininfo -root -tree | awk '/pinleaf.exe.*\+200\+100/ {print $(NF-1);exit}')
    echo "popup $size"
    height=$(echo "$size" | sed -E 's/^[0-9]+x([0-9]+)\+.*/\1/')
    test "$height" -gt 125
    xdotool mousemove 300 "$((100+height-12))" click 1
}
wine_dpi() {
    wine reg add 'HKCU\Control Panel\Desktop' /v LogPixels /t REG_DWORD /d "$1" /f
    wine reg add 'HKCC\Software\Fonts' /v LogPixels /t REG_DWORD /d "$1" /f
    wineserver -k || :
    wineserver -w
    wineserver -p120
}
