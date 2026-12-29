#include "events.h"
#include <gtk/gtk.h>
#include <gdk/gdkx.h>
#include <glib/gstdio.h>
#include <X11/keysym.h>
#include <math.h>
#include <string.h>

#define APP_ID "io.github.hshevin.pinleaf"
static GtkStatusIcon *tray;
static GtkWidget *launcher, *capture_button, *paste_button;
static GHashTable *pins;
static GdkPixbuf *icon;
static gboolean wayland, busy, first, fallback, pending, quitting;
static int profile;
static KeyCode hide_key;
static gchar *config_path;
static guint reveal_timer;

static gboolean available(void) { return !busy && !pending && !quitting && !sendLeaf(PL_BUSY, 0); }

static GdkMonitor *pointer_monitor(void) {
    GdkDisplay *display = gdk_display_get_default();
    GdkSeat *seat = gdk_display_get_default_seat(display);
    GdkDevice *pointer = seat ? gdk_seat_get_pointer(seat) : NULL;
    int x = 0, y = 0;
    if (pointer) gdk_device_get_position(pointer, NULL, &x, &y);
    GdkMonitor *monitor = gdk_display_get_monitor_at_point(display, x, y);
    return monitor ? monitor : gdk_display_get_monitor(display, 0);
}

void pl_report(const char *message) {
    if (quitting) return;
    gboolean old = busy;
    busy = TRUE;
    GtkWidget *dialog = gtk_message_dialog_new(NULL, GTK_DIALOG_MODAL, GTK_MESSAGE_INFO, GTK_BUTTONS_OK, "%s", message);
    gtk_window_set_title(GTK_WINDOW(dialog), "Pinleaf");
    gtk_window_set_keep_above(GTK_WINDOW(dialog), TRUE);
    gtk_dialog_run(GTK_DIALOG(dialog));
    gtk_widget_destroy(dialog);
    busy = old;
}
void pl_denied(const char *message) { pl_report(message); }

int pl_confirm(const char *message) {
    if (busy || quitting) return 0;
    busy = TRUE;
    GtkWidget *dialog = gtk_message_dialog_new(NULL, GTK_DIALOG_MODAL, GTK_MESSAGE_QUESTION, GTK_BUTTONS_NONE, "%s", message);
    gtk_dialog_add_buttons(GTK_DIALOG(dialog), "取消", GTK_RESPONSE_CANCEL, "确认", GTK_RESPONSE_ACCEPT, NULL);
    gtk_dialog_set_default_response(GTK_DIALOG(dialog), GTK_RESPONSE_CANCEL);
    gtk_window_set_title(GTK_WINDOW(dialog), "Pinleaf");
    gtk_window_set_keep_above(GTK_WINDOW(dialog), TRUE);
    int accepted = gtk_dialog_run(GTK_DIALOG(dialog)) == GTK_RESPONSE_ACCEPT;
    gtk_widget_destroy(dialog);
    busy = FALSE;
    return accepted;
}
int pl_geometry(int id, LeafGeometry *frame) {
    GtkWidget *pin = g_hash_table_lookup(pins, GINT_TO_POINTER(id));
    if (!pin) return 0;
    int x = 0, y = 0;
    gtk_window_get_position(GTK_WINDOW(pin), &x, &y);
    *frame = (LeafGeometry){x, y, gtk_widget_get_scale_factor(pin)};
    return 1;
}
void pl_invalidate(int id) {
    GtkWidget *pin = g_hash_table_lookup(pins, GINT_TO_POINTER(id));
    if (pin) gtk_widget_queue_draw(pin);
}

static gboolean pin_draw(GtkWidget *widget, cairo_t *cr, gpointer data) {
    sendLeaf(PL_PAINT, GPOINTER_TO_INT(data), .width = gtk_widget_get_allocated_width(widget),
        .height = gtk_widget_get_allocated_height(widget), .data = cr);
    return TRUE;
}
static gboolean pin_delete(GtkWidget *widget, GdkEvent *event, gpointer data) {
    (void)widget; (void)event;
    sendLeaf(PL_CLOSE, GPOINTER_TO_INT(data));
    return TRUE;
}
static void pin_inspect(GtkWidget *widget, int id, double x, double y) {
    sendLeaf(PL_POINTER, id, PL_ALT, x, y, gtk_widget_get_allocated_width(widget),
        gtk_widget_get_allocated_height(widget));
}
typedef struct { guint32 time; double x, y; gboolean resizing; int cursor; } PinPress;

