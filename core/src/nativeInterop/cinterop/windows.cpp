#define UNICODE
#define _UNICODE
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <windows.h>
#include <windowsx.h>
#include <commctrl.h>
#include <wtsapi32.h>
#include <d2d1.h>
#include <math.h>
#include "events.h"

// No process-level DPI setting, host hook, COM shutdown, message pump or PostQuitMessage here.
static constexpr wchar_t regionClass[] = L"io.github.hshevin.pinleaf.Region.v1";
struct RegionState {
    int token;
    HWND window, edit, previous;
    HFONT font;
    bool composing, channel, hidden, track, retry, notifications, synthetic, dragging;
    double dpi;
    HCURSOR cursor;
    ID2D1Factory *factory;
    ID2D1HwndRenderTarget *target;
};
static RegionState state;

static bool unlocked() {
    HDESK desktop = OpenInputDesktop(0, FALSE, DESKTOP_READOBJECTS);
    if (!desktop) return false;
    wchar_t current[256] = {}, input[256] = {};
    DWORD size = 0;
    const bool allowed = GetUserObjectInformationW(desktop, UOI_NAME, input, sizeof input, &size) &&
        GetUserObjectInformationW(GetThreadDesktop(GetCurrentThreadId()), UOI_NAME, current, sizeof current, &size) &&
        _wcsicmp(current, input) == 0 && _wcsicmp(input, L"Winlogon") && _wcsicmp(input, L"Disconnect");
    CloseDesktop(desktop);
    return allowed;
}

static double windowScale(HWND window) {
    UINT (WINAPI *query)(HWND) = nullptr;
    FARPROC address = GetProcAddress(GetModuleHandleW(L"user32"), "GetDpiForWindow");
    static_assert(sizeof query == sizeof address);
    memcpy(&query, &address, sizeof query);
    UINT dpi = query ? query(window) : 0;
    if (!dpi) {
        HDC dc = GetDC(window);
        dpi = dc ? GetDeviceCaps(dc, LOGPIXELSX) : 96;
        if (dc) ReleaseDC(window, dc);
    }
    return dpi ? dpi / 96.0 : 1.0;
}

static bool paint(HWND hwnd, int token) {
    RECT rect = {};
    GetClientRect(hwnd, &rect);
    if (rect.right <= 0 || rect.bottom <= 0) return true;
    D2D1_SIZE_U size = D2D1::SizeU(rect.right, rect.bottom);
    if (state.target) {
        auto old = state.target->GetPixelSize();
        if ((old.width != size.width || old.height != size.height) && FAILED(state.target->Resize(size))) {
            state.target->Release();
            state.target = nullptr;
        }
    }
    if (!state.target && FAILED(state.factory->CreateHwndRenderTarget(
            D2D1::RenderTargetProperties(D2D1_RENDER_TARGET_TYPE_SOFTWARE),
            D2D1::HwndRenderTargetProperties(hwnd, size), &state.target))) return false;
    ID2D1HwndRenderTarget *target = state.target;
    target->AddRef(); // A failed callback can close the window synchronously.
    double dpi = state.dpi;
    target->SetDpi((float)(dpi * 96), (float)(dpi * 96));
    target->BeginDraw();
    target->SetTransform(D2D1::Matrix3x2F::Identity());
    bool drawn = emitRegion(token, RG_PAINT, 0, 0, 0, rect.right / dpi, rect.bottom / dpi, 0, 0, dpi, target);
    HRESULT result = target->EndDraw();
    target->Release();
    return drawn && SUCCEEDED(result);
}

static void endText(bool accept, bool entered = false) {
    HWND field = state.edit;
    if (!field) return;
    int token = state.token;
    state.edit = nullptr;
    wchar_t text[202] = {};
    char utf8[810] = {};
    if (accept) {
        GetWindowTextW(field, text, 202);
        WideCharToMultiByte(CP_UTF8, 0, text, -1, utf8, sizeof utf8, nullptr, nullptr);
    }
    DestroyWindow(field);
    if (state.token != token) return;
    DeleteObject(state.font);
    state.font = nullptr;
    state.composing = false;
    SetFocus(state.window);
    regionKey(token, RG_TEXT, accept ? utf8 : nullptr, entered ? RG_ENTERED : 0);
}

