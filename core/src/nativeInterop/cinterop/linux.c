#include "events.h"
#include <gtk/gtk.h>
#include <gdk/gdkx.h>
#include <gio/gio.h>
#include <math.h>
#include <string.h>
#include <sys/stat.h>

// GTK owns the display and event loop. Callbacks carry an integer generation, never a freed view.
typedef struct {
    int token, monitor, cursor;
    GdkRectangle bounds;
    GtkWidget *window, *overlay, *canvas, *entry;
    gboolean hidden, preedit, channel;
    guint32 last;
    double last_x, last_y;
    GDBusConnection *bus;
    guint subscription, timeout, lock_signal;
    gchar *request;
    gulong monitors;
} LeafRegion;
static LeafRegion region;
static GtkWindow *previous;

static gboolean live(gpointer id) { return region.token && region.token == GPOINTER_TO_INT(id); }
static gboolean valid_size(int w, int h) {
    return w > 0 && h > 0 && w <= 32767 && h <= 32767 && w <= 32000000 / h;
}

static int modifiers(guint mask) {
    return (mask & GDK_SHIFT_MASK ? RG_SHIFT : 0) | (mask & GDK_CONTROL_MASK ? RG_PRIMARY : 0) |
        (mask & GDK_MOD1_MASK ? RG_ALT : 0);
}

static gboolean paint(GtkWidget *widget, cairo_t *cr, gpointer id) {
    if (!live(id)) return FALSE;
    emitRegion(region.token, RG_PAINT, .width = gtk_widget_get_allocated_width(widget),
        .height = gtk_widget_get_allocated_height(widget), .scale = gtk_widget_get_scale_factor(widget), .data = cr);
    return TRUE;
}

static void finish_input(gboolean accept, gboolean entered) {
    GtkWidget *entry = region.entry;
    if (!entry) return;
    region.entry = NULL;
    region.preedit = FALSE;
    gchar *text = accept ? g_strdup(gtk_entry_get_text(GTK_ENTRY(entry))) : NULL;
    gtk_widget_destroy(entry);
    gtk_widget_grab_focus(region.canvas);
    emitRegion(region.token, RG_TEXT, entered ? RG_ENTERED : 0, .text = text);
    g_free(text);
}

static gboolean button(GtkWidget *widget, GdkEventButton *e, gpointer id) {
    if (!live(id)) return FALSE;
    if (region.entry) {
        if (e->type != GDK_BUTTON_PRESS) return TRUE;
        gboolean channel = region.channel;
        finish_input(e->button == 1 || e->button == 3, FALSE);
        if (!channel || !live(id) || e->button != 1) return TRUE;
    }
    if (e->button == 2 && e->type == GDK_BUTTON_PRESS) {
        emitRegion(region.token, RG_MIDDLE, modifiers(e->state), e->x, e->y);
        return TRUE;
    }
    if (e->button == 3 && e->type == GDK_BUTTON_PRESS) {
        emitRegion(region.token, RG_KEY, .text = "secondary");
        return TRUE;
    }
    if (e->button != 1) return FALSE;
    int flags = modifiers(e->state);
    if (e->type == GDK_BUTTON_PRESS) {
        gtk_widget_grab_focus(widget);
        guint ms = 250, distance = 5;
        g_object_get(gtk_widget_get_settings(widget), "gtk-double-click-time", &ms,
            "gtk-double-click-distance", &distance, NULL);
        if (region.last && e->time - region.last <= ms &&
            fabs(e->x - region.last_x) <= distance && fabs(e->y - region.last_y) <= distance) {
            flags |= RG_DOUBLE;
            region.last = 0;
        } else {
            region.last = e->time;
            region.last_x = e->x;
            region.last_y = e->y;
        }
        emitRegion(region.token, RG_DOWN, flags, e->x, e->y);
    } else if (e->type == GDK_BUTTON_RELEASE) {
        emitRegion(region.token, RG_UP, flags, e->x, e->y);
    }
    return TRUE;
}