void *pl_window(int id) { return g_hash_table_lookup(pins, GINT_TO_POINTER(id)); }
static gboolean end_resize(GtkWidget *widget, int id, gboolean cancel) {
    PinPress *press = g_object_get_data(G_OBJECT(widget), "pin-press");
    if (!press || !press->resizing) return FALSE;
    press->resizing = FALSE;
    if (gtk_widget_has_grab(widget)) gtk_grab_remove(widget);
    sendLeaf(cancel ? PL_ABORT_RESIZE : PL_END_RESIZE, id);
    return TRUE;
}
void pl_release_pointer(int id) {
    GtkWidget *widget = pl_window(id);
    if (widget) end_resize(widget, id, TRUE);
}
static gboolean pin_release(GtkWidget *widget, GdkEventButton *e, gpointer data) {
    PinPress *press = g_object_get_data(G_OBJECT(widget), "pin-press");
    if (e->button != 1 || !press->resizing) return FALSE;
    sendLeaf(PL_RESIZE_DELTA, GPOINTER_TO_INT(data), 0, e->x_root - press->x, e->y_root - press->y);
    return end_resize(widget, GPOINTER_TO_INT(data), FALSE);
}
static gboolean pin_lost(GtkWidget *widget, GdkEvent *e, gpointer data) {
    (void)e;
    end_resize(widget, GPOINTER_TO_INT(data), TRUE);
    g_object_set_data(G_OBJECT(widget), "x-held", NULL);
    sendLeaf(PL_POINTER, GPOINTER_TO_INT(data));
    return FALSE;
}
static void pin_size(GtkWidget *widget, GtkAllocation *area, gpointer data) {
    (void)area;
    sendLeaf(PL_ALLOCATE, GPOINTER_TO_INT(data), .data = widget);
}
static gboolean pin_motion(GtkWidget *widget, GdkEventMotion *e, gpointer data) {
    PinPress *press = g_object_get_data(G_OBJECT(widget), "pin-press");
    if (press->resizing) {
        sendLeaf(PL_RESIZE_DELTA, GPOINTER_TO_INT(data), 0, e->x_root - press->x, e->y_root - press->y);
        return TRUE;
    }
    int cursor = sendLeaf(PL_HIT, GPOINTER_TO_INT(data), 0, e->x, e->y, 1);
    if (press->cursor != cursor) {
        const char *name = cursor == PL_EW ? "ew-resize" : cursor == PL_NS ? "ns-resize" :
            cursor == PL_NWSE ? "nwse-resize" : cursor == PL_NESW ? "nesw-resize" : "grab";
        GdkCursor *shape = gdk_cursor_new_from_name(gtk_widget_get_display(widget), name);
        gdk_window_set_cursor(gtk_widget_get_window(widget), shape);
        if (shape) g_object_unref(shape);
        press->cursor = cursor;
    }
    if (e->state & GDK_MOD1_MASK) pin_inspect(widget, GPOINTER_TO_INT(data), e->x, e->y);
    return FALSE;
}
static gboolean pin_leave(GtkWidget *widget, GdkEvent *e, gpointer data) {
    (void)widget; (void)e;
    sendLeaf(PL_POINTER, GPOINTER_TO_INT(data));
    return FALSE;
}
static gboolean pin_key(GtkWidget *widget, GdkEventKey *e, gpointer data) {
    const int id = GPOINTER_TO_INT(data);
    if (e->keyval == GDK_KEY_Alt_L || e->keyval == GDK_KEY_Alt_R) {
        if (e->type == GDK_KEY_RELEASE) sendLeaf(PL_POINTER, id);
        else {
            GdkSeat *seat = gdk_display_get_default_seat(gtk_widget_get_display(widget));
            GdkDevice *device = seat ? gdk_seat_get_pointer(seat) : NULL;
            if (device) {
                // The return value describes a window, not whether the position outputs are valid.
                double x = -1, y = -1;
                gdk_window_get_device_position_double(gtk_widget_get_window(widget), device, &x, &y, NULL);
                if (x >= 0 && y >= 0 && x < gtk_widget_get_allocated_width(widget) &&
                    y < gtk_widget_get_allocated_height(widget)) pin_inspect(widget, id, x, y);
            }
        }
        return TRUE;
    }
    if (e->type == GDK_KEY_RELEASE) {
        if (gdk_keyval_to_lower(e->keyval) == GDK_KEY_x)
            g_object_set_data(G_OBJECT(widget), "x-held", NULL);
        return FALSE;
    }
    int mods = (e->state & GDK_SHIFT_MASK ? PL_SHIFT : 0) | (e->state & GDK_CONTROL_MASK ? PL_PRIMARY : 0)
        | (e->state & GDK_MOD1_MASK ? PL_ALT : 0);
    const char *key = NULL;
    switch (gdk_keyval_to_lower(e->keyval)) {
        case GDK_KEY_Escape:
            if (end_resize(widget, id, TRUE)) return TRUE;
            key = "escape"; break;
        case GDK_KEY_x:
            if (g_object_get_data(G_OBJECT(widget), "x-held")) return TRUE;
            g_object_set_data(G_OBJECT(widget), "x-held", GINT_TO_POINTER(1));
            key = "x"; break;
        case GDK_KEY_w: key = "close"; break;
        case GDK_KEY_c: key = "c"; break;
        case GDK_KEY_1: case GDK_KEY_KP_1: key = "1"; break;
        case GDK_KEY_2: case GDK_KEY_KP_2: key = "2"; break;
        case GDK_KEY_3: case GDK_KEY_KP_3: key = "3"; break;
        case GDK_KEY_4: case GDK_KEY_KP_4: key = "4"; break;
        case GDK_KEY_Shift_L: case GDK_KEY_Shift_R: key = "shift"; break;
        case GDK_KEY_s: key = "save"; break;
        case GDK_KEY_0: case GDK_KEY_KP_0: key = "reset"; break;
        case GDK_KEY_plus: case GDK_KEY_equal: case GDK_KEY_KP_Add: key = "+"; break;
        case GDK_KEY_minus: case GDK_KEY_KP_Subtract: key = "-"; break;
        case GDK_KEY_Up: key = "up"; break;
        case GDK_KEY_Down: key = "down"; break;
        default: return FALSE;
    }
    leafText(PL_KEY, id, key, mods);
    return TRUE;
}
static gboolean pin_scroll(GtkWidget *widget, GdkEventScroll *e, gpointer data) {
    double delta = 0;
    if (e->direction == GDK_SCROLL_UP) delta = 1;
    else if (e->direction == GDK_SCROLL_DOWN) delta = -1;
    else if (e->direction == GDK_SCROLL_SMOOTH) delta = -e->delta_y;
    if (delta) sendLeaf(PL_SCROLL, GPOINTER_TO_INT(data),
        e->state & (GDK_SHIFT_MASK | GDK_CONTROL_MASK | GDK_MOD1_MASK) ? PL_SHIFT : 0,
        e->x / MAX(1, gtk_widget_get_allocated_width(widget)),
        e->y / MAX(1, gtk_widget_get_allocated_height(widget)), .a = (int)lround(delta * 120));
    return TRUE;
}

