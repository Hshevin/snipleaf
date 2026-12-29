#import <AppKit/AppKit.h>
#import <Carbon/Carbon.h>
#import <UniformTypeIdentifiers/UniformTypeIdentifiers.h>
#import "events.h"

@class LeafApp;
static LeafApp *app;
static NSBitmapImageRep *bitmap(int w, int h) {
    if (w <= 0 || h <= 0 || w > 32767 || h > 32767 || w > 32000000 / h) return nil;
    NSBitmapImageRep *rep = [[NSBitmapImageRep alloc] initWithBitmapDataPlanes:NULL pixelsWide:w pixelsHigh:h bitsPerSample:8
        samplesPerPixel:4 hasAlpha:YES isPlanar:NO colorSpaceName:NSCalibratedRGBColorSpace
        bitmapFormat:NSBitmapFormatAlphaNonpremultiplied bytesPerRow:w * 4 bitsPerPixel:32];
    return [rep bitmapImageRepByRetaggingWithColorSpace:NSColorSpace.sRGBColorSpace];
}

static NSImage *statusIcon(void) {
    NSImage *icon = [[NSImage alloc] initWithSize:NSMakeSize(19, 19)];
    for (int n = 19; n <= 38; n += 19) {
        NSBitmapImageRep *rep = bitmap(n, n);
        if (!sendLeaf(PL_BRAND, 0, 1, .a = n, .data = rep.bitmapData)) continue;
        rep.size = icon.size;
        [icon addRepresentation:rep];
    }
    icon.template = YES;
    return icon;
}

static NSScreen *screenAt(NSPoint p) {
    for (NSScreen *screen in NSScreen.screens) if (NSPointInRect(p, screen.frame)) return screen;
    return NSScreen.mainScreen ?: NSScreen.screens.firstObject;
}
static NSScreen *pointerScreen(void) { return screenAt(NSEvent.mouseLocation); }

static BOOL activeSession(void) {
    NSDictionary *session = CFBridgingRelease(CGSessionCopyCurrentDictionary());
    return [session[(__bridge NSString *)kCGSessionOnConsoleKey] boolValue] &&
        [session[(__bridge NSString *)kCGSessionLoginDoneKey] boolValue] &&
        ![session[@"CGSSessionScreenIsLocked"] boolValue];
}

static int modifiers(NSEvent *event) {
    NSEventModifierFlags m = event.modifierFlags;
    return (m & NSEventModifierFlagShift ? PL_SHIFT : 0) |
        (m & (NSEventModifierFlagCommand | NSEventModifierFlagControl) ? PL_PRIMARY : 0) |
        (m & NSEventModifierFlagOption ? PL_ALT : 0);
}

static NSString *keyName(NSEvent *e) {
    switch (e.keyCode) {
        case kVK_Escape: return @"escape";
        case kVK_Return: case kVK_ANSI_KeypadEnter: return @"enter";
        case kVK_Tab: return @"tab";
        case kVK_Space: return @"space";
        case kVK_LeftArrow: return @"left";
        case kVK_RightArrow: return @"right";
        case kVK_DownArrow: return @"down";
        case kVK_UpArrow: return @"up";
        case kVK_ANSI_KeypadPlus: return @"+";
        case kVK_ANSI_KeypadMinus: return @"-";
        default: return e.charactersIgnoringModifiers.lowercaseString;
    }
}

static NSMenuItem *menuItem(NSMenu *menu, NSString *title, id target, SEL action, NSInteger tag) {
    NSMenuItem *item = [menu addItemWithTitle:title action:action keyEquivalent:@""];
    item.target = target;
    item.tag = tag;
    return item;
}

@interface LeafPanel : NSPanel
@end
@implementation LeafPanel
- (BOOL)canBecomeKeyWindow { return YES; }
- (BOOL)canBecomeMainWindow { return NO; }
@end

@interface LeafView : NSView <NSWindowDelegate>
@property int number;
@property CGFloat wheel;
@property BOOL resizing;
@property NSPoint pressScreen;
- (void)finishResize:(BOOL)cancel;
@property NSTrackingArea *tracking;
@end

@interface LeafApp : NSObject <NSApplicationDelegate, NSMenuDelegate>
@property NSMutableDictionary<NSNumber *, LeafPanel *> *windows;
@property NSStatusItem *status;
@property id middleMonitor;
@property BOOL busy;
@property BOOL testing;
@property BOOL suspended;
@property BOOL fallback;
@property int start;
@property int profile;
@property NSPasteboard *privateBoard;
- (void)trigger:(int)action;
- (void)permissionHelp;
- (void)showMenu;
- (void)choose:(NSMenuItem *)item;
@end