static LRESULT CALLBACK editProc(HWND hwnd, UINT msg, WPARAM key, LPARAM data, UINT_PTR, DWORD_PTR tag) {
    if (state.edit == hwnd && state.token == (int)tag) {
        if (msg == WM_IME_STARTCOMPOSITION) state.composing = true;
        if (msg == WM_IME_ENDCOMPOSITION) state.composing = false;
        if (msg == WM_KEYDOWN && !state.composing && (key == VK_RETURN || key == VK_ESCAPE || key == VK_TAB)) {
            endText(key != VK_ESCAPE, key == VK_RETURN);
            return 0;
        }
    }
    return DefSubclassProc(hwnd, msg, key, data);
}

void pinleaf_region_input(int token, double x, double y, double fontSize, const char *initial, double fieldWidth,
                          const char *hint) {
    if (state.token != token || state.edit) return;
    RECT area = {};
    GetClientRect(state.window, &area);
    double s = state.dpi;
    int w = (int)fmin((fieldWidth > 0 ? fieldWidth : 360) * s, area.right - 12);
    int h = (int)ceil(fmax(36, fontSize * 1.6 + 10) * s);
    int left = (int)fmax(4, fmin(x * s - 4, area.right - w - 4));
    int top = (int)fmax(4, fmin(y * s - 4, area.bottom - h - 4));
    HWND edit = CreateWindowExW(WS_EX_CLIENTEDGE, L"EDIT", L"", WS_CHILD | WS_VISIBLE | ES_AUTOHSCROLL,
        left, top, w, h, state.window, nullptr, GetModuleHandleW(nullptr), nullptr);
    if (!edit || !SetWindowSubclass(edit, editProc, 1, (DWORD_PTR)token)) {
        if (edit) DestroyWindow(edit);
        regionKey(token, RG_TEXT, "");
        return;
    }
    state.channel = fieldWidth > 0;
    state.edit = edit;
    state.font = CreateFontW(-(int)lround(fmax(13, fontSize) * s), 0, 0, 0, FW_SEMIBOLD, FALSE, FALSE,
        FALSE, DEFAULT_CHARSET, OUT_DEFAULT_PRECIS, CLIP_DEFAULT_PRECIS, CLEARTYPE_QUALITY, DEFAULT_PITCH, L"Segoe UI");
    SendMessageW(edit, WM_SETFONT, (WPARAM)state.font, TRUE);
    SendMessageW(edit, EM_SETLIMITTEXT, 200, 0);
    wchar_t cue[128] = {};
    if (hint) MultiByteToWideChar(CP_UTF8, 0, hint, -1, cue, 128);
    SendMessageW(edit, EM_SETCUEBANNER, TRUE, (LPARAM)(hint ? cue : fieldWidth > 0 ? L"色值" : L"输入文字，回车确认"));
    if (initial && *initial) {
        wchar_t line[202] = {};
        if (MultiByteToWideChar(CP_UTF8, 0, initial, -1, line, 202)) SetWindowTextW(edit, line);
        SendMessageW(edit, EM_SETSEL, 0, -1);
    }
    SetFocus(edit);
}

static int modifiers() {
    return ((GetKeyState(VK_SHIFT) & 0x8000) ? RG_SHIFT : 0) |
           ((GetKeyState(VK_CONTROL) & 0x8000) ? RG_PRIMARY : 0) |
           ((GetKeyState(VK_MENU) & 0x8000) ? RG_ALT : 0);
}

static const char *keyName(WPARAM key, char text[2]) {
    switch (key) {
        case VK_MENU: return "alt";
        case VK_SHIFT: return "shift";
        case VK_BACK: return "backspace";
        case VK_OEM_COMMA: return ",";
        case VK_OEM_PERIOD: return ".";
        case VK_ESCAPE: return "escape";
        case VK_RETURN: return "enter";
        case VK_SPACE: return "space";
        case VK_TAB: return "tab";
        case VK_LEFT: return "left";
        case VK_RIGHT: return "right";
        case VK_UP: return "up";
        case VK_DOWN: return "down";
        case VK_OEM_4: return "[";
        case VK_OEM_6: return "]";
        default:
            if (key >= 'A' && key <= 'Z') text[0] = (char)(key + 32);
            else if (key >= '0' && key <= '9') text[0] = (char)key;
            else return nullptr;
            text[1] = 0;
            return text;
    }
}

