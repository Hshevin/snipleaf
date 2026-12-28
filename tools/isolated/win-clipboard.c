// Private Wine guest only. An independent Win32 consumer must see both PNG and DIB.
#define UNICODE
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
static WCHAR marker[32];
void mainCRTStartup(void) {
    if (!GetEnvironmentVariableW(L"PINLEAF_XVFB", marker, 32) ||
        GetFileAttributesW(L"Z:\\host\\pinleaf-isolated") == INVALID_FILE_ATTRIBUTES) ExitProcess(20);
    if (!OpenClipboard(NULL)) ExitProcess(21);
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
