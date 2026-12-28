// Occupy just one chord on the guest Xvfb server. Pinleaf must retry another complete pair.
#include <X11/Xlib.h>
#include <X11/keysym.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
int main(void) {
    const char *display = getenv("DISPLAY");
    if (!display || strcmp(display, ":93") || !getenv("PINLEAF_XVFB") || access("/host/pinleaf-isolated", F_OK)) return 2;
    Display *d = XOpenDisplay(display);
    if (!d) return 3;
    XGrabKey(d, XKeysymToKeycode(d, XK_A), ControlMask | Mod1Mask, DefaultRootWindow(d),
        False, GrabModeAsync, GrabModeAsync);
    XSync(d, False);
    pause();
    return 0;
}