static void set_cursor(GtkWidget *widget, int cursor) {
    if (cursor == region.cursor) return;
    region.cursor = cursor;
    static const char *names[] = {"crosshair", "default", "pointer", "grab", "text",
        "ew-resize", "ns-resize", "nwse-resize", "nesw-resize"};
    GdkCursor *c = gdk_cursor_new_from_name(gtk_widget_get_display(widget),
        names[cursor >= 0 && cursor <= RG_NESW ? cursor : RG_CROSS]);
    gdk_window_set_cursor(gtk_widget_get_window(widget), c);
    if (c) g_object_unref(c);
}

static gboolean motion(GtkWidget *widget, GdkEventMotion *e, gpointer id) {
    if (!live(id) || region.entry) return FALSE;
    int cursor = emitRegion(region.token, RG_MOVE, modifiers(e->state), e->x, e->y);
    if (live(id)) set_cursor(widget, cursor);
    return TRUE;
}

static gboolean leave(GtkWidget *widget, GdkEventCrossing *e, gpointer id) {
    (void)widget; (void)e;
    if (live(id)) emitRegion(region.token, RG_LEAVE);
    return FALSE;
}
static gboolean grab_broken(GtkWidget *widget, GdkEventGrabBroken *e, gpointer id) {
    (void)widget; (void)e;
    if (live(id) && !region.entry) emitRegion(region.token, RG_CANCEL_DRAG);
    return FALSE;
}

static const char *key_name(guint key, char text[2]) {
    switch (key) {
        case GDK_KEY_Alt_L: case GDK_KEY_Alt_R: return "alt";
        case GDK_KEY_Shift_L: case GDK_KEY_Shift_R: return "shift";
        case GDK_KEY_BackSpace: return "backspace";
        case GDK_KEY_Escape: return "escape";
        case GDK_KEY_Return: case GDK_KEY_KP_Enter: return "enter";
        case GDK_KEY_Tab: case GDK_KEY_ISO_Left_Tab: return "tab";
        case GDK_KEY_space: return "space";
        case GDK_KEY_Left: return "left";
        case GDK_KEY_Right: return "right";
        case GDK_KEY_Up: return "up";
        case GDK_KEY_Down: return "down";
        default:
            key = gdk_keyval_to_lower(key);
            if (key < 33 || key > 126) return NULL;
            text[0] = (char)key; text[1] = 0;
            return text;
    }
}

static gboolean key_press(GtkWidget *widget, GdkEventKey *e, gpointer id) {
    (void)widget;
    if (!live(id)) return FALSE;
    if (e->type == GDK_KEY_RELEASE) {
        if (!region.entry && (e->keyval == GDK_KEY_Alt_L || e->keyval == GDK_KEY_Alt_R))
            emitRegion(region.token, RG_KEY, .text = "alt-up");
        return FALSE;
    }
    if (region.entry) {
        if (e->keyval != GDK_KEY_Escape || region.preedit) return FALSE;
        finish_input(FALSE, FALSE);
        return TRUE;
    }
    char buf[2];
    const char *key = key_name(e->keyval, buf);
    if (!key) return FALSE;
    emitRegion(region.token, RG_KEY, modifiers(e->state), .text = key);
    return TRUE;
}

static gboolean delete_window(GtkWidget *widget, GdkEvent *event, gpointer id) {
    (void)widget; (void)event;
    if (live(id)) emitRegion(region.token, RG_CANCEL);
    return TRUE;
}
static void destroyed(GtkWidget *widget, gpointer id) {
    (void)widget;
    if (live(id)) {
        region.window = NULL;
        emitRegion(region.token, RG_CANCEL);
    }
}
static gboolean check_focus(gpointer id) {
    if (live(id) && !region.hidden && !region.entry && region.window &&
        !gtk_window_is_active(GTK_WINDOW(region.window))) emitRegion(region.token, RG_BLUR);
    return G_SOURCE_REMOVE;
}
static gboolean focus_out(GtkWidget *widget, GdkEventFocus *event, gpointer id) {
    (void)widget; (void)event;
    // Allow in-window text composition and our own save dialog to finish their focus transitions.
    if (live(id) && !region.hidden && !region.entry) g_idle_add(check_focus, id);
    return FALSE;
}
static void changed(GdkScreen *screen, gpointer id) {
    (void)screen;
    if (live(id)) emitRegion(region.token, RG_CANCEL);
}
static void commit_text(GtkEntry *entry, gpointer id) {
    if (live(id) && GTK_WIDGET(entry) == region.entry && !region.preedit) finish_input(TRUE, TRUE);
}
static void preedit(GtkEntry *entry, const gchar *text, gpointer id) {
    if (live(id) && GTK_WIDGET(entry) == region.entry) region.preedit = text && *text;
}

