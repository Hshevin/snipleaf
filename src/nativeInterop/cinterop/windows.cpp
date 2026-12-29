#define UNICODE
#define _UNICODE
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <windows.h>
#include <windowsx.h>
#include <commdlg.h>
#include <shlobj.h>
#include <shellapi.h>
#include <d2d1.h>
#include <wincodec.h>
#include <math.h>
#include <stdio.h>
#include "events.h"

static constexpr wchar_t hostClass[] = L"io.github.hshevin.pinleaf.Tray.v1";
static constexpr wchar_t pinClass[] = L"io.github.hshevin.pinleaf.Pin.v1";
static constexpr UINT TRAY = WM_APP + 2, INVOKE = WM_APP + 3;
enum { CAPTURE = 1, PASTE, CLOSE_ALL, HELP, QUIT, MENU, TOGGLE, FIRST_PAIR = 10 };
static HWND controller;
static HINSTANCE instance;
static ID2D1Factory *drawing;
static NOTIFYICONDATAW icon;
static UINT taskbar, pngFormat;
static bool busy, pending, quitting, first, fallback, hideKey;
static int profile = 4;
static wchar_t settings[MAX_PATH];

static void report(const wchar_t *message) {
    if (quitting) return;
    const bool old = busy;
    busy = true;
    MessageBoxW(nullptr, message, L"Pinleaf", MB_OK | MB_ICONINFORMATION | MB_TOPMOST | MB_SETFOREGROUND);
    busy = old;
}
void pl_report(const char *message) {
    wchar_t label[1024] = {};
    MultiByteToWideChar(CP_UTF8, 0, message, -1, label, 1024);
    report(label);
}
void pl_denied(const char *message) { pl_report(message); }
void pl_completed(void) {}

int pl_confirm(const char *message) {
    if (busy || quitting) return 0;
    wchar_t label[1024] = {};
    MultiByteToWideChar(CP_UTF8, 0, message, -1, label, 1024);
    busy = true;
    int result = MessageBoxW(nullptr, label, L"Pinleaf",
        MB_OKCANCEL | MB_ICONQUESTION | MB_TOPMOST | MB_SETFOREGROUND | MB_DEFBUTTON2);
    busy = false;
    return result == IDOK;
}

static RECT workArea(HWND window = nullptr, const POINT *origin = nullptr) {
    POINT point = {};
    if (origin) point = *origin;
    else if (!window) GetCursorPos(&point);
    HMONITOR display = window ? MonitorFromWindow(window, MONITOR_DEFAULTTONEAREST)
                              : MonitorFromPoint(point, MONITOR_DEFAULTTOPRIMARY);
    MONITORINFO info = {};
    info.cbSize = sizeof info;
    if (!GetMonitorInfoW(display, &info)) SystemParametersInfoW(SPI_GETWORKAREA, 0, &info.rcWork, 0);
    return info.rcWork;
}

struct PinWindow {
    int id;
    HWND window;
    ID2D1HwndRenderTarget *target;
    PinWindow *next;
    bool retry, tracking, dragging, resizing;
    POINT grab;
};
static PinWindow *pins;
static int count;

static PinWindow *findPin(int id) {
    for (auto *p = pins; p; p = p->next) if (p->id == id) return p;
    return nullptr;
}

void *pl_window(int id) {
    auto *pin = findPin(id);
    return pin ? pin->window : nullptr;
}

static void endPointer(PinWindow *pin, bool cancel) {
    const bool resize = pin->resizing;
    HWND hwnd = pin->window;
    const int id = pin->id;
    pin->resizing = pin->dragging = false;
    if (GetCapture() == hwnd) ReleaseCapture();
    if (resize) sendLeaf(cancel ? PL_ABORT_RESIZE : PL_END_RESIZE, id);
}
void pl_release_pointer(int id) {
    auto *pin = findPin(id);
    if (pin) endPointer(pin, true);
}

static double pinDensity(HWND hwnd) {
    UINT (WINAPI *query)(HWND) = nullptr;
    FARPROC address = GetProcAddress(GetModuleHandleW(L"user32"), "GetDpiForWindow");
    static_assert(sizeof query == sizeof address);
    memcpy(&query, &address, sizeof query);
    return query ? query(hwnd) / 96.0 : 1;
}

static void resizePin(PinWindow *pin, LPARAM data) {
    POINT at = {GET_X_LPARAM(data), GET_Y_LPARAM(data)};
    ClientToScreen(pin->window, &at);
    sendLeaf(PL_RESIZE_DELTA, pin->id, 0, at.x - pin->grab.x, at.y - pin->grab.y);
}

static bool drawPin(PinWindow *p) {
    RECT r = {};
    GetClientRect(p->window, &r);
    if (r.right <= 0 || r.bottom <= 0) return true;
    const auto size = D2D1::SizeU(r.right, r.bottom);
    if (p->target) {
        const auto old = p->target->GetPixelSize();
        if ((old.width != size.width || old.height != size.height) && FAILED(p->target->Resize(size))) {
            p->target->Release();
            p->target = nullptr;
        }
    }
    if (!p->target && FAILED(drawing->CreateHwndRenderTarget(D2D1::RenderTargetProperties(D2D1_RENDER_TARGET_TYPE_SOFTWARE),
        D2D1::HwndRenderTargetProperties(p->window, size), &p->target))) return false;
    p->target->SetDpi(96, 96); // Pins on Win32 use the native desktop's pixel coordinates.
    p->target->BeginDraw();
    p->target->SetTransform(D2D1::Matrix3x2F::Identity());
    int ok = sendLeaf(PL_PAINT, p->id, 0, pinDensity(p->window), 0, r.right, r.bottom, 0, 0, p->target);
    return SUCCEEDED(p->target->EndDraw()) && ok;
}