static EventHotKeyRef hotkeys[3];
static void appendChoices(NSMenu *menu, const LeafChoice *choices, int number) {
    menu.autoenablesItems = NO;
    for (const LeafChoice *entry = choices; entry->label; ++entry) {
        if (!leafVisible(number, entry)) continue;
        if (!entry->label[0]) { [menu addItem:NSMenuItem.separatorItem]; continue; }
        NSString *title = @(leafTitle(entry));
        if (!number && hotkeys[2] && entry->key && !strcmp(entry->key, "toggle")) {
            NSString *keys = app.profile == 3 ? @"⇧F3" : (app.profile == 0 ? @"⌃⌥H" : @"⌃⇧H");
            title = [title stringByAppendingFormat:@"    %@", keys];
        }
        NSMenuItem *item = menuItem(menu, title, app, @selector(choose:), number);
        if (entry->children) {
            NSMenu *sub = [[NSMenu alloc] initWithTitle:title];
            appendChoices(sub, entry->children, number);
            item.submenu = sub;
        } else {
            int flags = leafFlags(number, entry);
            item.representedObject = @(entry->key);
            item.enabled = !(flags & PL_DISABLED);
            if (flags & PL_CHECKED) item.state = NSControlStateValueOn;
        }
    }
}

@implementation LeafView
- (BOOL)isFlipped { return YES; }
- (BOOL)acceptsFirstResponder { return YES; }
- (BOOL)acceptsFirstMouse:(NSEvent *)event { return YES; }
- (BOOL)isOpaque { return YES; }

- (void)drawRect:(NSRect)dirtyRect {
    // AppKit has already installed the flipped text context for this draw pass.
    NSSize s = self.bounds.size;
    if (!sendLeaf(PL_PAINT, _number, .width = s.width, .height = s.height,
                  .data = NSGraphicsContext.currentContext.CGContext)) {
        [NSColor.windowBackgroundColor setFill];
        NSRectFill(dirtyRect);
    }
}


- (void)updatePinCursor:(NSEvent *)event {
    if (_resizing || app.testing) return;
    NSPoint p = [self convertPoint:event.locationInWindow fromView:nil];
    int hit = sendLeaf(PL_HIT, _number, 0, p.x, p.y, 1);
    NSCursor *cursor = NSCursor.openHandCursor;
    if (@available(macOS 15.0, *)) {
        if (hit) {
            NSCursorFrameResizePosition position = hit == PL_EW ? NSCursorFrameResizePositionLeft :
                hit == PL_NS ? NSCursorFrameResizePositionTop :
                hit == PL_NWSE ? NSCursorFrameResizePositionTopLeft : NSCursorFrameResizePositionTopRight;
            cursor = [NSCursor frameResizeCursorFromPosition:position inDirections:NSCursorFrameResizeDirectionsAll];
        }
    } else if (hit) {
        cursor = hit == PL_NS ? NSCursor.resizeUpDownCursor :
            hit == PL_EW ? NSCursor.resizeLeftRightCursor : NSCursor.crosshairCursor;
    }
    [cursor set];
}
- (void)cursorUpdate:(NSEvent *)event { [self updatePinCursor:event]; }

- (void)updateTrackingAreas {
    [super updateTrackingAreas];
    if (_tracking) [self removeTrackingArea:_tracking];
    _tracking = [[NSTrackingArea alloc] initWithRect:NSZeroRect
        options:NSTrackingMouseMoved | NSTrackingMouseEnteredAndExited | NSTrackingCursorUpdate | NSTrackingActiveAlways |
            NSTrackingInVisibleRect owner:self userInfo:nil];
    [self addTrackingArea:_tracking];
}

- (void)inspect:(NSPoint)p flags:(int)flags {
    sendLeaf(PL_POINTER, _number, flags, p.x, p.y, self.bounds.size.width, self.bounds.size.height);
}

- (void)mouseMoved:(NSEvent *)event {
    [self updatePinCursor:event];
    if (self.window.keyWindow && (modifiers(event) & PL_ALT)) [self inspect:[self convertPoint:event.locationInWindow fromView:nil] flags:PL_ALT];
}
- (void)mouseEntered:(NSEvent *)event { [self mouseMoved:event]; }
- (void)mouseExited:(NSEvent *)event { [self inspect:NSZeroPoint flags:0]; }
- (void)windowDidResignKey:(NSNotification *)notification {
    [self finishResize:YES];
    [self inspect:NSZeroPoint flags:0];
}
- (void)flagsChanged:(NSEvent *)event {
    int flags = modifiers(event);
    if (event.keyCode == kVK_Option || event.keyCode == kVK_RightOption)
        [self inspect:[self convertPoint:self.window.mouseLocationOutsideOfEventStream fromView:nil] flags:flags];
    if ((event.keyCode == kVK_Shift || event.keyCode == kVK_RightShift) && (flags & PL_SHIFT))
        leafText(PL_KEY, _number, "shift", flags);
}