void pinleaf_region_input(int token, double x, double y, double fontSize, const char *initial, double fieldWidth,
                          const char *hint) {
    if (region.token != token || region.entry) return;
    region.channel = fieldWidth > 0;
    GtkWidget *input = region.entry = gtk_entry_new();
    int width = gtk_widget_get_allocated_width(region.canvas);
    int height = gtk_widget_get_allocated_height(region.canvas);
    int w = MIN(fieldWidth > 0 ? (int)ceil(fieldWidth) : 360, width - 16);
    int h = MAX(38, (int)ceil(1.55 * fontSize + 10));
    gtk_entry_set_placeholder_text(GTK_ENTRY(input), hint ? hint : fieldWidth > 0 ? "色值" : "输入文字，回车确认");
    gtk_entry_set_max_length(GTK_ENTRY(input), 200);
    if (initial) gtk_entry_set_text(GTK_ENTRY(input), initial);
    gtk_entry_set_width_chars(GTK_ENTRY(input), 1);
    gtk_widget_set_size_request(input, w, h);
    gtk_widget_set_margin_start(input, CLAMP((int)x - 4, 6, MAX(6, width - w - 6)));
    gtk_widget_set_margin_top(input, CLAMP((int)y - 4, 6, MAX(6, height - h - 6)));
    gtk_widget_set_halign(input, GTK_ALIGN_START);
    gtk_widget_set_valign(input, GTK_ALIGN_START);
    gtk_overlay_add_overlay(GTK_OVERLAY(region.overlay), input);
    g_signal_connect(input, "activate", G_CALLBACK(commit_text), GINT_TO_POINTER(token));
    g_signal_connect(input, "preedit-changed", G_CALLBACK(preedit), GINT_TO_POINTER(token));
    gtk_widget_show(input);
    gtk_widget_grab_focus(input);
    gtk_editable_select_region(GTK_EDITABLE(input), 0, -1);
}

static void overlay_window(void) {
    int token = region.token;
    gpointer id = GINT_TO_POINTER(token);
    GtkWidget *window = region.window = gtk_window_new(GTK_WINDOW_TOPLEVEL);
    GtkWindow *top = GTK_WINDOW(window);
    gtk_window_set_title(top, "Pinleaf · 截图");
    gtk_window_set_decorated(top, FALSE);
    gtk_window_set_keep_above(top, TRUE);
    gtk_window_set_skip_taskbar_hint(top, TRUE);
    gtk_window_set_skip_pager_hint(top, TRUE);
    gtk_window_set_default_size(top, region.bounds.width, region.bounds.height);
    gtk_window_move(top, region.bounds.x, region.bounds.y);
    GtkWidget *overlay = region.overlay = gtk_overlay_new();
    GtkWidget *canvas = region.canvas = gtk_drawing_area_new();
    gtk_widget_set_can_focus(canvas, TRUE);
    gtk_widget_add_events(canvas, GDK_POINTER_MOTION_MASK | GDK_BUTTON_PRESS_MASK |
        GDK_BUTTON_RELEASE_MASK | GDK_LEAVE_NOTIFY_MASK);
    gtk_container_add(GTK_CONTAINER(overlay), canvas);
    gtk_container_add(GTK_CONTAINER(window), overlay);
    g_signal_connect(canvas, "draw", G_CALLBACK(paint), id);
    g_signal_connect(canvas, "motion-notify-event", G_CALLBACK(motion), id);
    g_signal_connect(canvas, "leave-notify-event", G_CALLBACK(leave), id);
    g_signal_connect(canvas, "button-press-event", G_CALLBACK(button), id);
    g_signal_connect(canvas, "button-release-event", G_CALLBACK(button), id);
    g_signal_connect(canvas, "grab-broken-event", G_CALLBACK(grab_broken), id);
    g_signal_connect(window, "key-release-event", G_CALLBACK(key_press), id);
    g_signal_connect(window, "key-press-event", G_CALLBACK(key_press), id);
    g_signal_connect(window, "destroy", G_CALLBACK(destroyed), id);
    g_signal_connect(window, "focus-out-event", G_CALLBACK(focus_out), id);
    g_signal_connect(window, "delete-event", G_CALLBACK(delete_window), id);
    GdkScreen *screen = gtk_window_get_screen(top);
    region.monitors = g_signal_connect(screen, "monitors-changed", G_CALLBACK(changed), id);
    gtk_window_fullscreen_on_monitor(top, screen, region.monitor);
    gtk_widget_show_all(window);
    gtk_window_present(top);
    gtk_widget_grab_focus(canvas);
    set_cursor(canvas, RG_CROSS);
}

