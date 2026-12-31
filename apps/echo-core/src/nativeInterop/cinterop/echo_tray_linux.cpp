#include "echo_tray.h"

#include <dbus/dbus.h>
#include <fcntl.h>
#include <poll.h>
#include <pthread.h>
#include <signal.h>
#include <sys/eventfd.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <cerrno>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <deque>
#include <string>
#include <utility>
#include <vector>

namespace {

constexpr const char *watcher_service = "org.kde.StatusNotifierWatcher";
constexpr const char *watcher_path = "/StatusNotifierWatcher";
constexpr const char *watcher_interface = "org.kde.StatusNotifierWatcher";
constexpr const char *item_path = "/StatusNotifierItem";
constexpr const char *item_interface = "org.kde.StatusNotifierItem";
constexpr const char *menu_path = "/Menu";
constexpr const char *menu_interface = "com.canonical.dbusmenu";
constexpr const char *properties_interface = "org.freedesktop.DBus.Properties";
constexpr const char *introspectable_interface = "org.freedesktop.DBus.Introspectable";

struct MenuItem {
    int parent_id = 0;
    int id = 0;
    int type = 0; // 0 item, 1 submenu, 2 separator, 3 checkbox, 4 radio
    std::string label;
    bool enabled = true;
    bool checked = false;
};

struct TrayEvent {
    int type = 0;
    int item_id = 0;
};

struct Tray {
    std::atomic<int> refcount{1};
    DBusConnection *connection = nullptr;
    int dbus_fd = -1;
    int wake_fd = -1;
    std::atomic<bool> closing{false};
    pthread_mutex_t wait_mutex = PTHREAD_MUTEX_INITIALIZER;
    std::string service;
    std::string title;
    std::string tooltip;
    std::vector<unsigned char> icon_argb;
    int icon_width = 0;
    int icon_height = 0;
    std::vector<MenuItem> menu;
    std::vector<MenuItem> committed_menu;
    uint32_t revision = 1;
    std::string activation_token;
    std::deque<TrayEvent> events;
};

struct TraySlot {
    uintptr_t id;
    Tray *tray;
};

pthread_mutex_t g_trays_mutex = PTHREAD_MUTEX_INITIALIZER;
std::vector<TraySlot> g_trays;
uintptr_t g_next_tray_handle = 1;

void release_tray(Tray *tray) {
    if (tray && tray->refcount.fetch_sub(1, std::memory_order_acq_rel) == 1) {
        pthread_mutex_destroy(&tray->wait_mutex);
        delete tray;
    }
}

struct TrayRef {
    Tray *ptr = nullptr;
    explicit TrayRef(Tray *p) : ptr(p) {}
    ~TrayRef() { release_tray(ptr); }
    TrayRef(const TrayRef &) = delete;
    TrayRef &operator=(const TrayRef &) = delete;
    Tray *get() const { return ptr; }
    Tray *operator->() const { return ptr; }
    explicit operator bool() const { return ptr != nullptr; }
};

struct PthreadLock {
    pthread_mutex_t *mutex;
    explicit PthreadLock(pthread_mutex_t *m) : mutex(m) { pthread_mutex_lock(mutex); }
    ~PthreadLock() { pthread_mutex_unlock(mutex); }
    PthreadLock(const PthreadLock &) = delete;
    PthreadLock &operator=(const PthreadLock &) = delete;
};

TrayRef lookup_tray(void *raw) {
    if (!raw) return TrayRef(nullptr);
    const uintptr_t id = reinterpret_cast<uintptr_t>(raw);
    PthreadLock lock(&g_trays_mutex);
    for (const TraySlot &slot : g_trays) {
        if (slot.id == id) {
            slot.tray->refcount.fetch_add(1, std::memory_order_relaxed);
            return TrayRef(slot.tray);
        }
    }
    return TrayRef(nullptr);
}

void wake_tray_fd(Tray *tray) {
    if (!tray || tray->wake_fd < 0) return;
    const uint64_t one = 1;
    const ssize_t ignored = write(tray->wake_fd, &one, sizeof(one));
    (void)ignored;
}

char *copy_string(const char *value) {
    if (!value) return nullptr;
    const size_t length = std::strlen(value) + 1;
    char *result = static_cast<char *>(std::malloc(length));
    if (result) std::memcpy(result, value, length);
    return result;
}

void set_error(char **output, const char *message) {
    if (output) *output = copy_string(message ? message : "Unknown tray error");
}

bool watcher_available() {
    DBusError error;
    dbus_error_init(&error);
    DBusConnection *bus = dbus_bus_get(DBUS_BUS_SESSION, &error);
    if (!bus) {
        dbus_error_free(&error);
        return false;
    }
    const dbus_bool_t owned = dbus_bus_name_has_owner(bus, watcher_service, &error);
    const bool ok = !dbus_error_is_set(&error) && owned;
    dbus_error_free(&error);
    dbus_connection_unref(bus);
    return ok;
}

bool set_icon(Tray *tray, const unsigned char *pixels, int width, int height, int stride) {
    std::vector<unsigned char> next_argb;
    int next_width = 0;
    int next_height = 0;
    if (pixels && width > 0 && height > 0 && stride >= width * 4) {
        next_argb.resize(static_cast<size_t>(width) * static_cast<size_t>(height) * 4u);
        for (int y = 0; y < height; ++y) {
            const unsigned char *source = pixels + static_cast<size_t>(y) * static_cast<size_t>(stride);
            unsigned char *target = next_argb.data() +
                static_cast<size_t>(y) * static_cast<size_t>(width) * 4u;
            for (int x = 0; x < width; ++x) {
                const unsigned char b = source[x * 4 + 0];
                const unsigned char g = source[x * 4 + 1];
                const unsigned char r = source[x * 4 + 2];
                const unsigned char a = source[x * 4 + 3];
                target[x * 4 + 0] = a;
                target[x * 4 + 1] = r;
                target[x * 4 + 2] = g;
                target[x * 4 + 3] = b;
            }
        }
        next_width = width;
        next_height = height;
    }
    const bool changed =
        tray->icon_width != next_width ||
        tray->icon_height != next_height ||
        tray->icon_argb != next_argb;
    if (changed) {
        tray->icon_argb = std::move(next_argb);
        tray->icon_width = next_width;
        tray->icon_height = next_height;
    }
    return changed;
}

DBusMessage *empty_reply(DBusMessage *message) {
    return dbus_message_new_method_return(message);
}

DBusMessage *error_reply(DBusMessage *message, const char *name, const char *text) {
    return dbus_message_new_error(message, name, text);
}

bool append_variant_string(DBusMessageIter *dictionary, const char *name, const std::string &value) {
    DBusMessageIter entry;
    DBusMessageIter variant;
    const char *key = name;
    const char *raw = value.c_str();
    return dbus_message_iter_open_container(dictionary, DBUS_TYPE_DICT_ENTRY, nullptr, &entry) &&
        dbus_message_iter_append_basic(&entry, DBUS_TYPE_STRING, &key) &&
        dbus_message_iter_open_container(&entry, DBUS_TYPE_VARIANT, "s", &variant) &&
        dbus_message_iter_append_basic(&variant, DBUS_TYPE_STRING, &raw) &&
        dbus_message_iter_close_container(&entry, &variant) &&
        dbus_message_iter_close_container(dictionary, &entry);
}

bool append_variant_bool(DBusMessageIter *dictionary, const char *name, bool value) {
    DBusMessageIter entry;
    DBusMessageIter variant;
    const char *key = name;
    dbus_bool_t raw = value;
    return dbus_message_iter_open_container(dictionary, DBUS_TYPE_DICT_ENTRY, nullptr, &entry) &&
        dbus_message_iter_append_basic(&entry, DBUS_TYPE_STRING, &key) &&
        dbus_message_iter_open_container(&entry, DBUS_TYPE_VARIANT, "b", &variant) &&
        dbus_message_iter_append_basic(&variant, DBUS_TYPE_BOOLEAN, &raw) &&
        dbus_message_iter_close_container(&entry, &variant) &&
        dbus_message_iter_close_container(dictionary, &entry);
}

bool append_variant_int(DBusMessageIter *dictionary, const char *name, int value) {
    DBusMessageIter entry;
    DBusMessageIter variant;
    const char *key = name;
    dbus_int32_t raw = value;
    return dbus_message_iter_open_container(dictionary, DBUS_TYPE_DICT_ENTRY, nullptr, &entry) &&
        dbus_message_iter_append_basic(&entry, DBUS_TYPE_STRING, &key) &&
        dbus_message_iter_open_container(&entry, DBUS_TYPE_VARIANT, "i", &variant) &&
        dbus_message_iter_append_basic(&variant, DBUS_TYPE_INT32, &raw) &&
        dbus_message_iter_close_container(&entry, &variant) &&
        dbus_message_iter_close_container(dictionary, &entry);
}

bool append_icon_pixmap_value(DBusMessageIter *target, const Tray *tray) {
    DBusMessageIter array;
    if (!dbus_message_iter_open_container(target, DBUS_TYPE_ARRAY, "(iiay)", &array)) return false;
    if (!tray->icon_argb.empty()) {
        DBusMessageIter structure;
        DBusMessageIter bytes;
        dbus_int32_t width = tray->icon_width;
        dbus_int32_t height = tray->icon_height;
        const unsigned char *data = tray->icon_argb.data();
        const int length = static_cast<int>(tray->icon_argb.size());
        if (!dbus_message_iter_open_container(&array, DBUS_TYPE_STRUCT, nullptr, &structure) ||
            !dbus_message_iter_append_basic(&structure, DBUS_TYPE_INT32, &width) ||
            !dbus_message_iter_append_basic(&structure, DBUS_TYPE_INT32, &height) ||
            !dbus_message_iter_open_container(&structure, DBUS_TYPE_ARRAY, "y", &bytes) ||
            !dbus_message_iter_append_fixed_array(&bytes, DBUS_TYPE_BYTE, &data, length) ||
            !dbus_message_iter_close_container(&structure, &bytes) ||
            !dbus_message_iter_close_container(&array, &structure)) {
            return false;
        }
    }
    return dbus_message_iter_close_container(target, &array);
}

bool append_variant_icon_pixmap(DBusMessageIter *dictionary, const char *name, const Tray *tray) {
    DBusMessageIter entry;
    DBusMessageIter variant;
    const char *key = name;
    return dbus_message_iter_open_container(dictionary, DBUS_TYPE_DICT_ENTRY, nullptr, &entry) &&
        dbus_message_iter_append_basic(&entry, DBUS_TYPE_STRING, &key) &&
        dbus_message_iter_open_container(&entry, DBUS_TYPE_VARIANT, "a(iiay)", &variant) &&
        append_icon_pixmap_value(&variant, tray) &&
        dbus_message_iter_close_container(&entry, &variant) &&
        dbus_message_iter_close_container(dictionary, &entry);
}

bool append_variant_path(DBusMessageIter *dictionary, const char *name, const char *path) {
    DBusMessageIter entry;
    DBusMessageIter variant;
    const char *key = name;
    const char *raw = path;
    return dbus_message_iter_open_container(dictionary, DBUS_TYPE_DICT_ENTRY, nullptr, &entry) &&
        dbus_message_iter_append_basic(&entry, DBUS_TYPE_STRING, &key) &&
        dbus_message_iter_open_container(&entry, DBUS_TYPE_VARIANT, "o", &variant) &&
        dbus_message_iter_append_basic(&variant, DBUS_TYPE_OBJECT_PATH, &raw) &&
        dbus_message_iter_close_container(&entry, &variant) &&
        dbus_message_iter_close_container(dictionary, &entry);
}

bool append_tooltip_variant(DBusMessageIter *dictionary, const Tray *tray) {
    DBusMessageIter entry;
    DBusMessageIter variant;
    DBusMessageIter structure;
    const char *key = "ToolTip";
    const char *empty = "";
    const char *title = tray->title.c_str();
    const char *tooltip = tray->tooltip.c_str();
    return dbus_message_iter_open_container(dictionary, DBUS_TYPE_DICT_ENTRY, nullptr, &entry) &&
        dbus_message_iter_append_basic(&entry, DBUS_TYPE_STRING, &key) &&
        dbus_message_iter_open_container(&entry, DBUS_TYPE_VARIANT, "(sa(iiay)ss)", &variant) &&
        dbus_message_iter_open_container(&variant, DBUS_TYPE_STRUCT, nullptr, &structure) &&
        dbus_message_iter_append_basic(&structure, DBUS_TYPE_STRING, &empty) &&
        append_icon_pixmap_value(&structure, tray) &&
        dbus_message_iter_append_basic(&structure, DBUS_TYPE_STRING, &title) &&
        dbus_message_iter_append_basic(&structure, DBUS_TYPE_STRING, &tooltip) &&
        dbus_message_iter_close_container(&variant, &structure) &&
        dbus_message_iter_close_container(&entry, &variant) &&
        dbus_message_iter_close_container(dictionary, &entry);
}

bool append_item_properties(DBusMessageIter *dictionary, const MenuItem &item) {
    if (item.type == 2) return append_variant_string(dictionary, "type", "separator");
    bool ok = append_variant_string(dictionary, "label", item.label);
    ok = ok && append_variant_bool(dictionary, "enabled", item.enabled);
    ok = ok && append_variant_bool(dictionary, "visible", true);
    if (item.type == 1) ok = ok && append_variant_string(dictionary, "children-display", "submenu");
    if (item.type == 3 || item.type == 4) {
        ok = ok && append_variant_string(
            dictionary, "toggle-type", item.type == 4 ? "radio" : "checkmark");
        ok = ok && append_variant_int(dictionary, "toggle-state", item.checked ? 1 : 0);
    }
    return ok;
}

const MenuItem *find_item(const Tray *tray, int id) {
    for (const MenuItem &item : tray->menu) if (item.id == id) return &item;
    return nullptr;
}

bool append_layout_node(DBusMessageIter *target, const Tray *tray, int id, int depth) {
    DBusMessageIter structure;
    DBusMessageIter properties;
    DBusMessageIter children;
    dbus_int32_t raw_id = id;
    if (!dbus_message_iter_open_container(target, DBUS_TYPE_STRUCT, nullptr, &structure) ||
        !dbus_message_iter_append_basic(&structure, DBUS_TYPE_INT32, &raw_id) ||
        !dbus_message_iter_open_container(&structure, DBUS_TYPE_ARRAY, "{sv}", &properties)) {
        return false;
    }
    const MenuItem *item = id == 0 ? nullptr : find_item(tray, id);
    if (id == 0) {
        if (!append_variant_string(&properties, "children-display", "submenu")) return false;
    } else if (item && !append_item_properties(&properties, *item)) {
        return false;
    }
    if (!dbus_message_iter_close_container(&structure, &properties) ||
        !dbus_message_iter_open_container(&structure, DBUS_TYPE_ARRAY, "v", &children)) {
        return false;
    }
    if (depth != 0) {
        for (const MenuItem &child : tray->menu) {
            if (child.parent_id != id) continue;
            DBusMessageIter variant;
            if (!dbus_message_iter_open_container(&children, DBUS_TYPE_VARIANT, "(ia{sv}av)", &variant) ||
                !append_layout_node(&variant, tray, child.id, depth < 0 ? -1 : depth - 1) ||
                !dbus_message_iter_close_container(&children, &variant)) {
                return false;
            }
        }
    }
    return dbus_message_iter_close_container(&structure, &children) &&
        dbus_message_iter_close_container(target, &structure);
}

DBusMessage *item_get_all(DBusMessage *message, Tray *tray) {
    DBusMessage *reply = dbus_message_new_method_return(message);
    DBusMessageIter arguments;
    DBusMessageIter dictionary;
    dbus_message_iter_init_append(reply, &arguments);
    if (!dbus_message_iter_open_container(&arguments, DBUS_TYPE_ARRAY, "{sv}", &dictionary)) {
        dbus_message_unref(reply);
        return nullptr;
    }
    bool ok = true;
    ok = ok && append_variant_string(&dictionary, "Category", "ApplicationStatus");
    ok = ok && append_variant_string(&dictionary, "Id", "echo");
    ok = ok && append_variant_string(&dictionary, "Title", tray->title);
    ok = ok && append_variant_string(&dictionary, "Status", "Active");
    ok = ok && append_variant_string(&dictionary, "IconName", "");
    ok = ok && append_variant_icon_pixmap(&dictionary, "IconPixmap", tray);
    ok = ok && append_variant_string(&dictionary, "AttentionIconName", "");
    ok = ok && append_variant_string(&dictionary, "OverlayIconName", "");
    ok = ok && append_variant_path(&dictionary, "Menu", menu_path);
    ok = ok && append_variant_bool(&dictionary, "ItemIsMenu", false);
    ok = ok && append_tooltip_variant(&dictionary, tray);
    ok = ok && dbus_message_iter_close_container(&arguments, &dictionary);
    if (!ok) {
        dbus_message_unref(reply);
        return nullptr;
    }
    return reply;
}

DBusMessage *item_get(DBusMessage *message, Tray *tray, const char *property) {
    DBusMessage *reply = dbus_message_new_method_return(message);
    DBusMessageIter arguments;
    DBusMessageIter variant;
    dbus_message_iter_init_append(reply, &arguments);
    if (std::strcmp(property, "Category") == 0 || std::strcmp(property, "Id") == 0 ||
        std::strcmp(property, "Title") == 0 || std::strcmp(property, "Status") == 0 ||
        std::strcmp(property, "IconName") == 0 || std::strcmp(property, "AttentionIconName") == 0 ||
        std::strcmp(property, "OverlayIconName") == 0) {
        const std::string value =
            std::strcmp(property, "Category") == 0 ? "ApplicationStatus" :
            std::strcmp(property, "Id") == 0 ? "echo" :
            std::strcmp(property, "Title") == 0 ? tray->title :
            std::strcmp(property, "Status") == 0 ? "Active" : "";
        const char *raw = value.c_str();
        if (!dbus_message_iter_open_container(&arguments, DBUS_TYPE_VARIANT, "s", &variant) ||
            !dbus_message_iter_append_basic(&variant, DBUS_TYPE_STRING, &raw) ||
            !dbus_message_iter_close_container(&arguments, &variant)) {
            dbus_message_unref(reply);
            return nullptr;
        }
        return reply;
    }
    if (std::strcmp(property, "IconPixmap") == 0) {
        if (!dbus_message_iter_open_container(&arguments, DBUS_TYPE_VARIANT, "a(iiay)", &variant) ||
            !append_icon_pixmap_value(&variant, tray) ||
            !dbus_message_iter_close_container(&arguments, &variant)) {
            dbus_message_unref(reply);
            return nullptr;
        }
        return reply;
    }
    if (std::strcmp(property, "Menu") == 0) {
        const char *raw = menu_path;
        if (!dbus_message_iter_open_container(&arguments, DBUS_TYPE_VARIANT, "o", &variant) ||
            !dbus_message_iter_append_basic(&variant, DBUS_TYPE_OBJECT_PATH, &raw) ||
            !dbus_message_iter_close_container(&arguments, &variant)) {
            dbus_message_unref(reply);
            return nullptr;
        }
        return reply;
    }
    if (std::strcmp(property, "ItemIsMenu") == 0) {
        dbus_bool_t raw = false;
        if (!dbus_message_iter_open_container(&arguments, DBUS_TYPE_VARIANT, "b", &variant) ||
            !dbus_message_iter_append_basic(&variant, DBUS_TYPE_BOOLEAN, &raw) ||
            !dbus_message_iter_close_container(&arguments, &variant)) {
            dbus_message_unref(reply);
            return nullptr;
        }
        return reply;
    }
    dbus_message_unref(reply);
    return error_reply(message, DBUS_ERROR_UNKNOWN_PROPERTY, "Unknown tray property");
}

const char *item_xml =
    "<node>"
    "<interface name='org.freedesktop.DBus.Introspectable'><method name='Introspect'><arg direction='out' type='s'/></method></interface>"
    "<interface name='org.freedesktop.DBus.Properties'><method name='Get'><arg direction='in' type='s'/><arg direction='in' type='s'/><arg direction='out' type='v'/></method><method name='GetAll'><arg direction='in' type='s'/><arg direction='out' type='a{sv}'/></method></interface>"
    "<interface name='org.kde.StatusNotifierItem'>"
    "<method name='ContextMenu'><arg direction='in' type='i'/><arg direction='in' type='i'/></method>"
    "<method name='Activate'><arg direction='in' type='i'/><arg direction='in' type='i'/></method>"
    "<method name='SecondaryActivate'><arg direction='in' type='i'/><arg direction='in' type='i'/></method>"
    "<method name='Scroll'><arg direction='in' type='i'/><arg direction='in' type='s'/></method>"
    "<method name='ProvideXdgActivationToken'><arg direction='in' type='s'/></method>"
    "<property name='Category' type='s' access='read'/><property name='Id' type='s' access='read'/><property name='Title' type='s' access='read'/><property name='Status' type='s' access='read'/><property name='IconName' type='s' access='read'/><property name='IconPixmap' type='a(iiay)' access='read'/><property name='Menu' type='o' access='read'/><property name='ItemIsMenu' type='b' access='read'/><property name='ToolTip' type='(sa(iiay)ss)' access='read'/>"
    "</interface></node>";

const char *menu_xml =
    "<node>"
    "<interface name='org.freedesktop.DBus.Introspectable'><method name='Introspect'><arg direction='out' type='s'/></method></interface>"
    "<interface name='org.freedesktop.DBus.Properties'><method name='Get'><arg direction='in' type='s'/><arg direction='in' type='s'/><arg direction='out' type='v'/></method><method name='GetAll'><arg direction='in' type='s'/><arg direction='out' type='a{sv}'/></method></interface>"
    "<interface name='com.canonical.dbusmenu'>"
    "<property name='Version' type='u' access='read'/>"
    "<property name='TextDirection' type='s' access='read'/>"
    "<property name='Status' type='s' access='read'/>"
    "<property name='IconThemePath' type='as' access='read'/>"
    "<method name='GetLayout'><arg direction='in' type='i'/><arg direction='in' type='i'/><arg direction='in' type='as'/><arg direction='out' type='u'/><arg direction='out' type='(ia{sv}av)'/></method>"
    "<method name='GetGroupProperties'><arg direction='in' type='ai'/><arg direction='in' type='as'/><arg direction='out' type='a(ia{sv})'/></method>"
    "<method name='GetProperty'><arg direction='in' type='i'/><arg direction='in' type='s'/><arg direction='out' type='v'/></method>"
    "<method name='Event'><arg direction='in' type='i'/><arg direction='in' type='s'/><arg direction='in' type='v'/><arg direction='in' type='u'/></method>"
    "<method name='AboutToShow'><arg direction='in' type='i'/><arg direction='out' type='b'/></method>"
    "<signal name='ItemsPropertiesUpdated'><arg type='a(ia{sv})'/><arg type='a(ias)'/></signal>"
    "<signal name='LayoutUpdated'><arg type='u'/><arg type='i'/></signal>"
    "</interface></node>";

DBusHandlerResult handle_item(DBusConnection *connection, DBusMessage *message, void *data) {
    Tray *tray = static_cast<Tray *>(data);
    DBusMessage *reply = nullptr;
    const char *interface = dbus_message_get_interface(message);
    const char *member = dbus_message_get_member(message);
    if (!interface || !member) return DBUS_HANDLER_RESULT_NOT_YET_HANDLED;
    if (std::strcmp(interface, introspectable_interface) == 0 && std::strcmp(member, "Introspect") == 0) {
        reply = dbus_message_new_method_return(message);
        const char *xml = item_xml;
        dbus_message_append_args(reply, DBUS_TYPE_STRING, &xml, DBUS_TYPE_INVALID);
    } else if (std::strcmp(interface, properties_interface) == 0 && std::strcmp(member, "GetAll") == 0) {
        reply = item_get_all(message, tray);
    } else if (std::strcmp(interface, properties_interface) == 0 && std::strcmp(member, "Get") == 0) {
        DBusError error;
        dbus_error_init(&error);
        const char *requested_interface = nullptr;
        const char *property = nullptr;
        if (dbus_message_get_args(message, &error, DBUS_TYPE_STRING, &requested_interface,
                DBUS_TYPE_STRING, &property, DBUS_TYPE_INVALID) &&
            requested_interface && std::strcmp(requested_interface, item_interface) == 0) {
            reply = item_get(message, tray, property);
        } else {
            reply = error_reply(message, DBUS_ERROR_INVALID_ARGS, "Invalid property request");
        }
        dbus_error_free(&error);
    } else if (std::strcmp(interface, item_interface) == 0) {
        if (std::strcmp(member, "ProvideXdgActivationToken") == 0) {
            DBusError error;
            dbus_error_init(&error);
            const char *token = nullptr;
            if (dbus_message_get_args(
                    message, &error, DBUS_TYPE_STRING, &token, DBUS_TYPE_INVALID) &&
                token && *token) {
                tray->activation_token = token;
                setenv("KTNATIVE_XDG_ACTIVATION_TOKEN", token, 1);
            }
            dbus_error_free(&error);
        } else if (std::strcmp(member, "Activate") == 0) {
            tray->events.push_back({1, 0});
        } else if (std::strcmp(member, "SecondaryActivate") == 0) {
            tray->events.push_back({2, 0});
        } else if (std::strcmp(member, "ContextMenu") == 0) {
            tray->events.push_back({3, 0});
        }
        reply = empty_reply(message);
    }
    if (!reply) return DBUS_HANDLER_RESULT_NOT_YET_HANDLED;
    dbus_connection_send(connection, reply, nullptr);
    dbus_message_unref(reply);
    return DBUS_HANDLER_RESULT_HANDLED;
}

DBusMessage *menu_get_layout(DBusMessage *message, Tray *tray) {
    DBusMessageIter input;
    dbus_int32_t parent = 0;
    dbus_int32_t depth = -1;
    if (!dbus_message_iter_init(message, &input) || dbus_message_iter_get_arg_type(&input) != DBUS_TYPE_INT32) {
        return error_reply(message, DBUS_ERROR_INVALID_ARGS, "Invalid GetLayout request");
    }
    dbus_message_iter_get_basic(&input, &parent);
    dbus_message_iter_next(&input);
    if (dbus_message_iter_get_arg_type(&input) == DBUS_TYPE_INT32) dbus_message_iter_get_basic(&input, &depth);
    if (parent != 0 && !find_item(tray, parent)) {
        return error_reply(message, DBUS_ERROR_INVALID_ARGS, "Unknown menu parent");
    }
    DBusMessage *reply = dbus_message_new_method_return(message);
    DBusMessageIter output;
    dbus_message_iter_init_append(reply, &output);
    dbus_uint32_t revision = tray->revision;
    if (!dbus_message_iter_append_basic(&output, DBUS_TYPE_UINT32, &revision) ||
        !append_layout_node(&output, tray, parent, depth)) {
        dbus_message_unref(reply);
        return nullptr;
    }
    return reply;
}

DBusMessage *menu_get_property(DBusMessage *message, Tray *tray) {
    DBusError error;
    dbus_error_init(&error);
    dbus_int32_t id = 0;
    const char *name = nullptr;
    if (!dbus_message_get_args(message, &error, DBUS_TYPE_INT32, &id,
            DBUS_TYPE_STRING, &name, DBUS_TYPE_INVALID)) {
        dbus_error_free(&error);
        return error_reply(message, DBUS_ERROR_INVALID_ARGS, "Invalid GetProperty request");
    }
    dbus_error_free(&error);
    const MenuItem *item = find_item(tray, id);
    if (!item) return error_reply(message, DBUS_ERROR_INVALID_ARGS, "Unknown menu item");
    DBusMessage *reply = dbus_message_new_method_return(message);
    DBusMessageIter output;
    DBusMessageIter variant;
    dbus_message_iter_init_append(reply, &output);
    if (std::strcmp(name, "label") == 0 || std::strcmp(name, "type") == 0 ||
        std::strcmp(name, "children-display") == 0 || std::strcmp(name, "toggle-type") == 0) {
        const std::string value =
            std::strcmp(name, "label") == 0 ? item->label :
            std::strcmp(name, "type") == 0 ? (item->type == 2 ? "separator" : "") :
            std::strcmp(name, "children-display") == 0 ? (item->type == 1 ? "submenu" : "") :
            item->type == 4 ? "radio" : item->type == 3 ? "checkmark" : "";
        const char *raw = value.c_str();
        dbus_message_iter_open_container(&output, DBUS_TYPE_VARIANT, "s", &variant);
        dbus_message_iter_append_basic(&variant, DBUS_TYPE_STRING, &raw);
        dbus_message_iter_close_container(&output, &variant);
    } else if (std::strcmp(name, "enabled") == 0 || std::strcmp(name, "visible") == 0) {
        dbus_bool_t raw = std::strcmp(name, "visible") == 0 || item->enabled;
        dbus_message_iter_open_container(&output, DBUS_TYPE_VARIANT, "b", &variant);
        dbus_message_iter_append_basic(&variant, DBUS_TYPE_BOOLEAN, &raw);
        dbus_message_iter_close_container(&output, &variant);
    } else if (std::strcmp(name, "toggle-state") == 0) {
        dbus_int32_t raw = item->checked ? 1 : 0;
        dbus_message_iter_open_container(&output, DBUS_TYPE_VARIANT, "i", &variant);
        dbus_message_iter_append_basic(&variant, DBUS_TYPE_INT32, &raw);
        dbus_message_iter_close_container(&output, &variant);
    } else {
        dbus_message_unref(reply);
        return error_reply(message, DBUS_ERROR_UNKNOWN_PROPERTY, "Unknown menu property");
    }
    return reply;
}

DBusMessage *menu_get_group_properties(DBusMessage *message, Tray *tray) {
    DBusMessageIter input;
    if (!dbus_message_iter_init(message, &input) || dbus_message_iter_get_arg_type(&input) != DBUS_TYPE_ARRAY) {
        return error_reply(message, DBUS_ERROR_INVALID_ARGS, "Invalid GetGroupProperties request");
    }
    DBusMessage *reply = dbus_message_new_method_return(message);
    DBusMessageIter output;
    DBusMessageIter array;
    dbus_message_iter_init_append(reply, &output);
    dbus_message_iter_open_container(&output, DBUS_TYPE_ARRAY, "(ia{sv})", &array);
    DBusMessageIter ids;
    dbus_message_iter_recurse(&input, &ids);
    while (dbus_message_iter_get_arg_type(&ids) == DBUS_TYPE_INT32) {
        dbus_int32_t id = 0;
        dbus_message_iter_get_basic(&ids, &id);
        const MenuItem *item = find_item(tray, id);
        if (item) {
            DBusMessageIter structure;
            DBusMessageIter properties;
            dbus_message_iter_open_container(&array, DBUS_TYPE_STRUCT, nullptr, &structure);
            dbus_message_iter_append_basic(&structure, DBUS_TYPE_INT32, &id);
            dbus_message_iter_open_container(&structure, DBUS_TYPE_ARRAY, "{sv}", &properties);
            append_item_properties(&properties, *item);
            dbus_message_iter_close_container(&structure, &properties);
            dbus_message_iter_close_container(&array, &structure);
        }
        dbus_message_iter_next(&ids);
    }
    dbus_message_iter_close_container(&output, &array);
    return reply;
}

DBusMessage *menu_properties_get_all(DBusMessage *message) {
    DBusMessage *reply = dbus_message_new_method_return(message);
    DBusMessageIter arguments;
    DBusMessageIter dictionary;
    dbus_message_iter_init_append(reply, &arguments);
    if (!dbus_message_iter_open_container(&arguments, DBUS_TYPE_ARRAY, "{sv}", &dictionary)) {
        dbus_message_unref(reply);
        return nullptr;
    }
    DBusMessageIter version_entry;
    DBusMessageIter version_variant;
    const char *version_key = "Version";
    dbus_uint32_t version = 3;
    bool ok = dbus_message_iter_open_container(&dictionary, DBUS_TYPE_DICT_ENTRY, nullptr, &version_entry) &&
        dbus_message_iter_append_basic(&version_entry, DBUS_TYPE_STRING, &version_key) &&
        dbus_message_iter_open_container(&version_entry, DBUS_TYPE_VARIANT, "u", &version_variant) &&
        dbus_message_iter_append_basic(&version_variant, DBUS_TYPE_UINT32, &version) &&
        dbus_message_iter_close_container(&version_entry, &version_variant) &&
        dbus_message_iter_close_container(&dictionary, &version_entry);
    ok = ok && append_variant_string(&dictionary, "TextDirection", "ltr");
    ok = ok && append_variant_string(&dictionary, "Status", "normal");
    DBusMessageIter icon_entry;
    DBusMessageIter icon_variant;
    DBusMessageIter icon_array;
    const char *icon_key = "IconThemePath";
    ok = ok &&
        dbus_message_iter_open_container(&dictionary, DBUS_TYPE_DICT_ENTRY, nullptr, &icon_entry) &&
        dbus_message_iter_append_basic(&icon_entry, DBUS_TYPE_STRING, &icon_key) &&
        dbus_message_iter_open_container(&icon_entry, DBUS_TYPE_VARIANT, "as", &icon_variant) &&
        dbus_message_iter_open_container(&icon_variant, DBUS_TYPE_ARRAY, "s", &icon_array) &&
        dbus_message_iter_close_container(&icon_variant, &icon_array) &&
        dbus_message_iter_close_container(&icon_entry, &icon_variant) &&
        dbus_message_iter_close_container(&dictionary, &icon_entry);
    ok = ok && dbus_message_iter_close_container(&arguments, &dictionary);
    if (!ok) {
        dbus_message_unref(reply);
        return nullptr;
    }
    return reply;
}

DBusMessage *menu_properties_get(DBusMessage *message, const char *property) {
    DBusMessage *reply = dbus_message_new_method_return(message);
    DBusMessageIter arguments;
    DBusMessageIter variant;
    dbus_message_iter_init_append(reply, &arguments);
    if (std::strcmp(property, "Version") == 0) {
        dbus_uint32_t version = 3;
        dbus_message_iter_open_container(&arguments, DBUS_TYPE_VARIANT, "u", &variant);
        dbus_message_iter_append_basic(&variant, DBUS_TYPE_UINT32, &version);
        dbus_message_iter_close_container(&arguments, &variant);
        return reply;
    }
    if (std::strcmp(property, "TextDirection") == 0 || std::strcmp(property, "Status") == 0) {
        const char *value = std::strcmp(property, "TextDirection") == 0 ? "ltr" : "normal";
        dbus_message_iter_open_container(&arguments, DBUS_TYPE_VARIANT, "s", &variant);
        dbus_message_iter_append_basic(&variant, DBUS_TYPE_STRING, &value);
        dbus_message_iter_close_container(&arguments, &variant);
        return reply;
    }
    if (std::strcmp(property, "IconThemePath") == 0) {
        DBusMessageIter array;
        dbus_message_iter_open_container(&arguments, DBUS_TYPE_VARIANT, "as", &variant);
        dbus_message_iter_open_container(&variant, DBUS_TYPE_ARRAY, "s", &array);
        dbus_message_iter_close_container(&variant, &array);
        dbus_message_iter_close_container(&arguments, &variant);
        return reply;
    }
    dbus_message_unref(reply);
    return error_reply(message, DBUS_ERROR_UNKNOWN_PROPERTY, "Unknown dbusmenu property");
}

DBusHandlerResult handle_menu(DBusConnection *connection, DBusMessage *message, void *data) {
    Tray *tray = static_cast<Tray *>(data);
    DBusMessage *reply = nullptr;
    const char *interface = dbus_message_get_interface(message);
    const char *member = dbus_message_get_member(message);
    if (!interface || !member) return DBUS_HANDLER_RESULT_NOT_YET_HANDLED;
    if (std::strcmp(interface, introspectable_interface) == 0 && std::strcmp(member, "Introspect") == 0) {
        reply = dbus_message_new_method_return(message);
        const char *xml = menu_xml;
        dbus_message_append_args(reply, DBUS_TYPE_STRING, &xml, DBUS_TYPE_INVALID);
    } else if (std::strcmp(interface, properties_interface) == 0 && std::strcmp(member, "GetAll") == 0) {
        reply = menu_properties_get_all(message);
    } else if (std::strcmp(interface, properties_interface) == 0 && std::strcmp(member, "Get") == 0) {
        DBusError error;
        dbus_error_init(&error);
        const char *requested_interface = nullptr;
        const char *property = nullptr;
        if (dbus_message_get_args(message, &error, DBUS_TYPE_STRING, &requested_interface,
                DBUS_TYPE_STRING, &property, DBUS_TYPE_INVALID) &&
            requested_interface && std::strcmp(requested_interface, menu_interface) == 0) {
            reply = menu_properties_get(message, property);
        } else {
            reply = error_reply(message, DBUS_ERROR_INVALID_ARGS, "Invalid property request");
        }
        dbus_error_free(&error);
    } else if (std::strcmp(interface, menu_interface) == 0 && std::strcmp(member, "GetLayout") == 0) {
        reply = menu_get_layout(message, tray);
    } else if (std::strcmp(interface, menu_interface) == 0 && std::strcmp(member, "GetGroupProperties") == 0) {
        reply = menu_get_group_properties(message, tray);
    } else if (std::strcmp(interface, menu_interface) == 0 && std::strcmp(member, "GetProperty") == 0) {
        reply = menu_get_property(message, tray);
    } else if (std::strcmp(interface, menu_interface) == 0 && std::strcmp(member, "AboutToShow") == 0) {
        reply = dbus_message_new_method_return(message);
        dbus_bool_t update_needed = false;
        dbus_message_append_args(reply, DBUS_TYPE_BOOLEAN, &update_needed, DBUS_TYPE_INVALID);
    } else if (std::strcmp(interface, menu_interface) == 0 && std::strcmp(member, "Event") == 0) {
        DBusMessageIter input;
        dbus_int32_t id = 0;
        const char *event = nullptr;
        if (dbus_message_iter_init(message, &input) && dbus_message_iter_get_arg_type(&input) == DBUS_TYPE_INT32) {
            dbus_message_iter_get_basic(&input, &id);
            dbus_message_iter_next(&input);
            if (dbus_message_iter_get_arg_type(&input) == DBUS_TYPE_STRING) dbus_message_iter_get_basic(&input, &event);
        }
        const MenuItem *item = find_item(tray, id);
        if (event && std::strcmp(event, "clicked") == 0 && item && item->enabled &&
            item->type != 1 && item->type != 2) {
            tray->events.push_back({4, id});
        }
        reply = empty_reply(message);
    }
    if (!reply) return DBUS_HANDLER_RESULT_NOT_YET_HANDLED;
    dbus_connection_send(connection, reply, nullptr);
    dbus_message_unref(reply);
    return DBUS_HANDLER_RESULT_HANDLED;
}

DBusObjectPathVTable item_vtable = {nullptr, handle_item, nullptr, nullptr, nullptr, nullptr};
DBusObjectPathVTable menu_vtable = {nullptr, handle_menu, nullptr, nullptr, nullptr, nullptr};

bool send_signal(Tray *tray, const char *member) {
    DBusMessage *message = dbus_message_new_signal(item_path, item_interface, member);
    if (!message) return false;
    const bool sent = dbus_connection_send(tray->connection, message, nullptr);
    dbus_message_unref(message);
    if (sent) dbus_connection_flush(tray->connection);
    return sent;
}

bool register_with_watcher(Tray *tray, char **error_message) {
    DBusMessage *message = dbus_message_new_method_call(
        watcher_service, watcher_path, watcher_interface, "RegisterStatusNotifierItem");
    if (!message) {
        set_error(error_message, "Could not allocate tray registration request");
        return false;
    }
    const char *service = tray->service.c_str();
    if (!dbus_message_append_args(message, DBUS_TYPE_STRING, &service, DBUS_TYPE_INVALID)) {
        dbus_message_unref(message);
        set_error(error_message, "Could not build tray registration request");
        return false;
    }
    DBusError error;
    dbus_error_init(&error);
    DBusMessage *reply =
        dbus_connection_send_with_reply_and_block(tray->connection, message, 5000, &error);
    dbus_message_unref(message);
    if (!reply) {
        set_error(error_message, error.message ? error.message : "Tray watcher did not reply");
        dbus_error_free(&error);
        return false;
    }
    dbus_error_free(&error);
    dbus_message_unref(reply);
    return true;
}

const MenuItem *find_item_in(const std::vector<MenuItem> &items, int id) {
    for (const MenuItem &item : items) if (item.id == id) return &item;
    return nullptr;
}

bool send_items_properties_updated(Tray *tray, const std::vector<const MenuItem *> &updated) {
    if (updated.empty()) return true;
    DBusMessage *message = dbus_message_new_signal(menu_path, menu_interface, "ItemsPropertiesUpdated");
    if (!message) return false;
    DBusMessageIter args;
    DBusMessageIter updated_array;
    DBusMessageIter removed_array;
    dbus_message_iter_init_append(message, &args);
    bool ok = dbus_message_iter_open_container(&args, DBUS_TYPE_ARRAY, "(ia{sv})", &updated_array);
    for (const MenuItem *item : updated) {
        if (!ok) break;
        DBusMessageIter item_struct;
        DBusMessageIter properties;
        dbus_int32_t id = item->id;
        ok = dbus_message_iter_open_container(&updated_array, DBUS_TYPE_STRUCT, nullptr, &item_struct) &&
            dbus_message_iter_append_basic(&item_struct, DBUS_TYPE_INT32, &id) &&
            dbus_message_iter_open_container(&item_struct, DBUS_TYPE_ARRAY, "{sv}", &properties) &&
            append_item_properties(&properties, *item) &&
            dbus_message_iter_close_container(&item_struct, &properties) &&
            dbus_message_iter_close_container(&updated_array, &item_struct);
    }
    ok = ok && dbus_message_iter_close_container(&args, &updated_array) &&
        dbus_message_iter_open_container(&args, DBUS_TYPE_ARRAY, "(ias)", &removed_array) &&
        dbus_message_iter_close_container(&args, &removed_array);
    const bool sent = ok && dbus_connection_send(tray->connection, message, nullptr);
    dbus_message_unref(message);
    return sent;
}

} // namespace

