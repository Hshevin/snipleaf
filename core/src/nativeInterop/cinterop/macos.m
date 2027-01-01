#import <AppKit/AppKit.h>
#import <Carbon/Carbon.h>
#import <ScreenCaptureKit/ScreenCaptureKit.h>
#import "events.h"

static NSScreen *pointerScreen(void) {
    NSPoint p = NSEvent.mouseLocation;
    for (NSScreen *screen in NSScreen.screens) if (NSPointInRect(p, screen.frame)) return screen;
    return NSScreen.mainScreen ?: NSScreen.screens.firstObject;
}

static BOOL activeSession(void) {
    NSDictionary *session = CFBridgingRelease(CGSessionCopyCurrentDictionary());
    return [session[(__bridge NSString *)kCGSessionOnConsoleKey] boolValue] &&
        [session[(__bridge NSString *)kCGSessionLoginDoneKey] boolValue] &&
        ![session[@"CGSSessionScreenIsLocked"] boolValue];
}

static int modifiers(NSEvent *event) {
    NSEventModifierFlags m = event.modifierFlags;
    return (m & NSEventModifierFlagShift ? RG_SHIFT : 0) |
        (m & (NSEventModifierFlagCommand | NSEventModifierFlagControl) ? RG_PRIMARY : 0) |
        (m & NSEventModifierFlagOption ? RG_ALT : 0);
}