// A physical, premultiplied BGRA surface is borrowed by Kotlin only during RG_READY.
static void frame(GdkPixbuf *buf) {
    int token = region.token;
    int w = buf ? gdk_pixbuf_get_width(buf) : 0;
    int h = buf ? gdk_pixbuf_get_height(buf) : 0;
    cairo_surface_t *surface = NULL;
    if (buf) {
        if (!valid_size(w, h)) { emitRegion(token, RG_FAIL, .text = "图像超过 3200 万像素。"); return; }
        surface = cairo_image_surface_create(CAIRO_FORMAT_ARGB32, w, h);
        cairo_t *cr = cairo_create(surface);
        gdk_cairo_set_source_pixbuf(cr, buf, 0, 0);
        cairo_paint(cr);
        gboolean ok = cairo_status(cr) == CAIRO_STATUS_SUCCESS && cairo_image_surface_get_stride(surface) == w * 4;
        cairo_destroy(cr);
        if (!ok) {
            cairo_surface_destroy(surface);
            emitRegion(token, RG_FAIL, .text = "无法创建截图缓冲。");
            return;
        }
        cairo_surface_flush(surface);
    }
    GdkRectangle b = region.bounds;
    int ok = emitRegion(token, RG_READY, 0, b.x, b.y, b.width, b.height, w, h, 1,
        surface ? cairo_image_surface_get_data(surface) : NULL, NULL);
    if (surface) cairo_surface_destroy(surface);
    if (ok && region.token == token) overlay_window();
}

void pinleaf_region_invalidate(int token) {
    if (region.token == token && region.canvas) gtk_widget_queue_draw(region.canvas);
}

void pinleaf_region_visible(int token, int visible) {
    if (region.token != token || !region.window) return;
    region.hidden = !visible;
    if (visible) {
        gtk_window_present(GTK_WINDOW(region.window));
        gtk_widget_grab_focus(region.canvas);
    } else gtk_widget_hide(region.window);
}

#define PORTAL "org.freedesktop.portal.Desktop"
#define PORTAL_PATH "/org/freedesktop/portal/desktop"
#define REQUEST "org.freedesktop.portal.Request"

static void close_request(GDBusConnection *bus, const char *path) {
    g_dbus_connection_call(bus, PORTAL, path, REQUEST, "Close", NULL, NULL, G_DBUS_CALL_FLAGS_NO_AUTO_START,
        1500, NULL, NULL, NULL);
}