static HCURSOR cursorFor(int kind) {
    static LPCWSTR shapes[] = {IDC_CROSS, IDC_ARROW, IDC_HAND, IDC_SIZEALL, IDC_IBEAM, IDC_SIZEWE, IDC_SIZENS,
        IDC_SIZENWSE, IDC_SIZENESW};
    return LoadCursorW(nullptr, shapes[kind >= RG_CROSS && kind <= RG_NESW ? kind : RG_CROSS]);
}

static LRESULT CALLBACK regionProc(HWND hwnd, UINT msg, WPARAM key, LPARAM data) {
    if (state.window != hwnd || !state.token) return DefWindowProcW(hwnd, msg, key, data);
    const int token = state.token;
    const double s = state.dpi;
    switch (msg) {
        case WM_ERASEBKGND: return 1;
        case WM_PAINT: {
            PAINTSTRUCT ps = {};
            BeginPaint(hwnd, &ps);
            bool ok = paint(hwnd, token);
            EndPaint(hwnd, &ps);
            if (state.token == token && !ok) {
                if (state.target) state.target->Release();
                state.target = nullptr;
                if (state.retry) regionKey(token, RG_FAIL, "无法创建 Direct2D 绘图表面。");
                else { state.retry = true; InvalidateRect(hwnd, nullptr, FALSE); }
            } else if (state.token == token) state.retry = false;
            return 0;
        }
        case WM_DISPLAYCHANGE: case WM_CLOSE: case WM_ENDSESSION:
            emitRegion(token, RG_CANCEL);
            return 0;
        case WM_WTSSESSION_CHANGE:
            if (key == WTS_SESSION_LOCK || key == WTS_CONSOLE_DISCONNECT || key == WTS_REMOTE_DISCONNECT)
                emitRegion(token, RG_CANCEL);
            return 0;
        case WM_DPICHANGED:
            state.dpi = HIWORD(key) / 96.0;
            InvalidateRect(hwnd, nullptr, FALSE);
            return 0;
        case WM_ACTIVATEAPP:
            if (!key && !state.synthetic && !state.hidden && IsWindowVisible(hwnd)) emitRegion(token, RG_BLUR);
            break;
        case WM_DESTROY:
            state.window = nullptr;
            emitRegion(token, RG_CANCEL);
            return 0;
        case WM_LBUTTONDOWN: case WM_LBUTTONDBLCLK:
            if (state.edit) {
                bool channel = state.channel;
                endText(true);
                if (!channel || state.token != token) return 0;
            }
            SetFocus(hwnd);
            state.dragging = true;
            if (!state.synthetic) SetCapture(hwnd);
            emitRegion(token, RG_DOWN, modifiers() | (msg == WM_LBUTTONDBLCLK ? RG_DOUBLE : 0),
                GET_X_LPARAM(data) / s, GET_Y_LPARAM(data) / s);
            return 0;
        case WM_LBUTTONUP:
            if (state.dragging) {
                state.dragging = false;
                emitRegion(token, RG_UP, modifiers(), GET_X_LPARAM(data) / s, GET_Y_LPARAM(data) / s);
                if (state.token == token && !state.synthetic && GetCapture() == hwnd) ReleaseCapture();
            }
            return 0;
        case WM_MBUTTONDOWN:
            if (!state.edit) emitRegion(token, RG_MIDDLE, modifiers(), GET_X_LPARAM(data) / s, GET_Y_LPARAM(data) / s);
            return 0;
        case WM_RBUTTONUP:
            if (state.edit) endText(true);
            else regionKey(token, RG_KEY, "secondary");
            return 0;
        case WM_CAPTURECHANGED:
            if (state.dragging && !state.synthetic) {
                state.dragging = false;
                emitRegion(token, RG_CANCEL_DRAG);
            }
            return 0;
        case WM_SETCURSOR:
            if (LOWORD(data) == HTCLIENT && (HWND)key == hwnd) {
                if (!state.synthetic) SetCursor(state.cursor);
                return TRUE;
            }
            break;
        case WM_MOUSEMOVE: {
            if (state.edit) return 0;
            if (!state.synthetic && !state.track) {
                TRACKMOUSEEVENT e = {sizeof e, TME_LEAVE, hwnd, 0};
                state.track = TrackMouseEvent(&e) != 0;
            }
            int c = emitRegion(token, RG_MOVE, modifiers(), GET_X_LPARAM(data) / s, GET_Y_LPARAM(data) / s);
            if (state.token == token && !state.synthetic) SetCursor(state.cursor = cursorFor(c));
            return 0;
        }
        case WM_MOUSELEAVE:
            state.track = false;
            emitRegion(token, RG_LEAVE);
            return 0;
        case WM_KEYUP: case WM_SYSKEYUP:
            if (key == VK_MENU) { regionKey(token, RG_KEY, "alt-up"); return 0; }
            break;
        case WM_KEYDOWN: case WM_SYSKEYDOWN: {
            if ((key == VK_MENU || key == VK_SHIFT) && (data & (1L << 30))) return 0;
            char buf[2];
            const char *name = keyName(key, buf);
            if (!name) break;
            regionKey(token, RG_KEY, name, modifiers());
            return 0;
        }
    }
    return DefWindowProcW(hwnd, msg, key, data);
}