static void destroy_menu(GtkMenuShell *menu, gpointer unused) {
    (void)unused;
    gtk_widget_destroy(GTK_WIDGET(menu));
}
static GtkWidget *item(GtkWidget *menu, const char *label, GCallback callback, gpointer data) {
    GtkWidget *child = label ? gtk_menu_item_new_with_label(label) : gtk_separator_menu_item_new();
    gtk_menu_shell_append(GTK_MENU_SHELL(menu), child);
    if (callback) g_signal_connect(child, "activate", callback, data);
    return child;
}
static void pin_action(GtkMenuItem *action, gpointer data) {
    const char *key = g_object_get_data(G_OBJECT(action), "action");
    sendLeaf(PL_KEY, GPOINTER_TO_INT(data), .text = key);
}
static void append_choices(GtkWidget *menu, const LeafChoice *choices, int id) {
    for (const LeafChoice *e = choices; e->label; ++e) {
        if (!leafVisible(id, e)) continue;
        if (!*e->label) { item(menu, NULL, NULL, NULL); continue; }
        const char *label = leafTitle(e);
        if (e->children) {
            GtkWidget *sub = gtk_menu_new();
            append_choices(sub, e->children, id);
            gtk_menu_item_set_submenu(GTK_MENU_ITEM(item(menu, label, NULL, NULL)), sub);
            continue;
        }
        int state = leafFlags(id, e);
        const char *shortcut = !id && hide_key && !strcmp(e->key, "toggle") ?
            (profile == 3 ? "    Shift+F3" : profile ? "    Ctrl+Shift+H" : "    Ctrl+Alt+H") : "";
        char *title = g_strconcat(state & PL_CHECKED ? "✓  " : "", label, shortcut, NULL);
        GtkWidget *it = item(menu, title, G_CALLBACK(pin_action), GINT_TO_POINTER(id));
        gtk_widget_set_sensitive(it, !(state & PL_DISABLED));
        g_object_set_data(G_OBJECT(it), "action", (gpointer)e->key);
        g_free(title);
    }
}
static gboolean pin_press(GtkWidget *widget, GdkEventButton *event, gpointer data) {
    if (event->type != GDK_BUTTON_PRESS) return TRUE;
    if (event->button == 1) {
        // Detect the second press before starting another window-manager drag. During a move
        // the manager can ignore our request to keep the pin centred as it changes size.
        PinPress *last = g_object_get_data(G_OBJECT(widget), "pin-press");
        guint time = 250, distance = 5;
        g_object_get(gtk_widget_get_settings(widget), "gtk-double-click-time", &time,
            "gtk-double-click-distance", &distance, NULL);
        if (last->time && event->time - last->time <= time &&
            fabs(event->x_root - last->x) <= distance && fabs(event->y_root - last->y) <= distance) {
            last->time = 0;
            leafText(PL_KEY, GPOINTER_TO_INT(data), event->state & GDK_SHIFT_MASK ? "thumbnail" : "close", 0);
        } else {
            last->time = event->time;
            last->x = event->x_root;
            last->y = event->y_root;
            gtk_window_present_with_time(GTK_WINDOW(widget), event->time);
            int mode = sendLeaf(PL_BEGIN_RESIZE, GPOINTER_TO_INT(data), 0, event->x, event->y,
                1, 0, event->button, (int)event->time);
            if (mode != PL_NO_RESIZE) {
                last->time = 0;
                if (mode == PL_HOST_RESIZE) {
                    last->resizing = TRUE;
                    gtk_grab_add(widget);
                }
                return TRUE;
            }
            gtk_window_begin_move_drag(GTK_WINDOW(widget), 1, event->x_root, event->y_root, event->time);
        }
    } else if (event->button == 2 && event->type == GDK_BUTTON_PRESS) {
        leafText(PL_KEY, GPOINTER_TO_INT(data), "reset", 0);
    } else if (event->button == 3 && event->type == GDK_BUTTON_PRESS) {
        if (end_resize(widget, GPOINTER_TO_INT(data), TRUE)) return TRUE;
        GtkWidget *menu = gtk_menu_new();
        sendLeaf(PL_CONTEXT, GPOINTER_TO_INT(data), 0, event->x, event->y, gtk_widget_get_allocated_width(widget),
            gtk_widget_get_allocated_height(widget));
        append_choices(menu, pinChoices, GPOINTER_TO_INT(data));
        g_signal_connect(menu, "selection-done", G_CALLBACK(destroy_menu), NULL);
        gtk_widget_show_all(menu);
        gtk_menu_popup_at_pointer(GTK_MENU(menu), (GdkEvent *)event);
    }
    return TRUE;
}

int pl_present(int id, int mode, double x, double y, double width, double height, double opacity) {
    gpointer key = GINT_TO_POINTER(id);
    GtkWidget *window = g_hash_table_lookup(pins, key);
    int w = MAX(1, (int)lround(width)), h = MAX(1, (int)lround(height));
    int left = (int)lround(x), top = (int)lround(y);
    GdkRectangle work;
    GdkDisplay *display = gdk_display_get_default();
    GdkMonitor *monitor = window ? gdk_display_get_monitor_at_window(display, gtk_widget_get_window(window)) :
        mode == PL_FROM_SCREEN || mode == PL_REOPEN ? gdk_display_get_monitor_at_point(display, left, top) : pointer_monitor();
    if (!monitor) return 0;
    gdk_monitor_get_workarea(monitor, &work);
    if (mode == PL_ADJUST) {
        if (!window) return 0;
        gtk_window_get_position(GTK_WINDOW(window), &left, &top);
        left += lround((gtk_widget_get_allocated_width(window) - width) * x);
        top += lround((gtk_widget_get_allocated_height(window) - height) * y);
    } else if (mode == PL_FROM_CLIPBOARD) {
        int offset = (g_hash_table_size(pins) % 7) * 18;
        left = work.x + (work.width - w) / 2 + offset;
        top = work.y + (work.height - h) / 2 + offset;
    }
    if (mode == PL_FROM_SCREEN) {
        // An enlarged tiny selection at the far edge must remain reachable on the source monitor.
        if (w <= work.width) left = CLAMP(left, work.x, work.x + work.width - w);
        if (h <= work.height) top = CLAMP(top, work.y, work.y + work.height - h);
    } else {
        int margin = MIN(32, MIN(w, h));
        left = CLAMP(left, work.x - w + margin, work.x + work.width - margin);
        top = CLAMP(top, work.y - h + margin, work.y + work.height - margin);
    }
    if (!window) {
        window = gtk_window_new(GTK_WINDOW_TOPLEVEL);
        GtkWindow *pin = GTK_WINDOW(window);
        char *title = g_strdup_printf("Pinleaf · 贴图 %d", id);
        gtk_window_set_title(pin, title);
        g_free(title);
        gtk_window_set_decorated(pin, FALSE);
        gtk_window_set_keep_above(pin, TRUE);
        gtk_window_set_skip_taskbar_hint(pin, !wayland);
        gtk_window_set_skip_pager_hint(pin, TRUE);
        gtk_window_set_default_size(pin, w, h);
        g_object_set_data_full(G_OBJECT(window), "pin-press", g_new0(PinPress, 1), g_free);
        gtk_widget_set_size_request(window, 24, 24);
        gtk_widget_add_events(window, GDK_BUTTON_PRESS_MASK | GDK_BUTTON_RELEASE_MASK | GDK_SCROLL_MASK | GDK_SMOOTH_SCROLL_MASK |
            GDK_POINTER_MOTION_MASK | GDK_LEAVE_NOTIFY_MASK | GDK_FOCUS_CHANGE_MASK);
        g_signal_connect(window, "motion-notify-event", G_CALLBACK(pin_motion), key);
        g_signal_connect(window, "leave-notify-event", G_CALLBACK(pin_leave), key);
        g_signal_connect(window, "focus-out-event", G_CALLBACK(pin_lost), key);
        g_signal_connect(window, "grab-broken-event", G_CALLBACK(pin_lost), key);
        g_signal_connect(window, "button-release-event", G_CALLBACK(pin_release), key);
        g_signal_connect(window, "size-allocate", G_CALLBACK(pin_size), key);
        g_signal_connect(window, "key-release-event", G_CALLBACK(pin_key), key);
        g_signal_connect(window, "draw", G_CALLBACK(pin_draw), key);
        g_signal_connect(window, "delete-event", G_CALLBACK(pin_delete), key);
        g_signal_connect(window, "button-press-event", G_CALLBACK(pin_press), key);
        g_signal_connect(window, "key-press-event", G_CALLBACK(pin_key), key);
        g_signal_connect(window, "scroll-event", G_CALLBACK(pin_scroll), key);
        g_hash_table_insert(pins, key, window);
    }
    if (!wayland) gtk_window_move(GTK_WINDOW(window), left, top);
    gtk_window_resize(GTK_WINDOW(window), w, h);
    gtk_widget_set_opacity(window, opacity);
    gtk_widget_queue_draw(window);
    if (mode != PL_ADJUST) {
        gtk_widget_show_all(window);
        gtk_window_present(GTK_WINDOW(window));
        GdkCursor *cursor = gdk_cursor_new_from_name(gdk_display_get_default(), "grab");
        gdk_window_set_cursor(gtk_widget_get_window(window), cursor);
        if (cursor) g_object_unref(cursor);
    }
    return 1;
}