int pl_geometry(int id, LeafGeometry *frame) {
    auto *pin = findPin(id);
    RECT r = {};
    if (!pin || !GetWindowRect(pin->window, &r)) return 0;
    *frame = LeafGeometry{(double)r.left, (double)r.top, 1.0}; // Per-monitor-aware Win32 already uses pixels.
    return 1;
}
void pl_invalidate(int id) {
    auto *pin = findPin(id);
    if (pin) InvalidateRect(pin->window, nullptr, FALSE);
}

struct ChoiceMap {
    static constexpr UINT base = 100;
    const char *key[96];
    UINT size;
    void append(HMENU menu, const LeafChoice *entries, int id) {
        for (auto *e = entries; e->label; ++e) {
            if (!leafVisible(id, e)) continue;
            if (!*e->label) { AppendMenuW(menu, MF_SEPARATOR, 0, nullptr); continue; }
            wchar_t label[160] = {};
            MultiByteToWideChar(CP_UTF8, 0, leafTitle(e), -1, label, 128);
            if (!id && hideKey && e->key && !strcmp(e->key, "toggle"))
                wcscat(label, profile == 3 ? L"\tShift+F3" : profile ? L"\tCtrl+Shift+H" : L"\tCtrl+Alt+H");
            if (e->children) {
                HMENU sub = CreatePopupMenu();
                append(sub, e->children, id);
                AppendMenuW(menu, MF_POPUP, (UINT_PTR)sub, label);
            } else if (size < 96) {
                int state = leafFlags(id, e);
                unsigned flags = MF_STRING | (state & PL_DISABLED ? MF_GRAYED : 0) |
                    (state & PL_CHECKED ? MF_CHECKED : 0);
                key[size] = e->key;
                AppendMenuW(menu, flags, base + size++, label);
            }
        }
    }
    bool perform(UINT item, int id) {
        if (item < base || item >= base + size) return false;
        if (!busy && !quitting && !sendLeaf(PL_BUSY, 0)) leafText(PL_KEY, id, key[item - base], 0);
        return true;
    }
};

static void pinMenu(HWND owner, int id) {
    HMENU menu = CreatePopupMenu();
    ChoiceMap options = {};
    options.append(menu, pinChoices, id);
    POINT point = {};
    GetCursorPos(&point);
    SetForegroundWindow(owner);
    UINT action = TrackPopupMenu(menu, TPM_RIGHTBUTTON | TPM_RETURNCMD, point.x, point.y, 0, owner, nullptr);
    DestroyMenu(menu);
    options.perform(action, id);
}

static void inspect(PinWindow *pin, int x, int y) {
    RECT r = {};
    GetClientRect(pin->window, &r);
    if (!pin->tracking) {
        TRACKMOUSEEVENT event = {sizeof event, TME_LEAVE, pin->window, 0};
        pin->tracking = TrackMouseEvent(&event) != 0;
    }
    sendLeaf(PL_POINTER, pin->id, PL_ALT, x, y, r.right, r.bottom);
}