- (void)mouseDown:(NSEvent *)event {
    if (!app.testing) [self.window makeKeyAndOrderFront:nil];
    if (event.clickCount >= 2) {
        leafText(PL_KEY, _number, modifiers(event) & PL_SHIFT ? "thumbnail" : "close", 0);
        return;
    }
    NSPoint p = [self convertPoint:event.locationInWindow fromView:nil];
    _pressScreen = [self.window convertPointToScreen:event.locationInWindow];
    _resizing = sendLeaf(PL_BEGIN_RESIZE, _number, 0, p.x, p.y, 1, 0, 1) == PL_HOST_RESIZE;
    if (!_resizing && !app.testing) [self.window performWindowDragWithEvent:event];
}
- (void)mouseDragged:(NSEvent *)event {
    if (!_resizing) return;
    NSPoint at = [self.window convertPointToScreen:event.locationInWindow];
    sendLeaf(PL_RESIZE_DELTA, _number, 0, at.x - _pressScreen.x, _pressScreen.y - at.y);
}
- (void)mouseUp:(NSEvent *)event {
    if (!_resizing) return;
    [self mouseDragged:event];
    [self finishResize:NO];
    [self updatePinCursor:event];
}
- (void)finishResize:(BOOL)cancel {
    if (!_resizing) return;
    _resizing = NO;
    sendLeaf(cancel ? PL_ABORT_RESIZE : PL_END_RESIZE, _number);
}
- (void)otherMouseDown:(NSEvent *)event {
    if (event.buttonNumber == 2) leafText(PL_KEY, _number, "reset", 0);
}

- (void)rightMouseDown:(NSEvent *)event {
    if (_resizing) { [self finishResize:YES]; return; }
    [self.window makeKeyAndOrderFront:nil];
    NSMenu *menu = [[NSMenu alloc] initWithTitle:@"Pinleaf"];
    NSPoint p = [self convertPoint:event.locationInWindow fromView:nil];
    sendLeaf(PL_CONTEXT, _number, 0, p.x, p.y, self.bounds.size.width, self.bounds.size.height);
    appendChoices(menu, pinChoices, _number);
    [NSMenu popUpContextMenu:menu withEvent:event forView:self];
}

- (void)scrollWheel:(NSEvent *)event {
    CGFloat dy = event.scrollingDeltaY ?: event.scrollingDeltaX;
    CGFloat delta = event.hasPreciseScrollingDeltas ? dy / 46.0 : dy;
    _wheel += delta;
    if (fabs(_wheel) < .12) return;
    NSPoint p = [self convertPoint:event.locationInWindow fromView:nil];
    int steps = lround(MAX(-4.0, MIN(4.0, _wheel)) * 120);
    _wheel = 0;
    sendLeaf(PL_SCROLL, _number, modifiers(event), p.x / MAX(1, self.bounds.size.width),
        p.y / MAX(1, self.bounds.size.height), .a = steps);
}

- (void)keyDown:(NSEvent *)event {
    NSString *key = keyName(event);
    if (event.isARepeat && [key isEqual:@"x"]) return;
    if (_resizing && [key isEqual:@"escape"]) { [self finishResize:YES]; return; }
    if (key.length) sendLeaf(PL_KEY, _number, modifiers(event), .text = key.UTF8String);
}

- (BOOL)performKeyEquivalent:(NSEvent *)event {
    if (event.modifierFlags & NSEventModifierFlagCommand) {
        NSString *key = keyName(event);
        if ([key isEqual:@"q"]) { [NSApp terminate:nil]; return YES; }
        if ([@[@"c", @"s", @"w", @"+", @"=", @"-", @"0"] containsObject:key]) {
            [self keyDown:event];
            return YES;
        }
    }
    return [super performKeyEquivalent:event];
}

- (BOOL)windowShouldClose:(NSWindow *)sender {
    sendLeaf(PL_CLOSE, _number);
    return NO;
}
@end

