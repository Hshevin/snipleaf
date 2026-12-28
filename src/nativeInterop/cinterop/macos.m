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
@end

@interface LeafApp : NSObject <NSApplicationDelegate, NSMenuDelegate>
@property NSMutableDictionary<NSNumber *, LeafPanel *> *windows;
@property NSStatusItem *status;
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
@end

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


- (void)resetCursorRects { [self addCursorRect:self.bounds cursor:NSCursor.openHandCursor]; }

- (void)mouseDown:(NSEvent *)event {
    [self.window makeKeyAndOrderFront:nil];
    if (event.clickCount >= 2) sendLeaf(PL_KEY, _number, .text = "reset");
    else [self.window performWindowDragWithEvent:event];
}

- (void)rightMouseDown:(NSEvent *)event {
    [self.window makeKeyAndOrderFront:nil];
    NSMenu *menu = [[NSMenu alloc] initWithTitle:@"Pinleaf"];
    NSArray *labels = @[@"复制原图    ⌘C", @"另存为 PNG…    ⌘S", @"放大    +", @"缩小    −", @"提高不透明度    ↑",
        @"降低不透明度    ↓", @"复原大小与透明度    0", @"关闭贴图    Esc"];
    for (NSInteger i = 0; i < (NSInteger)labels.count; i++) {
        if (i == 2 || i == 7) [menu addItem:NSMenuItem.separatorItem];
        menuItem(menu, labels[i], self, @selector(pinAction:), i);
    }
    [NSMenu popUpContextMenu:menu withEvent:event forView:self];
}