extern "C" {

int echo_tray_supported(void) { return watcher_available() ? 1 : 0; }

void *echo_tray_create(
    const char *title,
    const char *tooltip,
    const unsigned char *pixels,
    int width,
    int height,
    int stride,
    char **error_message
) {
    if (error_message) *error_message = nullptr;
    if (!watcher_available()) {
        set_error(error_message, "No StatusNotifierWatcher is available");
        return nullptr;
    }
    Tray *tray = new Tray();
    tray->title = title ? title : "Echo";
    tray->tooltip = tooltip ? tooltip : "";
    set_icon(tray, pixels, width, height, stride);
    DBusError error;
    dbus_error_init(&error);
    tray->connection = dbus_bus_get_private(DBUS_BUS_SESSION, &error);
    if (!tray->connection) {
        set_error(error_message, error.message ? error.message : "No D-Bus session bus");
        dbus_error_free(&error);
        release_tray(tray);
        return nullptr;
    }
    dbus_connection_set_exit_on_disconnect(tray->connection, FALSE);
    static uint32_t next_id = 1;
    tray->service = "org.kde.StatusNotifierItem-" + std::to_string(getpid()) + "-" +
        std::to_string(next_id++);
    const int request = dbus_bus_request_name(
        tray->connection, tray->service.c_str(), DBUS_NAME_FLAG_DO_NOT_QUEUE, &error);
    if (dbus_error_is_set(&error) || request != DBUS_REQUEST_NAME_REPLY_PRIMARY_OWNER ||
        !dbus_connection_register_object_path(tray->connection, item_path, &item_vtable, tray) ||
        !dbus_connection_register_object_path(tray->connection, menu_path, &menu_vtable, tray) ||
        !register_with_watcher(tray, error_message)) {
        if (!error_message || !*error_message) {
            set_error(error_message, dbus_error_is_set(&error) ? error.message : "Could not register tray object");
        }
        dbus_error_free(&error);
        dbus_connection_close(tray->connection);
        dbus_connection_unref(tray->connection);
        tray->connection = nullptr;
        release_tray(tray);
        return nullptr;
    }
    dbus_error_free(&error);
    dbus_connection_flush(tray->connection);
    int dbus_fd = -1;
    if (dbus_connection_get_unix_fd(tray->connection, &dbus_fd)) {
        tray->dbus_fd = dbus_fd;
    }
    tray->wake_fd = eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC);
    uintptr_t handle_id = 0;
    {
        PthreadLock lock(&g_trays_mutex);
        handle_id = g_next_tray_handle++;
        if (handle_id == 0) handle_id = g_next_tray_handle++;
        g_trays.push_back({handle_id, tray});
    }
    return reinterpret_cast<void *>(handle_id);
}

