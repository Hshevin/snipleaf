#!/usr/bin/env python3
"""Run the native tests on controlled images, optionally link the other targets and inspect local packages."""
import argparse
import hashlib
import os
import plistlib
import shutil
import subprocess
import tarfile
import tempfile
import zipfile
from pathlib import Path

from apple_signing import signing_request, verify_development
from native import MARKI, REVISION, ROOT, TARGETS, VERSION, archive_name, binary, current, gradle, options, package_doc, suffix


def require(value, message):
    if not value:
        raise SystemExit(message)


def check_archives(targets, mac_signing=None):
    for target in targets:
        apple = target == "macos"
        development = apple and mac_signing is not None
        dist = ROOT / "dist" / ("development" if development else VERSION)
        label = TARGETS[target][1]
        name = archive_name(target, development)
        archive_path = dist / name
        hexdigest = hashlib.sha256(archive_path.read_bytes()).hexdigest()
        require((dist / (name + ".sha256")).read_text().strip() == f"{hexdigest}  {name}", f"Bad digest {name}")
        folder = dist / ("Pinleaf.app" if apple else "Pinleaf-" + label)
        contents = folder / "Contents/Resources" if apple else folder
        expected = {(folder.name if apple else "Pinleaf") + "/" + f.relative_to(folder).as_posix(): f.read_bytes()
                    for f in folder.rglob("*") if f.is_file() and f.name != ".DS_Store"}
        if target == "linux":
            with tarfile.open(archive_path) as archive:
                found = {member.name: archive.extractfile(member).read() for member in archive if member.isfile()}
                require(all(not (m.uid or m.gid or m.uname or m.gname) for m in archive.getmembers()),
                        "Local account data in tar header")
                require(archive.getmember("Pinleaf/pinleaf").mode & 0o111, "Missing execute bit")
                exe = found["Pinleaf/pinleaf"]
                require(exe[:5] == b"\x7fELF\x02" and exe[18:20] == b"\x3e\0", "Missing x86-64 ELF")
        else:
            with zipfile.ZipFile(archive_path) as archive:
                require(archive.testzip() is None, f"Corrupt ZIP {name}")
                found = {item.filename: archive.read(item) for item in archive.infolist() if not item.is_dir()}
            if target == "windows":
                exe = found["Pinleaf/Pinleaf.exe"]
                pe = int.from_bytes(exe[60:64], "little")
                require(exe[pe:pe + 6] == b"PE\0\0d\x86", "Expected an x64 PE")
                require(exe[pe + 92:pe + 94] == b"\x02\x00", "Expected a GUI subsystem executable")
                require(b"PerMonitorV2" in exe and "Pinleaf.exe".encode("utf-16le") in exe,
                        "Missing application manifest or version resource")
            if apple:
                exe = found["Pinleaf.app/Contents/MacOS/Pinleaf"]
                require(exe[:8] == b"\xcf\xfa\xed\xfe\x0c\0\0\x01", "Missing arm64 Mach-O")
                require(b"SCScreenshotManager" in exe and b"pinleaf_test_next_cgimage" not in exe,
                        "Unexpected screen capture backend")
                info = plistlib.loads(found["Pinleaf.app/Contents/Info.plist"])
                require(info["LSUIElement"] and info["CFBundleIdentifier"] == "io.github.hshevin.pinleaf",
                        "Invalid menu bar bundle")
                require(info["CFBundleShortVersionString"] == VERSION, "Invalid bundle version")
                if current() == "macos":
                    (ROOT / "tmp").mkdir(exist_ok=True)
                    with tempfile.TemporaryDirectory(dir=ROOT / "tmp") as unpacked:
                        subprocess.run(["ditto", "-x", "-k", archive_path, unpacked], check=True)
                        bundle = Path(unpacked) / "Pinleaf.app"
                        if development:
                            verify_development(bundle, mac_signing)
                        else:
                            subprocess.run(["codesign", "--verify", "--deep", "--strict", bundle], check=True)
                        # This entry returns before any AppKit, hotkey or clipboard setup.
                        subprocess.run([bundle / "Contents/MacOS/Pinleaf", "--help"], check=True)
        require(all(os.fsencode(path) not in exe for path in {str(ROOT), ROOT.as_posix()}),
                f"Local build path in executable {name}")
        require(expected == found, f"Package differs from staged tree {name}")
        require((contents / "licenses/marki.lock").read_text().strip() == REVISION, "Wrong MarkI lock")
        for doc in ("QUICKSTART.md", "THIRD_PARTY.md"):
            require((contents / doc).read_bytes() == package_doc(doc, development), f"Outdated {doc}")
        for upstream in ("LICENSE", "LICENSE-XNotes", "licenses/Rhenium-Desktop"):
            require((contents / "licenses" / f"MarkI-{Path(upstream).name}.txt").read_bytes() ==
                    (MARKI / upstream).read_bytes(), "MarkI notice differs")
        require(not any("pdfium" in path.lower() or "/tmp/" in path for path in found), "Unexpected dependency")
        print(f"Verified {name}  {hexdigest}")