static LRESULT CALLBACK pinProc(HWND hwnd, UINT msg, WPARAM w, LPARAM l) {
    if (msg == WM_NCCREATE) {
        auto *pin = (PinWindow *)((CREATESTRUCTW *)l)->lpCreateParams;
        pin->window = hwnd;
        SetWindowLongPtrW(hwnd, GWLP_USERDATA, (LONG_PTR)pin);
    }
    auto *pin = (PinWindow *)GetWindowLongPtrW(hwnd, GWLP_USERDATA);
    if (!pin) return DefWindowProcW(hwnd, msg, w, l);
    const int id = pin->id;
    switch (msg) {
        case WM_ERASEBKGND: return 1;
        case WM_PAINT: {
            PAINTSTRUCT ps;
            BeginPaint(hwnd, &ps);
            bool ok = drawPin(pin);
            EndPaint(hwnd, &ps);
            if (!ok) {
                if (pin->target) pin->target->Release();
                pin->target = nullptr;
                if (!pin->retry) InvalidateRect(hwnd, nullptr, FALSE);
                pin->retry = true;
            } else pin->retry = false;
            return 0;
        }
        case WM_CLOSE: sendLeaf(PL_CLOSE, id); return 0;
        case WM_SETCURSOR:
            if (LOWORD(l) == HTCLIENT && (HWND)w == hwnd) {
                POINT p = {};
                if (!GetCursorPos(&p) || !ScreenToClient(hwnd, &p)) break;
                int hit = sendLeaf(PL_HIT, id, 0, p.x, p.y, pinDensity(hwnd));
                SetCursor(LoadCursorW(nullptr, hit == PL_EW ? IDC_SIZEWE : hit == PL_NS ? IDC_SIZENS :
                    hit == PL_NWSE ? IDC_SIZENWSE : hit == PL_NESW ? IDC_SIZENESW : IDC_SIZEALL));
                return TRUE;
            }
            break;
        case WM_LBUTTONDOWN:
            SetForegroundWindow(hwnd);
            // A synthetic caption press starts a nested move loop that swallows the second click.
            pin->grab = POINT{GET_X_LPARAM(l), GET_Y_LPARAM(l)};
            pin->resizing = sendLeaf(PL_BEGIN_RESIZE, id, 0, pin->grab.x, pin->grab.y,
                pinDensity(hwnd), 0, 1) == PL_HOST_RESIZE;
            if (pin->resizing) ClientToScreen(hwnd, &pin->grab);
            pin->dragging = !pin->resizing;
            SetCapture(hwnd);
            if (GetCapture() != hwnd) endPointer(pin, true);
            return 0;
        case WM_LBUTTONUP:
            if (pin->resizing) resizePin(pin, l);
            endPointer(pin, false);
            return 0;
        case WM_CANCELMODE: case WM_CAPTURECHANGED:
            endPointer(pin, true);
            return 0;
        case WM_LBUTTONDBLCLK:
            leafText(PL_KEY, id, (w & MK_SHIFT) ? "thumbnail" : "close", 0);
            return 0;
        case WM_MBUTTONDOWN: leafText(PL_KEY, id, "reset", 0); return 0;
        case WM_MOUSEMOVE:
            if (pin->resizing && (w & MK_LBUTTON) && GetCapture() == hwnd) resizePin(pin, l);
            else if (pin->dragging && (w & MK_LBUTTON) && GetCapture() == hwnd) {
                POINT at = {GET_X_LPARAM(l), GET_Y_LPARAM(l)};
                ClientToScreen(hwnd, &at);
                SetWindowPos(hwnd, nullptr, at.x - pin->grab.x, at.y - pin->grab.y, 0, 0,
                    SWP_NOSIZE | SWP_NOZORDER | SWP_NOACTIVATE);
            } else if (GetKeyState(VK_MENU) & 0x8000) inspect(pin, GET_X_LPARAM(l), GET_Y_LPARAM(l));
            return 0;
        case WM_MOUSELEAVE: pin->tracking = false; sendLeaf(PL_POINTER, id); return 0;
        case WM_KILLFOCUS:
            if (pin->resizing) endPointer(pin, true);
            sendLeaf(PL_POINTER, id);
            break;
        case WM_RBUTTONUP: {
            if (pin->resizing) { endPointer(pin, true); return 0; }
            RECT r = {};
            GetClientRect(hwnd, &r);
            sendLeaf(PL_CONTEXT, id, 0, GET_X_LPARAM(l), GET_Y_LPARAM(l), r.right, r.bottom);
            pinMenu(hwnd, id);
            return 0;
        }
        case WM_MOUSEWHEEL: {
            POINT cursor = {GET_X_LPARAM(l), GET_Y_LPARAM(l)};
            ScreenToClient(hwnd, &cursor);
            RECT r = {};
            GetClientRect(hwnd, &r);
            int flag = (GET_KEYSTATE_WPARAM(w) & (MK_CONTROL | MK_SHIFT)) || (GetKeyState(VK_MENU) & 0x8000) ? PL_SHIFT : 0;
            sendLeaf(PL_SCROLL, id, flag, cursor.x / fmax(r.right, 1), cursor.y / fmax(r.bottom, 1), 0, 0,
                GET_WHEEL_DELTA_WPARAM(w));
            return 0;
        }
        case WM_SYSKEYUP: case WM_KEYUP:
            if (w == VK_MENU) { sendLeaf(PL_POINTER, id); return 0; }
            break;
        case WM_SYSKEYDOWN: case WM_KEYDOWN: {
            const int mods = (GetKeyState(VK_SHIFT) & 0x8000 ? PL_SHIFT : 0) |
                (GetKeyState(VK_CONTROL) & 0x8000 ? PL_PRIMARY : 0) |
                (GetKeyState(VK_MENU) & 0x8000 ? PL_ALT : 0);
            const char *key = nullptr;
            switch (w) {
                case VK_MENU: {
                    POINT p = {};
                    if (GetCursorPos(&p) && ScreenToClient(hwnd, &p)) inspect(pin, p.x, p.y);
                    return 0;
                }
                case VK_SHIFT:
                    if (l & (1L << 30)) return 0;
                    key = "shift"; break;
                case VK_ESCAPE:
                    if (pin->resizing) { endPointer(pin, true); return 0; }
                    key = "escape"; break;
                case 'X':
                    if (l & (1L << 30)) return 0;
                    key = "x"; break;
                case 'W': key = "close"; break;
                case 'C': key = "c"; break;
                case 'S': key = "save"; break;
                case '0': case VK_NUMPAD0: key = "reset"; break;
                case '1': case VK_NUMPAD1: key = "1"; break;
                case '2': case VK_NUMPAD2: key = "2"; break;
                case '3': case VK_NUMPAD3: key = "3"; break;
                case '4': case VK_NUMPAD4: key = "4"; break;
                case VK_ADD: case VK_OEM_PLUS: key = "+"; break;
                case VK_SUBTRACT: case VK_OEM_MINUS: key = "-"; break;
                case VK_UP: key = "up"; break;
                case VK_DOWN: key = "down"; break;
            }
            if (key) { leafText(PL_KEY, id, key, mods); return 0; }
            break;
        }
        case WM_SIZE: InvalidateRect(hwnd, nullptr, FALSE); return 0;
        case WM_DISPLAYCHANGE:
            if (!MonitorFromWindow(hwnd, MONITOR_DEFAULTTONULL)) {
                RECT work = workArea();
                SetWindowPos(hwnd, HWND_TOPMOST, work.left + 30, work.top + 30, 0, 0, SWP_NOSIZE | SWP_NOACTIVATE);
            }
            return 0;
    }
    return DefWindowProcW(hwnd, msg, w, l);
}

