#include <sys/system_properties.h>
#include <stdint.h>
#include <string.h>
#include <pthread.h>
#include "./xdl.h"
#include <android/log.h>
#include <dlfcn.h>
#include "Dobby/dobby.h"

#define LOG_TAG "VirtualSpoof"
#define LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, LOG_TAG, __VA_ARGS__)

#define SPOOF_MAX_PROPS 96
#define SPOOF_MAX_KEY 96
#define SPOOF_MAX_VALUE PROP_VALUE_MAX

// The table is filled from Java (NativeCore.setBuildProps) once per virtual process.
// An empty table means every hook is a pass-through (host process, no template).
struct SpoofProp {
    char key[SPOOF_MAX_KEY];
    char value[SPOOF_MAX_VALUE];
};

static SpoofProp g_props[SPOOF_MAX_PROPS];
static int g_count = 0;
static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;

typedef void (*prop_callback_t)(void *cookie, const char *name, const char *value, uint32_t serial);

static int (*orig_get)(const char *name, char *value) = nullptr;
static const void *(*orig_find)(const char *name) = nullptr;
static void (*orig_read_callback)(const void *pi, prop_callback_t cb, void *cookie) = nullptr;
static int (*orig_read)(const void *pi, char *name, char *value) = nullptr;

// A "fake prop_info" is simply a pointer into g_props.
static bool is_fake(const void *pi) {
    const char *p = (const char *) pi;
    const char *base = (const char *) g_props;
    return p >= base && p < base + sizeof(g_props);
}

static int fake_index(const void *pi) {
    return (int) (((const SpoofProp *) pi) - g_props);
}

// Copies key/value of a fake entry; returns false if the slot is not in use.
static bool copy_fake(const void *pi, char *key_out, char *value_out) {
    bool ok = false;
    pthread_mutex_lock(&g_lock);
    int idx = fake_index(pi);
    if (idx >= 0 && idx < g_count) {
        strncpy(key_out, g_props[idx].key, SPOOF_MAX_KEY - 1);
        key_out[SPOOF_MAX_KEY - 1] = '\0';
        strncpy(value_out, g_props[idx].value, SPOOF_MAX_VALUE - 1);
        value_out[SPOOF_MAX_VALUE - 1] = '\0';
        ok = true;
    }
    pthread_mutex_unlock(&g_lock);
    return ok;
}

static const void *find_slot(const char *name) {
    const void *result = nullptr;
    pthread_mutex_lock(&g_lock);
    for (int i = 0; i < g_count; ++i) {
        if (strcmp(name, g_props[i].key) == 0) {
            result = &g_props[i];
            break;
        }
    }
    pthread_mutex_unlock(&g_lock);
    return result;
}

static int my_system_property_get(const char *name, char *value) {
    if (name != nullptr && value != nullptr) {
        const void *slot = find_slot(name);
        if (slot != nullptr) {
            char key[SPOOF_MAX_KEY];
            if (copy_fake(slot, key, value)) {
                return (int) strlen(value);
            }
        }
    }
    if (orig_get) {
        return orig_get(name, value);
    }
    if (value) value[0] = '\0';
    return 0;
}

static const void *my_system_property_find(const char *name) {
    if (name != nullptr) {
        const void *slot = find_slot(name);
        if (slot != nullptr) return slot;
    }
    return orig_find ? orig_find(name) : nullptr;
}

static void my_system_property_read_callback(const void *pi, prop_callback_t cb, void *cookie) {
    if (pi != nullptr && is_fake(pi)) {
        char key[SPOOF_MAX_KEY];
        char value[SPOOF_MAX_VALUE];
        if (copy_fake(pi, key, value) && cb != nullptr) {
            // The real serial keeps the value length in the top byte.
            cb(cookie, key, value, ((uint32_t) strlen(value)) << 24);
        }
        return;
    }
    if (orig_read_callback) orig_read_callback(pi, cb, cookie);
}

static int my_system_property_read(const void *pi, char *name, char *value) {
    if (pi != nullptr && is_fake(pi)) {
        char key[SPOOF_MAX_KEY];
        char val[SPOOF_MAX_VALUE];
        if (copy_fake(pi, key, val)) {
            if (name != nullptr) {
                strncpy(name, key, PROP_NAME_MAX - 1);
                name[PROP_NAME_MAX - 1] = '\0';
            }
            if (value != nullptr) {
                strncpy(value, val, SPOOF_MAX_VALUE - 1);
                value[SPOOF_MAX_VALUE - 1] = '\0';
            }
            return (int) strlen(val);
        }
    }
    return orig_read ? orig_read(pi, name, value) : 0;
}

// Called from BoxCore.cpp. kv holds 2 * pairs C strings: key0, value0, key1, value1, ...
extern "C" void spoof_set_props(const char **kv, int pairs) {
    pthread_mutex_lock(&g_lock);
    g_count = 0;
    for (int i = 0; i < pairs && g_count < SPOOF_MAX_PROPS; ++i) {
        const char *k = kv[2 * i];
        const char *v = kv[2 * i + 1];
        if (k == nullptr || v == nullptr || strlen(k) >= SPOOF_MAX_KEY) continue;
        strncpy(g_props[g_count].key, k, SPOOF_MAX_KEY - 1);
        g_props[g_count].key[SPOOF_MAX_KEY - 1] = '\0';
        strncpy(g_props[g_count].value, v, SPOOF_MAX_VALUE - 1);
        g_props[g_count].value[SPOOF_MAX_VALUE - 1] = '\0';
        g_count++;
    }
    int count = g_count;
    pthread_mutex_unlock(&g_lock);
    LOGD("VirtualSpoof: %d properties set", count);
}

static void hook_symbol(void *handle, const char *symbol, void *replacement, void **original) {
    void *target = xdl_dsym(handle, symbol, nullptr);
    if (target == nullptr) {
        LOGD("Symbol not found: %s", symbol);
        return;
    }
    if (DobbyHook(target, replacement, original) == 0) {
        LOGD("Hooked %s", symbol);
    } else {
        LOGD("Hook failed: %s", symbol);
    }
}

static void install_property_hooks() {
    void *handle = xdl_open("libc.so", XDL_DEFAULT);
    if (handle == nullptr) {
        LOGD("Could not open libc.so");
        return;
    }
    hook_symbol(handle, "__system_property_get", (void *) my_system_property_get, (void **) &orig_get);
    hook_symbol(handle, "__system_property_find", (void *) my_system_property_find, (void **) &orig_find);
    hook_symbol(handle, "__system_property_read_callback", (void *) my_system_property_read_callback,
                (void **) &orig_read_callback);
    hook_symbol(handle, "__system_property_read", (void *) my_system_property_read, (void **) &orig_read);
    xdl_close(handle);
}

__attribute__((constructor)) void init_virtual_spoof() {
    install_property_hooks();
    LOGD("VirtualSpoof: property hooks loaded");
}