void pinleaf_region_end(int token) {
    if (region.token != token) return;
    LeafRegion old = region;
    region = (LeafRegion){0};
    if (old.monitors) g_signal_handler_disconnect(gdk_screen_get_default(), old.monitors);
    if (old.timeout) g_source_remove(old.timeout);
    if (old.bus) {
        if (old.subscription) g_dbus_connection_signal_unsubscribe(old.bus, old.subscription);
        if (old.lock_signal) g_dbus_connection_signal_unsubscribe(old.bus, old.lock_signal);
        if (old.request) close_request(old.bus, old.request);
        g_object_unref(old.bus);
    }
    g_free(old.request);
    gboolean restore = old.window && (gtk_window_is_active(GTK_WINDOW(old.window)) || old.hidden);
    if (old.window) gtk_widget_destroy(old.window);
    if (previous) {
        GtkWindow *ref = previous;
        g_object_remove_weak_pointer(G_OBJECT(ref), (gpointer *)&previous);
        previous = NULL;
        if (restore && gtk_widget_get_visible(GTK_WIDGET(ref))) gtk_window_present(ref);
    }
}

static gboolean login_session_locked(void) {
    GDBusConnection *system = g_bus_get_sync(G_BUS_TYPE_SYSTEM, NULL, NULL);
    if (!system) return FALSE;
    GVariant *reply = g_dbus_connection_call_sync(system, "org.freedesktop.login1",
        "/org/freedesktop/login1/session/self", "org.freedesktop.DBus.Properties", "GetAll",
        g_variant_new("(s)", "org.freedesktop.login1.Session"), G_VARIANT_TYPE("(a{sv})"),
        G_DBUS_CALL_FLAGS_NO_AUTO_START, 200, NULL, NULL);
    gboolean active = TRUE, locked = FALSE;
    if (reply) {
        GVariant *values = g_variant_get_child_value(reply, 0);
        g_variant_lookup(values, "LockedHint", "b", &locked);
        g_variant_lookup(values, "Active", "b", &active);
        g_variant_unref(values);
        g_variant_unref(reply);
    }
    g_object_unref(system);
    return locked || !active;
}

static gboolean is_locked(GDBusConnection *bus) {
    if (login_session_locked()) return TRUE;
    if (!bus) return FALSE;
    const char *services[][2] = {
        {"org.freedesktop.ScreenSaver", "/org/freedesktop/ScreenSaver"},
        {"org.gnome.ScreenSaver", "/org/gnome/ScreenSaver"},
        {"org.cinnamon.ScreenSaver", "/org/cinnamon/ScreenSaver"}
    };
    for (unsigned i = 0; i < G_N_ELEMENTS(services); i++) {
        GVariant *reply = g_dbus_connection_call_sync(bus, services[i][0], services[i][1], services[i][0],
            "GetActive", NULL, G_VARIANT_TYPE("(b)"), G_DBUS_CALL_FLAGS_NO_AUTO_START, 200, NULL, NULL);
        if (reply) {
            gboolean active;
            g_variant_get(reply, "(b)", &active);
            g_variant_unref(reply);
            if (active) return TRUE;
        }
    }
    return FALSE;
}

static void lock_event(GDBusConnection *bus, const gchar *sender, const gchar *path, const gchar *iface,
                       const gchar *name, GVariant *params, gpointer id) {
    (void)bus; (void)sender; (void)path; (void)name;
    if (!live(id) || !g_str_has_suffix(iface, ".ScreenSaver") || !g_variant_is_of_type(params, G_VARIANT_TYPE("(b)"))) return;
    gboolean locked;
    g_variant_get(params, "(b)", &locked);
    if (locked) emitRegion(region.token, RG_CANCEL);
}

