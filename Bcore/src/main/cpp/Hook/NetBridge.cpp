// NetBridge: per-profile network bridge for virtual-app processes (v1).
//
// What it does: Dobby-inline-hooks libc connect/socket/close/send/sendto inside the
// VIRTUAL-APP process only (installed from BActivityThread.handleBindApplication when the
// profile's tunnel mode != NONE) and redirects outbound TCP into the profile's sing-box
// SOCKS5 inbound, turning the whole virtual app's TCP traffic to the tunnel exit with zero
// per-app configuration.
//
// Signaling: TunnelManager (server/:black process) writes blackbox/system/bridge-<userId>.json
// {"state":"starting|ready|failed|off","port":N,...} atomically (tmp+fsync+rename). This hook
// is the only reader; it polls with a 250ms cache, never locks a file.
//
// Behavior policy (user decision 2026-11-17, hybrid wait/fail-closed):
//   starting / file-missing  -> connect() BLOCKS until ready, up to BRIDGE_WAIT_TIMEOUT_MS.
//                               (Never-leak: a TOR profile emits no direct-routed packets.)
//   ready                    -> SOCKS5 CONNECT to 127.0.0.1:<port>.
//   failed / off / corrupt   -> ENETUNREACH (fail closed; no silent direct fallback).
// TODO(settings): expose the wait-vs-fail-fast policy + UDP policy per profile on the
//   (future) settings screen; v1 hardcodes the above.
//
// v1 known gaps (deliberate, for shipping):
//   - DNS LEAK: Java-side resolution goes through netd (unix socket, invisible here) and
//     UDP/53 is deliberately passed through for native bionic resolution. v2: fake-IP
//     getaddrinfo hook + resolution through the tunnel.
//   - UDP (other than 53/loopback) gets ECONNREFUSED instead of being tunnelled: no SOCKS5
//     UDP-Associate (UoT) yet. ECONNREFUSED makes QUIC/HTTP3 clients fall back to TCP fast.
//     We do NOT want UDP dropped forever — a future step must carry UDP over SOCKS5 UoT.
//   - sendmsg/recvmmsg bypass the UDP drop (not hooked in v1).
//   - IPv6 is supported towards SOCKS (ATYP 0x04) but most Tor exits have no IPv6.
//   - sing-box inbound has no auth in v1; state file may carry optional user/pass and the
//     handshake supports SOCKS5 username/password auth for when the inbound gets one.
//
// Recursion safety: the hooks' own syscalls go through orig_* pointers to a 127.0.0.1
// destination, which also bypasses every hook check.

#include "NetBridge.h"

#include <arpa/inet.h>
#include <errno.h>
#include <fcntl.h>
#include <netdb.h>
#include <netinet/in.h>
#include <pthread.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

#include <android/log.h>

#include "Dobby/dobby.h"
#include "xdl.h"

#define LOG_TAG "NetBridge"
#define LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, LOG_TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

#define BRIDGE_WAIT_TIMEOUT_MS 90000 // Tor bootstrap can take a while; block, never leak.
#define BRIDGE_POLL_INTERVAL_MS 500
#define BRIDGE_STATE_CACHE_MS 250
#define BRIDGE_MAX_FD 65536

// ---- orig pointers (declared first: helpers below call through them) ---------

static int (*orig_connect)(int, const struct sockaddr *, socklen_t) = nullptr;
static int (*orig_socket)(int, int, int) = nullptr;
static int (*orig_close)(int) = nullptr;
static ssize_t (*orig_sendto)(int, const void *, size_t, int, const struct sockaddr *, socklen_t) =
        nullptr;
static ssize_t (*orig_send)(int, const void *, size_t, int) = nullptr;

static bool g_bridge_enabled = false;

// ---- state file -------------------------------------------------------------

enum StateKind {
    STATE_MISSING = 0, // file never seen yet -> wait (server writes it on tunnel start)
    STATE_STARTING = 1,
    STATE_READY = 2,
    STATE_FAILED = 3,
    STATE_OFF = 4,
};

struct BridgeState {
    int kind;
    int port;
    char user[64];
    char pass[128];
};

static pthread_mutex_t g_state_lock = PTHREAD_MUTEX_INITIALIZER;
static char g_state_path[512];
static BridgeState g_cached;
static bool g_cache_valid = false;
static bool g_file_was_seen = false;
static long long g_cache_read_ms = 0;

