#!/bin/sh
# Apple Silicon host. Link an independent consumer from the committed library only.
set -eu
project=$(git rev-parse --show-toplevel)
cd "$project"
version=$(git rev-parse HEAD)
# Optional compatibility pass with the host’s existing MarkI checkout.
rev=${1:-$(git show "$version:gradle/marki.lock")}
echo "$rev" | grep -Eq '^[a-f0-9]{40}$' || exit 2
sdk=${LINUX_SYSROOT:-"$project/tmp/linux-sdk"}
test -d "$sdk/usr/include/gtk-3.0"
mkdir -p "$project/tmp"
copy=$(mktemp -d "$project/tmp/verify-core.XXXXXX")
trap 'rm -rf "$copy"' EXIT
echo "Pinleaf $version, MarkI $rev"
git archive "$version" core examples/consumer gradlew gradle/wrapper gradle/marki.lock gradle.properties |
    tar -x -C "$copy"
mkdir "$copy/marki-$rev"
git -C ".deps/marki-$rev" archive "$rev" | tar -x -C "$copy/marki-$rev"
test ! -e "$copy/src" && test ! -e "$copy/dist" && test ! -e "$copy/settings.gradle.kts"
cd "$copy"
# -p makes the consumer the Gradle root. Carry the project heap limit into that disposable build.
cp gradle.properties examples/consumer/gradle.properties
./gradlew --offline --no-build-cache --max-workers=1 --console=plain -p examples/consumer \
    "-PmarkiSource=$copy/marki-$rev" "-PlinuxSysroot=$sdk" \
    linkDebugExecutableMacosArm64 linkDebugExecutableLinuxX64 linkDebugExecutableMingwX64
bin=examples/consumer/build/bin
mac="$bin/macosArm64/debugExecutable/region-consumer.kexe"
nm "$mac" | grep -E ' (_pl_run|_RegisterEventHotKey|_pinleaf_test_next_cgimage|_pinleaf_region_begin|_main)$' > symbols
cat symbols
test "$(grep -c ' _main$' symbols)" -eq 1
test "$(grep -c ' _pinleaf_region_begin$' symbols)" -eq 1
test "$(wc -l <symbols)" -eq 2
for output in "$mac" "$bin/linuxX64/debugExecutable/region-consumer.kexe" "$bin/mingwX64/debugExecutable/region-consumer.exe"; do
    test -s "$output"
    file "$output"
done
# Check the two cross-built debug binaries with Kotlin/Native's LLVM, too.
konan=${KONAN_DATA_DIR:-"$HOME/.konan"}
tool=$(find "$konan/dependencies" -path '*/cpf-llvm*/bin/llvm-nm' | head -1)
test -x "$tool"
for output in "$bin/linuxX64/debugExecutable/region-consumer.kexe" "$bin/mingwX64/debugExecutable/region-consumer.exe"; do
    "$tool" "$output" > native-symbols
    test "$(grep -c ' main$' native-symbols)" -eq 1
    test "$(grep -c ' pinleaf_region_begin$' native-symbols)" -eq 1
    if grep -E ' (pl_run|XGrabKey|gtk_status_icon_new_from_pixbuf|(__imp_)?(RegisterHotKey|Shell_NotifyIconW))$' native-symbols; then
        echo "Unexpected desktop integration in $output" >&2
        exit 9
    fi
    echo "Verified embedded entry points in $output"
done
