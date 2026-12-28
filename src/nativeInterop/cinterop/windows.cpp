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
enum { CAPTURE = 1, PASTE, CLOSE_ALL, HELP, QUIT, MENU, FIRST_PAIR = 10 };
static HWND controller;
static HINSTANCE instance;
static ID2D1Factory *drawing;
static NOTIFYICONDATAW icon;
static UINT taskbar, pngFormat;
static bool busy, pending, quitting, first, fallback;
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
    bool retry;
};
static PinWindow *pins;
static int count;

static PinWindow *findPin(int id) {
    for (auto *p = pins; p; p = p->next) if (p->id == id) return p;
    return nullptr;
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
    int ok = sendLeaf(PL_PAINT, p->id, 0, 0, 0, r.right, r.bottom, 0, 0, p->target);
    return SUCCEEDED(p->target->EndDraw()) && ok;
}

static void pinCommand(int id, const char *command) {
    sendLeaf(PL_KEY, id, 0, 0, 0, 0, 0, 0, 0, nullptr, command);
}

static void pinMenu(HWND owner, int id) {
    HMENU menu = CreatePopupMenu();
    const wchar_t *labels[] = {L"复制原图\tCtrl+C", L"另存为 PNG…\tCtrl+S", L"放大\t+", L"缩小\t−",
        L"提高不透明度\t↑", L"降低不透明度\t↓", L"复原大小与透明度\t0", L"关闭贴图\tEsc"};
    const char *keys[] = {"copy", "save", "+", "-", "up", "down", "reset", "close"};
    for (int i = 0; i < 8; i++) {
        if (i == 2 || i == 7) AppendMenuW(menu, MF_SEPARATOR, 0, nullptr);
        AppendMenuW(menu, MF_STRING, i + 1, labels[i]);
    }
    POINT point = {};
    GetCursorPos(&point);
    SetForegroundWindow(owner);
    UINT action = TrackPopupMenu(menu, TPM_RIGHTBUTTON | TPM_RETURNCMD, point.x, point.y, 0, owner, nullptr);
    DestroyMenu(menu);
    if (action && action <= 8) pinCommand(id, keys[action - 1]);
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
        case WM_LBUTTONDOWN:
            SetForegroundWindow(hwnd);
            SendMessageW(hwnd, WM_NCLBUTTONDOWN, HTCAPTION, GetMessagePos());
            return 0;
        case WM_LBUTTONDBLCLK: pinCommand(id, "reset"); return 0;
        case WM_RBUTTONUP: pinMenu(hwnd, id); return 0;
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
        case WM_KEYDOWN:
            switch (w) {
                case 'W': case VK_ESCAPE: pinCommand(id, "close"); return 0;
                case 'C': pinCommand(id, "copy"); return 0;
                case 'S': pinCommand(id, "save"); return 0;
                case '0': case VK_NUMPAD0: pinCommand(id, "reset"); return 0;
                case VK_ADD: case VK_OEM_PLUS: pinCommand(id, "+"); return 0;
                case VK_SUBTRACT: case VK_OEM_MINUS: pinCommand(id, "-"); return 0;
                case VK_UP: pinCommand(id, "up"); return 0;
                case VK_DOWN: pinCommand(id, "down"); return 0;
            }
            break;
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
    RECT work = workArea(pin ? pin->window : nullptr, mode == PL_FROM_SCREEN ? &origin : nullptr);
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
        HWND hwnd = CreateWindowExW(WS_EX_TOPMOST | WS_EX_TOOLWINDOW | WS_EX_LAYERED, pinClass, title, WS_POPUP,
            left, top, w, h, nullptr, nullptr, instance, pin);
        if (!hwnd) { free(pin); return 0; }
        pin->next = pins;
        pins = pin;
        count++;
    }
    SetLayeredWindowAttributes(pin->window, 0, (BYTE)lround(opacity * 255), LWA_ALPHA);
    SetWindowPos(pin->window, HWND_TOPMOST, left, top, w, h, SWP_SHOWWINDOW | (mode == PL_ADJUST ? SWP_NOACTIVATE : 0));
    if (mode != PL_ADJUST) { SetForegroundWindow(pin->window); SetFocus(pin->window); }
    InvalidateRect(pin->window, nullptr, FALSE);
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