void pl_close(int id) {
    gpointer key = GINT_TO_POINTER(id);
    GtkWidget *window = g_hash_table_lookup(pins, key);
    if (!window) return;
    g_hash_table_remove(pins, key);
    gtk_widget_destroy(window);
}

int pl_copy_text(const char *text) {
    GtkClipboard *clipboard = gtk_clipboard_get(GDK_SELECTION_CLIPBOARD);
    if (!clipboard) return 0;
    gtk_clipboard_set_text(clipboard, text, -1);
    gtk_clipboard_set_can_store(clipboard, NULL, 0);
    return 1;
}

int pl_copy(const void *rgba, int width, int height) {
    GdkPixbuf *image = gdk_pixbuf_new(GDK_COLORSPACE_RGB, TRUE, 8, width, height);
    if (!image) return 0;
    guchar *dst = gdk_pixbuf_get_pixels(image);
    int stride = gdk_pixbuf_get_rowstride(image);
    for (int y = 0; y < height; y++)
        memcpy(dst + y * stride, (const guchar *)rgba + y * width * 4, width * 4);
    GtkClipboard *board = gtk_clipboard_get(GDK_SELECTION_CLIPBOARD);
    gtk_clipboard_set_image(board, image);
    g_object_unref(image);
    return 1;
}

static gboolean focused(void);

int pl_paste_active(void) { return !quitting && (GDK_IS_X11_DISPLAY(gdk_display_get_default()) || focused()); }

static void selection_changed(GtkClipboard *board, GdkEventOwnerChange *event, gpointer data) {
    (void)board; (void)event;
    *(gboolean *)data = TRUE;
}

static void paste_content(int mode) {
    GdkMonitor *monitor = pointer_monitor();
    if (!monitor || !pl_paste_active()) return;
    GdkRectangle area;
    gdk_monitor_get_workarea(monitor, &area);
    int scale = gdk_monitor_get_scale_factor(monitor);
    busy = TRUE;
    // Keep the extra raster types accepted by 0.2.0. MarkI handles PNG, JPEG and text formats.
    GtkClipboard *board = gtk_clipboard_get(GDK_SELECTION_CLIPBOARD);
    gboolean changed = FALSE;
    gulong watch = g_signal_connect(board, "owner-change", G_CALLBACK(selection_changed), &changed);
    GdkAtom extra = GDK_NONE;
    if (mode == PL_AUTO) {
        GdkAtom *targets = NULL;
        gint count = 0;
        const char *formats[] = {"image/png", "image/jpeg", "image/bmp", "image/tiff", "image/webp"};
        if (gtk_clipboard_wait_for_targets(board, &targets, &count)) {
            for (unsigned i = 0; i < G_N_ELEMENTS(formats); i++) {
                GdkAtom format = gdk_atom_intern_static_string(formats[i]);
                int j = 0;
                while (j < count && targets[j] != format) ++j;
                if (j == count) continue;
                if (i >= 2) extra = format;
                break;
            }
        }
        g_free(targets);
    }
    if (!changed && extra != GDK_NONE && pl_paste_active()) {
        GtkSelectionData *contents = gtk_clipboard_wait_for_contents(board, extra);
        int n = contents ? gtk_selection_data_get_length(contents) : 0;
        if (!changed && pl_paste_active() && (n <= 0 || !sendLeaf(PL_PNG, 0, 0, scale, 0,
                area.width, area.height, n, 0, (void *)gtk_selection_data_get_data(contents), NULL)))
            pl_report("无法读取这张图片。请先复制为 PNG 再试。");
        if (contents) gtk_selection_data_free(contents);
    }
    g_signal_handler_disconnect(board, watch);
    if (pl_paste_active()) {
        if (changed) pl_report("剪贴板内容已变化，请重新贴图。");
        else if (extra == GDK_NONE) sendLeaf(PL_READ, 0, 0, scale, 1, area.width, area.height, mode);
    }
    busy = FALSE;
}

static gboolean png_suffix(const char *path) {
    size_t n = strlen(path);
    return n > 4 && !g_ascii_strcasecmp(path + n - 4, ".png");
}
int pl_quick(void) {
    const char *pictures = g_get_user_special_dir(G_USER_DIRECTORY_PICTURES);
    char *fallback_dir = g_build_filename(g_get_home_dir(), "Pictures", NULL);
    char *folder = g_build_filename(pictures ? pictures : fallback_dir, "Pinleaf", NULL);
    g_free(fallback_dir);
    int result = -1;
    if (g_mkdir_with_parents(folder, 0700) == 0) {
        GDateTime *now = g_date_time_new_now_local();
        char *stamp = g_date_time_format(now, "Pinleaf %Y-%m-%d %H.%M.%S.%f");
        for (int i = 0; i < 100; i++) {
            char *name = g_strdup_printf("%s/%s-%02d.png", folder, stamp, i);
            if (!pl_reserve(name)) { g_free(name); continue; }
            if (sendLeaf(PL_SAVE, 0, .text = name)) result = 1;
            else pl_remove(name);
            g_free(name);
            break;
        }
        g_free(stamp);
        g_date_time_unref(now);
    }
    g_free(folder);
    return result;
}

