#pragma once
// UTF-8 paths supplied by the native host. All files are under Pinleaf's private directory
// except the explicit, non-overwriting quick-save destination.
#include <stdio.h>
#include <string.h>
#include <errno.h>
#ifdef _WIN32
static bool filePath(const char *value, wchar_t *out) {
    return MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, value, -1, out, MAX_PATH) > 0;
}
#else
#include <unistd.h>
#include <fcntl.h>
#endif

int pl_remove(const char *path) {
#ifdef _WIN32
    wchar_t name[MAX_PATH];
    return filePath(path, name) && (DeleteFileW(name) || GetLastError() == ERROR_FILE_NOT_FOUND);
#else
    return !unlink(path) || errno == ENOENT;
#endif
}

int pl_reserve(const char *path) {
#ifdef _WIN32
    wchar_t name[MAX_PATH];
    if (!filePath(path, name)) return 0;
    HANDLE h = CreateFileW(name, GENERIC_WRITE, 0, NULL, CREATE_NEW, FILE_ATTRIBUTE_NORMAL, NULL);
    if (h == INVALID_HANDLE_VALUE) return 0;
    CloseHandle(h);
#else
    int fd = open(path, O_CREAT | O_EXCL | O_WRONLY, 0600);
    if (fd < 0) return 0;
    close(fd);
#endif
    return 1;
}

int pl_commit(const char *stage, const char *path) {
#ifdef _WIN32
    wchar_t from[MAX_PATH], to[MAX_PATH];
    return filePath(stage, from) && filePath(path, to) &&
        MoveFileExW(from, to, MOVEFILE_REPLACE_EXISTING | MOVEFILE_WRITE_THROUGH);
#else
    return !rename(stage, path);
#endif
}

int pl_read(const char *path, char *buffer, int capacity) {
    if (capacity < 2) return 0;
#ifdef _WIN32
    wchar_t name[MAX_PATH];
    if (!filePath(path, name)) return 0;
    FILE *f = _wfopen(name, L"rb");
#else
    FILE *f = fopen(path, "rb");
#endif
    if (!f) return 0;
    int n = (int)fread(buffer, 1, capacity, f);
    int ok = n < capacity && !ferror(f);
    fclose(f);
    if (!ok) return 0;
    buffer[n] = 0;
    return 1;
}

int pl_store(const char *path, const char *text) {
    char stage[4096];
    int n = snprintf(stage, sizeof stage, "%s.new", path);
    if (n < 0 || (size_t)n >= sizeof stage) return 0;
    if (!pl_remove(stage) || !pl_reserve(stage)) return 0;
#ifdef _WIN32
    wchar_t name[MAX_PATH];
    FILE *f = filePath(stage, name) ? _wfopen(name, L"wb") : NULL;
#else
    FILE *f = fopen(stage, "wb");
#endif
    int ok = f && fputs(text, f) >= 0;
    if (f && fclose(f)) ok = 0;
    if (ok && pl_commit(stage, path)) return 1;
    pl_remove(stage);
    return 0;
}
