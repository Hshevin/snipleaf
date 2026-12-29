#pragma once

#ifdef __cplusplus
extern "C" {
#endif

// Window 0 is the ephemeral frozen screen. Positive IDs belong to independent pins.
// Coordinates are top-left logical units. Pointers are borrowed only for the callback.
enum {
    PL_CAPTURE = 1, PL_PASTE, PL_PAINT, PL_BUSY, PL_KEY, PL_SAVE,
    PL_SCROLL, PL_CLOSE, PL_PNG, PL_CLOSE_PINS, PL_BRAND,
    PL_POINTER, PL_QUERY, PL_STARTUP, PL_SHUTDOWN, PL_RECOVER, PL_CONTEXT, PL_READ,
    PL_HIT, PL_BEGIN_RESIZE, PL_RESIZE_DELTA, PL_END_RESIZE, PL_ABORT_RESIZE, PL_ALLOCATE
};
enum { PL_SHIFT = 1, PL_PRIMARY = 2, PL_ALT = 4 };
enum { PL_FROM_SCREEN = 0, PL_FROM_CLIPBOARD = 1, PL_ADJUST = 2, PL_REOPEN = 3 };
enum { PL_NORMAL = 0, PL_START_CAPTURE, PL_START_PASTE, PL_TEST };
typedef struct LeafEvent {
    int kind, id, flags;
    double x, y, width, height;
    // PASTE: top-down, tightly packed premultiplied BGRA pixels, a × b.
    // PAINT: platform context. PNG: encoded bytes and byte count in a.
    int a, b;
    void *data;
    const char *text;
} LeafEvent;

typedef int (*LeafCallback)(LeafEvent *event);
int pl_run(int start, LeafCallback callback);
// PL_HIT returns a cursor. PL_BEGIN_RESIZE carries local x/y, density in width,
// button/time in a/b. PL_RESIZE_DELTA uses total displacement in screen units.
enum { PL_GRAB, PL_EW, PL_NS, PL_NWSE, PL_NESW };
enum { PL_NO_RESIZE, PL_HOST_RESIZE, PL_SYSTEM_RESIZE };
void *pl_window(int id);
void pl_release_pointer(int id);
void pl_close(int id);
int pl_present(int id, int mode, double x, double y, double width, double height, double opacity);
int pl_copy(const void *rgba, int width, int height);
int pl_copy_text(const char *text);
// A PL_READ callback borrows the native board/owner in data, with the requested format in a.
// x is pixels per host coordinate, y is the native text scale in those coordinates.
enum { PL_AUTO, PL_AS_TEXT, PL_AS_HTML, PL_AS_FILES };
void pl_request_paste(int mode);
int pl_paste_active(void);
int pl_quick(void);
typedef struct LeafGeometry { double x, y, scale; } LeafGeometry;
int pl_geometry(int id, LeafGeometry *geometry);
void pl_invalidate(int id);
int pl_confirm(const char *message);
int pl_read(const char *path, char *buffer, int capacity);
int pl_store(const char *path, const char *text);
int pl_remove(const char *path);
int pl_reserve(const char *path);
int pl_commit(const char *stage, const char *path);
enum { PL_DISABLED = 1, PL_CHECKED = 2 };
// Return 1 after writing the chosen file, 0 on cancel, -1 on failure.
int pl_choose(int id);
void pl_report(const char *message);
void pl_denied(const char *message);
void pl_completed(void);

#ifdef __cplusplus
}
#endif