def hidden_mac(args, out, env):
    # The optional app picker must never be required by embedded consumers. Compile it and
    # the actual region host in a private test tree so a failed run cannot taint normal builds.
    with tempfile.TemporaryDirectory(dir=ROOT / "tmp", prefix="appkit-") as temp:
        project = Path(temp) / "core"
        shutil.copytree(ROOT / "core/src", project / "src")
        for build_file in ("settings.gradle.kts", "build.gradle.kts"):
            shutil.copyfile(ROOT / "core" / build_file, project / build_file)
        tests = project / "src/hiddenMacTest/kotlin/pinleaf"
        shutil.copytree(ROOT / "src/hiddenMacTest/kotlin/pinleaf", tests)
        shutil.copyfile(ROOT / "src/commonMain/kotlin/pinleaf/InkPanel.kt", tests / "InkPanel.kt")
        gradle(args, "-p", str(project), f"-PmarkiSource={MARKI}", "-PverifyHiddenMac=true",
               "linkDebugTestMacosArm64")
        for name in ("appkit-confirmed", "appkit-ink"):
            (out / (name + ".png")).unlink(missing_ok=True)
        test = project / "build/bin/macosArm64/debugTest/test.kexe"
        subprocess.run([test, "--ktest_filter=io.github.hshevin.pinleaf.HiddenOverlayTest.*:pinleaf.InkOverlayTest.*"],
                       env=env, cwd=ROOT, check=True)
        for name in ("appkit-confirmed", "appkit-ink"):
            require((out / (name + ".png")).exists(), f"Missing AppKit result: {name}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    options(parser)
    parser.add_argument("--all", action="store_true", help="Also link (but do not run) the two cross targets")
    parser.add_argument("--archives", action="store_true", help="Verify existing dist/ archives")
    parser.add_argument("--archives-only", action="store_true", help="Skip compilation, verify archives only")
    signing = parser.add_mutually_exclusive_group()
    signing.add_argument("--apple-development", action="store_const", const="auto",
                         help="Check the Xcode-signed macOS app")
    signing.add_argument("--ad-hoc", action="store_true", help="Check the ad hoc macOS archive")
    args = parser.parse_args()
    host = current()
    if (args.apple_development or args.ad_hoc) and (host != "macos" or not (args.archives or args.archives_only)):
        parser.error("Use signing options on macOS with --archives or --archives-only")
    targets = list(TARGETS) if args.all else [host]
    if not args.archives_only:
        if args.all and host != "linux" and not args.linux_sysroot:
            parser.error("Provide --linux-sysroot for a cross build")
        tests = ["linkDebugTest" + suffix(t) for t in targets]
        gradle(args, *[":core:" + name for name in tests], *tests)
        out = ROOT / "tmp/checks"
        out.mkdir(parents=True, exist_ok=True)
        icons = ROOT / "tmp/assets"
        icons.mkdir(parents=True, exist_ok=True)
        test_home = out / "pinleaf-private-test"
        test_home.mkdir(exist_ok=True)
        env = dict(os.environ, PINLEAF_CHECKS=str(out), PINLEAF_ICONS=str(icons), PINLEAF_TEST_HOME=str(test_home))
        for core in (True, False):
            subprocess.run([binary(host, test=True, core=core)], cwd=ROOT, env=env, check=True)
        gradle(args, "-p", "examples/consumer", f"-PmarkiSource={MARKI}",
               *["linkDebugExecutable" + suffix(t) for t in targets])
        if host == "macos":
            hidden_mac(args, out, env)
    if args.archives or args.archives_only:
        request = signing_request(ROOT, args.apple_development, args.ad_hoc) if host == "macos" else None
        check_archives(targets, request)


if __name__ == "__main__":
    main()
