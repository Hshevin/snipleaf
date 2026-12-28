#pragma once
#include "region.h"
#include <stddef.h>

static RegionCallback regionCallback;
#ifdef __cplusplus
static int emitRegion(int token, int kind, int flags = 0, double x = 0, double y = 0,
                      double width = 0, double height = 0, int a = 0, int b = 0,
                      double scale = 1, void *data = NULL, const char *text = NULL) {
    RegionEvent e = {token, kind, flags, x, y, width, height, a, b, scale, data, text};
    return regionCallback(&e);
}
static int regionKey(int token, int kind, const char *key, int flags = 0) {
    return emitRegion(token, kind, flags, 0, 0, 0, 0, 0, 0, 1, nullptr, key);
}
#else
#define emitRegion(...) regionCallback(&(RegionEvent){ .token = __VA_ARGS__ })
#endif
