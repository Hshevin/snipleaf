// Test helper for a disposable Xvfb display only. No real user session may be attached.
#include <gtk/gtk.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
static cairo_surface_t *card;
static int clipboard_result = 10;
static gboolean clipboard_key(GtkWidget *window, GdkEventKey *e, gpointer path) {
    (void)window;
    if (e->keyval != GDK_KEY_Return) return FALSE;
    GtkClipboard *clipboard = gtk_clipboard_get(GDK_SELECTION_CLIPBOARD);
    GtkSelectionData *selection = gtk_clipboard_wait_for_contents(clipboard, gdk_atom_intern_static_string("image/png"));
    if (selection) {
        int n = gtk_selection_data_get_length(selection);
        if (n > 0 && g_file_set_contents(path, (const char *)gtk_selection_data_get_data(selection), n, NULL)) {
            g_print("Wayland clipboard PNG %d bytes\n", n);
            clipboard_result = 0;
        }
        gtk_selection_data_free(selection);
    }
    gtk_main_quit();
    return TRUE;
}
static gboolean paint(GtkWidget *widget, cairo_t *cr, gpointer user) {
    (void)widget; (void)user;
    cairo_set_source_surface(cr, card, 0, 0);
    cairo_paint(cr);
    return TRUE;
}
static gboolean clicked(GtkWidget *widget, GdkEventButton *e, gpointer path) {
    (void)widget;
    if (e->button == 1 && g_file_set_contents(path, "clicked", -1, NULL)) gtk_main_quit();
    return TRUE;
}

// Locate the upper edge of the synthetic sunset card inside the nested compositor.
// No assumptions about Weston's random placement or global coordinates in the client.
static int locate(GdkPixbuf *snapshot) {
    int channels = gdk_pixbuf_get_n_channels(snapshot);
    for (int y = 0; y < gdk_pixbuf_get_height(snapshot); y++) {
        const guchar *p = gdk_pixbuf_get_pixels(snapshot) + y * gdk_pixbuf_get_rowstride(snapshot);
        int n = 0;
        for (int x = 0; x < gdk_pixbuf_get_width(snapshot); x++, p += channels) {
            if (p[0] > 245 && p[1] > 145 && p[2] < 207 && p[0] > p[1]+15) n++;
            else {
                if (n >= 360) { g_print("%d %d %d\n", x - n, y, n); return 0; }
                n = 0;
            }
        }
    }
    return 11;
}
int main(int argc, char **argv) {
    if (argc != 3 || g_strcmp0(getenv("PINLEAF_XVFB"), getenv("DISPLAY")) ||
        !getenv("PINLEAF_XVFB") || !g_file_test("/host/debian.tar", G_FILE_TEST_EXISTS)) return 8;
    gtk_init(&argc, &argv);
    if (!strcmp(argv[1], "underlay")) {
        if (g_strcmp0(gdk_display_get_name(gdk_display_get_default()), "pinleaf-wayland") ||
            !g_file_test("/host/pinleaf-isolated", G_FILE_TEST_IS_REGULAR)) return 9;
        GtkWidget *window = gtk_window_new(GTK_WINDOW_TOPLEVEL);
        gtk_window_set_decorated(GTK_WINDOW(window), FALSE);
        gtk_widget_add_events(window, GDK_BUTTON_PRESS_MASK);
        g_signal_connect(window, "button-press-event", G_CALLBACK(clicked), argv[2]);
        gtk_window_maximize(GTK_WINDOW(window));
        gtk_widget_show_all(window);
        alarm(45);
        gtk_main();
        return 0;
    }
    if (!strcmp(argv[1], "receive")) {
        if (g_strcmp0(g_getenv("WAYLAND_DISPLAY"), "pinleaf-wayland") ||
            g_strcmp0(gdk_display_get_name(gdk_display_get_default()), "pinleaf-wayland") ||
            !g_file_test("/host/pinleaf-isolated", G_FILE_TEST_IS_REGULAR)) return 9;
        GtkWidget *window = gtk_window_new(GTK_WINDOW_TOPLEVEL);
        gtk_window_set_title(GTK_WINDOW(window), "PNG receiver");
        gtk_container_add(GTK_CONTAINER(window), gtk_label_new("Press Enter to read the private guest clipboard."));
        g_signal_connect(window, "key-press-event", G_CALLBACK(clipboard_key), argv[2]);
        gtk_window_fullscreen(GTK_WINDOW(window));
        gtk_widget_show_all(window);
        alarm(12);
        gtk_main();
        return clipboard_result;
    }
    if (!strcmp(argv[1], "show")) {
        card = cairo_image_surface_create_from_png(argv[2]);
        if (cairo_surface_status(card)) { g_printerr("Bad test card %s\n", argv[2]); return 2; }
        GtkWidget *window = gtk_window_new(GTK_WINDOW_TOPLEVEL);
        gtk_window_set_title(GTK_WINDOW(window), "Pinleaf chart");
        gtk_window_set_decorated(GTK_WINDOW(window), FALSE);
        gtk_window_fullscreen(GTK_WINDOW(window));
        g_signal_connect(window, "draw", G_CALLBACK(paint), NULL);
        gtk_widget_show_all(window);
        gtk_main();
        return 0;
    }
    GdkWindow *root = gdk_get_default_root_window();
    GdkPixbuf *snapshot = gdk_pixbuf_get_from_window(root, 0, 0, gdk_window_get_width(root), gdk_window_get_height(root));
    if (!snapshot) return 3;
    if (!strcmp(argv[1], "locate")) return locate(snapshot);
    return gdk_pixbuf_save(snapshot, argv[2], "png", NULL, NULL) ? 0 : 4;
}