int pl_choose(int id) {
    if (busy) return 0;
    busy = TRUE;
    GtkWindow *parent = g_hash_table_lookup(pins, GINT_TO_POINTER(id));
    GtkWidget *dialog = gtk_file_chooser_dialog_new("另存为 PNG", parent, GTK_FILE_CHOOSER_ACTION_SAVE,
        "取消", GTK_RESPONSE_CANCEL, "保存", GTK_RESPONSE_ACCEPT, NULL);
    GtkFileChooser *picker = GTK_FILE_CHOOSER(dialog);
    gtk_window_set_keep_above(GTK_WINDOW(dialog), TRUE);
    gtk_file_chooser_set_local_only(picker, TRUE);
    gtk_file_chooser_set_do_overwrite_confirmation(picker, TRUE);
    GDateTime *now = g_date_time_new_now_local();
    gchar *filename = g_date_time_format(now, "Pinleaf %Y-%m-%d %H.%M.%S.png");
    gtk_file_chooser_set_current_name(picker, filename);
    g_free(filename);
    g_date_time_unref(now);
    GtkFileFilter *filter = gtk_file_filter_new();
    gtk_file_filter_set_name(filter, "PNG");
    gtk_file_filter_add_mime_type(filter, "image/png");
    gtk_file_chooser_add_filter(picker, filter);
    int result = 0;
    while (gtk_dialog_run(GTK_DIALOG(dialog)) == GTK_RESPONSE_ACCEPT) {
        gchar *path = gtk_file_chooser_get_filename(picker);
        if (!path) { result = -1; break; }
        if (!png_suffix(path)) {
            gchar *name = g_strconcat(path, ".png", NULL);
            g_free(path);
            path = name;
            if (g_file_test(path, G_FILE_TEST_EXISTS)) {
                gchar *base = g_path_get_basename(path);
                gtk_file_chooser_set_current_name(picker, base);
                g_free(base);
                g_free(path);
                continue; // Confirm the actual, normalized target on the next Save.
            }
        }
        gchar *folder = g_path_get_dirname(path);
        gchar *stage = g_build_filename(folder, ".pinleaf-XXXXXX", NULL);
        int fd = g_mkstemp(stage);
        result = -1;
        if (fd >= 0) {
            g_close(fd, NULL);
            if (sendLeaf(PL_SAVE, id, .text = stage) && !g_rename(stage, path)) result = 1;
            else g_unlink(stage);
        }
        g_free(folder);
        g_free(stage);
        g_free(path);
        break;
    }
    gtk_widget_destroy(dialog);
    busy = FALSE;
    return result;
}

enum { CAPTURE = 1, PASTE, CLOSE_ALL, HELP, QUIT, MENU, FIRST_PAIR = 10 };
enum { NO_KEYS = 4 };
static const char *labels[][2] = {
    {"Ctrl+Alt+A", "Ctrl+Alt+V"}, {"Ctrl+Shift+A", "Ctrl+Shift+V"},
    {"Ctrl+Shift+1", "Ctrl+Shift+2"}, {"F1", "F3"}, {"", ""}
};
static const KeySym symbols[][2] = {
    {XK_A, XK_V}, {XK_A, XK_V}, {XK_1, XK_2}, {XK_F1, XK_F3}
};
static const guint masks[] = {ControlMask | Mod1Mask, ControlMask | ShiftMask, ControlMask | ShiftMask, 0};
static KeyCode keys[2];
static guint ignored;
static void menu(GdkEvent *event);
static void command(int action, gboolean wait_for_menu);

static void grab_keys(int pair, gboolean enable) {
    Display *d = gdk_x11_display_get_xdisplay(gdk_display_get_default());
    Window root = DefaultRootWindow(d);
    for (int i = 0; i < 2; i++) {
        for (unsigned lock = 0; lock < 256; lock++) if (!(lock & ~ignored)) {
            unsigned mods = masks[pair] | lock;
            if (enable) XGrabKey(d, keys[i], mods, root, False, GrabModeAsync, GrabModeAsync);
            else XUngrabKey(d, keys[i], mods, root);
        }
    }
}

static void grab_hide(int pair, gboolean enable) {
    if (!hide_key) return;
    Display *d = gdk_x11_display_get_xdisplay(gdk_display_get_default());
    const unsigned mods = pair == 3 ? ShiftMask : masks[pair];
    for (unsigned lock = 0; lock < 256; ++lock) if (!(lock & ~ignored)) {
        if (enable) XGrabKey(d, hide_key, mods | lock, DefaultRootWindow(d), False, GrabModeAsync, GrabModeAsync);
        else XUngrabKey(d, hide_key, mods | lock, DefaultRootWindow(d));
    }
}
static void unbind(void) {
    if (profile == NO_KEYS || wayland) return;
    grab_keys(profile, FALSE);
    grab_hide(profile, FALSE);
    hide_key = 0;
    XFlush(gdk_x11_display_get_xdisplay(gdk_display_get_default()));
    profile = NO_KEYS;
}

static gboolean bind_pair(int pair) {
    GdkDisplay *display = gdk_display_get_default();
    Display *d = gdk_x11_display_get_xdisplay(display);
    keys[0] = XKeysymToKeycode(d, symbols[pair][0]);
    keys[1] = XKeysymToKeycode(d, symbols[pair][1]);
    if (!keys[0] || !keys[1]) return FALSE;
    gdk_x11_display_error_trap_push(display);
    grab_keys(pair, TRUE);
    if (gdk_x11_display_error_trap_pop(display)) {
        grab_keys(pair, FALSE);
        return FALSE;
    }
    hide_key = XKeysymToKeycode(d, pair == 3 ? XK_F3 : XK_H);
    gdk_x11_display_error_trap_push(display);
    grab_hide(pair, TRUE);
    if (gdk_x11_display_error_trap_pop(display)) {
        grab_hide(pair, FALSE);
        hide_key = 0;
    }
    return TRUE;
}