int pl_present(int id, int mode, double x, double y, double width, double height, double opacity) {
    auto *pin = findPin(id);
    int left = (int)lround(x), top = (int)lround(y);
    int w = (int)fmax(1, round(width)), h = (int)fmax(1, round(height));
    const POINT origin = {left, top};
    RECT work = workArea(pin ? pin->window : nullptr, mode == PL_FROM_SCREEN || mode == PL_REOPEN ? &origin : nullptr);
    if (mode == PL_ADJUST) {
        if (!pin) return 0;
        RECT rect = {};
        GetWindowRect(pin->window, &rect);
        left = rect.left + (int)lround((rect.right - rect.left - w) * x);
        top = rect.top + (int)lround((rect.bottom - rect.top - h) * y);
    } else if (mode == PL_FROM_CLIPBOARD) {
        int offset = (count % 7) * 24;
        left = work.left + (work.right - work.left - w) / 2 + offset;
        top = work.top + (work.bottom - work.top - h) / 2 + offset;
    }
    if (mode == PL_FROM_SCREEN) {
        if (w <= work.right - work.left) left = (int)fmax(work.left, fmin(left, work.right - w));
        if (h <= work.bottom - work.top) top = (int)fmax(work.top, fmin(top, work.bottom - h));
    } else {
        int margin = (int)fmin(40, fmin(w, h));
        left = (int)fmax(work.left - w + margin, fmin(left, work.right - margin));
        top = (int)fmax(work.top - h + margin, fmin(top, work.bottom - margin));
    }
    if (!pin) {
        pin = (PinWindow *)calloc(1, sizeof(PinWindow));
        if (!pin) return 0;
        pin->id = id;
        wchar_t title[64];
        swprintf(title, 64, L"Pinleaf · 贴图 %d", id);
        // Size and map the layered window in one SetWindowPos below. Creating it hidden at
        // the final size can leave the first move unapplied by Wine's window manager.
        HWND hwnd = CreateWindowExW(WS_EX_TOPMOST | WS_EX_TOOLWINDOW | WS_EX_LAYERED, pinClass, title, WS_POPUP,
            left, top, 1, 1, nullptr, nullptr, instance, pin);
        if (!hwnd) { free(pin); return 0; }
        pin->next = pins;
        pins = pin;
        count++;
    }
    const bool opening = mode != PL_ADJUST;
    const BYTE alpha = (BYTE)lround(opacity * 255);
    HWND hwnd = pin->window;
    // Do not expose a white backing store while the first software target is being created.
    // Keep resize/zoom invalidation asynchronous so consecutive wheel ticks still coalesce.
    if (!SetLayeredWindowAttributes(hwnd, 0, opening ? 0 : alpha, LWA_ALPHA) ||
        !SetWindowPos(hwnd, HWND_TOPMOST, left, top, w, h, SWP_SHOWWINDOW | (opening ? 0 : SWP_NOACTIVATE))) {
        if (opening) pl_close(id);
        return 0;
    }
    InvalidateRect(hwnd, nullptr, FALSE);
    if (opening) {
        UpdateWindow(hwnd);
        if (pin->retry) UpdateWindow(hwnd);
        if (!pin->target || pin->retry || !SetLayeredWindowAttributes(hwnd, 0, alpha, LWA_ALPHA)) {
            pl_close(id);
            return 0;
        }
        SetForegroundWindow(hwnd);
        SetFocus(hwnd);
    }
    return 1;
}

void pl_close(int id) {
    auto **link = &pins;
    while (*link && (*link)->id != id) link = &(*link)->next;
    if (!*link) return;
    PinWindow *pin = *link;
    *link = pin->next;
    count--;
    SetWindowLongPtrW(pin->window, GWLP_USERDATA, 0);
    DestroyWindow(pin->window);
    if (pin->target) pin->target->Release();
    free(pin);
}

static HGLOBAL encodePng(const BYTE *bgra, UINT w, UINT h) {
    IWICImagingFactory *factory = nullptr;
    IWICBitmapEncoder *encoder = nullptr;
    IWICBitmapFrameEncode *frame = nullptr;
    IStream *stream = nullptr;
    HGLOBAL data = nullptr;
    WICPixelFormatGUID format = GUID_WICPixelFormat32bppBGRA;
    bool ok = SUCCEEDED(CoCreateInstance(CLSID_WICImagingFactory, nullptr, CLSCTX_INPROC_SERVER,
        IID_IWICImagingFactory, (void **)&factory)) &&
        SUCCEEDED(CreateStreamOnHGlobal(nullptr, FALSE, &stream)) &&
        SUCCEEDED(factory->CreateEncoder(GUID_ContainerFormatPng, nullptr, &encoder)) &&
        SUCCEEDED(encoder->Initialize(stream, WICBitmapEncoderNoCache)) &&
        SUCCEEDED(encoder->CreateNewFrame(&frame, nullptr)) && SUCCEEDED(frame->Initialize(nullptr)) &&
        SUCCEEDED(frame->SetSize(w, h)) && SUCCEEDED(frame->SetPixelFormat(&format)) &&
        IsEqualGUID(format, GUID_WICPixelFormat32bppBGRA) &&
        SUCCEEDED(frame->WritePixels(h, w * 4, w * h * 4, (BYTE *)bgra)) &&
        SUCCEEDED(frame->Commit()) && SUCCEEDED(encoder->Commit());
    if (frame) frame->Release();
    if (encoder) encoder->Release();
    if (stream) {
        GetHGlobalFromStream(stream, &data);
        stream->Release();
    }
    if (!ok && data) { GlobalFree(data); data = nullptr; }
    return data;
}

static bool openBoard() {
    for (int n = 0; n < 5; n++) {
        if (OpenClipboard(controller)) return true;
        Sleep(8);
    }
    return false;
}

int pl_copy_text(const char *text) {
    int n = MultiByteToWideChar(CP_UTF8, 0, text, -1, nullptr, 0);
    if (n <= 0) return 0;
    HGLOBAL value = GlobalAlloc(GMEM_MOVEABLE, n * sizeof(wchar_t));
    if (!value) return 0;
    auto *out = (wchar_t *)GlobalLock(value);
    if (!out) { GlobalFree(value); return 0; }
    MultiByteToWideChar(CP_UTF8, 0, text, -1, out, n);
    GlobalUnlock(value);
    if (openBoard()) {
        if (EmptyClipboard() && SetClipboardData(CF_UNICODETEXT, value)) value = nullptr;
        CloseClipboard();
    }
    if (value) GlobalFree(value);
    return value == nullptr;
}

