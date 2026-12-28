#!/bin/sh
set -eu
exec >/host/evidence/suites.log 2>&1
. /host/environment.sh
mkdir -p /host/evidence/gtk /host/evidence/win /host/evidence/gtk/icons /host/evidence/win/icons
cp /host/core-test.kexe /host/app-test.kexe /host/core-test.exe /host/app-test.exe .
chmod +x ./*.kexe
set +e
PINLEAF_CHECKS=/host/evidence/gtk PINLEAF_ICONS=/host/evidence/gtk/icons ./core-test.kexe >/host/evidence/gtk-tests.log 2>&1
a=$?
./app-test.kexe >>/host/evidence/gtk-tests.log 2>&1
b=$?
. /host/wine.sh
set +e
PINLEAF_CHECKS='Z:\host\evidence\win' PINLEAF_ICONS='Z:\host\evidence\win\icons' wine ./core-test.exe >/host/evidence/win-tests.log 2>&1
c=$?
wine ./app-test.exe >>/host/evidence/win-tests.log 2>&1
d=$?
wineserver -k || :
echo "gtk $a $b win $c $d"
exit $((a+b+c+d))