static void paste() {
    if (!openBoard()) { pl_report("剪贴板正忙，请稍后重试。"); return; }
    RECT r = workArea();
    int w = r.right - r.left, h = r.bottom - r.top, ok = 0;
    UINT formats[] = {pngFormat, RegisterClipboardFormatW(L"image/png")};
    for (UINT format : formats) {
        if (!format || !IsClipboardFormatAvailable(format)) continue;
        HGLOBAL item = (HGLOBAL)GetClipboardData(format);
        SIZE_T n = item ? GlobalSize(item) : 0;
        void *raw = n && n <= 134217728 ? GlobalLock(item) : nullptr;
        if (!raw) continue;
        ok = sendLeaf(PL_PNG, 0, 0, 1, 0, w, h, (int)n, 0, raw);
        GlobalUnlock(item);
        if (ok) break;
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

static int writePng(int id, const wchar_t *path) {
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
            MoveFileExW(stage, path, MOVEFILE_REPLACE_EXISTING | MOVEFILE_WRITE_THROUGH)) status = 1;
        if (status < 0) DeleteFileW(stage);
        free(name);
        break;
    }
    free(stage);
    return status;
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
static int profile = NO_KEYS;

static void unbind() {
    UnregisterHotKey(controller, CAPTURE);
    UnregisterHotKey(controller, PASTE);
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
        L"快捷键冲突，已临时改键") : L"Pinleaf   ·   拖动框选，回车复制");
    AppendMenuW(menu, MF_SEPARATOR, 0, nullptr);
    wchar_t label[96];
    swprintf(label, 96, L"区域截图\t%ls", pairs[profile][0]);
    AppendMenuW(menu, MF_STRING, CAPTURE, label);
    swprintf(label, 96, L"从剪贴板贴图\t%ls", pairs[profile][1]);
    AppendMenuW(menu, MF_STRING, PASTE, label);
    AppendMenuW(menu, count ? MF_STRING : MF_GRAYED, CLOSE_ALL, L"关闭所有贴图");
    AppendMenuW(menu, MF_SEPARATOR, 0, nullptr);
    AppendMenuW(sub, MF_GRAYED, 0, L"截图    /    剪贴板贴图");
    for (int pair = 0; pair <= NO_KEYS; pair++) {
        swprintf(label, 96, L"%ls    /    %ls", pairs[pair][0], pairs[pair][1]);
        AppendMenuW(sub, MF_STRING | (pair == profile ? MF_CHECKED : 0), FIRST_PAIR + pair,
            pair == NO_KEYS ? L"仅使用菜单" : label);
    }
    AppendMenuW(menu, MF_POPUP, (UINT_PTR)sub, L"快捷键");
    AppendMenuW(menu, MF_STRING, HELP, L"使用说明…");
    AppendMenuW(menu, MF_SEPARATOR, 0, nullptr);
    AppendMenuW(menu, MF_STRING, QUIT, L"退出 Pinleaf");
    POINT point = {};
    GetCursorPos(&point);
    SetForegroundWindow(controller);
    UINT action = TrackPopupMenu(menu, TPM_RIGHTBUTTON | TPM_RETURNCMD, point.x, point.y, 0, controller, nullptr);
    DestroyMenu(menu);
    PostMessageW(controller, WM_NULL, 0, 0);
    if (action == CAPTURE) {
        pending = SetTimer(controller, 1, 120, nullptr) != 0;
        if (!pending) command(CAPTURE);
    } else if (action) command(action);
}

static void command(UINT action) {
    if (busy || quitting) return;
    if (action == QUIT) {
        quitting = true;
        sendLeaf(PL_CLOSE, 0);
        sendLeaf(PL_CLOSE_PINS, 0);
        DestroyWindow(controller);
        return;
    }
    if (pending || sendLeaf(PL_BUSY, 0)) return;
    switch (action) {
        case CAPTURE: sendLeaf(PL_CAPTURE, 0); break;
        case PASTE: paste(); break;
        case CLOSE_ALL: sendLeaf(PL_CLOSE_PINS, 0); break;
        case MENU: trayMenu(); break;
        case HELP:
            report(L"在指针所在的屏幕拖动框选。回车或双击复制，P 贴图，S 保存，Esc 取消。\n\n"
                L"V 移动 · R 矩形 · A 箭头 · B 画笔 · T 文字 · M 马赛克。I 调整颜色和粗细，Z/Y 撤销重做，H 收起工具条。\n\n"
                L"拖动贴图移动，滚轮缩放，Shift 加滚轮调透明度。右键查看更多操作，Esc 关闭当前贴图。");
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
            if (l == WM_RBUTTONUP || l == WM_LBUTTONUP || l == NIN_KEYSELECT) command(MENU);
            return 0;
        case INVOKE: if (w == MENU || w == CAPTURE || w == PASTE) command((UINT)w); return 0;
        case WM_HOTKEY: if (w == CAPTURE || w == PASTE) command((UINT)w); return 0;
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
    wcscpy(icon.szTip, L"Pinleaf · 区域截图与贴图");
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