static long long now_ms() {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (long long) ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}

// Tiny parser for OUR OWN single-line JSON written by TunnelState.java. No JSON lib needed;
// format changes must be mirrored here (keys: state, port, user, pass).
static bool json_str(const char *buf, const char *key, char *out, size_t out_len) {
    char pattern[64];
    snprintf(pattern, sizeof(pattern), "\"%s\":\"", key);
    const char *p = strstr(buf, pattern);
    if (!p) return false;
    p += strlen(pattern);
    size_t i = 0;
    while (p[i] && p[i] != '"' && i + 1 < out_len) {
        out[i] = p[i];
        i++;
    }
    out[i] = '\0';
    return true;
}

static int json_int(const char *buf, const char *key, int fallback) {
    char pattern[64];
    snprintf(pattern, sizeof(pattern), "\"%s\":", key);
    const char *p = strstr(buf, pattern);
    if (!p) return fallback;
    p += strlen(pattern);
    return atoi(p);
}

// Caller holds no locks. Takes g_state_lock internally; returns a snapshot by value.
static BridgeState read_state() {
    pthread_mutex_lock(&g_state_lock);
    long long now = now_ms();
    if (!g_cache_valid || now - g_cache_read_ms >= BRIDGE_STATE_CACHE_MS) {
        g_cache_read_ms = now;
        g_cache_valid = true;
        struct stat st;
        if (stat(g_state_path, &st) != 0) {
            // Never seen -> still booting (tunnel manager writes the file at tunnel start).
            // Seen before but gone -> tunnel was stopped while we live: fail closed.
            g_cached.kind = g_file_was_seen ? STATE_OFF : STATE_MISSING;
            g_cached.port = -1;
        } else {
            g_file_was_seen = true;
            int fd = open(g_state_path, O_RDONLY | O_CLOEXEC);
            char buf[512];
            ssize_t n = fd >= 0 ? read(fd, buf, sizeof(buf) - 1) : -1;
            if (fd >= 0) close(fd);
            if (n < 0) {
                g_cached.kind = STATE_FAILED;
                g_cached.port = -1;
            } else {
                buf[n] = '\0';
                char state[32] = "";
                json_str(buf, "state", state, sizeof(state));
                g_cached.port = json_int(buf, "port", -1);
                g_cached.user[0] = '\0';
                g_cached.pass[0] = '\0';
                json_str(buf, "user", g_cached.user, sizeof(g_cached.user));
                json_str(buf, "pass", g_cached.pass, sizeof(g_cached.pass));
                if (strcmp(state, "starting") == 0) g_cached.kind = STATE_STARTING;
                else if (strcmp(state, "ready") == 0) g_cached.kind = STATE_READY;
                else if (strcmp(state, "failed") == 0) g_cached.kind = STATE_FAILED;
                else if (strcmp(state, "off") == 0) g_cached.kind = STATE_OFF;
                else g_cached.kind = STATE_FAILED; // unknown/corrupt -> fail closed
            }
        }
    }
    BridgeState snapshot = g_cached;
    pthread_mutex_unlock(&g_state_lock);
    return snapshot;
}

// ---- fd tracking ------------------------------------------------------------

// 0 = untracked/unknown (treated as TCP), 1 = SOCK_DGRAM. Stale entries after fd reuse are
// harmless: worst case one misclassified send before the socket() hook resets the byte.
static uint8_t g_fd_dgram[BRIDGE_MAX_FD];

static void fd_note_socket(int fd, int type) {
    if (fd >= 0 && fd < BRIDGE_MAX_FD)
        // SOCK_TYPE_MASK (0xf) masks off SOCK_CLOEXEC/SOCK_NONBLOCK flag bits.
        g_fd_dgram[fd] = (type & 0xf) == SOCK_DGRAM ? 1 : 0;
}

static void fd_note_close(int fd) {
    if (fd >= 0 && fd < BRIDGE_MAX_FD) g_fd_dgram[fd] = 0;
}

static bool fd_is_dgram(int fd) {
    return fd >= 0 && fd < BRIDGE_MAX_FD && g_fd_dgram[fd] == 1;
}

// ---- helpers ----------------------------------------------------------------