static void configure(int desired) {
    unbind();
    if (desired < 0 || desired > NO_KEYS) desired = 0;
    if (wayland) return;
    if (desired != NO_KEYS) {
        for (int i = 0; i < NO_KEYS; i++) {
            int pair = (desired + i) % NO_KEYS;
            if (pair == 3 && desired != 3) continue; // Never claim plain function keys without opting in.
            if (bind_pair(pair)) { profile = pair; break; }
        }
    }
    fallback = profile != desired;
}

static GdkFilterReturn hotkey(GdkXEvent *native, GdkEvent *event, gpointer data) {
    (void)event; (void)data;
    XEvent *x = native;
    if (profile == NO_KEYS || x->type != KeyPress || x->xkey.window != DefaultRootWindow(x->xkey.display))
        return GDK_FILTER_CONTINUE;
    unsigned mods = x->xkey.state & ~ignored & 255;
    if (hide_key && x->xkey.keycode == hide_key && mods == (profile == 3 ? ShiftMask : masks[profile])) {
        if (available()) leafText(PL_KEY, 0, "toggle", 0);
        return GDK_FILTER_REMOVE;
    }
    if (mods != masks[profile]) return GDK_FILTER_CONTINUE;
    for (int i = 0; i < 2; i++) if (x->xkey.keycode == keys[i]) {
        if (!i || (available() && !sendLeaf(PL_RECOVER, 0))) command(i + 1, FALSE);
        return GDK_FILTER_REMOVE;
    }
    return GDK_FILTER_CONTINUE;
}

static void preferences(int pair) {
    GKeyFile *file = g_key_file_new();
    g_key_file_set_integer(file, "shortcuts", "profile", pair);
    g_key_file_save_to_file(file, config_path, NULL);
    g_key_file_unref(file);
}

static void initialize_keys(void) {
    gchar *dir = g_build_filename(g_get_user_config_dir(), APP_ID, NULL);
    g_mkdir_with_parents(dir, 0700);
    config_path = g_build_filename(dir, "preferences.ini", NULL);
    sendLeaf(PL_STARTUP, 0, .text = dir);
    g_free(dir);
    GKeyFile *file = g_key_file_new();
    first = !g_key_file_load_from_file(file, config_path, G_KEY_FILE_NONE, NULL);
    int desired = g_key_file_get_integer(file, "shortcuts", "profile", NULL);
    g_key_file_unref(file);
    profile = NO_KEYS;
    if (first) preferences(desired);
    if (wayland) return;
    Display *d = gdk_x11_display_get_xdisplay(gdk_display_get_default());
    XModifierKeymap *mapping = XGetModifierMapping(d);
    ignored = LockMask;
    if (mapping) {
        KeyCode num = XKeysymToKeycode(d, XK_Num_Lock), scroll = XKeysymToKeycode(d, XK_Scroll_Lock);
        for (int i = 0; i < 8 * mapping->max_keypermod; i++) {
            KeyCode k = mapping->modifiermap[i];
            if (k && (k == num || k == scroll)) ignored |= 1u << (i / mapping->max_keypermod);
        }
        XFreeModifiermap(mapping);
    }
    gdk_window_add_filter(NULL, hotkey, NULL);
    configure(desired);
}

static void action_item(GtkMenuItem *item, gpointer data) {
    (void)item;
    command(GPOINTER_TO_INT(data), TRUE);
}
static GtkWidget *action(GtkWidget *parent, const char *title, int tag) {
    return item(parent, title, G_CALLBACK(action_item), GINT_TO_POINTER(tag));
}

static void menu(GdkEvent *event) {
    GtkWidget *popup = gtk_menu_new();
    const char *hint = wayland ? "Wayland  ·  系统截图门户" : fallback ?
        (profile == NO_KEYS ? "快捷键被占用，请用菜单" : "快捷键冲突，已临时改键") : tray && gtk_status_icon_is_embedded(tray) ?
        "Pinleaf  ·  左键截图，中键贴图，右键菜单" : "Pinleaf  ·  拖动框选，回车复制";
    gtk_widget_set_sensitive(item(popup, hint, NULL, NULL), FALSE);
    item(popup, NULL, NULL, NULL);
    char *capture = g_strdup_printf("区域截图    %s", labels[profile][0]);
    char *paste = g_strdup_printf("从剪贴板贴图    %s", labels[profile][1]);
    action(popup, capture, CAPTURE);
    action(popup, paste, PASTE);
    g_free(capture); g_free(paste);
    gtk_widget_set_sensitive(action(popup, "关闭所有贴图", CLOSE_ALL), leafText(PL_QUERY, 0, "count", 0) > 0);
    item(popup, NULL, NULL, NULL);
    if (!wayland) {
        GtkWidget *sub = gtk_menu_new();
        gtk_widget_set_sensitive(item(sub, "截图    /    剪贴板贴图", NULL, NULL), FALSE);
        for (int i = 0; i <= NO_KEYS; i++) {
            gchar *title = i == NO_KEYS ? g_strdup("仅使用菜单") : g_strdup_printf("%s  /  %s", labels[i][0], labels[i][1]);
            GtkWidget *choice = gtk_check_menu_item_new_with_label(title);
            g_free(title);
            gtk_check_menu_item_set_draw_as_radio(GTK_CHECK_MENU_ITEM(choice), TRUE);
            gtk_check_menu_item_set_active(GTK_CHECK_MENU_ITEM(choice), i == profile);
            gtk_menu_shell_append(GTK_MENU_SHELL(sub), choice);
            g_signal_connect(choice, "activate", G_CALLBACK(action_item), GINT_TO_POINTER(FIRST_PAIR + i));
        }
        gtk_menu_item_set_submenu(GTK_MENU_ITEM(item(popup, "快捷键", NULL, NULL)), sub);
    }
    append_choices(popup, boardChoices, 0);
    action(popup, "使用说明…", HELP);
    item(popup, NULL, NULL, NULL);
    action(popup, "退出 Pinleaf", QUIT);
    g_signal_connect(popup, "selection-done", G_CALLBACK(destroy_menu), NULL);
    gtk_widget_show_all(popup);
    if (launcher && gtk_widget_get_visible(launcher))
        gtk_menu_popup_at_widget(GTK_MENU(popup), launcher, GDK_GRAVITY_SOUTH_WEST, GDK_GRAVITY_NORTH_WEST, event);
    else if (tray) gtk_menu_popup(GTK_MENU(popup), NULL, NULL, gtk_status_icon_position_menu, tray, 0, gtk_get_current_event_time());
    else gtk_menu_popup_at_pointer(GTK_MENU(popup), event);
}

