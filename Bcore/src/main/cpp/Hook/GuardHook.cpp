// GuardHook: marks sockets of the process that hosts the Tor daemon as VPN-protected, so the
// LeakGuardService null-VPN (which captures the whole host uid — Tor included) does not eat
// Tor's own ORCONN circuits. protect() must execute in the process owning the tun, hence the
// IGuard Binder round-trip; a Binder-transferred ParcelFileDescriptor is a dup of the SAME
// socket, so protecting the receiver's copy marks the right one.
//
// Installed ONLY in :phantom_tor (Java decides). Without a binder set the hook is inert —
// zero behavior change while the guard is off.

#include <arpa/inet.h>
#include <jni.h>
#include <pthread.h>
#include <sys/socket.h>
#include <unistd.h>

#include <android/log.h>

#include "Dobby/dobby.h"
#include "xdl.h"

#define LOG_TAG "GuardHook"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

static JavaVM *g_vm = nullptr;
static jobject g_guard = nullptr;        // global ref, IGuard stub proxy
static jmethodID g_protect_mid = nullptr;
static jclass g_pfd_class = nullptr;     // global ref, android.os.ParcelFileDescriptor
// NOTE: ParcelFileDescriptor(int) is @hide and GetMethodID on it returns null — use the
// PUBLIC static ParcelFileDescriptor.adoptFd(int) (API 22+). adoptFd takes OWNERSHIP, so
// we hand it a dup() of the socket fd, never the socket itself.
static jmethodID g_pfd_adopt_mid = nullptr;

static pthread_mutex_t g_guard_lock = PTHREAD_MUTEX_INITIALIZER;
static int (*orig_socket)(int, int, int) = nullptr;

static void protect_fd(int fd) {
    if (!g_vm) return;
    JNIEnv *env = nullptr;
    bool attached = false;
    int rc = g_vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6);
    if (rc == JNI_EDETACHED) {
        if (g_vm->AttachCurrentThread(&env, nullptr) != 0) return;
        attached = true;
    } else if (rc != JNI_OK) {
        return;
    }
    if (env->PushLocalFrame(8) != 0) {
        if (attached) g_vm->DetachCurrentThread();
        return;
    }
    pthread_mutex_lock(&g_guard_lock);
    jobject guard = g_guard;
    jmethodID protect_mid = g_protect_mid;
    jclass pfd_class = g_pfd_class;
    jmethodID adopt_mid = g_pfd_adopt_mid;
    pthread_mutex_unlock(&g_guard_lock);
    if (!guard || !protect_mid || !pfd_class || !adopt_mid) {
        return; // not fully armed: socket stays unprotected
    }
    // dup() because adoptFd below steals ownership; binder dups it again for the receiver,
    // and the sender-side adoptFd PFD is closed when GC'd (all references balance).
    int fd_copy = dup(fd);
    if (fd_copy < 0) {
        LOGW("dup(%d) failed for guard protect", fd);
        return;
    }
    jobject pfd = env->CallStaticObjectMethod(pfd_class, adopt_mid, fd_copy);
    if (!pfd || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        close(fd_copy);
        LOGW("adoptFd(%d) failed", fd_copy);
        return;
    }
    env->CallVoidMethod(guard, protect_mid, pfd);
    if (env->ExceptionCheck()) {
        // guard down: socket unprotected — it will just get dropped, fail closed like
        // everything else. Log once per call; this spam itself is the symptom.
        env->ExceptionClear();
        LOGW("protectFd binder call threw");
    }
    env->PopLocalFrame(nullptr);
    if (attached) g_vm->DetachCurrentThread();
}

static int new_socket(int domain, int type, int protocol) {
    int fd = orig_socket(domain, type, protocol);
    if (fd >= 0 && (domain == AF_INET || domain == AF_INET6)) {
        pthread_mutex_lock(&g_guard_lock);
        bool armed = g_guard != nullptr;
        pthread_mutex_unlock(&g_guard_lock);
        if (armed) protect_fd(fd);
    }
    return fd;
}

/** Called from Java (PhantomTorService) with the IGuard proxy, or null to disarm. */
void GuardHook_setBinder(JNIEnv *env, jobject binder) {
    pthread_mutex_lock(&g_guard_lock);
    if (g_guard) {
        env->DeleteGlobalRef(g_guard);
        g_guard = nullptr;
        g_protect_mid = nullptr;
    }
    if (binder) {
        if (!g_pfd_class) {
            jclass local = env->FindClass("android/os/ParcelFileDescriptor");
            if (local) {
                g_pfd_class = (jclass) env->NewGlobalRef(local);
                g_pfd_adopt_mid = env->GetStaticMethodID(g_pfd_class, "adoptFd",
                        "(I)Landroid/os/ParcelFileDescriptor;");
                env->DeleteLocalRef(local);
            }
            if (!g_pfd_adopt_mid) LOGW("ParcelFileDescriptor.adoptFd not found");
        }
        if (g_pfd_class && g_pfd_adopt_mid) {
            jclass clazz = env->GetObjectClass(binder);
            g_protect_mid = env->GetMethodID(clazz, "protectFd",
                                             "(Landroid/os/ParcelFileDescriptor;)V");
            if (!g_protect_mid) {
                env->ExceptionClear(); // the failed lookup left a NoSuchMethodError pending
                // Log WHERE we looked — a silent wrong-object bug cost a whole test cycle.
                jstring name = nullptr;
                jclass clscls = env->GetObjectClass(clazz);
                jmethodID get_name = clscls
                        ? env->GetMethodID(clscls, "getName", "()Ljava/lang/String;") : nullptr;
                if (get_name) name = (jstring) env->CallObjectMethod(clazz, get_name);
                const char *cname = name ? env->GetStringUTFChars(name, nullptr) : "?";
                LOGW("protectFd method not found on %s", cname);
                if (name) env->ReleaseStringUTFChars(name, cname);
            }
            env->DeleteLocalRef(clazz);
        }
        if (g_protect_mid) {
            g_guard = env->NewGlobalRef(binder);
            LOGI("guard binder installed");
        }
    }
    pthread_mutex_unlock(&g_guard_lock);
}

void GuardHook_install(JNIEnv *env) {
    if (orig_socket) return; // idempotent
    if (!g_vm) env->GetJavaVM(&g_vm);
    void *handle = xdl_open("libc.so", XDL_DEFAULT);
    if (!handle) {
        LOGW("xdl_open(libc.so) failed");
        return;
    }
    void *target = xdl_dsym(handle, "socket", nullptr);
    xdl_close(handle);
    if (!target) {
        LOGW("socket symbol not found");
        return;
    }
    if (DobbyHook(target, (void *) new_socket, (void **) &orig_socket) == 0) {
        LOGI("tor socket guard hook installed");
    } else {
        orig_socket = nullptr;
        LOGW("DobbyHook(socket) failed");
    }
}
