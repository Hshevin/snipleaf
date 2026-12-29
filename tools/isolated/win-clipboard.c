// Private Wine guest only. An independent Win32 consumer must see both PNG and DIB.
#define UNICODE
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
static WCHAR marker[32];
void mainCRTStartup(void) {
    if (!GetEnvironmentVariableW(L"PINLEAF_XVFB", marker, 32) ||
        GetFileAttributesW(L"Z:\\host\\pinleaf-isolated") == INVALID_FILE_ATTRIBUTES) ExitProcess(20);
    if (GetEnvironmentVariableW(L"PINLEAF_CARD_TEST", marker, 32)) {
        // Independent producer for the two formats that don't always round-trip via X11.
        static const char html[] = "Version:1.0\r\nStartHTML:0000000105\r\nEndHTML:0000000183\r\n"
            "StartFragment:0000000137\r\nEndFragment:0000000151\r\n"
            "<html><body><!--StartFragment--><b>Pinleaf</b><!--EndFragment--></body></html>";
        _Static_assert(sizeof html == 184, "Wrong CF_HTML offsets");
        static const WCHAR paths[] = L"C:\\Synthetic\\a b.png\0C:\\Synthetic\\不存在.txt\0";
        BOOL files = marker[0] == L'f';
        UINT format = files ? CF_HDROP : RegisterClipboardFormatW(L"HTML Format");
        HWND owner = CreateWindowExW(0, L"STATIC", L"", WS_POPUP, 0, 0, 0, 0, NULL, NULL, GetModuleHandleW(NULL), NULL);
        if (!format || !owner || !OpenClipboard(owner)) ExitProcess(41);
        SIZE_T n = files ? 20 + sizeof paths : sizeof html;
        HGLOBAL blob = GlobalAlloc(GMEM_MOVEABLE | GMEM_ZEROINIT, n);
        volatile BYTE *bytes = blob ? GlobalLock(blob) : NULL;
        if (!bytes) ExitProcess(42);
        if (files) {
            bytes[0] = 20;
            bytes[16] = 1;
            for (SIZE_T i = 0; i < sizeof paths; i++) bytes[20+i] = ((const BYTE *)paths)[i];
        } else for (SIZE_T i = 0; i < sizeof html; i++) bytes[i] = html[i];
        GlobalUnlock(blob);
        if (!EmptyClipboard() || !SetClipboardData(format, blob)) ExitProcess(43);
        CloseClipboard();
        DestroyWindow(owner);
        ExitProcess(0);
    }
    if (!OpenClipboard(NULL)) ExitProcess(21);
    if (GetEnvironmentVariableW(L"PINLEAF_COLOR_TEST", marker, 32)) {
        HANDLE clip = GetClipboardData(CF_UNICODETEXT);
        if (!clip) ExitProcess(30);
        const WCHAR *wide = GlobalLock(clip);
        char color[64];
        int count = WideCharToMultiByte(CP_UTF8, 0, wide, -1, color, sizeof color, NULL, NULL);
        if (!count) ExitProcess(31);
        HANDLE dst = CreateFileW(L"Z:\\host\\evidence\\win-color.txt", GENERIC_WRITE, 0,
            NULL, CREATE_ALWAYS, FILE_ATTRIBUTE_NORMAL, NULL);
        DWORD bytes = 0;
        BOOL ok = WriteFile(dst, color, count - 1, &bytes, NULL);
        CloseHandle(dst);
        GlobalUnlock(clip);
        CloseClipboard();
        ExitProcess(ok && bytes == (DWORD)count - 1 ? 0 : 32);
    }
    if (!IsClipboardFormatAvailable(CF_DIB)) ExitProcess(22);
    HANDLE h = GetClipboardData(RegisterClipboardFormatW(L"PNG"));
    if (!h) ExitProcess(23);
    const BYTE *data = GlobalLock(h);
    DWORD total = (DWORD)GlobalSize(h);
    if (!data || total < 24 || data[0] != 137 || data[1] != 'P' || data[2] != 'N' || data[3] != 'G') ExitProcess(24);
    HANDLE file = CreateFileW(L"Z:\\host\\evidence\\win-last.png", GENERIC_WRITE, 0, NULL, CREATE_ALWAYS,
        FILE_ATTRIBUTE_NORMAL, NULL);
    DWORD written = 0;
    BOOL result = WriteFile(file, data, total, &written, NULL);
    CloseHandle(file);
    GlobalUnlock(h);
    CloseClipboard();
    ExitProcess(result && written == total ? 0 : 25);
}