static void launcher_action(GtkButton *button, gpointer data) {
    (void)button;
    command(GPOINTER_TO_INT(data), FALSE);
}
static gboolean launcher_close(GtkWidget *window, GdkEvent *event, gpointer data) {
    (void)window; (void)event; (void)data;
    command(QUIT, FALSE);
    return TRUE;
}
static void launcher_button(GtkWidget *row, const char *label, int tag, const char *tip) {
    GtkWidget *button = gtk_button_new_with_label(label);
    gtk_widget_set_tooltip_text(button, tip);
    g_signal_connect(button, "clicked", G_CALLBACK(launcher_action), GINT_TO_POINTER(tag));
    gtk_box_pack_start(GTK_BOX(row), button, FALSE, FALSE, 0);
    if (tag == CAPTURE) capture_button = button;
    if (tag == PASTE) paste_button = button;
}

// GNOME and Wayland desktops may not expose an XEmbed tray. Keep an explicit, closable entry.
static void update_launcher(void) {
    if (quitting) return;
    if (tray && gtk_status_icon_is_embedded(tray)) {
        if (launcher) gtk_widget_hide(launcher);
        return;
    }
    if (!launcher) {
        launcher = gtk_window_new(GTK_WINDOW_TOPLEVEL);
        gtk_window_set_title(GTK_WINDOW(launcher), "Pinleaf");
        gtk_window_set_resizable(GTK_WINDOW(launcher), FALSE);
        gtk_window_set_position(GTK_WINDOW(launcher), GTK_WIN_POS_CENTER);
        gtk_window_set_focus_on_map(GTK_WINDOW(launcher), FALSE);
        g_signal_connect(launcher, "delete-event", G_CALLBACK(launcher_close), NULL);
        GtkWidget *row = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 6);
        gtk_container_set_border_width(GTK_CONTAINER(row), 8);
        gtk_container_add(GTK_CONTAINER(launcher), row);
        if (icon) {
            GdkPixbuf *small = gdk_pixbuf_scale_simple(icon, 26, 26, GDK_INTERP_BILINEAR);
            gtk_box_pack_start(GTK_BOX(row), gtk_image_new_from_pixbuf(small), FALSE, FALSE, 4);
            g_object_unref(small);
        }
        launcher_button(row, "区域截图", CAPTURE, "拖动框选，回车复制");
        launcher_button(row, "贴图", PASTE, "将图片、文字或文件路径贴到桌面");
        launcher_button(row, "更多", MENU, "快捷键、帮助与退出");
    }
    const char *tip = wayland ? "由桌面门户截屏" : fallback ? "快捷键冲突，可在菜单改键" :
        profile == NO_KEYS ? "拖动框选，回车复制" : labels[profile][0];
    gtk_widget_set_tooltip_text(capture_button, tip);
    if (!pending && !sendLeaf(PL_BUSY, 0)) gtk_widget_show_all(launcher);
}
void pl_completed(void) { update_launcher(); }

static gboolean reveal(gpointer unused) {
    (void)unused;
    reveal_timer = 0;
    update_launcher();
    if (tray && gtk_status_icon_is_embedded(tray) && (first || fallback) && available()) menu(NULL);
    return G_SOURCE_REMOVE;
}

static gboolean begin_capture(gpointer unused) {
    (void)unused;
    pending = FALSE;
    if (available()) sendLeaf(PL_CAPTURE, 0);
    return G_SOURCE_REMOVE;
}

static gboolean focused(void) {
    GList *tops = gtk_window_list_toplevels();
    gboolean active = FALSE;
    for (GList *i = tops; i; i = i->next) {
        if (gtk_widget_get_visible(i->data) && gtk_window_is_active(GTK_WINDOW(i->data))) {
            active = TRUE;
            break;
        }
    }
    g_list_free(tops);
    return active;
}

static gboolean paste_after_present(gpointer data) {
    int mode = GPOINTER_TO_INT(data);
    pending = FALSE;
    if (!available()) return G_SOURCE_REMOVE;
    if (focused()) {
        paste_content(mode);
        return G_SOURCE_REMOVE;
    }
    // No automatic activation was granted. A foreground action supplies a new seat serial.
    // Never keep an outstanding request to read some later, unrelated clipboard selection.
    GtkWidget *dialog = gtk_message_dialog_new(GTK_WINDOW(launcher), GTK_DIALOG_MODAL, GTK_MESSAGE_INFO,
        GTK_BUTTONS_NONE, "从剪贴板贴图");
    gtk_message_dialog_format_secondary_text(GTK_MESSAGE_DIALOG(dialog),
        "Wayland 需要前台窗口才能读取剪贴板。点击“贴图”或按回车继续。");
    gtk_dialog_add_buttons(GTK_DIALOG(dialog), "取消", GTK_RESPONSE_CANCEL, "贴图", GTK_RESPONSE_ACCEPT, NULL);
    gtk_dialog_set_default_response(GTK_DIALOG(dialog), GTK_RESPONSE_ACCEPT);
    busy = TRUE;
    int response = gtk_dialog_run(GTK_DIALOG(dialog));
    busy = FALSE;
    if (response == GTK_RESPONSE_ACCEPT && focused()) paste_content(mode);
    gtk_widget_destroy(dialog);
    return G_SOURCE_REMOVE;
}

void pl_request_paste(int mode) {
    if (!available()) return;
    if (pl_paste_active()) {
        paste_content(mode);
        return;
    }
    // A desktop shortcut can invoke --paste with no focused client surface.
    update_launcher();
    gtk_widget_grab_focus(paste_button);
    gtk_window_present(GTK_WINDOW(launcher));
    pending = TRUE;
    g_timeout_add(180, paste_after_present, GINT_TO_POINTER(mode));
}

