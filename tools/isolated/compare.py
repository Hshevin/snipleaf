#!/usr/bin/env python3
"""Read the controlled test frames and verify pixel contents. Requires Pillow, used for tests only."""
import re
from pathlib import Path

from PIL import Image

BASE = Path(__file__).resolve().parents[2]
EVIDENCE = BASE / "tmp/guest/share/evidence"


def pixels(name):
    with Image.open(EVIDENCE / (name + ".png")) as frame:
        return frame.convert("RGBA")


def check(condition, message):
    if not condition:
        raise AssertionError(message)


def editor(prefix, card, reference):
    full = pixels(prefix + "-full")
    before = pixels("wine-full-source") if prefix == "wine" else card
    check(full.size == card.size == before.size and full.tobytes() == before.tobytes(),
          f"Full selection differs from frozen desktop: {prefix}")
    edited = pixels(prefix + "-edited")
    check(edited.size == reference.size, f"Bad resize or keyboard step: {prefix} {edited.size}")
    ink = cells = 0
    for i, (a, b) in enumerate(zip(reference.get_flattened_data(), edited.get_flattened_data())):
        if a == b:
            continue
        x, y = i % 752 + 256, i // 752 + 102
        if 376 <= x <= 570 and 156 <= y <= 245:
            if b[:3] == (57, 146, 255):
                ink += 1
        elif 465 <= x < 804 and 372 <= y < 473:
            cells += 1
        else:
            raise AssertionError(f"Unexpected change: {prefix} {x}, {y}")
    check(ink > 800, f"Missing thick blue brush: {prefix} {ink}")
    check(cells > 1800, f"Missing redone mosaic: {prefix} {cells}")
    check(len(set(edited.crop((520 - 256, 390 - 102, 546 - 256, 416 - 102)).get_flattened_data())) == 1,
          f"Not a uniform 26px mosaic cell: {prefix}")
    for kind, rect in (("corner", (1276, 796, 1280, 800)), ("strip", (1277, 200, 1280, 620))):
        crop = card.crop(rect)
        actual = pixels(f"{prefix}-{kind}-export")
        check(actual.size == crop.size and actual.tobytes() == crop.tobytes(), f"Pin content: {prefix} {kind}")
    strip = pixels(prefix + "-strip-pin").crop((1256, 200, 1280, 620))
    check(strip.crop((10, 0, 13, 420)).tobytes() == card.crop((1277, 200, 1280, 620)).tobytes(),
          f"Thin pin was stretched: {prefix}")
    check(strip.getpixel((0, 4))[:3] == (31, 39, 49), f"No drag margin: {prefix}")
    print(f"{prefix}: reachable corner, thin pin, original 4x4 and 3x420 pixels without display margins")
    print(f"{prefix}: all {full.width * full.height} desktop pixels, {ink} blue ink and {cells} mosaic changes")


def pin_edges(prefix, card):
    reference = card.crop((240, 160, 640, 400))
    exported = pixels(prefix + "-edge-copy")
    check(exported.size == reference.size and exported.tobytes() == reference.tobytes(),
          f"Drag changed original pixels on {prefix}")
    shown = pixels(prefix + "-edge").crop((240, 160, 740, 460))
    for x, y in [(30, 30), (100, 125), (220, 170), (475, 275)]:
        source = reference.getpixel((int(x * .8), int(y * .8)))
        actual = shown.getpixel((x, y))
        check(max(abs(a - b) for a, b in zip(source, actual)) <= 2, f"Resize preview: {prefix} {x},{y}")
    scaled = pixels(("wine" if prefix == "wine" else "x11") + "-2x-resized-copy")
    check(scaled.size == (752, 518) and scaled.tobytes() == card.crop((256, 102, 1008, 620)).tobytes(),
          f"Scaled drag changed pixels on {prefix}")
    geometry = (EVIDENCE / f"{prefix}-through-geometry.txt").read_text()
    pos = re.search(r"Position: (\d+),(\d+)", geometry)
    check(pos and "Geometry: 400x240" in geometry, f"Missing second pin size: {prefix}")
    x, y = map(int, pos.groups())
    frame = (x, y, x + 400, y + 240)
    hint = pixels(prefix + "-through-hint").crop(frame)
    clean = pixels(prefix + "-through-clean").crop(frame)
    check(clean.tobytes() == reference.tobytes(), f"Reminder left pixels behind on {prefix}")
    check(hint.crop((0, 0, 400, 200)).tobytes() == clean.crop((0, 0, 400, 200)).tobytes(),
          f"Reminder obscures content above the bottom strip on {prefix}")
    changed = sum(a != b for a, b in zip(hint.get_flattened_data(), clean.get_flattened_data()))
    check(4000 <= changed <= 6000, f"Missing or oversized reminder on {prefix}: {changed}")
    print(f"{prefix}: reminder cleared, all 96,000 original pixels visible before click-through")
    print(f"{prefix}: original 400x240 and 752x518 exports retained after native resize")