int pl_copy(const void *rgba, int width, int height) {
    size_t bytes = (size_t)width * height * 4;
    HGLOBAL dib = GlobalAlloc(GMEM_MOVEABLE | GMEM_ZEROINIT, sizeof(BITMAPINFOHEADER) + bytes);
    if (!dib) return 0;
    auto *header = (BITMAPINFOHEADER *)GlobalLock(dib);
    if (!header) { GlobalFree(dib); return 0; }
    header->biSize = sizeof *header;
    header->biWidth = width;
    header->biHeight = -height;
    header->biPlanes = 1;
    header->biBitCount = 32;
    header->biSizeImage = (DWORD)bytes;
    auto *dst = (BYTE *)(header + 1);
    auto *src = (const BYTE *)rgba;
    for (size_t i = 0; i < bytes; i += 4) {
        dst[i] = src[i + 2]; dst[i + 1] = src[i + 1]; dst[i + 2] = src[i]; dst[i + 3] = src[i + 3];
    }
    HGLOBAL png = pngFormat ? encodePng(dst, width, height) : nullptr;
    // Classic DIB consumers ignore alpha. Composite onto white for this secondary format only.
    for (size_t i = 0; i < bytes; i += 4) {
        UINT alpha = dst[i + 3];
        if (alpha < 255) for (int c = 0; c < 3; c++) dst[i + c] = (BYTE)((dst[i + c] * alpha + (255 - alpha) * 255 + 127) / 255);
        dst[i + 3] = 255;
    }
    GlobalUnlock(dib);
    bool ok = false;
    if (openBoard()) {
        if (EmptyClipboard()) {
            if (png && SetClipboardData(pngFormat, png)) { png = nullptr; ok = true; }
            if (SetClipboardData(CF_DIB, dib)) { dib = nullptr; ok = true; }
        }
        CloseClipboard();
    }
    if (png) GlobalFree(png);
    if (dib) GlobalFree(dib);
    return ok;
}

int pl_paste_active(void) { return !quitting && IsWindow(controller); }

void pl_request_paste(int mode) {
    if (busy || !pl_paste_active() || sendLeaf(PL_BUSY, 0)) return;
    RECT r = workArea();
    int w = r.right - r.left, h = r.bottom - r.top;
    // Preserve support for providers with just image/png or a device bitmap.
    UINT mime = RegisterClipboardFormatW(L"image/png");
    if (mode != PL_AUTO || IsClipboardFormatAvailable(pngFormat) ||
            (!IsClipboardFormatAvailable(mime) && !IsClipboardFormatAvailable(CF_BITMAP))) {
        HDC dc = GetDC(nullptr);
        double scale = dc ? GetDeviceCaps(dc, LOGPIXELSX) / 96.0 : 1.0;
        if (dc) ReleaseDC(nullptr, dc);
        busy = true;
        sendLeaf(PL_READ, 0, 0, 1, scale, w, h, mode, 0, controller);
        busy = false;
        return;
    }
    if (!openBoard()) { pl_report("剪贴板正忙，请稍后重试。"); return; }
    int ok = 0;
    if (mime && IsClipboardFormatAvailable(mime)) {
        HGLOBAL item = (HGLOBAL)GetClipboardData(mime);
        SIZE_T n = item ? GlobalSize(item) : 0;
        void *raw = n && n <= 134217728 ? GlobalLock(item) : nullptr;
        if (raw) {
            ok = sendLeaf(PL_PNG, 0, 0, 1, 0, w, h, (int)n, 0, raw);
            GlobalUnlock(item);
        }
    }
    if (!ok && IsClipboardFormatAvailable(CF_BITMAP)) {
        HBITMAP bitmap = (HBITMAP)GetClipboardData(CF_BITMAP);
        BITMAP b = {};
        if (bitmap && GetObjectW(bitmap, sizeof b, &b) && b.bmWidth > 0 && b.bmHeight > 0 &&
            b.bmWidth <= 32767 && b.bmHeight <= 32767 && b.bmWidth <= 32000000 / b.bmHeight) {
            BITMAPINFO info = {};
            info.bmiHeader.biSize = sizeof(BITMAPINFOHEADER);
            info.bmiHeader.biWidth = b.bmWidth;
            info.bmiHeader.biHeight = -b.bmHeight;
            info.bmiHeader.biPlanes = 1;
            info.bmiHeader.biBitCount = 32;
            auto *pixels = (DWORD *)calloc(b.bmWidth * b.bmHeight, 4);
            HDC dc = GetDC(nullptr);
            if (pixels && dc && GetDIBits(dc, bitmap, 0, b.bmHeight, pixels, &info, DIB_RGB_COLORS) == b.bmHeight) {
                for (int i = 0; i < b.bmWidth * b.bmHeight; i++) pixels[i] |= 0xff000000;
                ok = sendLeaf(PL_PASTE, 0, 0, 1, 0, w, h, b.bmWidth, b.bmHeight, pixels);
            }
            if (dc) ReleaseDC(nullptr, dc);
            free(pixels);
        }
    }
    CloseClipboard();
    if (!ok) pl_report("剪贴板中没有可贴的图片。请先复制一张图片再试。");
}

