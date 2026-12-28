// A single XEmbed socket for a private Xvfb screen. No host display access.
#include <gtk/gtk.h>
#include <gtk/gtkx.h>
#include <gdk/gdkx.h>
#include <X11/Xlib.h>
#include <stdio.h>
static GtkWidget *sock;
static Atom opcode;
static GdkFilterReturn handle(GdkXEvent *raw, GdkEvent *unused, gpointer data) {
    (void)unused; (void)data;
    XEvent *event = raw;
    if (event->type == ClientMessage && event->xclient.message_type == opcode && event->xclient.data.l[1] == 0) {
        gtk_socket_add_id(GTK_SOCKET(sock), (Window)event->xclient.data.l[2]);
        g_print("Embedded tray icon\n");
        return GDK_FILTER_REMOVE;
    }
    return GDK_FILTER_CONTINUE;
}
int main(int argc, char **argv) {
    if (g_strcmp0(g_getenv("DISPLAY"), ":93") || !g_getenv("PINLEAF_XVFB") ||
        !g_file_test("/host/pinleaf-isolated", G_FILE_TEST_EXISTS)) return 2;
    gtk_init(&argc, &argv);
    GtkWidget *panel = gtk_window_new(GTK_WINDOW_TOPLEVEL);
    gtk_window_set_title(GTK_WINDOW(panel), "Guest tray");
    gtk_window_set_decorated(GTK_WINDOW(panel), FALSE);
    gtk_window_set_keep_above(GTK_WINDOW(panel), TRUE);
    gtk_window_move(GTK_WINDOW(panel), 40, 40);
    sock = gtk_socket_new();
    gtk_widget_set_size_request(sock, 36, 36);
    gtk_container_add(GTK_CONTAINER(panel), sock);
    gtk_widget_show_all(panel);
    Window owner = GDK_WINDOW_XID(gtk_widget_get_window(panel));
    Display *d = GDK_DISPLAY_XDISPLAY(gdk_display_get_default());
    Atom manager = XInternAtom(d, "MANAGER", False);
    Atom selection = XInternAtom(d, "_NET_SYSTEM_TRAY_S0", False);
    opcode = XInternAtom(d, "_NET_SYSTEM_TRAY_OPCODE", False);
    if (XGetSelectionOwner(d, selection) != None) return 3;
    gdk_window_add_filter(NULL, handle, NULL);
    XSetSelectionOwner(d, selection, owner, CurrentTime);
    XEvent e = {0};
    e.xclient.type = ClientMessage;
    e.xclient.window = DefaultRootWindow(d);
    e.xclient.message_type = manager;
    e.xclient.format = 32;
    e.xclient.data.l[0] = CurrentTime;
    e.xclient.data.l[1] = selection;
    e.xclient.data.l[2] = owner;
    XSendEvent(d, DefaultRootWindow(d), False, StructureNotifyMask, &e);
    XFlush(d);
    gtk_main();
}