def upgrade(prefix, card):
    bounds = (160, 110, 780, 610)
    before = card.crop(bounds)
    result = pixels(prefix + "-ink")
    for phase in ("ink-pin", "ink-settled"):
        visible = pixels(f"{prefix}-{phase}").crop(bounds)
        check(result.size == (620, 500) and result.tobytes() == visible.tobytes(), f"Custom pin display: {prefix} {phase}")
    count = 0
    for i, (a, b) in enumerate(zip(before.get_flattened_data(), result.get_flattened_data())):
        if a == b:
            continue
        x, y = i % 620, i // 620
        check(159 <= x <= 460 and 149 <= y <= 356 and
              min(abs(x - 160), abs(x - 460), abs(y - 150), abs(y - 356)) <= 1,
              f"Unexpected overlay pixel at {x},{y}: {prefix}")
        expected = [(v * 127 + c * 128) / 255 for v, c in zip(a, (32, 82, 164))]
        check(all(abs(v - e) <= 2 for v, e in zip(b, expected)), f"Incorrect alpha at {x},{y}: {prefix}")
        count += 1
    check(count >= 2000, f"Missing custom rectangle: {prefix}")
    check(pixels(prefix + "-ink-undo").getpixel((320, 311))[:3] == (255, 84, 86),
          f"Undo failed to restore coral: {prefix}")
    for kind, rows in (("text", 2), ("html", 1), ("files", 2)):
        note = pixels(prefix + "-" + kind)
        check(note.height == 116 + 52 * rows and note.width >= 360, f"Bad card size: {prefix} {kind}")
        for row in range(rows):
            ink = note.crop((28, 80 + row * 52, note.width - 28, 132 + row * 52))
            check(sum(c[0] < 100 for c in ink.get_flattened_data()) > 100, f"Empty row: {prefix} {kind}")
    print(f"{prefix}: {count} blended border pixels, no UI, exact pin, undo, redo, cancel and text cards")


def features(prefix, card):
    reference = card.crop((312, 172, 912, 572))
    transposed = reference.transpose(Image.Transpose.TRANSPOSE)
    for kind, expected in (("quick", reference), ("playback", reference),
                           ("transpose", transposed), ("restored", transposed)):
        actual = pixels(f"{prefix}-{kind}")
        check(actual.size == expected.size and actual.tobytes() == expected.tobytes(),
              f"Wrong {kind} result on {prefix}, got {actual.size}")
    source = card.getpixel((512, 322))[:3]
    for kind, value in (("capture", "#%02X%02X%02X" % source), ("rgb", "rgb(%d, %d, %d)" % source),
                        ("pin", "#%02X%02X%02X" % source)):
        observed = (EVIDENCE / f"{prefix}-{kind}.txt").read_text().strip()
        check(observed == value, f"Incorrect {prefix} {kind} color {observed} vs {value}")
    show = pixels(f"{prefix}-turn").crop((412, 72, 812, 672))
    check(show.tobytes() == transposed.tobytes(), f"Pin presentation differs on {prefix}")
    lens = pixels(f"{prefix}-lens").crop((412, 72, 812, 672))
    check(lens.tobytes() != show.tobytes(), f"No pin magnifier on {prefix}")
    live = pixels(f"{prefix}-live")
    check(live.crop((128, 155, 210, 237)).tobytes() == card.crop((128, 155, 210, 237)).tobytes(),
          f"Edited selection lost after replay on {prefix}")
    art = pixels(f"{prefix}-new-art")
    check(art.size == (805, 496), f"Edited extent on {prefix}")
    def red(x, y):
        pixel = art.getpixel((x - 180, y - 130))
        return pixel[0] > 222 and pixel[1] < 138 and pixel[2] < 140
    check(any(red(x, y) for x in range(450, 464) for y in range(235, 253)), f"Missing edited vertex on {prefix}")
    check(not red(456, 326), f"Old vertex retained on {prefix}")
    check(any(red(x, y) for x in range(625, 685) for y in range(256, 310)), f"Missing text on {prefix}")
    print(f"{prefix}: exact quick-save, playback, rotated pin, recovered output, HEX/RGB, edited line and text")


def wayland(card):
    copied = pixels("weston-clipboard")
    check(copied.size == card.size and copied.tobytes() == card.tobytes(), "Wrong Wayland clipboard content")
    # Weston positions top levels itself. Verify the colours of the card and red arrow independent of position.
    for name in ("select", "pin", "escape", "paste", "paste-closed", "paste-cancel"):
        frame = pixels("weston-" + name)
        colors = {color: count for count, color in frame.getcolors(frame.width * frame.height)}
        mountain = colors.get((213, 123, 100, 255), 0)
        arrow = colors.get((255, 84, 86, 255), 0)
        visible = name in ("select", "pin", "paste")
        check(mountain > 15000 if visible else mountain == 0, f"Wayland {name} visibility")
        if name in ("pin", "select"):
            check(arrow > 50, f"Wayland {name} has no arrow")
    print("Weston: annotated pin, Esc, exact PNG from a second client and clipboard pin")


