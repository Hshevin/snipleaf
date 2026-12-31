#pragma once

#ifdef __cplusplus
extern "C" {
#endif

// All calls are on the host's UI thread. Each event belongs to one session generation.
enum { RG_READY = 1, RG_PAINT, RG_DOWN, RG_MOVE, RG_UP, RG_KEY, RG_TEXT, RG_CANCEL_DRAG, RG_LEAVE,
       RG_CANCEL, RG_DENIED, RG_UNAVAILABLE, RG_FAIL, RG_BLUR, RG_MIDDLE };
enum { RG_SHIFT = 1, RG_PRIMARY = 2, RG_ALT = 4, RG_DOUBLE = 8, RG_SECONDARY = 16,
       RG_ENTERED = 32 /* TEXT was ended by Return */ };
// How a session begins. Quiet leaves the application that is in front where it is.
enum { RG_SYNTHETIC = 1, RG_QUIET = 2 };
enum { RG_CROSS = 0, RG_ARROW, RG_HAND, RG_GRAB, RG_IBEAM, RG_EW, RG_NS, RG_NWSE, RG_NESW };
typedef struct RegionEvent {
    int token, kind, flags;
    double x, y, width, height;
    // READY: origin + logical window bounds, a × b premultiplied BGRA bitmap and desktop scale.
    // A portal READY supplies the granted local path in text instead of pixel memory.
    // PAINT: borrowed native context in data, device pixel ratio in scale. KEY, TEXT, terminal errors: UTF-8 in text.
    int a, b;
    double scale;
    void *data;
    const char *text;
} RegionEvent;
typedef int (*RegionCallback)(RegionEvent *event);

void pinleaf_region_begin(int token, int mode, RegionCallback callback);
void pinleaf_region_end(int token);
void pinleaf_region_invalidate(int token);
void pinleaf_region_input(int token, double x, double y, double fontSize, const char *initial, double fieldWidth, const char *hint);
void pinleaf_region_visible(int token, int visible);
#ifdef PINLEAF_HIDDEN_TEST
void pinleaf_test_next_cgimage(void);
#endif

#ifdef __cplusplus
}
#endif