static NSString *keyName(NSEvent *e) {
    switch (e.keyCode) {
        case kVK_Delete: return @"backspace";
        case kVK_ANSI_Comma: return @",";
        case kVK_ANSI_Period: return @".";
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

@interface PinleafRegionView : NSView <NSTextFieldDelegate, NSWindowDelegate>
@property int token;
@property NSTrackingArea *tracking;
@property NSTextField *input;
@property BOOL channel;
@property BOOL quiet;
- (void)editAt:(NSPoint)point size:(CGFloat)size initial:(NSString *)initial width:(CGFloat)fieldWidth hint:(NSString *)hint;
- (void)endInput:(BOOL)accept entered:(BOOL)entered;
@end

@interface PinleafRegionPanel : NSPanel
@end
@implementation PinleafRegionPanel
- (BOOL)canBecomeKeyWindow { return YES; }
- (BOOL)canBecomeMainWindow { return NO; }
- (NSRect)constrainFrameRect:(NSRect)frameRect toScreen:(NSScreen *)screen {
    // The frozen screen includes the physical menu bar and Dock.
    return frameRect;
}

// AppKit may give the borderless panel itself first responder during activation.
// Keep shortcuts local to this panel and leave the field editor and IME in charge of text.
- (void)keyDown:(NSEvent *)event {
    PinleafRegionView *view = (PinleafRegionView *)self.delegate;
    if (view && self.firstResponder == self && !view.input) [view keyDown:event];
    else [super keyDown:event];
}

- (void)cancelOperation:(id)sender {
    PinleafRegionView *view = (PinleafRegionView *)self.delegate;
    if (view && !view.input) emitRegion(view.token, RG_KEY, .text = "escape");
}
@end

@implementation PinleafRegionView
- (BOOL)isFlipped { return YES; }
- (BOOL)acceptsFirstResponder { return YES; }
- (BOOL)acceptsFirstMouse:(NSEvent *)event { return YES; }
- (BOOL)isOpaque { return YES; }

- (void)updateTrackingAreas {
    [super updateTrackingAreas];
    if (_tracking) [self removeTrackingArea:_tracking];
    _tracking = [[NSTrackingArea alloc] initWithRect:NSZeroRect
        options:NSTrackingMouseMoved | NSTrackingMouseEnteredAndExited | NSTrackingActiveAlways |
            NSTrackingInVisibleRect | NSTrackingCursorUpdate
        owner:self userInfo:nil];
    [self addTrackingArea:_tracking];
}

- (void)drawRect:(NSRect)dirtyRect {
    // AppKit has already installed the flipped text context for this draw pass.
    NSSize s = self.bounds.size;
    if (!emitRegion(_token, RG_PAINT, .width = s.width, .height = s.height,
                  .scale = self.window.backingScaleFactor, .data = NSGraphicsContext.currentContext.CGContext)) {
        [NSColor.windowBackgroundColor setFill];
        NSRectFill(dirtyRect);
    }
}

- (void)cursorUpdate:(NSEvent *)event {
    if (!_input) [self mouseMoved:event];
}

- (void)mouseMoved:(NSEvent *)event {
    if (_input) return;
    NSPoint p = [self convertPoint:event.locationInWindow fromView:nil];
    switch (emitRegion(_token, RG_MOVE, modifiers(event), p.x, p.y)) {
        case RG_ARROW: [NSCursor.arrowCursor set]; break;
        case RG_HAND: [NSCursor.pointingHandCursor set]; break;
        case RG_GRAB: [NSCursor.openHandCursor set]; break;
        case RG_IBEAM: [NSCursor.IBeamCursor set]; break;
        case RG_EW: [NSCursor.resizeLeftRightCursor set]; break;
        case RG_NS: [NSCursor.resizeUpDownCursor set]; break;
        default: [NSCursor.crosshairCursor set]; break;
    }
}

- (void)mouseExited:(NSEvent *)event { emitRegion(_token, RG_LEAVE); }
- (void)mouseDragged:(NSEvent *)event { [self mouseMoved:event]; }


- (void)mouseDown:(NSEvent *)event {
    if (_input) {
        BOOL channel = _channel;
        [self endInput:YES entered:NO];
        if (!channel || !self.window) return;
    }
    NSPoint p = [self convertPoint:event.locationInWindow fromView:nil];
    emitRegion(_token, RG_DOWN, modifiers(event) | (event.clickCount == 2 ? RG_DOUBLE : 0), p.x, p.y);
}

- (void)mouseUp:(NSEvent *)event {
    if (_input) return;
    NSPoint p = [self convertPoint:event.locationInWindow fromView:nil];
    emitRegion(_token, RG_UP, modifiers(event), p.x, p.y);
}

- (void)rightMouseDown:(NSEvent *)event {
    if (_input) [self endInput:YES entered:NO];
    else emitRegion(_token, RG_KEY, .text = "secondary");
}

- (void)otherMouseDown:(NSEvent *)event {
    if (_input || event.buttonNumber != 2) return;
    NSPoint p = [self convertPoint:event.locationInWindow fromView:nil];
    emitRegion(_token, RG_MIDDLE, modifiers(event), p.x, p.y);
}

- (void)flagsChanged:(NSEvent *)event {
    if (_input) return;
    int flags = modifiers(event);
    if (event.keyCode == kVK_Option || event.keyCode == kVK_RightOption)
        emitRegion(_token, RG_KEY, flags, .text = flags & RG_ALT ? "alt" : "alt-up");
    if ((event.keyCode == kVK_Shift || event.keyCode == kVK_RightShift) && (flags & RG_SHIFT))
        emitRegion(_token, RG_KEY, flags, .text = "shift");
}

- (void)keyDown:(NSEvent *)event {
    NSString *key = keyName(event);
    if (key.length) emitRegion(_token, RG_KEY, modifiers(event), .text = key.UTF8String);
}

- (BOOL)performKeyEquivalent:(NSEvent *)event {
    if (event.modifierFlags & NSEventModifierFlagCommand) {
        NSString *key = keyName(event);
        if (_input) {
            NSDictionary *edit = @{@"c": @"copy:", @"v": @"paste:", @"x": @"cut:", @"a": @"selectAll:",
                @"z": (event.modifierFlags & NSEventModifierFlagShift) ? @"redo:" : @"undo:"};
            if (edit[key]) return [NSApp sendAction:NSSelectorFromString(edit[key]) to:nil from:self];
        } else if ([@[@"a", @"c", @"s", @"t", @"z", @"y", @"left", @"right", @"up", @"down"] containsObject:key]) {
            [self keyDown:event];
            return YES;
        }
    }
    return [super performKeyEquivalent:event];
}

- (void)editAt:(NSPoint)point size:(CGFloat)size initial:(NSString *)initial width:(CGFloat)fieldWidth hint:(NSString *)hint {
    NSSize view = self.bounds.size;
    CGFloat w = MIN(fieldWidth > 0 ? fieldWidth : 360, view.width - 16);
    CGFloat h = MAX(36, size * 1.6 + 8);
    NSRect rect = NSMakeRect(MAX(6, MIN(point.x - 4, view.width - w - 6)),
                            MAX(6, MIN(point.y - 4, view.height - h - 6)), w, h);
    _channel = fieldWidth > 0;
    _input = [[NSTextField alloc] initWithFrame:rect];
    _input.font = [NSFont systemFontOfSize:MAX(13, size) weight:NSFontWeightSemibold];
    _input.stringValue = initial ?: @"";
    _input.placeholderString = hint ?: fieldWidth > 0 ? @"色值" : @"输入文字，回车确认";
    _input.delegate = self;
    _input.usesSingleLineMode = YES;
    _input.maximumNumberOfLines = 1;
    _input.bezelStyle = NSTextFieldRoundedBezel;
    [_input setAccessibilityLabel:hint ?: fieldWidth > 0 ? @"标注色值" : @"标注文字"];
    [self addSubview:_input];
    [self.window makeFirstResponder:_input];
    // Reusing the active field editor must not start a second editing session. On a
    // non-key panel selectText: can synchronously end editing and remove the new field.
    if (initial.length) _input.currentEditor.selectedRange = NSMakeRange(0, initial.length);
}

- (void)endInput:(BOOL)accept entered:(BOOL)entered {
    NSTextField *input = _input;
    if (!input) return;
    _input = nil;
    input.delegate = nil;
    NSString *text = accept ? input.stringValue : nil;
    [self.window makeFirstResponder:self];
    [input removeFromSuperview];
    emitRegion(_token, RG_TEXT, entered ? RG_ENTERED : 0, .text = text.UTF8String);
}

- (BOOL)control:(NSControl *)control textView:(NSTextView *)view doCommandBySelector:(SEL)selector {
    if (view.hasMarkedText) return NO;
    if (selector == @selector(cancelOperation:)) { [self endInput:NO entered:NO]; return YES; }
    if (selector == @selector(insertNewline:) || selector == @selector(insertTab:)) {
        [self endInput:YES entered:selector == @selector(insertNewline:)];
        return YES;
    }
    return NO;
}

- (void)controlTextDidEndEditing:(NSNotification *)notification {
    if (notification.object == _input) [self endInput:YES entered:NO];
}


- (void)windowDidBecomeKey:(NSNotification *)notification {
    if (!_input && self.window.firstResponder == self.window) [self.window makeFirstResponder:self];
}
- (void)windowDidResignKey:(NSNotification *)notification {
    // A quiet overlay never made this application active, so only the keyboard tells that the user went elsewhere.
    emitRegion(_token, _quiet ? RG_BLUR : RG_CANCEL_DRAG);
}
- (BOOL)windowShouldClose:(NSWindow *)sender { emitRegion(_token, RG_CANCEL); return NO; }
@end

@interface PinleafRegionController : NSObject
@property int token;
@property PinleafRegionPanel *panel;
@property (weak) NSWindow *previous;
@property NSRunningApplication *previousApplication;
@property BOOL hidden;
@property BOOL interrupted;
@property BOOL quiet;
- (void)begin:(BOOL)synthetic;
- (void)dispose;
@end

static PinleafRegionController *active;

#ifdef PINLEAF_HIDDEN_TEST
// Exercise the same CGImage -> sRGB BGRA conversion that receives a ScreenCaptureKit frame.
// The test binary cannot initiate screen capture, display the panel or request recording access.
static BOOL supplyTestImage;
void pinleaf_test_next_cgimage(void) { supplyTestImage = YES; }
static CGImageRef testImage(void) CF_RETURNS_RETAINED {
    CGColorSpaceRef space = CGColorSpaceCreateWithName(kCGColorSpaceSRGB);
    CGContextRef raster = CGBitmapContextCreate(NULL, 1280, 800, 8, 1280 * 4, space,
        kCGBitmapByteOrder32Big | kCGImageAlphaPremultipliedLast);
    CGColorSpaceRelease(space);
    if (!raster) return NULL;
    UInt8 *data = CGBitmapContextGetData(raster);
    for (int y = 0; y < 800; y++) for (int x = 0; x < 1280; x++) {
        *data++ = (UInt8)x;
        *data++ = (UInt8)y;
        *data++ = (UInt8)(x / 8 + y / 10);
        *data++ = 255;
    }
    CGImageRef image = CGBitmapContextCreateImage(raster);
    CGContextRelease(raster);
    return image;
}
#endif

@implementation PinleafRegionController
- (void)dispose {
    [[NSNotificationCenter defaultCenter] removeObserver:self];
    [NSWorkspace.sharedWorkspace.notificationCenter removeObserver:self];
    [NSDistributedNotificationCenter.defaultCenter removeObserver:self];
    BOOL restore = _panel && (_panel.isKeyWindow || _hidden) && !_interrupted;
    _panel.delegate = nil;
    [_panel orderOut:nil];
    [_panel close];
    _panel = nil;
#ifndef PINLEAF_HIDDEN_TEST
    if (restore) [NSCursor.arrowCursor set];
#endif
    if (restore && NSApp.active) {
        if (_previous.visible && _previous.canBecomeKeyWindow) [_previous makeKeyWindow];
        else if (!_previousApplication.terminated && !_previousApplication.active)
            [_previousApplication activateWithOptions:0];
    }
    _previous = nil;
    _previousApplication = nil;
}

- (void)interrupted:(NSNotification *)notification {
    if (self != active) return;
    _interrupted = YES;
    emitRegion(_token, RG_CANCEL);
}
- (void)deactivated:(NSNotification *)notification {
    if (_panel && !_hidden) emitRegion(_token, RG_BLUR);
}

// A status item or hotkey can open the overlay while another app is still active.
// Finish this one focus request after activation, without taking focus on later switches.
- (void)activated:(NSNotification *)notification {
    [NSNotificationCenter.defaultCenter removeObserver:self name:NSApplicationDidBecomeActiveNotification object:NSApp];
    if (self != active || _hidden || _interrupted || !_panel.visible || NSApp.modalWindow) return;
    NSWindow *key = NSApp.keyWindow;
    if (!key || key == _previous) [_panel makeKeyWindow];
}

- (void)show:(NSRect)frame {
    PinleafRegionPanel *panel = [[PinleafRegionPanel alloc] initWithContentRect:frame
        styleMask:NSWindowStyleMaskBorderless | (_quiet ? NSWindowStyleMaskNonactivatingPanel : 0)
        backing:NSBackingStoreBuffered defer:NO];
    if (!panel) { emitRegion(_token, RG_FAIL, .text = "无法打开截图窗口。"); return; }
    _panel = panel;
    panel.title = @"Pinleaf · 截图";
    panel.releasedWhenClosed = NO;
    panel.restorable = NO;
    panel.becomesKeyOnlyIfNeeded = NO;
    panel.hidesOnDeactivate = NO;
    panel.hasShadow = NO;
    panel.opaque = YES;
    // The frozen screen has to replace the live one in place. AppKit would zoom a panel open.
    panel.animationBehavior = NSWindowAnimationBehaviorNone;
    panel.backgroundColor = NSColor.blackColor;
    panel.acceptsMouseMovedEvents = YES;
    panel.level = NSPopUpMenuWindowLevel + 1;
    panel.collectionBehavior = NSWindowCollectionBehaviorCanJoinAllSpaces |
        NSWindowCollectionBehaviorFullScreenAuxiliary | NSWindowCollectionBehaviorIgnoresCycle;
    PinleafRegionView *view = [[PinleafRegionView alloc] initWithFrame:NSMakeRect(0, 0, frame.size.width, frame.size.height)];
    view.token = _token;
    view.quiet = _quiet;
    [view setAccessibilityLabel:@"拖动框选，回车确认，Esc 取消。"];
    panel.contentView = view;
    panel.delegate = view;
    panel.initialFirstResponder = view;
    [panel setFrame:frame display:NO];
    [panel makeFirstResponder:view];
#ifdef PINLEAF_HIDDEN_TEST
    panel.ignoresMouseEvents = YES;
#else
    if (!_quiet && !NSApp.active) [NSNotificationCenter.defaultCenter addObserver:self selector:@selector(activated:)
        name:NSApplicationDidBecomeActiveNotification object:NSApp];
    [panel makeKeyAndOrderFront:nil];
    // Pinleaf has no main window. Only request foreground activation after the
    // user's frame has been frozen and its keyboard target is ready for Esc.
    if (_quiet) [panel makeFirstResponder:view];
    else if (!NSApp.active && NSApp.activationPolicy == NSApplicationActivationPolicyAccessory)
        [NSApp activateIgnoringOtherApps:YES];
    else [NSApp activate];
    [NSCursor.crosshairCursor set];
#endif
}

- (void)frame:(NSRect)screen image:(CGImageRef)image {
    size_t w = image ? CGImageGetWidth(image) : 0;
    size_t h = image ? CGImageGetHeight(image) : 0;
    CGContextRef context = NULL;
    if (image) {
        if (!w || !h || w > 32767 || h > 32767 || w * h > 32000000) {
            emitRegion(_token, RG_FAIL, .text = "图像超过 3200 万像素。");
            return;
        }
        CGColorSpaceRef space = CGColorSpaceCreateWithName(kCGColorSpaceSRGB);
        context = CGBitmapContextCreate(NULL, w, h, 8, w * 4, space,
            kCGBitmapByteOrder32Little | kCGImageAlphaPremultipliedFirst);
        CGColorSpaceRelease(space);
        if (!context) { emitRegion(_token, RG_FAIL, .text = "无法分配截图缓冲。"); return; }
        CGContextDrawImage(context, CGRectMake(0, 0, w, h), image);
    }
    int ok = emitRegion(_token, RG_READY, 0, NSMinX(screen), -NSMaxY(screen), screen.size.width, screen.size.height,
        (int)w, (int)h, 1, context ? CGBitmapContextGetData(context) : NULL, NULL);
    if (context) CGContextRelease(context);
    if (ok && active == self) [self show:screen];
}

- (void)deny {
    emitRegion(_token, RG_DENIED, .text = "请在系统设置的“隐私与安全性 → 屏幕与系统录音”允许当前应用，再重试。系统可能需要重新打开应用。");
}

- (void)begin:(BOOL)synthetic {
#ifdef PINLEAF_HIDDEN_TEST
    NSRect bounds = NSMakeRect(-640, 40, 640, 400);
    if (synthetic) [self frame:bounds image:NULL];
    else if (supplyTestImage) {
        supplyTestImage = NO;
        CGImageRef image = testImage();
        if (image) { [self frame:bounds image:image]; CGImageRelease(image); }
        else emitRegion(_token, RG_FAIL, .text = "无法创建测试图。");
    } else emitRegion(_token, RG_DENIED, .text = "测试模式禁用系统截屏。");
    return;
#endif
    if (!NSApp || !NSThread.isMainThread || !activeSession()) {
        emitRegion(_token, RG_UNAVAILABLE, .text = "请在已解锁的图形会话中截屏。");
        return;
    }
    _previous = NSApp.keyWindow;
    _previousApplication = NSWorkspace.sharedWorkspace.frontmostApplication;
    NSNotificationCenter *workspace = NSWorkspace.sharedWorkspace.notificationCenter;
    for (NSString *name in @[NSWorkspaceSessionDidResignActiveNotification, NSWorkspaceScreensDidSleepNotification,
                              NSWorkspaceWillSleepNotification, NSWorkspaceActiveSpaceDidChangeNotification])
        [workspace addObserver:self selector:@selector(interrupted:) name:name object:nil];
    [NSDistributedNotificationCenter.defaultCenter addObserver:self selector:@selector(interrupted:)
        name:@"com.apple.screenIsLocked" object:nil];
    [NSNotificationCenter.defaultCenter addObserver:self selector:@selector(interrupted:)
        name:NSApplicationDidChangeScreenParametersNotification object:nil];
    [NSNotificationCenter.defaultCenter addObserver:self selector:@selector(deactivated:)
        name:NSApplicationDidResignActiveNotification object:nil];
    NSScreen *screen = pointerScreen();
    if (!screen) { emitRegion(_token, RG_UNAVAILABLE, .text = "未找到显示器。"); return; }
    NSRect frame = screen.frame;
    if (synthetic) { [self frame:frame image:NULL]; return; }
    if (!CGPreflightScreenCaptureAccess() && !CGRequestScreenCaptureAccess()) {
        if (active == self) [self deny];
        return;
    }
    if (active != self) return;
    if (!activeSession()) { emitRegion(_token, RG_CANCEL); return; }
    CGDirectDisplayID displayId = [screen.deviceDescription[@"NSScreenNumber"] unsignedIntValue];
    [SCShareableContent getShareableContentExcludingDesktopWindows:NO onScreenWindowsOnly:YES
        completionHandler:^(SCShareableContent *content, NSError *error) {
        dispatch_async(dispatch_get_main_queue(), ^{
            if (active != self) return;
            if (!activeSession()) { emitRegion(self.token, RG_CANCEL); return; }
            SCDisplay *target = nil;
            for (SCDisplay *display in content.displays) if (display.displayID == displayId) { target = display; break; }
            if (!target || error) {
                if (!CGPreflightScreenCaptureAccess()) [self deny];
                else emitRegion(self.token, RG_UNAVAILABLE, .text = "无法访问选定的显示器。请检查系统策略并重试。");
                return;
            }
            SCContentFilter *filter = [[SCContentFilter alloc] initWithDisplay:target excludingWindows:@[]];
            if (@available(macOS 14.2, *)) filter.includeMenuBar = YES;
            SCStreamConfiguration *config = [SCStreamConfiguration new];
            config.width = lround(frame.size.width * filter.pointPixelScale);
            config.height = lround(frame.size.height * filter.pointPixelScale);
            config.showsCursor = NO;
            config.colorSpaceName = kCGColorSpaceSRGB;
            if (!config.width || !config.height || config.width * config.height > 32000000) {
                emitRegion(self.token, RG_FAIL, .text = "超出单张 3200 万像素限制。请在较小的显示器上重试。");
                return;
            }
            [SCScreenshotManager captureImageWithFilter:filter configuration:config
                completionHandler:^(CGImageRef image, NSError *failure) {
                CGImageRef retained = image ? CGImageRetain(image) : NULL;
                dispatch_async(dispatch_get_main_queue(), ^{
                    if (active == self) {
                        if (!activeSession()) emitRegion(self.token, RG_CANCEL);
                        else if (!failure && retained) [self frame:frame image:retained];
                        else if (!CGPreflightScreenCaptureAccess()) [self deny];
                        else emitRegion(self.token, RG_FAIL, .text = "本次截屏失败。请检查权限或系统策略，再试一次。");
                    }
                    if (retained) CGImageRelease(retained);
                });
            }];
        });
    }];
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 12 * NSEC_PER_SEC), dispatch_get_main_queue(), ^{
        if (active == self && !self.panel) emitRegion(self.token, RG_FAIL, .text = "截屏请求超时，请重试。");
    });
}
@end