static LeafPanel *makePanel(int number, NSRect frame) {
    LeafPanel *panel = [[LeafPanel alloc] initWithContentRect:frame styleMask:NSWindowStyleMaskBorderless
        backing:NSBackingStoreBuffered defer:NO];
    if (!panel) return nil;
    panel.title = [NSString stringWithFormat:@"Pinleaf · 贴图 %d", number];
    panel.releasedWhenClosed = NO;
    panel.restorable = NO;
    panel.hidesOnDeactivate = NO;
    panel.hasShadow = YES;
    panel.opaque = YES;
    panel.backgroundColor = NSColor.blackColor;
    panel.acceptsMouseMovedEvents = YES;
    panel.level = NSFloatingWindowLevel;
    panel.collectionBehavior = NSWindowCollectionBehaviorCanJoinAllSpaces |
        NSWindowCollectionBehaviorFullScreenAuxiliary | NSWindowCollectionBehaviorIgnoresCycle;
    LeafView *view = [[LeafView alloc] initWithFrame:NSMakeRect(0, 0, frame.size.width, frame.size.height)];
    view.number = number;
    [view setAccessibilityLabel:@"置顶贴图。右键查看操作，Esc 关闭。"];
    panel.contentView = view;
    panel.delegate = view;
    panel.initialFirstResponder = view;
    [panel setFrame:frame display:NO];
    app.windows[@(number)] = panel;
    return panel;
}

void *pl_window(int id) { return (__bridge void *)app.windows[@(id)]; }
void pl_release_pointer(int id) {
    [(LeafView *)app.windows[@(id)].contentView finishResize:YES];
}

void pl_close(int id) {
    LeafPanel *panel = app.windows[@(id)];
    if (!panel) return;
    [app.windows removeObjectForKey:@(id)];
    panel.delegate = nil;
    [panel orderOut:nil];
    [panel close];
}

int pl_present(int id, int mode, double x, double y, double width, double height, double opacity) {
    LeafPanel *pin = app.windows[@(id)];
    NSScreen *screen = (mode == PL_FROM_SCREEN || mode == PL_REOPEN) ? screenAt(NSMakePoint(x, -y - .01)) : (pin.screen ?: pointerScreen());
    if (!screen) return 0;
    NSRect work = screen.visibleFrame;
    NSRect frame = NSMakeRect(0, 0, MAX(1, width), MAX(1, height));
    if (mode == PL_ADJUST) {
        if (!pin) return 0;
        NSRect old = pin.frame;
        frame.origin.x = old.origin.x + x * (old.size.width - frame.size.width);
        frame.origin.y = old.origin.y + (1 - y) * (old.size.height - frame.size.height);
    } else if (mode == PL_FROM_SCREEN || mode == PL_REOPEN) {
        frame.origin.x = x;
        frame.origin.y = -y - frame.size.height;
    } else {
        CGFloat cascade = (app.windows.count % 7) * 18;
        frame.origin.x = NSMidX(work) - frame.size.width * .5 + cascade;
        frame.origin.y = NSMidY(work) - frame.size.height * .5 - cascade;
    }
    if (mode == PL_FROM_SCREEN) {
        if (frame.size.width <= work.size.width)
            frame.origin.x = MAX(NSMinX(work), MIN(frame.origin.x, NSMaxX(work) - frame.size.width));
        if (frame.size.height <= work.size.height)
            frame.origin.y = MAX(NSMinY(work), MIN(frame.origin.y, NSMaxY(work) - frame.size.height));
    } else {
        CGFloat margin = MIN(32, MIN(frame.size.width, frame.size.height));
        frame.origin.x = MAX(NSMinX(work) - frame.size.width + margin, MIN(frame.origin.x, NSMaxX(work) - margin));
        frame.origin.y = MAX(NSMinY(work) - frame.size.height + margin, MIN(frame.origin.y, NSMaxY(work) - margin));
    }
    if (!pin) pin = makePanel(id, frame);
    if (!pin) return 0;
    [pin setFrame:frame display:YES];
    pin.alphaValue = opacity;
    if (!app.testing) {
        [NSApp activate];
        [pin makeKeyAndOrderFront:nil];
        [pin makeFirstResponder:pin.contentView];
    }
    return 1;
}

int pl_geometry(int id, LeafGeometry *geometry) {
    LeafPanel *pin = app.windows[@(id)];
    if (!pin) return 0;
    NSRect frame = pin.frame;
    *geometry = (LeafGeometry){NSMinX(frame), -NSMaxY(frame), pin.backingScaleFactor};
    return 1;
}
void pl_invalidate(int id) { app.windows[@(id)].contentView.needsDisplay = YES; }

static NSPasteboard *board(void) {
    return app.testing ? app.privateBoard : NSPasteboard.generalPasteboard;
}

int pl_copy_text(const char *text) {
    NSPasteboard *pb = board();
    [pb clearContents];
    return [pb setString:@(text) forType:NSPasteboardTypeString];
}