static void command(int action, gboolean wait_for_menu) {
    if (action == QUIT && !busy) {
        sendLeaf(PL_SHUTDOWN, 0);
        quitting = TRUE;
        gtk_main_quit();
        return;
    }
    if (!available()) return;
    switch (action) {
        case CAPTURE: {
            gboolean hide = launcher && gtk_widget_get_visible(launcher);
            if (hide) gtk_widget_hide(launcher);
            pending = TRUE;
            if (hide || wait_for_menu) g_timeout_add(135, begin_capture, NULL);
            else g_idle_add(begin_capture, NULL);
            break;
        }
        case PASTE: pl_request_paste(PL_AUTO); break;
        case CLOSE_ALL: sendLeaf(PL_CLOSE_PINS, 0); break;
        case HELP:
            pl_report(wayland ?
                "Wayland 由系统门户确认截图。可将 pinleaf --capture 与 pinleaf --paste 绑定到桌面快捷键。\n\n"
                "拖动框选，回车复制，P 贴图，S 保存，Esc 取消。Shift + S 快存。G 自定义颜色。Alt 放大，C 取色。拖边角缩放贴图，X 开启鼠标穿透，使用“更多”取消全部穿透、找回或切换分组。置顶和位置由合成器决定。" :
                "指针所在屏幕拖动框选，回车或双击复制，P 贴图，S 保存，Esc 取消。\n\n"
                "R 矩形 · A 箭头 · L 折线 · B 画笔 · T 文字 · M 马赛克 · V 移动。I 调整颜色和粗细，G 自定义颜色，Z/Y 撤销重做，H 收起工具条。\n\n"
                "拖动贴图移动，拖边角或滚轮缩放。X 开启鼠标穿透，常驻菜单可取消全部穿透。按住 Shift 滚动调透明度。按 1 / 2 旋转，3 / 4 镜像。Esc 关闭当前贴图，贴图快捷键优先找回。\n\n"
                "Alt 放大，C 取色。Shift + S 快存到图片文件夹的 Pinleaf 目录。截图回放和重启恢复默认关闭。");
            break;
        case MENU: {
            GdkEvent *event = gtk_get_current_event();
            menu(event);
            if (event) gdk_event_free(event);
            break;
        }
        default:
            if (action >= FIRST_PAIR && action <= FIRST_PAIR + NO_KEYS) {
                configure(action - FIRST_PAIR);
                preferences(action - FIRST_PAIR);
                update_launcher();
                if (fallback) pl_report("这组快捷键已被占用。已临时回退，请在菜单中查看生效的快捷键。");
            }
    }
}

static void open_tray(GtkStatusIcon *status, gpointer data) {
    (void)status; (void)data;
    command(CAPTURE, TRUE);
}
static gboolean tray_middle(GtkStatusIcon *status, GdkEventButton *event, gpointer data) {
    (void)status; (void)data;
    if (event->button != 2) return FALSE;
    if (event->type == GDK_BUTTON_PRESS) command(PASTE, FALSE);
    return TRUE;
}
static void tray_button(GtkStatusIcon *status, guint button, guint time, gpointer data) {
    (void)status; (void)data; (void)button; (void)time; menu(NULL);
}
static void tray_changed(GObject *object, GParamSpec *spec, gpointer data) {
    (void)object; (void)spec; (void)data;
    if (!reveal_timer) update_launcher();
}
static void remote(GSimpleAction *a, GVariant *variant, gpointer data) {
    (void)a; (void)data;
    int operation = g_variant_get_int32(variant);
    if (operation == CAPTURE || operation == PASTE || operation == MENU) command(operation, FALSE);
}

int pl_run(int start, LeafCallback callback) {
    dispatchLeaf = callback;
    g_set_application_name("Pinleaf");
    g_set_prgname(APP_ID);
    if (!gtk_init_check(NULL, NULL)) { g_printerr("Pinleaf 需要图形桌面会话。\n"); return 1; }
    GdkDisplay *display = gdk_display_get_default();
    wayland = !GDK_IS_X11_DISPLAY(display) || g_getenv("WAYLAND_DISPLAY") || !g_strcmp0(g_getenv("XDG_SESSION_TYPE"), "wayland");
    GApplication *instance = g_application_new(APP_ID, G_APPLICATION_FLAGS_NONE);
    GSimpleAction *invoke = g_simple_action_new("invoke", G_VARIANT_TYPE_INT32);
    g_signal_connect(invoke, "activate", G_CALLBACK(remote), NULL);
    g_action_map_add_action(G_ACTION_MAP(instance), G_ACTION(invoke));
    g_object_unref(invoke);
    if (g_application_register(instance, NULL, NULL) && g_application_get_is_remote(instance)) {
        g_action_group_activate_action(G_ACTION_GROUP(instance), "invoke", g_variant_new_int32(start ? start : MENU));
        g_dbus_connection_flush_sync(g_application_get_dbus_connection(instance), NULL, NULL);
        g_object_unref(instance);
        return 0;
    }
    pins = g_hash_table_new(g_direct_hash, g_direct_equal);
    initialize_keys();
    icon = gdk_pixbuf_new(GDK_COLORSPACE_RGB, TRUE, 8, 64, 64);
    if (icon) {
        sendLeaf(PL_BRAND, 0, 0, .a = 64, .data = gdk_pixbuf_get_pixels(icon));
        gtk_window_set_default_icon(icon);
    }
    reveal_timer = g_timeout_add(400, reveal, NULL);
    if (!wayland) {
        tray = gtk_status_icon_new_from_pixbuf(icon);
        gtk_status_icon_set_title(tray, "Pinleaf");
        gtk_status_icon_set_tooltip_text(tray, "Pinleaf · 左键截图，中键贴图，右键菜单");
        g_signal_connect(tray, "button-press-event", G_CALLBACK(tray_middle), NULL);
        g_signal_connect(tray, "activate", G_CALLBACK(open_tray), NULL);
        g_signal_connect(tray, "popup-menu", G_CALLBACK(tray_button), NULL);
        g_signal_connect(tray, "notify::embedded", G_CALLBACK(tray_changed), NULL);
        gtk_status_icon_set_visible(tray, TRUE);
    }
    if (start) command(start, FALSE);
    gtk_main();
    if (reveal_timer) g_source_remove(reveal_timer);
    if (!wayland) {
        gdk_window_remove_filter(NULL, hotkey, NULL);
        unbind();
    }
    if (launcher) gtk_widget_destroy(launcher);
    if (tray) { gtk_status_icon_set_visible(tray, FALSE); g_object_unref(tray); }
    if (icon) g_object_unref(icon);
    g_hash_table_unref(pins);
    g_free(config_path);
    g_object_unref(instance);
    return 0;
}
