// Test double. Runs only on a private guest D-Bus session with an Xvfb sentinel.
#include <gio/gio.h>
#include <glib-unix.h>
#include <stdio.h>
#include <string.h>
static const char xml[] =
    "<node><interface name='org.freedesktop.portal.Screenshot'><method name='Screenshot'>"
    "<arg type='s' direction='in'/><arg type='a{sv}' direction='in'/><arg type='o' direction='out'/>"
    "</method></interface></node>";
static const char guard_xml[] =
    "<node><interface name='org.freedesktop.ScreenSaver'>"
    "<method name='GetActive'><arg type='b' direction='out'/></method>"
    "<signal name='ActiveChanged'><arg type='b'/></signal></interface>"
    "<interface name='org.freedesktop.portal.Request'><method name='Close'/></interface></node>";
static gboolean lock_scenario, locked;
static guint count;
static void guard_method(GDBusConnection *bus, const gchar *sender, const gchar *object, const gchar *iface,
                         const gchar *method, GVariant *params, GDBusMethodInvocation *reply, gpointer data) {
    (void)bus; (void)sender; (void)object; (void)iface; (void)params; (void)data;
    if (!strcmp(method, "GetActive")) {
        g_print("GetActive %d\n", locked);
        g_dbus_method_invocation_return_value(reply, g_variant_new("(b)", locked));
    } else {
        g_assert_cmpstr(method, ==, "Close");
        g_print("Pending request closed\n");
        g_dbus_method_invocation_return_value(reply, NULL);
    }
}
static void guard_object(GDBusConnection *bus, const char *path, int index) {
    static const GDBusInterfaceVTable api = {.method_call = guard_method};
    GDBusNodeInfo *node = g_dbus_node_info_new_for_xml(guard_xml, NULL);
    g_assert(g_dbus_connection_register_object(bus, path, node->interfaces[index], &api, NULL, NULL, NULL));
    g_dbus_node_info_unref(node);
}
static gboolean toggle(gpointer data) {
    locked = !locked;
    g_dbus_connection_emit_signal(data, NULL, "/org/freedesktop/ScreenSaver", "org.freedesktop.ScreenSaver",
        "ActiveChanged", g_variant_new("(b)", locked), NULL);
    g_print("Private lock signal %d\n", locked);
    return G_SOURCE_CONTINUE;
}
static void guard_acquired(GDBusConnection *bus, const gchar *name, gpointer data) {
    (void)name; (void)data;
    guard_object(bus, "/org/freedesktop/ScreenSaver", 0);
    g_unix_signal_add(SIGUSR1, toggle, bus);
    g_print("Private guard ready\n");
}
static void request(GDBusConnection *bus, const gchar *sender, const gchar *object, const gchar *iface,
                    const gchar *method, GVariant *params, GDBusMethodInvocation *reply, gpointer data) {
    (void)object; (void)iface; (void)method; (void)data;
    const char *parent, *token = NULL;
    GVariant *values = NULL;
    gboolean interactive = FALSE;
    g_variant_get(params, "(&s@a{sv})", &parent, &values);
    g_assert(g_variant_lookup(values, "interactive", "b", &interactive) && interactive);
    g_assert(g_variant_lookup(values, "handle_token", "&s", &token));
    gchar *name = g_strdup(sender + 1);
    g_strdelimit(name, ".", '_');
    gchar *path = g_strdup_printf("/org/freedesktop/portal/desktop/request/%s/%s", name, token);
    g_free(name);
    g_variant_unref(values);
    ++count;
    g_print("Interactive request %u\n", count);
    if (lock_scenario && count == 1) {
        guard_object(bus, path, 1);
        g_dbus_method_invocation_return_value(reply, g_variant_new("(o)", path));
        // Leave this request pending until the client sends Close.
    } else if (!lock_scenario && count == 3) {
        g_dbus_method_invocation_return_dbus_error(reply, "org.freedesktop.portal.Error.NotAllowed", "denied");
    } else {
        g_dbus_method_invocation_return_value(reply, g_variant_new("(o)", path));
        GVariantBuilder results;
        g_variant_builder_init(&results, G_VARIANT_TYPE_VARDICT);
        gboolean cancelled = !lock_scenario && count == 2;
        if (!cancelled) g_variant_builder_add(&results, "{sv}", "uri", g_variant_new_string(
            count == 4 ? "https://invalid.example/not-local.png" : "file:///host/card.png"));
        g_dbus_connection_emit_signal(bus, sender, path, "org.freedesktop.portal.Request", "Response",
            g_variant_new("(ua{sv})", cancelled ? 1u : 0u, &results), NULL);
    }
    g_free(path);
}
static void acquired(GDBusConnection *bus, const gchar *name, gpointer data) {
    (void)name; (void)data;
    static const GDBusInterfaceVTable api = {.method_call = request};
    GDBusNodeInfo *node = g_dbus_node_info_new_for_xml(xml, NULL);
    g_assert(g_dbus_connection_register_object(bus, "/org/freedesktop/portal/desktop", node->interfaces[0], &api, NULL, NULL, NULL));
    g_dbus_node_info_unref(node);
    g_print("Private portal ready\n");
}
int main(void) {
    if (g_strcmp0(g_getenv("PINLEAF_XVFB"), ":93") || !g_getenv("DBUS_SESSION_BUS_ADDRESS") ||
        !g_file_test("/host/pinleaf-isolated", G_FILE_TEST_IS_REGULAR)) return 1;
    lock_scenario = locked = g_getenv("PINLEAF_TEST_GUARD") != NULL;
    if (lock_scenario) g_bus_own_name(G_BUS_TYPE_SESSION, "org.freedesktop.ScreenSaver",
        G_BUS_NAME_OWNER_FLAGS_NONE, NULL, guard_acquired, NULL, NULL, NULL);
    g_bus_own_name(G_BUS_TYPE_SESSION, "org.freedesktop.portal.Desktop", G_BUS_NAME_OWNER_FLAGS_NONE,
        NULL, acquired, NULL, NULL, NULL);
    g_main_loop_run(g_main_loop_new(NULL, FALSE));
}