int pl_copy(const void *rgba, int width, int height) {
    @autoreleasepool {
        NSBitmapImageRep *rep = bitmap(width, height);
        if (!rep) return 0;
        memcpy(rep.bitmapData, rgba, (size_t)width * height * 4);
        NSData *png = [rep representationUsingType:NSBitmapImageFileTypePNG properties:@{}];
        if (!png) return 0;
        NSPasteboardItem *item = [NSPasteboardItem new];
        if (![item setData:png forType:NSPasteboardTypePNG]) return 0;
        NSData *tiff = rep.TIFFRepresentation;
        if (tiff) [item setData:tiff forType:NSPasteboardTypeTIFF];
        NSPasteboard *clipboard = board();
        [clipboard clearContents];
        return [clipboard writeObjects:@[item]];
    }
}

int pl_paste_active(void) {
    return app.testing || (!app.suspended && activeSession());
}

void pl_request_paste(int mode) {
    if (app.busy || !pl_paste_active() || sendLeaf(PL_BUSY, 0)) return;
    NSScreen *screen = pointerScreen();
    app.busy = YES;
    sendLeaf(PL_READ, 0, 0, screen.backingScaleFactor, 1, screen.visibleFrame.size.width,
        screen.visibleFrame.size.height, mode, 0, (__bridge void *)board());
    app.busy = NO;
}

static NSString *folder(NSSearchPathDirectory kind) {
    NSFileManager *fm = NSFileManager.defaultManager;
    NSURL *base = [fm URLsForDirectory:kind inDomains:NSUserDomainMask].firstObject;
    NSURL *url = [base URLByAppendingPathComponent:@"Pinleaf" isDirectory:YES];
    if (url && [fm createDirectoryAtURL:url withIntermediateDirectories:YES
        attributes:@{NSFilePosixPermissions:@0700} error:nil]) return url.path;
    return nil;
}

int pl_quick(void) {
    if (app.testing) return -1;
    NSString *path = folder(NSPicturesDirectory);
    if (!path) return -1;
    NSDateFormatter *fmt = [NSDateFormatter new];
    fmt.locale = [NSLocale localeWithLocaleIdentifier:@"en_US_POSIX"];
    fmt.dateFormat = @"yyyy-MM-dd HH.mm.ss.SSS";
    NSString *stamp = [fmt stringFromDate:NSDate.date];
    for (int i = 0; i < 100; ++i) {
        NSString *name = [NSString stringWithFormat:@"Pinleaf %@-%02d.png", stamp, i];
        NSString *file = [path stringByAppendingPathComponent:name];
        if (!pl_reserve(file.UTF8String)) continue;
        if (sendLeaf(PL_SAVE, 0, .text = file.UTF8String)) return 1;
        pl_remove(file.UTF8String);
        break;
    }
    return -1;
}

int pl_confirm(const char *message) {
    if (app.testing) return 0;
    NSAlert *alert = [NSAlert new];
    alert.messageText = @"Pinleaf";
    alert.informativeText = @(message);
    [alert addButtonWithTitle:@"取消"];
    [alert addButtonWithTitle:@"确认"];
    alert.window.level = NSPopUpMenuWindowLevel + 2;
    app.busy = YES;
    [NSApp activate];
    BOOL accepted = [alert runModal] == NSAlertSecondButtonReturn;
    app.busy = NO;
    return accepted;
}

int pl_choose(int id) {
    if (app.testing || app.busy) return 0;
    app.busy = YES;
    LeafPanel *window = app.windows[@(id)];
    NSSavePanel *picker = NSSavePanel.savePanel;
    picker.allowedContentTypes = @[UTTypePNG];
    picker.canCreateDirectories = YES;
    picker.title = @"另存为 PNG";
    NSDateFormatter *format = [NSDateFormatter new];
    format.locale = [NSLocale localeWithLocaleIdentifier:@"en_US_POSIX"];
    format.dateFormat = @"yyyy-MM-dd HH.mm.ss";
    picker.nameFieldStringValue = [NSString stringWithFormat:@"Pinleaf %@.png", [format stringFromDate:NSDate.date]];
    int result = 0;
    if ([picker runModal] == NSModalResponseOK && app.windows[@(id)] == window)
        result = sendLeaf(PL_SAVE, id, .text = picker.URL.path.UTF8String) ? 1 : -1;
    app.busy = NO;
    return result;
}

void pl_report(const char *message) {
    if (app.testing) { fprintf(stderr, "%s\n", message); return; }
    NSAlert *alert = [NSAlert new];
    alert.messageText = @"Pinleaf";
    alert.informativeText = @(message);
    [alert addButtonWithTitle:@"知道了"];
    alert.window.level = NSPopUpMenuWindowLevel + 2;
    BOOL old = app.busy;
    app.busy = YES;
    [NSApp activate];
    [alert runModal];
    app.busy = old;
}