int echo_tray_update(
    void *raw,
    const char *title,
    const char *tooltip,
    const unsigned char *pixels,
    int width,
    int height,
    int stride,
    char **error_message
) {
    if (error_message) *error_message = nullptr;
    auto tray = lookup_tray(raw);
    if (!tray) {
        set_error(error_message, "Tray handle is null");
        return 0;
    }
    const std::string next_title = title ? title : "Echo";
    const std::string next_tooltip = tooltip ? tooltip : "";
    const bool title_changed = tray->title != next_title;
    const bool tooltip_changed = tray->tooltip != next_tooltip;
    tray->title = next_title;
    tray->tooltip = next_tooltip;
    const bool icon_changed = set_icon(tray.get(), pixels, width, height, stride);
    bool ok = true;
    if (icon_changed) ok = send_signal(tray.get(), "NewIcon") && ok;
    if (title_changed) ok = send_signal(tray.get(), "NewTitle") && ok;
    if (tooltip_changed) ok = send_signal(tray.get(), "NewToolTip") && ok;
    if (!ok) set_error(error_message, "Could not publish tray update");
    return ok ? 1 : 0;
}

void echo_tray_menu_clear(void *raw) {
    auto tray = lookup_tray(raw);
    if (tray) tray->menu.clear();
}