void pinleaf_region_begin(int token, int mode, RegionCallback callback) {
    regionCallback = callback;
    if (@available(macOS 14.0, *)) {
        PinleafRegionController *controller = [PinleafRegionController new];
        controller.token = token;
        controller.quiet = (mode & RG_QUIET) != 0;
        active = controller;
        [controller begin:(mode & RG_SYNTHETIC) != 0];
    } else emitRegion(token, RG_UNAVAILABLE, .text = "需要 macOS 14 或更高版本。");
}

void pinleaf_region_end(int token) {
    if (active.token != token) return;
    PinleafRegionController *controller = active;
    active = nil;
    [controller dispose];
}

void pinleaf_region_invalidate(int token) {
    if (active.token == token) active.panel.contentView.needsDisplay = YES;
}

void pinleaf_region_input(int token, double x, double y, double fontSize, const char *initial, double fieldWidth,
                          const char *hint) {
    if (active.token == token) [(PinleafRegionView *)active.panel.contentView editAt:NSMakePoint(x, y) size:fontSize
        initial:initial ? [NSString stringWithUTF8String:initial] : nil width:fieldWidth
        hint:hint ? [NSString stringWithUTF8String:hint] : nil];
}

void pinleaf_region_visible(int token, int visible) {
    if (active.token != token) return;
    active.hidden = !visible;
#ifndef PINLEAF_HIDDEN_TEST
    if (visible) { [NSApp activate]; [active.panel makeKeyAndOrderFront:nil]; }
    else [active.panel orderOut:nil];
#endif
}