- (void)pinAction:(NSMenuItem *)item {
    const char *keys[] = {"copy", "save", "+", "-", "up", "down", "reset", "close"};
    sendLeaf(PL_KEY, _number, .text = keys[item.tag]);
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
    NSScreen *screen = mode == PL_FROM_SCREEN ? screenAt(NSMakePoint(x, -y - .01)) : (pin.screen ?: pointerScreen());
    if (!screen) return 0;
    NSRect work = screen.visibleFrame;
    NSRect frame = NSMakeRect(0, 0, MAX(1, width), MAX(1, height));
    if (mode == PL_ADJUST) {
        if (!pin) return 0;
        NSRect old = pin.frame;
        frame.origin.x = old.origin.x + x * (old.size.width - frame.size.width);
        frame.origin.y = old.origin.y + (1 - y) * (old.size.height - frame.size.height);
    } else if (mode == PL_FROM_SCREEN) {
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

static NSPasteboard *board(void) {
    return app.testing ? app.privateBoard : NSPasteboard.generalPasteboard;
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

static int fromBoard(void) {
    NSScreen *screen = pointerScreen();
    NSPasteboard *clipboard = board();
    NSString *type = [clipboard availableTypeFromArray:@[NSPasteboardTypePNG, NSPasteboardTypeTIFF, UTTypeJPEG.identifier]];
    NSData *data = type ? [clipboard dataForType:type] : nil;
    if (!data.length || data.length > 134217728) return 0;
    return sendLeaf(PL_PNG, 0, 0, screen.backingScaleFactor, 0, screen.visibleFrame.size.width,
        screen.visibleFrame.size.height, (int)data.length, 0, (void *)data.bytes);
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
static EventHotKeyRef hotkeys[2];
static EventHandlerRef handler;
static NSArray<NSArray<NSString *> *> *keyTitles(void) {
    return @[@[@"⌃⌥A", @"⌃⌥V"], @[@"⌃⇧A", @"⌃⇧V"], @[@"⌃⇧1", @"⌃⇧2"], @[@"F1", @"F3"], @[@"", @""]];
}

static void unbind(void) {
    for (int i = 0; i < 2; i++) if (hotkeys[i]) { UnregisterEventHotKey(hotkeys[i]); hotkeys[i] = NULL; }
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
    [app trigger:(int)key.id];
    return noErr;
}

@implementation LeafApp
- (void)applicationDidFinishLaunching:(NSNotification *)notification {
    self.status = [NSStatusBar.systemStatusBar statusItemWithLength:NSSquareStatusItemLength];
    self.status.button.image = statusIcon();
    self.status.button.toolTip = @"Pinleaf · 区域截图与贴图";
    [self.status.button setAccessibilityLabel:@"Pinleaf 截图菜单"];
    NSMenu *menu = [[NSMenu alloc] initWithTitle:@"Pinleaf"];
    menu.delegate = self;
    menu.autoenablesItems = NO;
    self.status.menu = menu;
    EventTypeSpec type = {kEventClassKeyboard, kEventHotKeyPressed};
    InstallApplicationEventHandler(hotkey, 1, &type, NULL, &handler);
    NSUserDefaults *prefs = NSUserDefaults.standardUserDefaults;
    configure((int)[prefs integerForKey:@"shortcutPair"]);
    [self menuNeedsUpdate:menu];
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

- (void)showMenu { if (!_suspended && activeSession()) [self.status.button performClick:nil]; }
- (BOOL)applicationShouldHandleReopen:(NSApplication *)sender hasVisibleWindows:(BOOL)flag {
    [self showMenu];
    return NO;
}
- (void)applicationWillTerminate:(NSNotification *)notification {
    sendLeaf(PL_CLOSE, 0);
    unbind();
    if (handler) { RemoveEventHandler(handler); handler = NULL; }
    [NSWorkspace.sharedWorkspace.notificationCenter removeObserver:self];
    [NSDistributedNotificationCenter.defaultCenter removeObserver:self];
    [NSStatusBar.systemStatusBar removeStatusItem:_status];
    for (NSNumber *number in _windows.allKeys) sendLeaf(PL_CLOSE, number.intValue);
}

- (void)menuNeedsUpdate:(NSMenu *)menu {
    [menu removeAllItems];
    NSArray *titles = keyTitles()[_profile];
    NSString *help = _fallback ? (_profile == 4 ? @"快捷键被占用，请用菜单操作" : @"快捷键冲突，已临时改键") :
        @"Pinleaf    ·    拖动框选，回车复制";
    menuItem(menu, help, nil, nil, 0).enabled = NO;
    [menu addItem:NSMenuItem.separatorItem];
    menuItem(menu, [NSString stringWithFormat:@"区域截图    %@", titles[0]], self, @selector(perform:), 1);
    menuItem(menu, [NSString stringWithFormat:@"从剪贴板贴图    %@", titles[1]], self, @selector(perform:), 2);
    NSUInteger count = _windows.count;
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
            "V 移动 · R 矩形 · A 箭头 · B 画笔 · T 文字 · M 马赛克。I 调整颜色和粗细，⌘Z 撤销，⇧⌘Z 重做。方向键微调，H 收起工具条。\n\n"
            "拖动贴图移动，滚轮缩放，按住 ⇧ 滚动调透明度。右键查看更多操作，Esc 仅关闭当前贴图。\n\n"
            "仅在你操作时截屏或读取剪贴板。图像只在本机处理，不保存历史。");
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
    alert.messageText = @"需要允许 Pinleaf 截取屏幕";
    alert.informativeText = @"在“系统设置 → 隐私与安全性 → 屏幕与系统录音”中允许 Pinleaf，然后重试。若系统提示，请退出并重新打开应用。剪贴板贴图无需录屏权限。";
    [alert addButtonWithTitle:@"打开系统设置"];
    [alert addButtonWithTitle:@"重试"];
    [alert addButtonWithTitle:@"取消"];
    _busy = YES;
    [NSApp activate];
    NSModalResponse response = [alert runModal];
    _busy = NO;
    if (response == NSAlertFirstButtonReturn)
        [NSWorkspace.sharedWorkspace openURL:[NSURL URLWithString:@"x-apple.systempreferences:com.apple.preference.security?Privacy_ScreenCapture"]];
    else if (response == NSAlertSecondButtonReturn)
        dispatch_async(dispatch_get_main_queue(), ^{ [self trigger:PL_START_CAPTURE]; });
}

- (void)trigger:(int)action {
    if (_busy || _suspended || !activeSession()) return;
    if (sendLeaf(PL_BUSY, 0)) return;
    if (action == PL_START_PASTE) {
        if (!fromBoard()) pl_report("剪贴板中没有可贴的图片。请先复制 PNG、JPEG 或 TIFF 图片，再试一次。");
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