int echo_tray_menu_add(
    void *raw,
    int parent_id,
    int item_id,
    int item_type,
    const char *label,
    int enabled,
    int checked
) {
    auto tray = lookup_tray(raw);
    if (!tray || item_id <= 0 || item_type < 0 || item_type > 4) return 0;
    tray->menu.push_back({parent_id, item_id, item_type, label ? label : "", enabled != 0, checked != 0});
    return 1;
}

int echo_tray_menu_commit(void *raw) {
    auto tray = lookup_tray(raw);
    if (!tray) return 0;
    std::vector<const MenuItem *> updated_items;
    for (const MenuItem &item : tray->menu) {
        const MenuItem *previous = find_item_in(tray->committed_menu, item.id);
        if (!previous || previous->type != item.type || previous->parent_id != item.parent_id) continue;
        if (previous->label != item.label || previous->enabled != item.enabled || previous->checked != item.checked) {
            updated_items.push_back(&item);
        }
    }
    tray->committed_menu = tray->menu;
    tray->revision++;
    const bool props_sent = send_items_properties_updated(tray.get(), updated_items);
    DBusMessage *message = dbus_message_new_signal(menu_path, menu_interface, "LayoutUpdated");
    if (!message) return 0;
    dbus_uint32_t revision = tray->revision;
    dbus_int32_t parent = 0;
    const bool built = dbus_message_append_args(
        message, DBUS_TYPE_UINT32, &revision, DBUS_TYPE_INT32, &parent, DBUS_TYPE_INVALID);
    const bool sent = props_sent && built && dbus_connection_send(tray->connection, message, nullptr);
    dbus_message_unref(message);
    if (sent) dbus_connection_flush(tray->connection);
    return sent ? 1 : 0;
}

