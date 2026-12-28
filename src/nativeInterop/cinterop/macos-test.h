// Included ONLY by the test binary. No activation, system capture, general pasteboard or global shortcut.
static int verifyHiddenWindows(void) {
    app.testing = YES;
    app.privateBoard = [NSPasteboard pasteboardWithUniqueName];
    if (!app.privateBoard) return 1;
    @try {
        unsigned char pixels[360 * 160 * 4];
        for (int y = 0; y < 160; y++) for (int x = 0; x < 360; x++) {
            int pos = (y * 360 + x) * 4;
            pixels[pos] = x % 256;
            pixels[pos + 1] = y;
            pixels[pos + 2] = 33;
            pixels[pos + 3] = 255;
        }
        NSImage *icon = statusIcon();
        if (!icon.isTemplate || icon.representations.count != 2) return 2;
        NSMenu *menu = [[NSMenu alloc] initWithTitle:@"Pinleaf"];
        menu.autoenablesItems = NO;
        [app menuNeedsUpdate:menu];
        if (menu.numberOfItems != 14 || ![menu.itemArray[2].title containsString:@"⌃⌥A"] ||
            ![menu.itemArray[3].title containsString:@"⌃⌥V"] || menu.itemArray[4].isEnabled ||
            menu.itemArray[6].submenu.numberOfItems != 6) return 14;
        if (!pl_copy(pixels, 360, 160)) return 3;
        if (!fromBoard() || !fromBoard() || app.windows.count != 2) return 4;
        [app menuNeedsUpdate:menu];
        if (!menu.itemArray[4].isEnabled || ![menu.itemArray[4].title containsString:@"2"]) return 15;
        LeafPanel *one = app.windows[@1], *two = app.windows[@2];
        if (!one || !two || one.visible || two.visible || one.level != NSFloatingWindowLevel) return 5;
        NSRect initial = one.frame;
        NSView *view = one.contentView;
        NSBitmapImageRep *surface = [view bitmapImageRepForCachingDisplayInRect:view.bounds];
        [view cacheDisplayInRect:view.bounds toBitmapImageRep:surface];
        if (!surface || !surface.pixelsWide || !surface.pixelsHigh) return 6;
        // The cached display is in the monitor profile. Check channel order and orientation
        // there, then compare all sRGB bytes in the PNG round trip below.
        NSColor *(^sample)(int, int) = ^NSColor *(int x, int y) {
            return [[surface colorAtX:x * surface.pixelsWide / 360 y:y * surface.pixelsHigh / 160]
                colorUsingColorSpace:NSColorSpace.sRGBColorSpace];
        };
        if (sample(210, 60).redComponent < sample(20, 60).redComponent + .4 ||
            sample(100, 145).greenComponent < sample(100, 12).greenComponent + .25) return 7;
        sendLeaf(PL_SCROLL, 1, 0, .5, .5, .a = 120);
        sendLeaf(PL_SCROLL, 1, PL_SHIFT, .5, .5, .a = -240);
        if (one.frame.size.width <= initial.size.width || fabs(one.alphaValue - .8) > .01 || two.alphaValue != 1) return 8;
        sendLeaf(PL_KEY, 1, .text = "copy");
        NSData *content = [app.privateBoard dataForType:NSPasteboardTypePNG];
        NSBitmapImageRep *back = [NSBitmapImageRep imageRepWithData:content];
        if (back.pixelsWide != 360 || back.pixelsHigh != 160) return 9;
        CGColorSpaceRef srgb = CGColorSpaceCreateWithName(kCGColorSpaceSRGB);
        CGContextRef raster = CGBitmapContextCreate(NULL, 360, 160, 8, 360 * 4, srgb, kCGImageAlphaPremultipliedLast | kCGBitmapByteOrder32Big);
        CGColorSpaceRelease(srgb);
        CGContextDrawImage(raster, CGRectMake(0, 0, 360, 160), back.CGImage);
        unsigned char *decoded = CGBitmapContextGetData(raster);
        BOOL matches = !memcmp(pixels, decoded, sizeof pixels);
        CGContextRelease(raster);
        if (!matches) return 13;
        sendLeaf(PL_KEY, 1, .text = "reset");
        if (one.alphaValue != 1 || fabs(one.frame.size.width - initial.size.width) > .51) return 10;
        sendLeaf(PL_KEY, 1, .text = "escape");
        if (app.windows.count != 1 || app.windows[@2] != two) return 11;
        if (!sendLeaf(PL_RECOVER, 0) || app.windows.count != 2 || !app.windows[@1]) return 18;
        leafText(PL_KEY, 1, "2", 0);
        leafText(PL_KEY, 1, "3", 0);
        LeafPanel *moved = app.windows[@1];
        if (fabs(moved.frame.size.width - initial.size.height) > .51) return 19;
        leafText(PL_KEY, 1, "copy", 0);
        NSBitmapImageRep *turned = [NSBitmapImageRep imageRepWithData:[app.privateBoard dataForType:NSPasteboardTypePNG]];
        if (turned.pixelsWide != 160 || turned.pixelsHigh != 360) return 20;
        sendLeaf(PL_POINTER, 1, PL_ALT, 20.5, 55.5, 160, 360);
        leafText(PL_KEY, 1, "c", PL_ALT);
        if (![[app.privateBoard stringForType:NSPasteboardTypeString] isEqualToString:@"#371421"]) return 21;
        sendLeaf(PL_POINTER, 1);
        leafText(PL_KEY, 1, "thumbnail", 0);
        if (!(leafText(PL_QUERY, 1, "thumbnail", 0) & PL_CHECKED)) return 22;
        leafText(PL_KEY, 0, "toggle", 0);
        if (app.windows.count != 0 || sendLeaf(PL_RECOVER, 0)) return 23;
        leafText(PL_KEY, 0, "toggle", 0);
        if (app.windows.count != 2 || app.windows[@1].visible) return 24;
        leafText(PL_KEY, 1, "move-2", 0);
        leafText(PL_KEY, 0, "group-2", 0);
        if (app.windows.count != 1 || !app.windows[@1]) return 25;
        leafText(PL_KEY, 1, "escape", PL_SHIFT);
        if (app.windows.count != 0 || sendLeaf(PL_RECOVER, 0)) return 26;
        leafText(PL_KEY, 0, "group-0", 0);
        if (app.windows.count != 1 || !app.windows[@2]) return 27;
        sendLeaf(PL_CLOSE_PINS, 0);
        if (app.windows.count != 0) return 12;
        NSRect work = NSScreen.screens.firstObject.visibleFrame;
        if (!pl_present(91, PL_FROM_SCREEN, NSMaxX(work) - 4, -NSMinY(work) - 4, 44, 44, 1)) return 16;
        LeafPanel *corner = app.windows[@91];
        if (!corner || corner.visible || !NSContainsRect(work, corner.frame)) return 17;
        pl_close(91);
        return 0;
    } @finally {
        [app.privateBoard releaseGlobally];
        app.privateBoard = nil;
    }
}
