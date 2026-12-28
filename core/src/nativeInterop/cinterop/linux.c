#include "events.h"
void pinleaf_region_begin(int token, int synthetic, RegionCallback callback) {
    (void)synthetic;
    regionCallback = callback;
    emitRegion(token, RG_UNAVAILABLE);
}
void pinleaf_region_end(int token) { (void)token; }
void pinleaf_region_invalidate(int token) { (void)token; }
void pinleaf_region_input(int token, double x, double y, double fontSize) { (void)token; (void)x; (void)y; (void)fontSize; }
void pinleaf_region_visible(int token, int visible) { (void)token; (void)visible; }
