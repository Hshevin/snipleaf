#pragma once
#include "leaf.h"
#include <stddef.h>

// Synchronous on the system UI thread, including native file and input completions.
static LeafCallback dispatchLeaf;
#ifdef __cplusplus
static int sendLeaf(int kind, int id, int flags = 0, double x = 0, double y = 0,
                    double width = 0, double height = 0, int a = 0, int b = 0,
                    void *data = NULL, const char *text = NULL) {
    LeafEvent e = { kind, id, flags, x, y, width, height, a, b, data, text };
    return dispatchLeaf(&e);
}
#else
#define sendLeaf(...) dispatchLeaf(&(LeafEvent){ .kind = __VA_ARGS__ })
#endif

#include "files.h"
#include "menus.h"
