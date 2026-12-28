#!/bin/sh
set -eu
# Build with the Kotlin/Native cross toolchain. Run only in the disposable guest.
konan=${KONAN_DATA_DIR:-"$HOME/.konan"}
llvm=$(find "$konan/dependencies" -path '*/cpf-llvm*/bin/lld-link' | head -1)
test -n "$llvm"
bin=$(dirname "$llvm")
sysroot=$(find "$konan/dependencies" -type d -name x86_64-w64-mingw32 -maxdepth 2 | head -1)
"$bin/clang" --target=x86_64-w64-windows-gnu --sysroot="$sysroot" -O2 -fno-stack-protector -c tools/isolated/win-clipboard.c -o tmp/clipboard.obj
"$bin/lld-link" /subsystem:console /entry:mainCRTStartup /nodefaultlib tmp/clipboard.obj "$sysroot/lib/libuser32.a" "$sysroot/lib/libkernel32.a" /out:tmp/guest/share/clipboard.exe