void pinleaf_region_invalidate(int token) {
    if (state.token == token && state.window) InvalidateRect(state.window, nullptr, FALSE);
}
void pinleaf_region_visible(int token, int visible) {
    if (state.token != token || !state.window) return;
    state.hidden = !visible;
    if (visible) {
        ShowWindow(state.window, state.synthetic ? SW_SHOWNOACTIVATE : SW_SHOW);
        if (state.synthetic) SetActiveWindow(state.window);
        else SetForegroundWindow(state.window);
        SetFocus(state.window);
    } else ShowWindow(state.window, SW_HIDE);
}
void pinleaf_region_end(int token) {
    if (state.token != token) return;
    RegionState old = state;
    state = {};
    bool restore = old.window && (old.hidden ||
        old.window == (old.synthetic ? GetActiveWindow() : GetForegroundWindow()));
    if (old.notifications && old.window) WTSUnRegisterSessionNotification(old.window);
    if (old.window) {
        if (!old.synthetic && GetCapture() == old.window) ReleaseCapture();
        DestroyWindow(old.window);
    }
    if (old.font) DeleteObject(old.font);
    if (old.target) old.target->Release();
    if (old.factory) old.factory->Release();
    if (restore && old.previous && IsWindowVisible(old.previous) && !IsIconic(old.previous)) {
        if (!old.synthetic) SetForegroundWindow(old.previous);
        else if (GetWindowThreadProcessId(old.previous, nullptr) == GetCurrentThreadId()) SetActiveWindow(old.previous);
    }
}

static bool freezeDesktop(int token, RECT bounds) {
    const int w = bounds.right - bounds.left, h = bounds.bottom - bounds.top;
    double s = state.dpi;
    if (w <= 0 || h <= 0 || w > 32767 || h > 32767 || w > 32000000 / h) {
        regionKey(token, RG_FAIL, "屏幕超过 3200 万像素。请使用较小的显示器。");
        return false;
    }
    HDC desktop = GetDC(nullptr);
    HDC memory = desktop ? CreateCompatibleDC(desktop) : nullptr;
    BITMAPINFO info = {};
    info.bmiHeader.biSize = sizeof(BITMAPINFOHEADER);
    info.bmiHeader.biWidth = w;
    info.bmiHeader.biHeight = -h;
    info.bmiHeader.biPlanes = 1;
    info.bmiHeader.biBitCount = 32;
    void *raw = nullptr;
    HBITMAP bitmap = memory ? CreateDIBSection(memory, &info, DIB_RGB_COLORS, &raw, nullptr, 0) : nullptr;
    HGDIOBJ old = bitmap ? SelectObject(memory, bitmap) : nullptr;
    bool ok = old && old != HGDI_ERROR && unlocked() &&
        BitBlt(memory, 0, 0, w, h, desktop, bounds.left, bounds.top, SRCCOPY | CAPTUREBLT);
    if (old) SelectObject(memory, old);
    if (memory) DeleteDC(memory);
    if (desktop) ReleaseDC(nullptr, desktop);
    if (ok && unlocked()) {
        GdiFlush();
        DWORD *pixels = (DWORD *)raw;
        for (int i = 0; i < w * h; i++) pixels[i] |= 0xff000000;
        ok = emitRegion(token, RG_READY, 0, bounds.left, bounds.top, w / s, h / s, w, h, s, raw);
    } else {
        ok = false;
        regionKey(token, RG_DENIED, "Windows 未允许读取当前桌面，请解锁或检查系统策略后重试。");
    }
    if (bitmap) DeleteObject(bitmap);
    return ok;
}