static bool is_loopback(const struct sockaddr *addr) {
    if (addr->sa_family == AF_INET) {
        return (ntohl(((const struct sockaddr_in *) addr)->sin_addr.s_addr) >> 24) == 127;
    }
    if (addr->sa_family == AF_INET6) {
        const struct in6_addr *a = &((const struct sockaddr_in6 *) addr)->sin6_addr;
        if (IN6_IS_ADDR_LOOPBACK(a)) return true;
        // ::ffff:127.x.x.x — IPv4-mapped loopback must bypass too, otherwise our own
        // proxy connections (or an app's loopback probe over a v6 socket) would be
        // routed into the tunnel recursively.
        if (IN6_IS_ADDR_V4MAPPED(a)) return a->s6_addr[12] == 127;
    }
    return false;
}

static int addr_port(const struct sockaddr *addr) {
    if (addr->sa_family == AF_INET) return ntohs(((const struct sockaddr_in *) addr)->sin_port);
    if (addr->sa_family == AF_INET6) return ntohs(((const struct sockaddr_in6 *) addr)->sin6_port);
    return -1;
}

static ssize_t send_all(int fd, const void *buf, size_t len) {
    const uint8_t *p = (const uint8_t *) buf;
    size_t done = 0;
    while (done < len) {
        ssize_t w = orig_send(fd, p + done, len - done, MSG_NOSIGNAL);
        if (w <= 0) return -1;
        done += (size_t) w;
    }
    return (ssize_t) done;
}

static ssize_t recv_all(int fd, void *buf, size_t len) {
    uint8_t *p = (uint8_t *) buf;
    size_t done = 0;
    while (done < len) {
        ssize_t r = recv(fd, p + done, len - done, 0);
        if (r <= 0) return -1;
        done += (size_t) r;
    }
    return (ssize_t) done;
}

// ---- SOCKS5 client ----------------------------------------------------------

static const char *socks_reply_str(uint8_t code) {
    switch (code) {
        case 0x01: return "general SOCKS server failure";
        case 0x02: return "connection not allowed by ruleset";
        case 0x03: return "network unreachable";
        case 0x04: return "host unreachable";
        case 0x05: return "connection refused";
        case 0x06: return "TTL expired";
        case 0x07: return "command not supported";
        case 0x08: return "address type not supported";
        default: return "unknown reply code";
    }
}