void pl_denied(const char *message) {
    if (app.testing) fprintf(stderr, "%s\n", message);
    else [app permissionHelp];
}
void pl_completed(void) {}

static const UInt32 keys[][2] = {
    {kVK_ANSI_A, kVK_ANSI_V}, {kVK_ANSI_A, kVK_ANSI_V},
    {kVK_ANSI_1, kVK_ANSI_2}, {kVK_F1, kVK_F3}
};
static const UInt32 masks[] = {controlKey | optionKey, controlKey | shiftKey, controlKey | shiftKey, 0};
static EventHandlerRef handler;
static NSArray<NSArray<NSString *> *> *keyTitles(void) {
    return @[@[@"⌃⌥A", @"⌃⌥V"], @[@"⌃⇧A", @"⌃⇧V"], @[@"⌃⇧1", @"⌃⇧2"], @[@"F1", @"F3"], @[@"", @""]];
}

static void unbind(void) {
    for (int i = 0; i < 3; i++) if (hotkeys[i]) { UnregisterEventHotKey(hotkeys[i]); hotkeys[i] = NULL; }
}

static BOOL bindProfile(int index) {
    unbind();
    if (index == 4) return YES;
    for (int i = 0; i < 2; i++) {
        EventHotKeyID key = {'PLef', i + 1};
        if (!handler || RegisterEventHotKey(keys[index][i], masks[index], key, GetApplicationEventTarget(),
                                            0, &hotkeys[i]) != noErr) {
            unbind();
            return NO;
        }
    }
    EventHotKeyID hide = {'PLef', 3};
    RegisterEventHotKey(index == 3 ? kVK_F3 : kVK_ANSI_H, index == 3 ? shiftKey : masks[index],
        hide, GetApplicationEventTarget(), 0, &hotkeys[2]);
    return YES;
}

static void configure(int desired) {
    if (desired < 0 || desired > 4) desired = 0;
    app.profile = 4;
    if (desired == 4) unbind();
    else for (int i = 0; i < 4; i++) {
        int index = (desired + i) % 4;
        if (index == 3 && desired != 3) continue;
        if (bindProfile(index)) { app.profile = index; break; }
    }
    app.fallback = desired != app.profile;
}

static OSStatus hotkey(EventHandlerCallRef next, EventRef event, void *unused) {
    (void)next; (void)unused;
    EventHotKeyID key;
    if (GetEventParameter(event, kEventParamDirectObject, typeEventHotKeyID, NULL,
        sizeof key, NULL, &key) != noErr || key.signature != 'PLef') return eventNotHandledErr;
    if (!app.busy && !app.suspended && activeSession() && !sendLeaf(PL_BUSY, 0)) {
        if (key.id == 3) leafText(PL_KEY, 0, "toggle", 0);
        else if (key.id != 2 || !sendLeaf(PL_RECOVER, 0)) [app trigger:(int)key.id];
    }
    return noErr;
}

@implementation LeafApp
- (void)applicationDidFinishLaunching:(NSNotification *)notification {
    self.status = [NSStatusBar.systemStatusBar statusItemWithLength:NSSquareStatusItemLength];
    self.status.button.image = statusIcon();
    self.status.button.toolTip = @"Pinleaf · 左键截图，中键贴图，右键打开菜单";
    [self.status.button setAccessibilityLabel:@"Pinleaf 截图菜单"];
    self.status.button.target = self;
    self.status.button.action = @selector(statusClick:);
    [self.status.button sendActionOn:NSEventMaskLeftMouseUp | NSEventMaskRightMouseUp];
    // Local events in the status button only. No input-monitoring permission.
    self.middleMonitor = [NSEvent addLocalMonitorForEventsMatchingMask:NSEventMaskOtherMouseUp
        handler:^NSEvent *(NSEvent *event) {
            NSStatusBarButton *button = app.status.button;
            if (event.buttonNumber == 2 && event.window == button.window &&
                NSPointInRect([button convertPoint:event.locationInWindow fromView:nil], button.bounds)) {
                [app trigger:PL_START_PASTE];
                return nil;
            }
            return event;
        }];
    EventTypeSpec type = {kEventClassKeyboard, kEventHotKeyPressed};
    InstallApplicationEventHandler(hotkey, 1, &type, NULL, &handler);
    NSUserDefaults *prefs = NSUserDefaults.standardUserDefaults;
    configure((int)[prefs integerForKey:@"shortcutPair"]);
    sendLeaf(PL_STARTUP, 0, .text = folder(NSApplicationSupportDirectory).UTF8String);
    NSNotificationCenter *workspace = NSWorkspace.sharedWorkspace.notificationCenter;
    for (NSString *name in @[NSWorkspaceSessionDidResignActiveNotification, NSWorkspaceScreensDidSleepNotification,
                              NSWorkspaceWillSleepNotification])
        [workspace addObserver:self selector:@selector(suspend:) name:name object:nil];
    for (NSString *name in @[NSWorkspaceSessionDidBecomeActiveNotification, NSWorkspaceScreensDidWakeNotification,
                              NSWorkspaceDidWakeNotification])
        [workspace addObserver:self selector:@selector(resume:) name:name object:nil];
    NSDistributedNotificationCenter *center = NSDistributedNotificationCenter.defaultCenter;
    [center addObserver:self selector:@selector(suspend:) name:@"com.apple.screenIsLocked" object:nil];
    [center addObserver:self selector:@selector(resume:) name:@"com.apple.screenIsUnlocked" object:nil];
    if (_start) [self trigger:_start];
    else if (![prefs boolForKey:@"introduced"] || _fallback) {
        [prefs setBool:YES forKey:@"introduced"];
        dispatch_async(dispatch_get_main_queue(), ^{ [self showMenu]; });
    }
}

