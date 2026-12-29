#!/usr/bin/env python3
"""Build local Pinleaf archives from the Gradle composite and render the original icons with MarkI."""
import argparse
import hashlib
import os
import plistlib
import shutil
import struct
import subprocess
import tarfile
import tempfile
import zipfile
from pathlib import Path

from apple_signing import APP_ID, development_identity, signing_request, verify_development
from native import ROOT, KOTLIN, MARKI, TARGETS, VERSION, archive_name, binary, current, gradle, options, package_doc, suffix

PACKAGING = ROOT / "packaging"
ICONS = ROOT / "build/icons"
KONAN = Path(os.environ.get("KONAN_DATA_DIR", Path.home() / ".konan"))


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def llvm(name, setting):
    exe = name + (".exe" if os.name == "nt" else "")
    bundled = next(KONAN.glob("dependencies/*llvm*/bin/" + exe), None)
    return os.environ.get(setting) or bundled or shutil.which(exe)


def strip_executable(executable, target):
    # Keep the Gradle binary intact. Local symbol names in an unstripped ELF or PE carry source paths.
    prefix = "x86_64-w64-mingw32-" if target == "windows" else "x86_64-linux-gnu-"
    tool = llvm("llvm-strip", "LLVM_STRIP") or shutil.which(prefix + "strip")
    if not tool and target == current():
        tool = shutil.which("strip")
    if not tool:
        raise SystemExit(f"Set LLVM_STRIP to llvm-strip for {target} packaging")
    subprocess.run([tool, "--strip-all", executable], check=True)


def render_icons(args):
    gradle(args, ":core:linkDebugTest" + suffix(current()))
    ICONS.mkdir(exist_ok=True, parents=True)
    test = binary(current(), test=True, core=True)
    subprocess.run([str(test), "--ktest_filter=io.github.hshevin.pinleaf.RenderTest.icons"],
                   env=dict(os.environ, PINLEAF_ICONS=str(ICONS)), check=True)
    if not (ICONS / "mac-1024.png").is_file():
        raise SystemExit("The MarkI icon rendering test did not run")


def win_resource():
    images = [(n, (ICONS / f"icon-{n}.png").read_bytes()) for n in (16, 20, 24, 32, 40, 48, 64, 128, 256)]
    with (ICONS / "Pinleaf.ico").open("wb") as output:
        output.write(struct.pack("<HHH", 0, 1, len(images)))
        offset = 6 + 16 * len(images)
        for n, data in images:
            output.write(struct.pack("<4B2H2I", n % 256, n % 256, 0, 0, 1, 32, len(data), offset))
            offset += len(data)
        for _, data in images:
            output.write(data)
    for name in ("Pinleaf.rc", "Pinleaf.manifest"):
        shutil.copyfile(PACKAGING / "windows" / name, ICONS / name)
    if f'"{VERSION}' not in (ICONS / "Pinleaf.rc").read_text():
        raise SystemExit("Update the version resource")
    tool = llvm("llvm-rc", "LLVM_RC")
    if tool:
        result = ICONS / "Pinleaf.res"
        subprocess.run([tool, "/no-preprocess", "/FO", result.name, "Pinleaf.rc"], cwd=ICONS, check=True)
    else:
        windres = shutil.which("x86_64-w64-mingw32-windres") or shutil.which("windres")
        if not windres:
            raise SystemExit("Provide LLVM_RC or install windres")
        result = ICONS / "Pinleaf.o"
        subprocess.run([windres, "--target=pe-x86-64", "-O", "coff", "-o", result.name, "Pinleaf.rc"],
                       cwd=ICONS, check=True)
    hashed = result.with_name("pinleaf-" + digest(result)[:16] + result.suffix)
    result.replace(hashed)
    return hashed


def apple_icon(destination):
    folder = ICONS / "Pinleaf.iconset"
    folder.mkdir(exist_ok=True)
    for size in (16, 32, 128, 256, 512):
        for scale, marker in ((1, ""), (2, "@2x")):
            shutil.copyfile(ICONS / f"mac-{size * scale}.png", folder / f"icon_{size}x{size}{marker}.png")
    subprocess.run(["iconutil", "-c", "icns", folder, "-o", destination], check=True)


def notices(resources, target, development=False):
    folder = resources / "licenses"
    folder.mkdir(parents=True)
    for path in ("LICENSE", "LICENSE-XNotes", "licenses/Rhenium-Desktop"):
        shutil.copyfile(MARKI / path, folder / f"MarkI-{Path(path).name}.txt")
    shutil.copyfile(ROOT / "gradle/marki.lock", folder / "marki.lock")
    licenses = list(KONAN.glob(f"kotlin-native-prebuilt-*-{KOTLIN}/licenses"))
    if os.environ.get("KONAN_HOME"):
        licenses.insert(0, Path(os.environ["KONAN_HOME"]) / "licenses")
    if not licenses:
        raise SystemExit("Set KONAN_HOME to Kotlin/Native with licenses/")
    kotlin = licenses[0]
    for file in ("LICENSE", "COPYRIGHT", "NOTICE"):
        shutil.copyfile(kotlin / (file + ".txt"), folder / f"Kotlin-{file}.txt")
    extra = ["boost_LICENSE", "guava_license", "gwt_license", "libbacktrace_LICENSE", "libffi_license",
             "llvm_license", "mpmc_queue_LICENSE", "threetenbp_license", "unicode_LICENSE"]
    if target == "windows":
        extra.extend(["mingw-w64-headers_LICENSE", "zlib_license"])
    if target == "linux":
        extra.append("glibc_license")
    for file in extra:
        name = file + ".txt"
        shutil.copyfile(kotlin / "third_party" / name, folder / name)
    for doc in ("QUICKSTART.md", "THIRD_PARTY.md"):
        (resources / doc).write_bytes(package_doc(doc, development))


