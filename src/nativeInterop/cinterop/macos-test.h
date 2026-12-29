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
        if (menu.numberOfItems != 16 || ![menu.itemArray[2].title containsString:@"⌃⌥A"] ||
            ![menu.itemArray[3].title containsString:@"⌃⌥V"] || menu.itemArray[4].isEnabled ||
            menu.itemArray[6].submenu.numberOfItems != 6) return 14;
        if (!pl_copy(pixels, 360, 160)) return 3;
        pl_request_paste(PL_AUTO);
        pl_request_paste(PL_AUTO);
        if (app.windows.count != 2) return 4;
        [app menuNeedsUpdate:menu];
        if (!menu.itemArray[4].isEnabled || ![menu.itemArray[4].title containsString:@"2"]) return 15;
        LeafPanel *one = app.windows[@1], *two = app.windows[@2];
        if (!one || !two || one.visible || two.visible || one.level != NSFloatingWindowLevel) return 5;
        NSRect initial = one.frame;
        // Real hidden NSPanel objects, synthetic events delivered only to their views.
        NSInteger sequence = app.privateBoard.changeCount;
        if (!(leafText(PL_QUERY, 0, "restore-input", 0) & PL_DISABLED)) return 40;
        leafText(PL_KEY, 1, "passthrough", 0);
        if (!one.ignoresMouseEvents || two.ignoresMouseEvents ||
            (leafText(PL_QUERY, 0, "restore-input", 0) & PL_DISABLED)) return 41;
        leafText(PL_KEY, 2, "x", 0);
        if (!two.ignoresMouseEvents) return 42;
        leafText(PL_KEY, 0, "restore-input", 0);
        if (one.ignoresMouseEvents || two.ignoresMouseEvents) return 43;
        NSPoint start = NSMakePoint(NSMaxX(initial) - 2, NSMinY(initial) + 2);
        void (^mouse)(NSEventType, NSPoint) = ^(NSEventType kind, NSPoint at) {
            NSEvent *event = [NSEvent mouseEventWithType:kind location:[one convertPointFromScreen:at]
                modifierFlags:0 timestamp:0 windowNumber:one.windowNumber context:nil eventNumber:0 clickCount:1 pressure:1];
            if (kind == NSEventTypeLeftMouseDown) [one.contentView mouseDown:event];
            else if (kind == NSEventTypeLeftMouseUp) [one.contentView mouseUp:event];
            else [one.contentView mouseDragged:event];
        };
        NSPoint to = NSMakePoint(start.x + 90, start.y - 40);
        mouse(NSEventTypeLeftMouseDown, start);
        mouse(NSEventTypeLeftMouseDragged, to);
        if (fabs(NSWidth(one.frame) - NSWidth(initial) - 90) > .51 ||
            fabs(NSMaxY(one.frame) - NSMaxY(initial)) > .51) return 44;
        pl_release_pointer(1);
        if (!NSEqualRects(initial, one.frame)) return 45;
        mouse(NSEventTypeLeftMouseDown, start);
        mouse(NSEventTypeLeftMouseUp, to);
        if (fabs(NSHeight(one.frame) - NSHeight(initial) - 40) > .51 ||
            app.privateBoard.changeCount != sequence || one.visible) return 46;
        leafText(PL_KEY, 1, "reset", 0);
        if (fabs(NSWidth(one.frame) - NSWidth(initial)) > .51) return 47;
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
        leafText(PL_KEY, 1, "x", 0);
        sendLeaf(PL_KEY, 1, .text = "escape");
        if (one.ignoresMouseEvents || app.windows.count != 2) return 48;
        leafText(PL_KEY, 1, "x", 0);
        leafText(PL_KEY, 1, "close", 0);
        if (one.ignoresMouseEvents) return 49;
        if (app.windows.count != 1 || app.windows[@2] != two) return 11;
        if (!sendLeaf(PL_RECOVER, 0) || app.windows.count != 2 || !app.windows[@1]) return 18;
        leafText(PL_KEY, 1, "2", 0);
        leafText(PL_KEY, 1, "3", 0);
        LeafPanel *moved = app.windows[@1];
        if (moved.ignoresMouseEvents || (leafText(PL_QUERY, 1, "passthrough", 0) & PL_DISABLED)) return 50;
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

        // Only the private named board, even when the menu requests a different representation.
        NSPasteboard *pb = app.privateBoard;
        [pb clearContents];
        NSPasteboardItem *mixed = [NSPasteboardItem new];
        NSString *words = @"Pinleaf · 文字贴图\n一行中文和 English";
        NSString *html = @"<b>原样保留</b><img src='https://example.invalid/pixel'>";
        if (![mixed setString:words forType:NSPasteboardTypeString] ||
            ![mixed setData:[html dataUsingEncoding:NSUTF8StringEncoding] forType:NSPasteboardTypeHTML] ||
            ![pb writeObjects:@[mixed]]) return 28;
        NSInteger generation = pb.changeCount;
        pl_request_paste(PL_AUTO);
        leafText(PL_KEY, 0, "paste-html", 0);
        if (pb.changeCount != generation || app.windows.count != 2 || app.windows[@3].visible ||
            app.windows[@4].visible || !app.windows[@3] || !app.windows[@4]) return 29;
        if ((leafText(PL_QUERY, 3, "original", 0) & PL_DISABLED) ||
            app.windows[@3].frame.size.height != 110) return 30;
        leafText(PL_KEY, 3, "original", 0);
        if (![[pb stringForType:NSPasteboardTypeString] isEqualToString:words]) return 31;
        leafText(PL_KEY, 4, "original", 0);
        if (![[pb stringForType:NSPasteboardTypeString] isEqualToString:html]) return 32;
        leafText(PL_KEY, 3, "copy", 0);
        NSBitmapImageRep *card = [NSBitmapImageRep imageRepWithData:[pb dataForType:NSPasteboardTypePNG]];
        if (card.pixelsHigh != 220 || card.pixelsWide < 360) return 33;
        [pb clearContents];
        NSPasteboardItem *file = [NSPasteboardItem new];
        [file setString:@"file:///synthetic/no-such%20file.png" forType:NSPasteboardTypeFileURL];
        if (![pb writeObjects:@[file]]) return 34;
        generation = pb.changeCount;
        leafText(PL_KEY, 0, "paste-files", 0);
        if (pb.changeCount != generation || app.windows.count != 3 || !app.windows[@5]) return 35;
        leafText(PL_KEY, 5, "original", 0);
        if (![[pb stringForType:NSPasteboardTypeString] isEqualToString:@"/synthetic/no-such file.png"]) return 36;
        sendLeaf(PL_CLOSE_PINS, 0);
        return 0;
    } @finally {
        [app.privateBoard releaseGlobally];
        app.privateBoard = nil;
    }
}