int echo_tray_poll(void *raw, int *event_type, int *item_id) {
    if (event_type) *event_type = 0;
    if (item_id) *item_id = 0;
    auto tray = lookup_tray(raw);
    if (!tray || !tray->connection) return 0;
    if (tray->events.empty()) {
        dbus_connection_read_write(tray->connection, 0);
        while (dbus_connection_dispatch(tray->connection) == DBUS_DISPATCH_DATA_REMAINS) {}
    }
    if (tray->events.empty()) return 0;
    const TrayEvent event = tray->events.front();
    tray->events.pop_front();
    if (!tray->activation_token.empty() && (event.type == 1 || event.type == 2 || event.type == 4)) {
        setenv("KTNATIVE_XDG_ACTIVATION_TOKEN", tray->activation_token.c_str(), 1);
        tray->activation_token.clear();
    }
    if (event_type) *event_type = event.type;
    if (item_id) *item_id = event.item_id;
    return 1;
}

int echo_tray_wait_events(void *raw, int timeout_ms) {
    TrayRef tray = lookup_tray(raw);
    if (!tray) return 0;
    PthreadLock lock(&tray->wait_mutex);
    if (tray->closing.load(std::memory_order_acquire)) return 0;
    if (tray->dbus_fd < 0 || tray->wake_fd < 0) return -1;
    pollfd fds[2];
    fds[0].fd = tray->dbus_fd;
    fds[0].events = POLLIN;
    fds[0].revents = 0;
    fds[1].fd = tray->wake_fd;
    fds[1].events = POLLIN;
    fds[1].revents = 0;
    const int ret = poll(fds, 2, timeout_ms);
    if (fds[1].revents & POLLIN) {
        uint64_t val = 0;
        while (read(tray->wake_fd, &val, sizeof(val)) > 0) {}
    }
    if (ret < 0) return errno == EINTR ? 0 : -1;
    if (fds[0].revents & (POLLHUP | POLLERR | POLLNVAL)) return -1;
    return (ret > 0 && (fds[0].revents & POLLIN)) ? 1 : 0;
}