static int writePng(int id, const wchar_t *path, bool replace = true) {
    const wchar_t *last = wcsrchr(path, L'\\');
    if (!last || last - path >= 32600) return -1;
    const size_t prefix = last + 1 - path;
    auto *stage = (wchar_t *)calloc(32768, sizeof(wchar_t));
    if (!stage) return -1;
    memcpy(stage, path, prefix * sizeof(wchar_t));
    int status = -1;
    for (int i = 0; i < 8; i++) {
        swprintf(stage + prefix, 32768 - prefix, L".pinleaf-%lu-%lu-%d.tmp",
            GetCurrentProcessId(), GetTickCount(), i);
        HANDLE f = CreateFileW(stage, GENERIC_WRITE, 0, nullptr, CREATE_NEW, FILE_ATTRIBUTE_NORMAL, nullptr);
        if (f == INVALID_HANDLE_VALUE) continue;
        CloseHandle(f);
        int n = WideCharToMultiByte(CP_UTF8, 0, stage, -1, nullptr, 0, nullptr, nullptr);
        char *name = (char *)malloc(n);
        if (name && n > 0 && WideCharToMultiByte(CP_UTF8, 0, stage, -1, name, n, nullptr, nullptr) &&
            sendLeaf(PL_SAVE, id, 0, 0, 0, 0, 0, 0, 0, nullptr, name) &&
            MoveFileExW(stage, path, (replace ? MOVEFILE_REPLACE_EXISTING : 0) | MOVEFILE_WRITE_THROUGH)) status = 1;
        if (status < 0) DeleteFileW(stage);
        free(name);
        break;
    }
    free(stage);
    return status;
}

int pl_quick(void) {
    wchar_t folder[MAX_PATH] = {};
    if (FAILED(SHGetFolderPathW(nullptr, CSIDL_MYPICTURES | CSIDL_FLAG_CREATE, nullptr, 0, folder)) ||
        wcslen(folder) > MAX_PATH - 64) return -1;
    wcscat(folder, L"\\Pinleaf");
    if (!CreateDirectoryW(folder, nullptr) && GetLastError() != ERROR_ALREADY_EXISTS) return -1;
    SYSTEMTIME t;
    GetLocalTime(&t);
    for (int i = 0; i < 100; ++i) {
        wchar_t path[MAX_PATH] = {};
        swprintf(path, MAX_PATH, L"%ls\\Pinleaf %04d-%02d-%02d %02d.%02d.%02d.%03d-%02d.png", folder,
            t.wYear, t.wMonth, t.wDay, t.wHour, t.wMinute, t.wSecond, t.wMilliseconds, i);
        if (GetFileAttributesW(path) == INVALID_FILE_ATTRIBUTES) return writePng(0, path, false);
    }
    return -1;
}

int pl_choose(int id) {
    if (busy) return 0;
    busy = true;
    auto *pin = findPin(id);
    auto *name = (wchar_t *)calloc(32768, sizeof(wchar_t));
    if (!name) { busy = false; return -1; }
    SYSTEMTIME t;
    GetLocalTime(&t);
    swprintf(name, 128, L"Pinleaf %04d-%02d-%02d %02d.%02d.%02d.png", t.wYear, t.wMonth, t.wDay,
        t.wHour, t.wMinute, t.wSecond);
    OPENFILENAMEW choose = {};
    choose.lStructSize = sizeof choose;
    choose.hwndOwner = pin ? pin->window : controller;
    choose.lpstrFilter = L"PNG (*.png)\0*.png\0\0";
    choose.lpstrDefExt = L"png";
    choose.lpstrTitle = L"另存为 PNG";
    choose.nMaxFile = 32763;
    choose.lpstrFile = name;
    choose.Flags = OFN_OVERWRITEPROMPT | OFN_PATHMUSTEXIST | OFN_NOCHANGEDIR | OFN_EXPLORER | OFN_DONTADDTORECENT;
    int status = 0;
    if (GetSaveFileNameW(&choose)) {
        size_t n = wcslen(name);
        bool ok = true;
        if (n < 4 || _wcsicmp(name + n - 4, L".png")) {
            wcscat(name, L".png");
            if (GetFileAttributesW(name) != INVALID_FILE_ATTRIBUTES)
                ok = MessageBoxW(choose.hwndOwner, L"同名 PNG 已存在，要覆盖它吗？", L"Pinleaf",
                    MB_ICONWARNING | MB_YESNO | MB_DEFBUTTON2) == IDYES;
        }
        if (ok) status = writePng(id, name);
    } else if (CommDlgExtendedError()) status = -1;
    free(name);
    busy = false;
    return status;
}

enum { NO_KEYS = 4 };
static const wchar_t *pairs[][2] = {
    {L"Ctrl+Alt+A", L"Ctrl+Alt+V"}, {L"Ctrl+Shift+A", L"Ctrl+Shift+V"},
    {L"Ctrl+Shift+1", L"Ctrl+Shift+2"}, {L"F1", L"F3"}, {L"", L""}
};

static void unbind() {
    UnregisterHotKey(controller, CAPTURE);
    UnregisterHotKey(controller, PASTE);
    UnregisterHotKey(controller, TOGGLE);
    hideKey = false;
    profile = NO_KEYS;
}
static void configure(int desired) {
    const UINT masks[] = {MOD_CONTROL | MOD_ALT, MOD_CONTROL | MOD_SHIFT, MOD_CONTROL | MOD_SHIFT, 0};
    const UINT keys[][2] = {{'A', 'V'}, {'A', 'V'}, {'1', '2'}, {VK_F1, VK_F3}};
    unbind();
    if (desired < 0 || desired > NO_KEYS) desired = 0;
    if (desired != NO_KEYS) for (int i = 0; i < NO_KEYS; i++) {
        int pair = (desired + i) % NO_KEYS;
        if (pair == 3 && pair != desired) continue;
        if (RegisterHotKey(controller, CAPTURE, masks[pair] | MOD_NOREPEAT, keys[pair][0]) &&
            RegisterHotKey(controller, PASTE, masks[pair] | MOD_NOREPEAT, keys[pair][1])) {
            profile = pair;
            hideKey = RegisterHotKey(controller, TOGGLE, MOD_NOREPEAT | (pair == 3 ? MOD_SHIFT : masks[pair]),
                pair == 3 ? VK_F3 : 'H') != 0;
            break;
        }
        unbind();
    }
    fallback = profile != desired;
}