// Runs a blocking SOCKS5 CONNECT for `target` over `fd` (already TCP-connected to the proxy).
// Temporary blocking: the caller's O_NONBLOCK flag is cleared around the handshake and
// restored after, so callers keep non-blocking semantics once we return.
// On failure, *reason points at a static string naming the failed step (errno is unreliable
// here: later syscalls in this function may clobber it before the caller logs).
static bool socks5_handshake(int fd, const struct sockaddr *target, const char *user,
                             const char *pass, const char **reason) {
    // Greeting: offer "none", plus "username/password" if the state file carried creds.
    uint8_t methods[4];
    int mlen;
    if (user && user[0]) {
        methods[0] = 0x05; methods[1] = 0x02; methods[2] = 0x00; methods[3] = 0x02;
        mlen = 4;
    } else {
        methods[0] = 0x05; methods[1] = 0x01; methods[2] = 0x00;
        mlen = 3;
    }
    if (send_all(fd, methods, (size_t) mlen) < 0) { *reason = "greeting send failed"; return false; }
    uint8_t reply[2];
    if (recv_all(fd, reply, 2) < 0) { *reason = "proxy closed during greeting"; return false; }
    if (reply[0] != 0x05) { *reason = "not a SOCKS5 reply"; return false; }
    if (reply[1] == 0x02) {
        // Username/password subnegotiation (RFC 1929).
        size_t ul = strlen(user), pl = strlen(pass);
        if (ul > 255 || pl > 255) { *reason = "creds too long"; return false; }
        uint8_t auth[2 + 256 + 256];
        auth[0] = 0x01;
        auth[1] = (uint8_t) ul;
        memcpy(auth + 2, user, ul);
        auth[2 + ul] = (uint8_t) pl;
        memcpy(auth + 3 + ul, pass, pl);
        if (send_all(fd, auth, 3 + ul + pl) < 0) { *reason = "auth send failed"; return false; }
        uint8_t auth_reply[2];
        if (recv_all(fd, auth_reply, 2) < 0) { *reason = "auth reply failed"; return false; }
        if (auth_reply[0] != 0x01 || auth_reply[1] != 0x00) { *reason = "auth rejected"; return false; }
    } else if (reply[1] != 0x00) {
        *reason = "proxy demands an auth method we cannot speak";
        return false;
    }

    uint8_t req[4 + 16 + 2];
    req[0] = 0x05;
    req[1] = 0x01; // CONNECT
    req[2] = 0x00;
    size_t len;
    if (target->sa_family == AF_INET) {
        req[3] = 0x01;
        memcpy(req + 4, &((const struct sockaddr_in *) target)->sin_addr, 4);
        memcpy(req + 8, &((const struct sockaddr_in *) target)->sin_port, 2);
        len = 10;
    } else if (target->sa_family == AF_INET6) {
        const struct in6_addr *a6 = &((const struct sockaddr_in6 *) target)->sin6_addr;
        if (IN6_IS_ADDR_V4MAPPED(a6)) {
            // ::ffff:a.b.c.d — hand the proxy the plain IPv4 (ATYP=1); ATYP=4 with a
            // mapped address would make Tor exits attempt a bogus v6 route.
            req[3] = 0x01;
            memcpy(req + 4, a6->s6_addr + 12, 4);
            memcpy(req + 8, &((const struct sockaddr_in6 *) target)->sin6_port, 2);
            len = 10;
        } else {
            req[3] = 0x04;
            memcpy(req + 4, a6, 16);
            memcpy(req + 20, &((const struct sockaddr_in6 *) target)->sin6_port, 2);
            len = 22;
        }
    } else {
        *reason = "unsupported target address family";
        return false;
    }
    if (send_all(fd, req, len) < 0) { *reason = "CONNECT send failed"; return false; }
    uint8_t head[4];
    if (recv_all(fd, head, 4) < 0) { *reason = "proxy closed before CONNECT reply"; return false; }
    if (head[0] != 0x05) { *reason = "bad CONNECT reply version"; return false; }
    if (head[1] != 0x00) { *reason = socks_reply_str(head[1]); return false; }
    // Drain the bound address (we never use it).
    *reason = "malformed CONNECT reply";
    uint8_t tail[16 + 2];
    if (head[3] == 0x01) {
        if (recv_all(fd, tail, 4 + 2) < 0) return false;
    } else if (head[3] == 0x03) {
        uint8_t dl;
        if (recv_all(fd, &dl, 1) < 0) return false;
        if (recv_all(fd, tail, dl + 2) < 0) return false;
    } else if (head[3] == 0x04) {
        if (recv_all(fd, tail, 16 + 2) < 0) return false;
    } else {
        return false;
    }
    return true;
}

// ---- hooks --------------------------------------------------------------------