- (void)statusClick:(id)sender {
    NSEvent *event = NSApp.currentEvent;
    if (event.type == NSEventTypeLeftMouseUp && !(event.modifierFlags & NSEventModifierFlagControl))
        [self trigger:PL_START_CAPTURE];
    else [self showMenu];
}
- (void)showMenu {
    if (_suspended || _busy || !activeSession()) return;
    NSMenu *menu = [[NSMenu alloc] initWithTitle:@"Pinleaf"];
    menu.autoenablesItems = NO;
    [self menuNeedsUpdate:menu];
    [menu popUpMenuPositioningItem:nil atLocation:NSMakePoint(0, -2) inView:self.status.button];
}
- (void)choose:(NSMenuItem *)item {
    if (!self.busy && !self.suspended && !sendLeaf(PL_BUSY, 0) && item.representedObject)
        leafText(PL_KEY, (int)item.tag, [item.representedObject UTF8String], 0);
}
- (BOOL)applicationShouldHandleReopen:(NSApplication *)sender hasVisibleWindows:(BOOL)flag {
    [self showMenu];
    return NO;
}
- (void)applicationWillTerminate:(NSNotification *)notification {
    sendLeaf(PL_SHUTDOWN, 0);
    if (_middleMonitor) [NSEvent removeMonitor:_middleMonitor];
    unbind();
    if (handler) { RemoveEventHandler(handler); handler = NULL; }
    [NSWorkspace.sharedWorkspace.notificationCenter removeObserver:self];
    [NSDistributedNotificationCenter.defaultCenter removeObserver:self];
    [NSStatusBar.systemStatusBar removeStatusItem:_status];

}

- (void)menuNeedsUpdate:(NSMenu *)menu {
    [menu removeAllItems];
    NSArray *titles = keyTitles()[_profile];
    NSString *help = _fallback ? (_profile == 4 ? @"快捷键被占用，请用菜单操作" : @"快捷键冲突，已临时改键") :
        @"Pinleaf    ·    左键截图，中键贴图，右键菜单";
    menuItem(menu, help, nil, nil, 0).enabled = NO;
    [menu addItem:NSMenuItem.separatorItem];
    menuItem(menu, [NSString stringWithFormat:@"区域截图    %@", titles[0]], self, @selector(perform:), 1);
    menuItem(menu, [NSString stringWithFormat:@"从剪贴板贴图    %@", titles[1]], self, @selector(perform:), 2);
    NSUInteger count = leafText(PL_QUERY, 0, "count", 0);
    NSString *close = count ? [NSString stringWithFormat:@"关闭所有贴图（%lu）", (unsigned long)count] : @"关闭所有贴图";
    menuItem(menu, close, self, @selector(perform:), 3).enabled = count > 0;
    [menu addItem:NSMenuItem.separatorItem];
    NSMenu *sub = [[NSMenu alloc] initWithTitle:@"快捷键"];
    sub.autoenablesItems = NO;
    menuItem(sub, @"截图    /    剪贴板贴图", nil, nil, 0).enabled = NO;
    for (int i = 0; i <= 4; i++) {
        NSString *label = i == 4 ? @"仅使用菜单" : [keyTitles()[i] componentsJoinedByString:@"    /    "];
        menuItem(sub, label, self, @selector(setPair:), i).state = i == _profile ? NSControlStateValueOn : NSControlStateValueOff;
    }
    menuItem(menu, @"快捷键", nil, nil, 0).submenu = sub;
    appendChoices(menu, boardChoices, 0);
    menuItem(menu, @"使用说明…", self, @selector(perform:), 4);
    [menu addItem:NSMenuItem.separatorItem];
    menuItem(menu, @"退出 Pinleaf", NSApp, @selector(terminate:), 0);
}