static void portal_response(GDBusConnection *bus, const gchar *sender, const gchar *path, const gchar *iface,
                            const gchar *name, GVariant *params, gpointer id) {
    (void)bus; (void)sender; (void)iface; (void)name;
    if (!live(id) || g_strcmp0(path, region.request) != 0) return;
    if (region.timeout) { g_source_remove(region.timeout); region.timeout = 0; }
    g_clear_pointer(&region.request, g_free);
    if (!g_variant_is_of_type(params, G_VARIANT_TYPE("(ua{sv})"))) {
        emitRegion(region.token, RG_FAIL, .text = "截图门户响应无效。");
        return;
    }
    guint code;
    GVariant *results;
    g_variant_get(params, "(u@a{sv})", &code, &results);
    const char *uri = NULL;
    g_variant_lookup(results, "uri", "&s", &uri);
    // The portal owns the file. Accept a local regular image only. Never delete or modify it.
    char *host = NULL;
    gchar *file = uri && !code ? g_filename_from_uri(uri, &host, NULL) : NULL;
    g_variant_unref(results);
    // The shared MarkI decoder validates dimensions and recognizes PNG without a MIME database.
    gboolean local = file && (!host || !*host || !g_ascii_strcasecmp(host, "localhost")) &&
        g_file_test(file, G_FILE_TEST_IS_REGULAR);
    g_free(host);
    if (code == 1) emitRegion(region.token, RG_CANCEL);
    else if (code) emitRegion(region.token, RG_FAIL, .text = "系统未交付截图，请检查门户权限或桌面策略。");
    else if (!local) emitRegion(region.token, RG_FAIL, .text = "截图门户未提供有效的本地图片。");
    else if (is_locked(region.bus)) emitRegion(region.token, RG_CANCEL);
    else {
        int token = region.token;
        GdkRectangle b = region.bounds;
        int ok = emitRegion(token, RG_READY, 0, b.x, b.y, b.width, b.height, 0, 0, 1, NULL, file);
        if (ok && token == region.token) overlay_window();
    }
    g_free(file);
}

static void subscribe_response(gpointer id) {
    if (region.subscription) g_dbus_connection_signal_unsubscribe(region.bus, region.subscription);
    region.subscription = g_dbus_connection_signal_subscribe(region.bus, PORTAL, REQUEST, "Response",
        region.request, NULL, G_DBUS_SIGNAL_FLAGS_NONE, portal_response, id, NULL);
}

static void portal_started(GObject *sender, GAsyncResult *result, gpointer id) {
    GError *error = NULL;
    GDBusConnection *bus = G_DBUS_CONNECTION(sender);
    GVariant *reply = g_dbus_connection_call_finish(bus, result, &error);
    if (reply) {
        const char *actual;
        g_variant_get(reply, "(&o)", &actual);
        if (!live(id)) close_request(bus, actual);
        else if (region.request && strcmp(actual, region.request)) {
            g_free(region.request);
            region.request = g_strdup(actual);
            subscribe_response(id);
        }
        g_variant_unref(reply);
    } else if (live(id) && region.request) {
        char *remote = error ? g_dbus_error_get_remote_error(error) : NULL;
        gboolean denied = g_error_matches(error, G_DBUS_ERROR, G_DBUS_ERROR_ACCESS_DENIED) ||
            (remote && g_str_has_suffix(remote, ".NotAllowed"));
        g_free(remote);
        if (denied) emitRegion(region.token, RG_DENIED, .text = "桌面门户拒绝了截图。请检查系统权限后重试。");
        else emitRegion(region.token, RG_UNAVAILABLE, .text = "系统截图门户不可用。请检查 xdg-desktop-portal 及桌面后端后重试。");
    }
    g_clear_error(&error);
}

static gboolean timed_out(gpointer id) {
    if (live(id) && region.request) {
        region.timeout = 0;
        emitRegion(region.token, RG_FAIL, .text = "系统截图请求已超时。请重试。");
    }
    return G_SOURCE_REMOVE;
}

