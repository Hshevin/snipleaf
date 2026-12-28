#pragma once

#ifdef __cplusplus
extern "C" {
#endif

// Window 0 is the ephemeral frozen screen. Positive IDs belong to independent pins.
// Coordinates are top-left logical units. Pointers are borrowed only for the callback.
enum {
    PL_CAPTURE = 1, PL_PASTE, PL_PAINT, PL_BUSY, PL_KEY, PL_SAVE,
    PL_SCROLL, PL_CLOSE, PL_PNG, PL_CLOSE_PINS, PL_BRAND
};
enum { PL_SHIFT = 1, PL_PRIMARY = 2, PL_ALT = 4 };
enum { PL_FROM_SCREEN = 0, PL_FROM_CLIPBOARD = 1, PL_ADJUST = 2 };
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
void pl_close(int id);
int pl_present(int id, int mode, double x, double y, double width, double height, double opacity);
int pl_copy(const void *rgba, int width, int height);
// Return 1 after writing the chosen file, 0 on cancel, -1 on failure.
int pl_choose(int id);
void pl_report(const char *message);
void pl_denied(const char *message);
void pl_completed(void);

#ifdef __cplusplus
}
#endif