def create_bundle(target, stage, identity=None):
    if target == "macos":
        folder = stage / "Pinleaf.app"
        resources = folder / "Contents/Resources"
        executable = folder / "Contents/MacOS/Pinleaf"
        plist = (PACKAGING / "macos/Info.plist").read_bytes()
        info = plistlib.loads(plist)
        if info["CFBundleIdentifier"] != APP_ID or info["CFBundleShortVersionString"] != VERSION:
            raise SystemExit("Update the bundle identifier or version")
        resources.mkdir(parents=True)
        (folder / "Contents/Info.plist").write_bytes(plist)
        apple_icon(resources / "Pinleaf.icns")
    else:
        folder = stage / ("Pinleaf-" + TARGETS[target][1])
        resources = folder
        executable = folder / ("Pinleaf.exe" if target == "windows" else "pinleaf")
    executable.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(binary(target), executable)
    if target != "macos":
        strip_executable(executable, target)
    executable.chmod(0o755)
    notices(resources, target, bool(identity))
    if target == "linux":
        name = APP_ID + ".desktop"
        shutil.copyfile(PACKAGING / "linux" / name, folder / name)
        shutil.copyfile(ICONS / "icon-512.png", folder / (APP_ID + ".png"))
    if target == "macos":
        subprocess.run(["xcrun", "codesign", "--force", "--sign", identity or "-", "--timestamp=none", folder],
                       check=True)
        if identity:
            verify_development(folder, identity)
        else:
            subprocess.run(["codesign", "--verify", "--deep", "--strict", folder], check=True)
    return folder


def archive(target, folder, development=False):
    path = folder.parent / archive_name(target, development)
    if target == "macos":
        subprocess.run(["ditto", "-c", "-k", "--norsrc", "--keepParent", folder, path], check=True)
    elif target == "linux":
        def portable(info):
            info.uid = info.gid = 0
            info.uname = info.gname = ""
            info.mtime = int(info.mtime)
            return info

        with tarfile.open(path, "w:gz") as out:
            out.add(folder, arcname="Pinleaf", filter=portable)
    else:
        with zipfile.ZipFile(path, "w", compression=zipfile.ZIP_DEFLATED) as out:
            for source in sorted(folder.rglob("*")):
                if source.is_file():
                    out.write(source, "Pinleaf/" + source.relative_to(folder).as_posix())
    return path


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("platform", choices=[*TARGETS, "all"], nargs="?", default=current())
    signing = parser.add_mutually_exclusive_group()
    signing.add_argument("--apple-development", nargs="?", const="auto", metavar="SHA1",
                         help="Use Apple Development (default with a local Pinleaf certificate)")
    signing.add_argument("--ad-hoc", action="store_true", help="Use an ad hoc macOS signature for this build only")
    options(parser)
    args = parser.parse_args()
    selected = list(TARGETS) if args.platform == "all" else [args.platform]
    if "macos" in selected and current() != "macos":
        parser.error("Use an Apple Silicon Mac for AppKit, iconutil and codesign")
    if "linux" in selected and current() != "linux" and not args.linux_sysroot:
        parser.error("Provide --linux-sysroot for a Linux cross build")
    identity = None
    if "macos" in selected:
        request = signing_request(ROOT, args.apple_development, args.ad_hoc)
        if request is not None:
            identity = development_identity(request, ROOT / "dist/development/Pinleaf.app")
    elif args.apple_development is not None or args.ad_hoc:
        parser.error("Signing options require a macOS target")
    render_icons(args)
    tasks = ["linkReleaseExecutable" + suffix(t) for t in selected]
    if "windows" in selected:
        tasks.insert(0, "-PwindowsResources=" + str(win_resource()))
    gradle(args, *tasks)
    for target in selected:
        signer = identity if target == "macos" else None
        development = signer is not None
        dist = ROOT / "dist" / ("development" if development else VERSION)
        dist.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(dir=dist) as tmp:
            folder = create_bundle(target, Path(tmp), signer)
            package = archive(target, folder, development)
            checksum = digest(package)
            dest = dist / folder.name
            # Replace only an earlier Pinleaf build within this checkout.
            if dest.exists():
                if dest.is_symlink() or not dest.is_dir():
                    raise SystemExit(f"Unexpected destination: {dest}")
                marker = dest / ("Contents/Resources" if target == "macos" else "") / "licenses/marki.lock"
                if not marker.is_file():
                    raise SystemExit(f"Refusing to replace a directory that is not a Pinleaf build: {dest}")
                dest.rename(Path(tmp) / "previous")
            folder.rename(dest)
            package.replace(dist / package.name)
            (dist / (package.name + ".sha256")).write_text(checksum + "  " + package.name + "\n", encoding="ascii")
            print(f"{dest}\n{checksum}  {package.name}")


if __name__ == "__main__":
    main()
