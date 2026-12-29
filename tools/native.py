"""Pinleaf's platform targets and Gradle invocations. No installation or publishing."""
import os
import platform
import re
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
VERSION = re.search(r'^version = "([^"]+)"', (ROOT / "build.gradle.kts").read_text(), re.M)[1]
KOTLIN = re.search(r'kotlin\("multiplatform"\) version "([^"]+)"', (ROOT / "settings.gradle.kts").read_text())[1]
REVISION = (ROOT / "gradle/marki.lock").read_text().strip()
MARKI = ROOT / ".deps" / ("marki-" + REVISION)
TARGETS = {
    "macos": ("macosArm64", "macos-arm64"),
    "linux": ("linuxX64", "linux-x64"),
    "windows": ("mingwX64", "windows-x64"),
}


def archive_name(target, development=False):
    stem = f"Pinleaf-{VERSION}-{TARGETS[target][1]}"
    if development:
        stem += "-development"
    return stem + (".tar.gz" if target == "linux" else ".zip")


def package_doc(name, development=False):
    content = (ROOT / name).read_bytes()
    if name == "QUICKSTART.md" and development:
        return content.replace("macOS 为本地临时签名".encode(), "macOS 使用 Apple Development 开发签名".encode())
    return content


def current():
    machine = platform.machine().lower()
    if platform.system() == "Darwin" and machine in ("aarch64", "arm64"):
        return "macos"
    if machine in ("x86_64", "amd64"):
        if platform.system() == "Linux":
            return "linux"
        if platform.system() == "Windows":
            return "windows"
    raise SystemExit("Supported hosts: Apple Silicon, Linux x64 or Windows x64")


def options(parser):
    parser.add_argument("--linux-sysroot", type=Path, default=os.environ.get("LINUX_SYSROOT"))
    parser.add_argument("--offline", action="store_true")
    parser.add_argument("--jobs", type=int, default=2)
    parser.add_argument("--marki-repository", default=os.environ.get("MARKI_REPOSITORY"))


def gradle(args, *tasks):
    command = [str(ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")),
               "--console=plain", f"--max-workers={args.jobs}"]
    if args.offline:
        command.append("--offline")
    if args.linux_sysroot:
        command.append(f"-PlinuxSysroot={args.linux_sysroot.resolve()}")
    if args.marki_repository:
        command.append(f"-PmarkiRepository={args.marki_repository}")
    subprocess.run(command + list(tasks), cwd=ROOT, check=True)


def suffix(target):
    name = TARGETS[target][0]
    return name[0].upper() + name[1:]


def binary(target, test=False, core=False):
    folder = (ROOT / "core" if core else ROOT) / "build/bin" / TARGETS[target][0]
    kind, name = ("debugTest", "test") if test else ("releaseExecutable", "pinleaf")
    return folder / kind / (name + (".exe" if target == "windows" else ".kexe"))