static void initializeSettings() {
    if (SUCCEEDED(SHGetFolderPathW(nullptr, CSIDL_LOCAL_APPDATA | CSIDL_FLAG_CREATE, nullptr, 0, settings)) &&
        wcslen(settings) + 32 < MAX_PATH) {
        wcscat(settings, L"\\Pinleaf");
        CreateDirectoryW(settings, nullptr);
        char path[MAX_PATH * 4] = {};
        if (WideCharToMultiByte(CP_UTF8, 0, settings, -1, path, sizeof path, nullptr, nullptr))
            leafText(PL_STARTUP, 0, path, 0);
        wcscat(settings, L"\\preferences.ini");
        first = GetFileAttributesW(settings) == INVALID_FILE_ATTRIBUTES;
        if (first) WritePrivateProfileStringW(L"shortcuts", L"pair", L"0", settings);
        configure((int)GetPrivateProfileIntW(L"shortcuts", L"pair", 0, settings));
    } else {
        settings[0] = 0;
        first = true;
        configure(0);
    }
}

static void command(UINT action);
static void trayMenu() {
    HMENU menu = CreatePopupMenu();
    HMENU sub = CreatePopupMenu();
    AppendMenuW(menu, MF_GRAYED, 0, fallback ? (profile == NO_KEYS ? L"快捷键已被占用，请使用菜单" :
        L"快捷键冲突，已临时改键") : L"Pinleaf   ·   左键截图，中键贴图，右键菜单");
    AppendMenuW(menu, MF_SEPARATOR, 0, nullptr);
    wchar_t label[96];
    swprintf(label, 96, L"区域截图\t%ls", pairs[profile][0]);
    AppendMenuW(menu, MF_STRING, CAPTURE, label);
    swprintf(label, 96, L"从剪贴板贴图\t%ls", pairs[profile][1]);
    AppendMenuW(menu, MF_STRING, PASTE, label);
    AppendMenuW(menu, leafText(PL_QUERY, 0, "count", 0) ? MF_STRING : MF_GRAYED, CLOSE_ALL, L"关闭所有贴图");
    AppendMenuW(menu, MF_SEPARATOR, 0, nullptr);
    AppendMenuW(sub, MF_GRAYED, 0, L"截图    /    剪贴板贴图");
    for (int pair = 0; pair <= NO_KEYS; pair++) {
        swprintf(label, 96, L"%ls    /    %ls", pairs[pair][0], pairs[pair][1]);
        AppendMenuW(sub, MF_STRING | (pair == profile ? MF_CHECKED : 0), FIRST_PAIR + pair,
            pair == NO_KEYS ? L"仅使用菜单" : label);
    }
    AppendMenuW(menu, MF_POPUP, (UINT_PTR)sub, L"快捷键");
    ChoiceMap options = {};
    options.append(menu, boardChoices, 0);
    AppendMenuW(menu, MF_STRING, HELP, L"使用说明…");
    AppendMenuW(menu, MF_SEPARATOR, 0, nullptr);
    AppendMenuW(menu, MF_STRING, QUIT, L"退出 Pinleaf");
    POINT point = {};
    GetCursorPos(&point);
    SetForegroundWindow(controller);
    UINT action = TrackPopupMenu(menu, TPM_RIGHTBUTTON | TPM_RETURNCMD, point.x, point.y, 0, controller, nullptr);
    DestroyMenu(menu);
    PostMessageW(controller, WM_NULL, 0, 0);
    if (options.perform(action, 0)) return;
    if (action == CAPTURE) {
        pending = SetTimer(controller, 1, 120, nullptr) != 0;
        if (!pending) command(CAPTURE);
    } else if (action) command(action);
}

static void command(UINT action) {
    if (busy || quitting) return;
    if (action == QUIT) {
        sendLeaf(PL_SHUTDOWN, 0);
        quitting = true;
        DestroyWindow(controller);
        return;
    }
    if (pending || sendLeaf(PL_BUSY, 0)) return;
    switch (action) {
        case CAPTURE: sendLeaf(PL_CAPTURE, 0); break;
        case PASTE: pl_request_paste(PL_AUTO); break;
        case TOGGLE: leafText(PL_KEY, 0, "toggle", 0); break;
        case CLOSE_ALL: sendLeaf(PL_CLOSE_PINS, 0); break;
        case MENU: trayMenu(); break;
        case HELP:
            report(L"在指针所在的屏幕拖动框选。回车或双击复制，P 贴图，S 保存，Esc 取消。\n\n"
                L"V 移动 · R 矩形 · A 箭头 · L 折线 · B 画笔 · T 文字 · M 马赛克。I 调整颜色和粗细，G 自定义颜色，Z/Y 撤销重做，H 收起工具条。\n\n"
                L"拖动贴图移动，拖边角或滚轮缩放。X 开启鼠标穿透，常驻菜单可取消全部穿透。按住 Shift 滚动调透明度。按 1 / 2 旋转，3 / 4 镜像。Esc 关闭当前贴图，贴图快捷键优先找回。\n\n"
                L"Alt 放大，C 取色。Shift + S 快存到图片文件夹的 Pinleaf 目录。截图回放和重启恢复默认关闭。");
            break;
        default:
            if (action >= FIRST_PAIR && action <= FIRST_PAIR + NO_KEYS) {
                configure(action - FIRST_PAIR);
                wchar_t value[2] = {(wchar_t)(L'0' + action - FIRST_PAIR), 0};
                if (*settings) WritePrivateProfileStringW(L"shortcuts", L"pair", value, settings);
                if (fallback) report(L"这组快捷键已被占用，请在菜单中查看当前可用的快捷键。");
            }
    }
}