static int connect_via_bridge(int fd, const struct sockaddr *target, socklen_t len) {
    long long waited = 0;
    bool logged_wait = false;
    BridgeState st = read_state();
    while (true) {
        if (st.kind == STATE_READY && st.port > 0) break;
        if (st.kind == STATE_FAILED || st.kind == STATE_OFF) {
            LOGW("tunnel state=%d -> refusing connect (fail closed)", st.kind);
            errno = ENETUNREACH;
            return -1;
        }
        if (waited >= BRIDGE_WAIT_TIMEOUT_MS) {
            LOGW("tunnel not ready after %lld ms -> refusing connect", (long long) waited);
            errno = ENETUNREACH;
            return -1;
        }
        if (!logged_wait) {
            LOGI("tunnel not ready (state=%d), holding connect open (max %d ms)", st.kind,
                 BRIDGE_WAIT_TIMEOUT_MS);
            logged_wait = true;
        }
        usleep(BRIDGE_POLL_INTERVAL_MS * 1000);
        waited += BRIDGE_POLL_INTERVAL_MS;
        st = read_state();
    }

    // The SOCKS5 handshake is blocking; clear O_NONBLOCK temporarily and restore it.
    int flags = fcntl(fd, F_GETFL, 0);
    bool had_nonblock = flags != -1 && (flags & O_NONBLOCK);
    if (had_nonblock) fcntl(fd, F_SETFL, flags & ~O_NONBLOCK);

    // The proxy connect must match the SOCKET's family — not the address family the app
    // happened to pass. Dual-stack apps (Firefox) routinely hand a v4-mapped ::ffff:a.b.c.d
    // sockaddr to connect() on an AF_INET socket; picking the proxy family from the address
    // then builds a sockaddr_in6 for a v4 socket and the kernel rejects it with
    // EAFNOSUPPORT (the log flood we kept seeing). getsockname() tells us the truth.
    struct sockaddr_storage localname;
    socklen_t llen = sizeof(localname);
    sa_family_t sock_family = target->sa_family; // fallback if getsockname fails
    if (getsockname(fd, (struct sockaddr *) &localname, &llen) == 0) {
        sock_family = localname.ss_family;
    }

    // Normalize the app's destination to match the socket: ::ffff:a.b.c.d on a v4 socket
    // really means a.b.c.d (and the SOCKS CONNECT should carry ATYP=1, not ATYP=4).
    struct sockaddr_in unwrapped;
    const struct sockaddr *eff_target = target;
    if (sock_family == AF_INET && target->sa_family == AF_INET6) {
        const struct in6_addr *a6 = &((const struct sockaddr_in6 *) target)->sin6_addr;
        if (IN6_IS_ADDR_V4MAPPED(a6)) {
            memset(&unwrapped, 0, sizeof(unwrapped));
            unwrapped.sin_family = AF_INET;
            memcpy(&unwrapped.sin_addr, a6->s6_addr + 12, 4);
            unwrapped.sin_port = ((const struct sockaddr_in6 *) target)->sin6_port;
            eff_target = (const struct sockaddr *) &unwrapped;
        } else {
            // Genuine v6 destination on a v4 socket: the real kernel would fail this with
            // EAFNOSUPPORT before reaching any proxy. Keep that exact semantics.
            return orig_connect(fd, target, len);
        }
    } else if (sock_family == AF_INET6 && target->sa_family == AF_INET) {
        return orig_connect(fd, target, len); // mirror of the case above
    }

    // v6 sockets target the PURE IPv6 loopback ::1 — never the v4-mapped ::ffff:127.0.0.1:
    // Firefox opens real IPV6_V6ONLY=1 sockets and the kernel rejects mapped destinations
    // on those. SingBoxTunnel binds a second listener on [::1]:<same port> for them.
    // Storage MUST outlive the if/else that fills it: these used to be declared inside the
    // branches while proxy_addr (pointing at them) was consumed after the branch closed —
    // reading a dead stack frame. It "worked" in most apps by pure luck (nothing reused the
    // frame in between) and handed the kernel sin_family=0 garbage (EAFNOSUPPORT flood)
    // everywhere something touched that stack first — any printf in the path, for example.
    struct sockaddr_in proxy4;
    struct sockaddr_in6 proxy6;
    const struct sockaddr *proxy_addr;
    socklen_t proxy_len;
    uint16_t port = (uint16_t) st.port;
    if (sock_family == AF_INET6) {
        memset(&proxy6, 0, sizeof(proxy6));
        proxy6.sin6_family = AF_INET6;
        proxy6.sin6_port = htons(port);
        proxy6.sin6_addr.s6_addr[15] = 1; // ::1 (pure IPv6 loopback)
        proxy_addr = (const struct sockaddr *) &proxy6;
        proxy_len = sizeof(proxy6);
    } else {
        memset(&proxy4, 0, sizeof(proxy4));
        proxy4.sin_family = AF_INET;
        proxy4.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
        proxy4.sin_port = htons(port);
        proxy_addr = (const struct sockaddr *) &proxy4;
        proxy_len = sizeof(proxy4);
    }
    const char *reason = "unknown";
    int rc = orig_connect(fd, proxy_addr, proxy_len);
    if (rc != 0) {
        // Tunnel socket disappeared (port closed between state read and connect): capture
        // errno NOW — strerror() after the fcntl below would print a stale value.
        reason = strerror(errno);
    } else {
        rc = socks5_handshake(fd, eff_target, st.user, st.pass, &reason) ? 0 : -1;
    }

    if (had_nonblock) fcntl(fd, F_SETFL, flags);

    if (rc != 0) {
        LOGW("socks5 via 127.0.0.1:%d failed: %s", st.port, reason);
        errno = ECONNREFUSED;
        return -1;
    }
    char ip[INET6_ADDRSTRLEN] = "?";
    if (target->sa_family == AF_INET)
        inet_ntop(AF_INET, &((const struct sockaddr_in *) target)->sin_addr, ip, sizeof(ip));
    else if (target->sa_family == AF_INET6)
        inet_ntop(AF_INET6, &((const struct sockaddr_in6 *) target)->sin6_addr, ip, sizeof(ip));
    LOGD("redirected %s:%d via profile tunnel :%d", ip, addr_port(target), st.port);
    return 0;
}