static void request_portal(void) {
    if (!region.bus) {
        emitRegion(region.token, RG_UNAVAILABLE, .text = "无法连接桌面会话总线，请检查系统截图门户。");
        return;
    }
    gpointer id = GINT_TO_POINTER(region.token);
    gchar *token = g_strdup_printf("pinleaf_%08x%08x%08x", g_random_int(), g_random_int(), g_random_int());
    gchar *owner = g_strdup(g_dbus_connection_get_unique_name(region.bus) + 1);
    g_strdelimit(owner, ".", '_');
    region.request = g_strdup_printf(PORTAL_PATH "/request/%s/%s", owner, token);
    g_free(owner);
    subscribe_response(id);
    GVariantBuilder opts;
    g_variant_builder_init(&opts, G_VARIANT_TYPE_VARDICT);
    g_variant_builder_add(&opts, "{sv}", "handle_token", g_variant_new_string(token));
    g_variant_builder_add(&opts, "{sv}", "interactive", g_variant_new_boolean(TRUE));
    g_free(token);
    region.timeout = g_timeout_add_seconds(180, timed_out, id);
    g_dbus_connection_call(region.bus, PORTAL, PORTAL_PATH, "org.freedesktop.portal.Screenshot", "Screenshot",
        g_variant_new("(sa{sv})", "", &opts), G_VARIANT_TYPE("(o)"), G_DBUS_CALL_FLAGS_NONE, 15000,
        NULL, portal_started, id);
}

void pinleaf_region_begin(int token, int mode, RegionCallback callback) {
    regionCallback = callback;
    region = (LeafRegion){ .token = token, .cursor = -1 };
    GdkDisplay *display = gdk_display_get_default();
    if (!display || gdk_display_is_closed(display)) {
        emitRegion(token, RG_UNAVAILABLE, .text = "没有可用的 GTK 图形会话。");
        return;
    }
    GList *windows = gtk_window_list_toplevels();
    for (GList *it = windows; it; it = it->next) {
        if (gtk_window_is_active(GTK_WINDOW(it->data))) {
            previous = GTK_WINDOW(it->data);
            g_object_add_weak_pointer(G_OBJECT(previous), (gpointer *)&previous);
            break;
        }
    }
    g_list_free(windows);
    GdkSeat *seat = gdk_display_get_default_seat(display);
    GdkDevice *pointer = seat ? gdk_seat_get_pointer(seat) : NULL;
    int x = 0, y = 0;
    if (pointer) gdk_device_get_position(pointer, NULL, &x, &y);
    GdkMonitor *monitor = gdk_display_get_monitor_at_point(display, x, y);
    if (!monitor) monitor = gdk_display_get_primary_monitor(display);
    if (!monitor) { emitRegion(token, RG_UNAVAILABLE, .text = "未找到显示器。"); return; }
    gdk_monitor_get_geometry(monitor, &region.bounds);
    for (int i = 0; i < gdk_display_get_n_monitors(display); i++)
        if (gdk_display_get_monitor(display, i) == monitor) region.monitor = i;
    if (mode & RG_SYNTHETIC) { frame(NULL); return; }
    region.bus = g_bus_get_sync(G_BUS_TYPE_SESSION, NULL, NULL);
    if (region.bus) {
        region.lock_signal = g_dbus_connection_signal_subscribe(region.bus, NULL, NULL, "ActiveChanged",
            NULL, NULL, G_DBUS_SIGNAL_FLAGS_NONE, lock_event, GINT_TO_POINTER(token), NULL);
    }
    if (is_locked(region.bus)) {
        emitRegion(token, RG_UNAVAILABLE, .text = "当前桌面已锁定或未激活，请解锁后重试。");
        return;
    }
    if (!GDK_IS_X11_DISPLAY(display) || g_getenv("WAYLAND_DISPLAY") ||
        !g_strcmp0(g_getenv("XDG_SESSION_TYPE"), "wayland")) { request_portal(); return; }
    GdkRectangle b = region.bounds;
    int s = gdk_monitor_get_scale_factor(monitor);
    if (!valid_size(b.width * s, b.height * s)) {
        emitRegion(token, RG_FAIL, .text = "屏幕超过 3200 万像素。请使用较小的显示器。");
        return;
    }
    GdkWindow *root = gdk_get_default_root_window();
    gdk_x11_display_error_trap_push(display);
    GdkPixbuf *buf = gdk_pixbuf_get_from_window(root, b.x, b.y, b.width, b.height);
    int err = gdk_x11_display_error_trap_pop(display);
    if (err || !buf) emitRegion(token, RG_DENIED, .text = "无法访问当前 X11 屏幕，请检查桌面权限后重试。");
    else frame(buf);
    if (buf) g_object_unref(buf);
}
