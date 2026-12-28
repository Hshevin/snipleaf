#!/bin/sh
set -eu
exec >/host/evidence/features-linux.log 2>&1
. /host/environment.sh
cp /host/pinleaf.kexe .
chmod +x pinleaf.kexe
prefix=gtk
config="$XDG_CONFIG_HOME/io.github.hshevin.pinleaf"
launch_app() { ./pinleaf.kexe --capture >>/host/evidence/features-gtk-runtime.log 2>&1 & pid=$!; }
quit_app() { window '^Pinleaf$'; keys alt+F4; wait "$pid"; }
. /host/features.sh