void pinleaf_region_begin(int token, int mode, RegionCallback callback) {
    regionCallback = callback;
    state = {};
    state.token = token;
    state.synthetic = (mode & RG_SYNTHETIC) != 0;
    HMONITOR display = nullptr;
    if (state.synthetic) {
        // Frozen input belongs to the caller. An inactive desktop needs no connection to
        // the input desktop, real pointer, foreground process or system capture path.
        state.previous = GetActiveWindow();
        display = MonitorFromWindow(state.previous, MONITOR_DEFAULTTOPRIMARY);
        if (!display) display = MonitorFromPoint(POINT{0, 0}, MONITOR_DEFAULTTOPRIMARY);
    } else {
        if (!unlocked()) {
            regionKey(token, RG_UNAVAILABLE, "请在已解锁的交互桌面中截屏。");
            return;
        }
        state.previous = GetForegroundWindow();
        state.cursor = cursorFor(RG_CROSS);
        POINT pointer = {};
        GetCursorPos(&pointer);
        display = MonitorFromPoint(pointer, MONITOR_DEFAULTTOPRIMARY);
    }
    MONITORINFO monitor = {};
    monitor.cbSize = sizeof monitor;
    if (!GetMonitorInfoW(display, &monitor)) {
        regionKey(token, RG_UNAVAILABLE, "未找到显示器。");
        return;
    }
    auto instance = GetModuleHandleW(nullptr);
    WNDCLASSW wc = {};
    wc.hInstance = instance;
    wc.lpfnWndProc = regionProc;
    wc.lpszClassName = regionClass;
    wc.style = CS_DBLCLKS;
    if ((!RegisterClassW(&wc) && GetLastError() != ERROR_CLASS_ALREADY_EXISTS) ||
        FAILED(D2D1CreateFactory(D2D1_FACTORY_TYPE_SINGLE_THREADED, &state.factory))) {
        regionKey(token, RG_FAIL, "无法初始化截图窗口。");
        return;
    }
    RECT b = monitor.rcMonitor;
    HWND hwnd = CreateWindowExW(WS_EX_TOPMOST | WS_EX_TOOLWINDOW, regionClass, L"Pinleaf · 截图",
        WS_POPUP | WS_CLIPCHILDREN, b.left, b.top, b.right - b.left, b.bottom - b.top, nullptr, nullptr, instance, nullptr);
    if (!hwnd) { regionKey(token, RG_FAIL, "无法创建截图窗口。"); return; }
    state.window = hwnd;
    state.dpi = windowScale(hwnd);
    if (state.synthetic) {
        const double s = state.dpi;
        if (!emitRegion(token, RG_READY, 0, b.left, b.top, (b.right - b.left) / s,
                        (b.bottom - b.top) / s, 0, 0, s) || state.token != token) return;
        SetWindowPos(hwnd, HWND_TOPMOST, b.left, b.top, b.right - b.left, b.bottom - b.top,
                     SWP_SHOWWINDOW | SWP_NOACTIVATE);
        SetActiveWindow(hwnd); // Local to this UI thread. Do not promote a background process.
    } else {
        state.notifications = WTSRegisterSessionNotification(hwnd, NOTIFY_FOR_THIS_SESSION) != FALSE;
        if (!freezeDesktop(token, b) || state.token != token) return;
        SetWindowPos(hwnd, HWND_TOPMOST, b.left, b.top, b.right - b.left, b.bottom - b.top, SWP_SHOWWINDOW);
        SetForegroundWindow(hwnd);
    }
    SetFocus(hwnd);
    UpdateWindow(hwnd);
}