- (void)setPair:(NSMenuItem *)item {
    configure((int)item.tag);
    [NSUserDefaults.standardUserDefaults setInteger:item.tag forKey:@"shortcutPair"];
    if (_fallback) dispatch_async(dispatch_get_main_queue(), ^{ [self showMenu]; });
}

- (void)perform:(NSMenuItem *)item {
    NSInteger tag = item.tag;
    // Let the system dismiss and composite the menu before requesting a single frame.
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 120 * NSEC_PER_MSEC), dispatch_get_main_queue(), ^{
        if (tag <= 2) [self trigger:(int)tag];
        else if (tag == 3) sendLeaf(PL_CLOSE_PINS, 0);
        else pl_report("在指针所在的屏幕拖动框选。回车或双击复制，P 贴图，S 保存，Esc 取消。\n\n"
            "V 移动 · R 矩形 · A 箭头 · B 画笔 · T 文字 · M 马赛克。I 调整颜色和粗细，G 自定义颜色，⌘Z 撤销，⇧⌘Z 重做。方向键微调，H 收起工具条。\n\n"
            "拖动贴图移动，拖边角或滚轮缩放。X 开启鼠标穿透，常驻菜单可取消全部穿透。按住 ⇧ 滚动调透明度。按 1 / 2 旋转，3 / 4 镜像。Esc 关闭当前贴图，贴图快捷键优先找回。\n\n"
            "L 画折线，右键结束，Alt 放大，C 取色。Shift + S 快捷保存到图片目录。截图回放和重启恢复默认关闭。");
    });
}

- (void)suspend:(NSNotification *)notification { _suspended = YES; sendLeaf(PL_CLOSE, 0); }
- (void)resume:(NSNotification *)notification { _suspended = NO; }
- (void)applicationDidChangeScreenParameters:(NSNotification *)notification {
    sendLeaf(PL_CLOSE, 0);
    for (LeafPanel *pin in _windows.allValues) if (!pin.screen) [pin center];
}
- (void)permissionHelp {
    NSAlert *alert = [NSAlert new];
    NSString *version = [NSBundle.mainBundle objectForInfoDictionaryKey:@"CFBundleShortVersionString"];
    alert.messageText = version ? [NSString stringWithFormat:@"需要允许 Pinleaf %@ 截取屏幕", version]
        : @"需要允许 Pinleaf 截取屏幕";
    alert.informativeText = @"在“系统设置 → 隐私与安全性 → 屏幕与系统录音”中允许 Pinleaf，然后重试。更换本地构建后，系统可能要求重新授权。请确认打开的是当前版本，按系统提示退出并重新打开。剪贴板贴图无需录屏权限。";
    [alert addButtonWithTitle:@"打开系统设置"];
    [alert addButtonWithTitle:@"重试"];
    [alert addButtonWithTitle:@"在访达中显示此版本"];
    [alert addButtonWithTitle:@"取消"];
    _busy = YES;
    [NSApp activate];
    NSModalResponse response = [alert runModal];
    _busy = NO;
    if (response == NSAlertFirstButtonReturn)
        [NSWorkspace.sharedWorkspace openURL:[NSURL URLWithString:@"x-apple.systempreferences:com.apple.preference.security?Privacy_ScreenCapture"]];
    else if (response == NSAlertSecondButtonReturn)
        dispatch_async(dispatch_get_main_queue(), ^{ [self trigger:PL_START_CAPTURE]; });
    else if (response == NSAlertThirdButtonReturn)
        [NSWorkspace.sharedWorkspace activateFileViewerSelectingURLs:@[NSBundle.mainBundle.bundleURL]];
}

- (void)trigger:(int)action {
    if (_busy || _suspended || !activeSession()) return;
    if (sendLeaf(PL_BUSY, 0)) return;
    if (action == PL_START_PASTE) {
        pl_request_paste(PL_AUTO);
        return;
    }
    sendLeaf(PL_CAPTURE, 0);
}
@end

#ifdef PINLEAF_VERIFY
#include "macos-test.h"
#endif

int pl_run(int start, LeafCallback callback) {
    @autoreleasepool {
        dispatchLeaf = callback;
        [NSApplication sharedApplication];
        app = [LeafApp new];
        app.windows = [NSMutableDictionary dictionary];
        app.start = start;
#ifdef PINLEAF_VERIFY
        if (start == PL_TEST) return verifyHiddenWindows();
#endif
        [NSApp setActivationPolicy:NSApplicationActivationPolicyAccessory];
        NSApp.delegate = app;
        [NSApp run];
        return 0;
    }
}