void echo_tray_wake(void *raw) {
    TrayRef tray = lookup_tray(raw);
    if (tray) wake_tray_fd(tray.get());
}

void echo_tray_destroy(void *raw) {
    if (!raw) return;
    Tray *removed = nullptr;
    {
        const uintptr_t id = reinterpret_cast<uintptr_t>(raw);
        PthreadLock lock(&g_trays_mutex);
        for (size_t i = 0; i < g_trays.size(); ++i) {
            if (g_trays[i].id == id) {
                removed = g_trays[i].tray;
                g_trays.erase(g_trays.begin() + static_cast<ptrdiff_t>(i));
                break;
            }
        }
    }
    if (!removed) return;
    TrayRef tray(removed);
    tray->closing.store(true, std::memory_order_release);
    wake_tray_fd(tray.get());
    PthreadLock lock(&tray->wait_mutex);
    if (tray->connection) {
        dbus_connection_unregister_object_path(tray->connection, item_path);
        dbus_connection_unregister_object_path(tray->connection, menu_path);
        DBusError error;
        dbus_error_init(&error);
        dbus_bus_release_name(tray->connection, tray->service.c_str(), &error);
        dbus_error_free(&error);
        dbus_connection_flush(tray->connection);
        dbus_connection_close(tray->connection);
        dbus_connection_unref(tray->connection);
        tray->connection = nullptr;
    }
    tray->dbus_fd = -1;
    if (tray->wake_fd >= 0) {
        close(tray->wake_fd);
        tray->wake_fd = -1;
    }
}

} // extern "C"