static int new_connect(int fd, const struct sockaddr *addr, socklen_t len) {
    if (!g_bridge_enabled || !addr ||
        (addr->sa_family != AF_INET && addr->sa_family != AF_INET6)) {
        return orig_connect(fd, addr, len);
    }
    if (is_loopback(addr)) return orig_connect(fd, addr, len); // never tunnel-to-ourselves
    if (fd_is_dgram(fd)) {
        // v1 UDP policy: UDP/53 keeps working (native bionic resolver). Everything else
        // (QUIC/443, QUIC/853, NTP, ...) gets ECONNREFUSED so clients fall back to TCP fast
        // instead of hanging on a socket that will never answer.
        // TODO(udp): carry UDP through the tunnel via SOCKS5 UDP Associate (UoT) instead.
        int port = addr_port(addr);
        if (port == 53) return orig_connect(fd, addr, len);
        LOGD("UDP connect to port %d refused (v1 TCP-only bridge)", port);
        errno = ECONNREFUSED;
        return -1;
    }
    return connect_via_bridge(fd, addr, len);
}

static ssize_t new_sendto(int fd, const void *buf, size_t len, int flags,
                          const struct sockaddr *dst, socklen_t dst_len) {
    if (g_bridge_enabled && dst && fd_is_dgram(fd) &&
        (dst->sa_family == AF_INET || dst->sa_family == AF_INET6) && !is_loopback(dst) &&
        addr_port(dst) != 53) {
        errno = ECONNREFUSED;
        return -1;
    }
    return orig_sendto(fd, buf, len, flags, dst, dst_len);
}

static ssize_t new_send(int fd, const void *buf, size_t len, int flags) {
    // Connected UDP was already refused at connect(); nothing extra to do here.
    return orig_send(fd, buf, len, flags);
}

static int new_socket(int domain, int type, int protocol) {
    int fd = orig_socket(domain, type, protocol);
    if (fd >= 0 && g_bridge_enabled) fd_note_socket(fd, type);
    return fd;
}

static int new_close(int fd) {
    if (g_bridge_enabled) fd_note_close(fd);
    return orig_close(fd);
}

// ---- install ------------------------------------------------------------------

static void hook_libc(void *handle, const char *symbol, void *replace, void **orig) {
    void *target = xdl_dsym(handle, symbol, nullptr);
    if (!target) {
        LOGW("libc symbol not found: %s", symbol);
        return;
    }
    if (DobbyHook(target, replace, orig) == 0) {
        LOGD("hooked %s", symbol);
    } else {
        LOGW("DobbyHook failed for %s", symbol);
    }
}

void NetBridge::init(const char *statePath) {
    if (g_bridge_enabled) return; // idempotent
    if (!statePath) return;
    snprintf(g_state_path, sizeof(g_state_path), "%s", statePath);

    void *handle = xdl_open("libc.so", XDL_DEFAULT);
    if (!handle) {
        LOGW("xdl_open(libc.so) failed");
        return;
    }
    hook_libc(handle, "connect", (void *) new_connect, (void **) &orig_connect);
    hook_libc(handle, "socket", (void *) new_socket, (void **) &orig_socket);
    hook_libc(handle, "close", (void *) new_close, (void **) &orig_close);
    hook_libc(handle, "sendto", (void *) new_sendto, (void **) &orig_sendto);
    hook_libc(handle, "send", (void *) new_send, (void **) &orig_send);
    xdl_close(handle);

    if (!orig_connect || !orig_socket || !orig_close || !orig_sendto || !orig_send) {
        LOGW("incomplete hook set, bridge stays disabled");
        return;
    }
    g_bridge_enabled = true;
    LOGI("net bridge enabled (state file: %s)", g_state_path);
}