def scaled_pin(host, prefix):
    # The same physical pixels land at slightly different Y positions on the two desktops.
    log = (EVIDENCE / (host + "-scale.log")).read_text()
    position = re.search(r"Position: (-?\d+),(-?\d+).*?Geometry: (\d+)x(\d+)", log, re.S)
    check(position, f"Missing pin geometry on {host}")
    x, y, w, h = map(int, position.groups())
    desktop = pixels(prefix + "-2x-paste")
    shown = desktop.crop((x, y, x + w, y + h))
    source = pixels(prefix + "-2x-plain")
    check(shown.size == source.size and shown.tobytes() == source.tobytes(), f"Scaled pin differs on {host}")
    print(f"{host}: scaled clipboard pin at ({x},{y}) matches all {w * h} original pixels")


def offset_display():
    root = pixels("offset-source")
    entire = root.crop((640, 0, 1280, 800))
    area = root.crop((758, 150, 1168, 552))
    for scale in (1, 2):
        frame = pixels(f"offset-frame-{scale}")
        output = pixels(f"offset-export-{scale}")
        check(frame.size == entire.size and frame.tobytes() == entire.tobytes(), f"Offset display {scale}")
        check(output.size == area.size and output.tobytes() == area.tobytes(), f"Offset crop {scale}")
        check(pixels(f"offset-pin-{scale}").crop((758, 150, 1168, 552)).tobytes() == area.tobytes(),
              f"Offset pin {scale}")
    check(pixels("offset-cancel").tobytes() == area.tobytes(), "Clipboard changed on display removal")
    print("X11: origin (640,0), exact image at both scales, pin at (758,150), layout change cancels")


def main():
    with Image.open(BASE / "tmp/checks/card.png") as photo:
        card = photo.convert("RGBA")
    selected = (256, 102, 1008, 620)
    reference = card.crop(selected)
    for platform in ("gtk", "wine"):
        features(platform, card)
        upgrade(platform, card)
        pin_edges(platform, card)
    wayland(card)
    offset_display()
    scaled_pin("gtk", "x11")
    scaled_pin("win", "wine")
    for name in ("x11-plain", "wine-plain", "x11-2x-plain", "wine-2x-plain", "portal-plain", "portal-cancel"):
        frame = pixels(name)
        check(frame.size == (752, 518) and frame.tobytes() == reference.tobytes(), f"Crop differs: {name}")
        print(f"{name}: 389536/389536 pixels identical")
    for prefix in ("x11", "wine"):
        editor(prefix, card, reference)
        exported = pixels(prefix + "-export")
        check(exported.size == reference.size, f"Incorrect size: {prefix}")
        check(exported.tobytes() == pixels(prefix + "-after-cancel").tobytes(), f"Clipboard changed: {prefix}")
        check(pixels(prefix + "-pin").crop((94, 38, 846, 556)).tobytes() == exported.tobytes(), f"Pin differs: {prefix}")
        different = [(i % 752, i // 752) for i, (a, b) in
                     enumerate(zip(reference.get_flattened_data(), exported.get_flattened_data())) if a != b]
        check(len(different) > 500, f"Missing arrow: {prefix}")
        check(all(119 <= x <= 411 and 135 <= y <= 244 for x, y in different), f"Unexpected output pixel: {prefix}")
        print(f"{prefix}: {len(different)} arrow pixels, unchanged clipboard after Esc, moved pin matches")
    for name in ("gtk-saved", "wine-saved"):
        frame = pixels(name)
        check(frame.size == reference.size, f"Wrong saved size: {name}")
        changed = 0
        for i, (a, b) in enumerate(zip(reference.get_flattened_data(), frame.get_flattened_data())):
            if a != b:
                x, y = i % frame.width, i // frame.width
                changed += 1
                check((92 <= x <= 368 and 98 <= y <= 392) and
                      min(abs(x - 94), abs(x - 366), abs(y - 100), abs(y - 390)) <= 2, f"Extra pixel {name} {x},{y}")
        check(changed > 1200, f"Missing redone annotation: {name}")
        print(f"{name}: {changed} rectangle pixels, no surrounding controls")
    for name in ("gtk-out-1", "gtk-out-2", "win-out-96", "win-out-192"):
        frame = pixels(name)
        check(frame.size == (880, 528) and frame.getpixel((0, 0))[:3] == (238, 242, 248), name)
        red = lambda x, y: frame.getpixel((x, y))[0] > 220 and frame.getpixel((x, y))[1] < 135
        check(any(red(x, y) for x in range(230, 340) for y in range(117, 155)), f"Missing label: {name}")
        check(any(red(x, y) for x in range(315, 350) for y in range(240, 270)), f"Missing arrow: {name}")
        print(f"{name}: 880x528, text and arrow present")


if __name__ == "__main__":
    main()
