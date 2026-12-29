#!/usr/bin/env python3
"""Drive only Pinleaf's disposable Debian guest. Requires the local VM fixture and packaged binaries."""
import argparse
import hashlib
import os
import shutil
import subprocess
import sys
import tarfile
import zipfile
from pathlib import Path

SCRIPTS = Path(__file__).resolve().parent
ROOT = SCRIPTS.parents[1]
GUEST = ROOT / "tmp/guest"
SHARE = GUEST / "share"
EVIDENCE = SHARE / "evidence"
sys.path.insert(0, str(ROOT / "tools"))
from native import VERSION, binary, TARGETS  # noqa: E402

CASES = ("app-linux", "scale", "offset", "tray", "save-linux", "portal", "lock", "weston", "consumer",
         "features-linux", "features-windows", "app-windows", "win-scale", "save-windows", "win-consumer", "upgrade", "pin-edges", "weston-pins", "suites")


def need(ok, message):
    if not ok:
        raise SystemExit(message)


def stage(cases, debug=False):
    for name in ("vm", "linux", "initrd.gz", "share/debian.tar", "share/wine-env"):
        path = GUEST / name
        need(path.is_file() and not path.is_symlink(), f"Missing the private VM fixture {path}")
    need(GUEST.resolve() == GUEST and SHARE.resolve() == SHARE, "Use a guest directory owned by this checkout")
    EVIDENCE.mkdir(exist_ok=True)
    for file in ("environment.sh", "weston-env.sh", "wine.sh", "edit.sh", "features.sh", "screen.c", "conflict.c", "portal.c", "tray.c"):
        shutil.copyfile(SCRIPTS / file, SHARE / file)
    shutil.copyfile(ROOT / "tmp/checks/card.png", SHARE / "card.png")
    for key, ext in (("linux", "kexe"), ("windows", "exe")):
        target, label = TARGETS[key]
        if "suites" in cases:
            for module in ("app", "core"):
                shutil.copyfile(binary(key, True, module == "core"), SHARE / f"{module}-test.{ext}")
        if ("consumer" if key == "linux" else "win-consumer") in cases:
            path = ROOT / "examples/consumer/build/bin" / target / f"debugExecutable/region-consumer.{ext}"
            shutil.copyfile(path, SHARE / f"consumer.{ext}")
        if debug:
            exe = ROOT / "build/bin" / target / f"debugExecutable/pinleaf.{ext}"
            shutil.copyfile(exe, SHARE / ("pinleaf." + ext))
            print(f"Debug {key}  {hashlib.sha256(exe.read_bytes()).hexdigest()}", flush=True)
            continue
        name = f"Pinleaf-{VERSION}-{label}" + (".tar.gz" if key == "linux" else ".zip")
        archive = ROOT / "dist" / VERSION / name
        digest = hashlib.sha256(archive.read_bytes()).hexdigest()
        need((archive.parent / (name + ".sha256")).read_text().split()[0] == digest, f"Bad digest: {name}")
        if key == "linux":
            with tarfile.open(archive) as data:
                content = data.extractfile("Pinleaf/pinleaf").read()
        else:
            with zipfile.ZipFile(archive) as data:
                content = data.read("Pinleaf/Pinleaf.exe")
        (SHARE / ("pinleaf." + ext)).write_bytes(content)
        print(f"{name}  {digest}", flush=True)
    if {"app-windows", "win-scale", "features-windows", "upgrade", "pin-edges"}.intersection(cases):
        subprocess.run(["sh", str(SCRIPTS / "build-probe.sh")], check=True, cwd=ROOT)
    (SHARE / "pinleaf-isolated").write_text("Pinleaf disposable VM only\n")


def run(case):
    print(f"Running {case}", flush=True)
    shutil.copyfile(SCRIPTS / (case + ".sh"), SHARE / "run.sh")
    result = SHARE / "result.txt"
    result.unlink(missing_ok=True)
    log = EVIDENCE / (case + "-boot.log")
    with log.open("wb") as output:
        subprocess.run([str(GUEST / "vm")], cwd=GUEST, stdout=output, stderr=subprocess.STDOUT,
                       check=True, timeout=240)
    need(result.exists() and result.read_text().strip() == "0", f"Guest failed. Inspect {log} and {EVIDENCE}")
    print(f"Passed {case}", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("case", nargs="*", metavar="CASE", help=", ".join(CASES))
    parser.add_argument("--debug", action="store_true", help="Use freshly linked debug executables instead of archives")
    args = parser.parse_args()
    cases = args.case or CASES
    need(all(c in CASES for c in cases), "Unknown check name")
    need(GUEST.is_dir(), "See VERIFICATION.md for the guest fixture")
    lock = GUEST / "pinleaf.lock"
    fd = os.open(lock, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
    try:
        stage(cases, args.debug)
        for case in cases:
            run(case)
    finally:
        os.close(fd)
        lock.unlink()


if __name__ == "__main__":
    main()