static void attachTray() {
    if (!Shell_NotifyIconW(NIM_ADD, &icon)) {
        // If Explorer has no tray, expose a compact menu button in a closable tool window.
        if (!GetDlgItem(controller, MENU))
            CreateWindowExW(0, L"BUTTON", L"Pinleaf  ·  截图与贴图…", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON,
                6, 6, 208, 38, controller, (HMENU)(INT_PTR)MENU, instance, nullptr);
        ShowWindow(controller, SW_SHOWNOACTIVATE);
    } else ShowWindow(controller, SW_HIDE);
}
static LRESULT CALLBACK hostProc(HWND hwnd, UINT msg, WPARAM w, LPARAM l) {
    if (taskbar && msg == taskbar) { attachTray(); return 0; }
    switch (msg) {
        case TRAY:
            if (l == WM_RBUTTONUP || l == NIN_KEYSELECT) command(MENU);
            else if (l == WM_LBUTTONUP && !busy && !pending && !sendLeaf(PL_BUSY, 0)) {
                pending = SetTimer(controller, 1, 120, nullptr) != 0;
                if (!pending) command(CAPTURE);
            } else if (l == WM_MBUTTONUP) command(PASTE);
            return 0;
        case INVOKE: if (w == MENU || w == CAPTURE || w == PASTE) command((UINT)w); return 0;
        case WM_HOTKEY:
            if (w == PASTE && !busy && !pending && !sendLeaf(PL_BUSY, 0) && sendLeaf(PL_RECOVER, 0)) return 0;
            if (w == CAPTURE || w == PASTE || w == TOGGLE) command((UINT)w);
            return 0;
        case WM_COMMAND: if (LOWORD(w) == MENU) command(MENU); return 0;
        case WM_TIMER:
            if (w == 1) { KillTimer(hwnd, 1); pending = false; command(CAPTURE); }
            return 0;
        case WM_CLOSE: command(QUIT); return 0;
        case WM_DESTROY:
            unbind();
            Shell_NotifyIconW(NIM_DELETE, &icon);
            PostQuitMessage(0);
            return 0;
    }
    return DefWindowProcW(hwnd, msg, w, l);
}

int pl_run(int start, LeafCallback callback) {
    dispatchLeaf = callback;
    BOOL (WINAPI *dpi)(HANDLE) = nullptr;
    FARPROC address = GetProcAddress(GetModuleHandleW(L"user32"), "SetProcessDpiAwarenessContext");
    static_assert(sizeof dpi == sizeof address);
    memcpy(&dpi, &address, sizeof dpi);
    if (dpi) dpi((HANDLE)-4); else SetProcessDPIAware();
    HWND other = FindWindowW(hostClass, nullptr);
    if (other) {
        DWORD pid = 0;
        GetWindowThreadProcessId(other, &pid);
        AllowSetForegroundWindow(pid);
        PostMessageW(other, INVOKE, start ? start : MENU, 0);
        return 0;
    }
    HRESULT com = CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED);
    if (FAILED(com) && com != RPC_E_CHANGED_MODE) return 1;
    instance = GetModuleHandleW(nullptr);
    WNDCLASSW wc = {};
    wc.hInstance = instance;
    wc.hIcon = LoadIconW(instance, MAKEINTRESOURCEW(1));
    if (!wc.hIcon) wc.hIcon = LoadIconW(nullptr, IDI_APPLICATION);
    wc.hCursor = LoadCursorW(nullptr, IDC_ARROW);
    wc.lpfnWndProc = hostProc;
    wc.lpszClassName = hostClass;
    wc.hbrBackground = (HBRUSH)(COLOR_BTNFACE + 1);
    if (!RegisterClassW(&wc)) return 1;
    wc.lpfnWndProc = pinProc;
    wc.lpszClassName = pinClass;
    wc.hCursor = LoadCursorW(nullptr, IDC_HAND);
    wc.style = CS_DBLCLKS;
    wc.hbrBackground = nullptr;
    if (!RegisterClassW(&wc) || FAILED(D2D1CreateFactory(D2D1_FACTORY_TYPE_SINGLE_THREADED, &drawing))) return 1;
    controller = CreateWindowExW(WS_EX_TOOLWINDOW, hostClass, L"Pinleaf", WS_CAPTION | WS_SYSMENU,
        CW_USEDEFAULT, CW_USEDEFAULT, 236, 88, nullptr, nullptr, instance, nullptr);
    if (!controller) return 1;
    taskbar = RegisterWindowMessageW(L"TaskbarCreated");
    pngFormat = RegisterClipboardFormatW(L"PNG");
    initializeSettings();
    icon.cbSize = sizeof icon;
    icon.hWnd = controller;
    icon.uID = 1;
    icon.uFlags = NIF_ICON | NIF_MESSAGE | NIF_TIP;
    icon.uCallbackMessage = TRAY;
    icon.hIcon = wc.hIcon;
    wcscpy(icon.szTip, L"Pinleaf · 左键截图，中键贴图，右键菜单");
    attachTray();
    if (start || first || fallback) PostMessageW(controller, INVOKE, start ? start : MENU, 0);
    MSG msg;
    while (GetMessageW(&msg, nullptr, 0, 0) > 0) {
        TranslateMessage(&msg);
        DispatchMessageW(&msg);
    }
    drawing->Release();
    if (SUCCEEDED(com)) CoUninitialize();
    return 0;
}
