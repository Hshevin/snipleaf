#!/usr/bin/env python3
"""Read the controlled test frames and verify pixel contents. Requires Pillow, used for tests only."""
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
    wayland(card)
    offset_display()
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