void echo_tray_free_string(char *value) { std::free(value); }

namespace {

pthread_mutex_t g_shutdown_sig_mutex = PTHREAD_MUTEX_INITIALIZER;
pthread_mutex_t g_shutdown_sig_wait_mutex = PTHREAD_MUTEX_INITIALIZER;
std::atomic<int> g_shutdown_sig_write_fd{-1};
std::atomic<bool> g_shutdown_sig_stopping{false};
int g_shutdown_sig_read_fd = -1;
int g_shutdown_sig_stop_fd = -1;
bool g_shutdown_sig_installed = false;
struct sigaction g_prev_sigint {};
struct sigaction g_prev_sigterm {};

void on_core_shutdown_signal(int sig) {
    const int saved_errno = errno;
    const int wfd = g_shutdown_sig_write_fd.load(std::memory_order_relaxed);
    if (wfd >= 0) {
        const uint8_t byte = static_cast<uint8_t>((sig > 0 && sig < 128) ? sig : SIGTERM);
        const ssize_t ignored = write(wfd, &byte, 1);
        (void)ignored;
    }
    errno = saved_errno;
}

} // namespace

extern "C" {

int echo_core_shutdown_signal_start(void) {
    PthreadLock lock(&g_shutdown_sig_mutex);
    if (g_shutdown_sig_installed) return 1;
    int fds[2] = {-1, -1};
    if (pipe2(fds, O_CLOEXEC | O_NONBLOCK) != 0) return 0;
    const int stop_fd = eventfd(0, EFD_CLOEXEC | EFD_NONBLOCK);
    if (stop_fd < 0) {
        close(fds[0]);
        close(fds[1]);
        return 0;
    }
    g_shutdown_sig_stopping.store(false, std::memory_order_release);
    g_shutdown_sig_read_fd = fds[0];
    g_shutdown_sig_stop_fd = stop_fd;
    g_shutdown_sig_write_fd.store(fds[1], std::memory_order_release);

    struct sigaction sa {};
    sa.sa_handler = on_core_shutdown_signal;
    sigemptyset(&sa.sa_mask);
    sa.sa_flags = SA_RESTART | SA_RESETHAND;
    sigaction(SIGINT, &sa, &g_prev_sigint);
    sigaction(SIGTERM, &sa, &g_prev_sigterm);
    g_shutdown_sig_installed = true;
    return 1;
}

int echo_core_shutdown_signal_wait(void) {
    PthreadLock wait_lock(&g_shutdown_sig_wait_mutex);
    if (g_shutdown_sig_stopping.load(std::memory_order_acquire)) return 0;
    if (g_shutdown_sig_read_fd < 0 || g_shutdown_sig_stop_fd < 0) return 0;
    pollfd fds[2];
    fds[0].fd = g_shutdown_sig_read_fd;
    fds[0].events = POLLIN;
    fds[1].fd = g_shutdown_sig_stop_fd;
    fds[1].events = POLLIN;
    while (!g_shutdown_sig_stopping.load(std::memory_order_acquire)) {
        fds[0].revents = 0;
        fds[1].revents = 0;
        const int rc = poll(fds, 2, -1);
        if (rc < 0) {
            if (errno == EINTR) continue;
            return 0;
        }
        if (fds[0].revents & POLLIN) {
            uint8_t sig = 0;
            if (read(g_shutdown_sig_read_fd, &sig, 1) == 1 && sig > 0) {
                return static_cast<int>(sig);
            }
            return SIGTERM;
        }
        if (fds[1].revents & (POLLIN | POLLHUP | POLLERR | POLLNVAL)) {
            return 0;
        }
    }
    return 0;
}

void echo_core_shutdown_signal_stop(void) {
    PthreadLock lock(&g_shutdown_sig_mutex);
    if (!g_shutdown_sig_installed) return;
    g_shutdown_sig_installed = false;
    g_shutdown_sig_stopping.store(true, std::memory_order_release);
    sigaction(SIGINT, &g_prev_sigint, nullptr);
    sigaction(SIGTERM, &g_prev_sigterm, nullptr);
    const int write_fd = g_shutdown_sig_write_fd.exchange(-1, std::memory_order_acq_rel);
    if (g_shutdown_sig_stop_fd >= 0) {
        const uint64_t one = 1;
        const ssize_t ignored = write(g_shutdown_sig_stop_fd, &one, sizeof(one));
        (void)ignored;
    }
    PthreadLock wait_lock(&g_shutdown_sig_wait_mutex);
    if (write_fd >= 0) close(write_fd);
    if (g_shutdown_sig_read_fd >= 0) {
        close(g_shutdown_sig_read_fd);
        g_shutdown_sig_read_fd = -1;
    }
    if (g_shutdown_sig_stop_fd >= 0) {
        close(g_shutdown_sig_stop_fd);
        g_shutdown_sig_stop_fd = -1;
    }
}

} // extern "C"
