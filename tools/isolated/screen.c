// Test helper for a disposable Xvfb display only. No real user session may be attached.
#include <gtk/gtk.h>
#include <stdlib.h>
#include <string.h>
static cairo_surface_t *card;
static gboolean paint(GtkWidget *widget, cairo_t *cr, gpointer user) {
    (void)widget; (void)user;
    cairo_set_source_surface(cr, card, 0, 0);
    cairo_paint(cr);
    return TRUE;
}
int main(int argc, char **argv) {
    if (argc != 3 || g_strcmp0(getenv("PINLEAF_XVFB"), getenv("DISPLAY")) ||
        !getenv("PINLEAF_XVFB") || !g_file_test("/host/debian.tar", G_FILE_TEST_EXISTS)) return 8;
    gtk_init(&argc, &argv);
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
    return gdk_pixbuf_save(snapshot, argv[2], "png", NULL, NULL) ? 0 : 4;
}
