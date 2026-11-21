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
// v2 DNS (2026-11-19): getaddrinfo is hooked too. In-process resolvers (native SDKs, Gecko)
//   get fake IPs from 198.18.0.0/15 (+ fc00::<idx> v6 twins); connect() of a fake IP sends a
//   SOCKS5 ATYP=3 (domain) CONNECT, so the REAL resolution happens at the tunnel exit.
// v3 (2026-11-20): android_getaddrinfofornet hooked with the same policy — that is the ONLY
//   entry point libcore's InetAddress.getAllByName uses (verified on device: libjavacore.so
//   imports exactly android_getaddrinfofornet + getnameinfo), so the Java/netd DNS class is
//   closed at the source: the JVM never asks netd for a foreign name anymore.
//   Signature (verified from the device's arm64 call site, Android 12):
//     int android_getaddrinfofornet(node, service, hints, unsigned netId, unsigned mark, res)
//   netId/mark only matter to the real resolver, which we bypass anyway on the fake-IP path.
//   No resolver call happens inside the fake-IP path, so the hook cannot recurse.
// v4 (2026-11-20): the raw-UDP/53 class (Cronet/Chromium async resolver and similar SDKs —
//   they craft DNS packets and sendto() directly, so NO resolver symbol ever fires) is
//   closed at the packet level: dgram port-53 connect()/sendto() destinations are rewritten
//   to an in-process fake-DNS responder on loopback that answers A/AAAA from the same
//   fake-IP table. The query never leaves the phone (loopback is never guard-captured);
//   the real resolution happens at the tunnel exit when the fake IP is connected.
//   Remaining DNS surface (documented): getnameinfo reverse/PTR (low priority);
//   DNS-over-TCP/53 rides the tunnel as ATYP=1 to the REAL server from the exit (safe vs
//   the ISP, not fake-IP'd); sendmsg bypasses the UDP hooks (pre-existing v1 gap).
//
// v1 known gaps (deliberate, for shipping):
//   - UDP (other than 53/loopback) gets ECONNREFUSED instead of being tunnelled: no SOCKS5
//     UDP-Associate (UoT) yet. ECONNREFUSED makes QUIC/HTTP3 clients fall back to TCP fast.
//     We do NOT want UDP dropped forever — a future step must carry UDP over SOCKS5 UoT.
//   - sendmsg is hooked since v4 (it was the v1 UDP bypass). recvmsg/recvmmsg stay
//     un-hooked: they are receive-side and hold no leak path (replies to faked queries
//     never leave the process anyway).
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
#include <poll.h>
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
static ssize_t (*orig_sendmsg)(int, const struct msghdr *, int) = nullptr;

static bool g_bridge_enabled = false;

// ---- state file -------------------------------------------------------------

enum StateKind {
    STATE_MISSING = 0, // file never seen yet -> wait (server writes it on tunnel start)
    STATE_STARTING = 1,
    STATE_READY = 2,
    STATE_FAILED = 3,
    STATE_OFF = 4,
    STATE_STALE = 5, // READY but the writer (:black) stopped heart-beating updatedAt: the
                     // sing-box behind the port is dead (MIUI kills :black with the screen
                     // off — observed 2026-11-19/20). Treat as down: dialing the frozen port
                     // would hang or leak ECONNREFUSED forever. A real :black restart ALWAYS
                     // rewrites the file starting at "starting", so refusing a stale READY
                     // never refuses a live tunnel.
};

// A READY whose updatedAt is older than this is STATE_STALE. TunnelManager touches it every
// 5s; 6 missed beats tolerates MIUI freeze jitter without trusting a dead writer.
#define BRIDGE_STALE_MS 30000LL

struct BridgeState {
    int kind;
    int port;
    char user[64];
    char pass[128];
    long long updated_ms; // writer's System.currentTimeMillis at last write (wall clock, UTC)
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

// Wall clock — ONLY for comparing against the writer's updatedAt (its clock, epoch-based).
// Never use for durations (NTP/DST/manual jumps). Negative age (clock moved back) means
// "fresh" — a clock jump must not fake a writer death.
static long long now_real_ms() {
    struct timespec ts;
    clock_gettime(CLOCK_REALTIME, &ts);
    return (long long) ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}

static const char *state_name(int kind) {
    switch (kind) {
        case STATE_MISSING: return "missing";
        case STATE_STARTING: return "starting";
        case STATE_READY: return "ready";
        case STATE_FAILED: return "failed";
        case STATE_OFF: return "off";
        default: return "stale";
    }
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

static long long json_long(const char *buf, const char *key, long long fallback) {
    char pattern[64];
    snprintf(pattern, sizeof(pattern), "\"%s\":", key);
    const char *p = strstr(buf, pattern);
    if (!p) return fallback;
    p += strlen(pattern);
    return strtoll(p, nullptr, 10);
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
            g_cached.updated_ms = 0;
        } else {
            g_file_was_seen = true;
            int fd = open(g_state_path, O_RDONLY | O_CLOEXEC);
            char buf[512];
            ssize_t n = fd >= 0 ? read(fd, buf, sizeof(buf) - 1) : -1;
            if (fd >= 0) close(fd);
            if (n < 0) {
                g_cached.kind = STATE_FAILED;
                g_cached.port = -1;
                g_cached.updated_ms = 0;
            } else {
                buf[n] = '\0';
                char state[32] = "";
                json_str(buf, "state", state, sizeof(state));
                g_cached.port = json_int(buf, "port", -1);
                g_cached.updated_ms = json_long(buf, "updatedAt", 0);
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
    // Heartbeat staleness is judged against the wall clock at RETURN, not at file-read time,
    // so a cached READY correctly decays to STALE between reads (250ms cache << 30s window).
    if (snapshot.kind == STATE_READY && snapshot.updated_ms > 0 &&
        now_real_ms() - snapshot.updated_ms > BRIDGE_STALE_MS) {
        snapshot.kind = STATE_STALE;
        snapshot.port = -1;
    }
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

// ---- fake-IP DNS (v2) ---------------------------------------------------------
//
// Maps hostnames resolved IN THIS PROCESS to benchmark-range fake IPs:
//   fake v4 = 198.18.0.1 + idx   (198.18.0.0/15, RFC 2544 — what mainstream proxies use)
//   fake v6 = fc00::<idx>        (ULA, same idx)
// The table is process-local by design: resolution (getaddrinfo) and use (connect) happen in
// the same virtual-app process. connect() of a fake IP becomes a SOCKS5 ATYP=3 CONNECT that
// carries the HOSTNAME, so the real resolution happens at the tunnel exit.
//
// freeaddrinfo compatibility: bionic's freeaddrinfo just walks the ai_next chain and free()s
// ai_addr / ai_canonname / addrinfo — no private bookkeeping — so malloc-ing the exact same
// shape here is safe for apps calling the real freeaddrinfo on our results.

#define FAKE_DNS_CAP 8192                    // slots; hostname strings live inline
#define FAKE_IP_MAX 131069u                  // 198.18.0.1 + FAKE_IP_MAX = last usable in /15
#define FAKE_V4_BASE 0xC6120001u             // 198.18.0.1 in host byte order

struct FakeEntry {
    uint32_t idx;   // FAKE_IP_MAX+1 = empty slot
    char host[254]; // hostnames max 253 chars (RFC 1035)
};

static pthread_mutex_t g_fake_lock = PTHREAD_MUTEX_INITIALIZER;
static FakeEntry g_fake_tab[FAKE_DNS_CAP];
static uint32_t g_fake_next = 0;

// Caller holds g_fake_lock.
static uint32_t fake_assign(const char *host) {
    size_t cap = FAKE_DNS_CAP;
    for (size_t i = 0; i < cap; i++) {
        if (g_fake_tab[i].idx <= FAKE_IP_MAX && strcmp(g_fake_tab[i].host, host) == 0)
            return g_fake_tab[i].idx;
    }
    uint32_t idx = g_fake_next;
    g_fake_next = (g_fake_next + 1) % (FAKE_IP_MAX + 1); // wraps: oldest slots get overwritten
    FakeEntry &e = g_fake_tab[idx % cap];                // (stale old fake IP remaps — logged)
    if (e.idx <= FAKE_IP_MAX && e.host[0])
        LOGD("fake-IP table full, evicting %s", e.host);
    e.idx = idx;
    snprintf(e.host, sizeof(e.host), "%s", host);
    return idx;
}

// Caller holds g_fake_lock. Returns hostname for our fake v4, or nullptr.
static const char *fake_host_for_v4(uint32_t h) {
    if (h < FAKE_V4_BASE || h - FAKE_V4_BASE > FAKE_IP_MAX) return nullptr;
    uint32_t idx = h - FAKE_V4_BASE;
    FakeEntry &e = g_fake_tab[idx % FAKE_DNS_CAP];
    return (e.idx == idx) ? e.host : nullptr;
}

// Caller holds g_fake_lock. Returns hostname for our fake v6 (fc00::<idx>), or nullptr.
static const char *fake_host_for_v6(const struct in6_addr *a) {
    if (a->s6_addr[0] != 0xfc) return nullptr;
    for (int i = 1; i < 12; i++) if (a->s6_addr[i]) return nullptr;
    uint32_t idx = ntohl(*reinterpret_cast<const uint32_t *>(&a->s6_addr[12]));
    if (idx > FAKE_IP_MAX) return nullptr;
    FakeEntry &e = g_fake_tab[idx % FAKE_DNS_CAP];
    return (e.idx == idx) ? e.host : nullptr;
}

// The hostname a connect() target refers to IF it is one of our fake IPs, else nullptr.
static const char *fake_lookup_host(const struct sockaddr *t) {
    if (!t) return nullptr;
    pthread_mutex_lock(&g_fake_lock);
    const char *host = nullptr;
    if (t->sa_family == AF_INET) {
        host = fake_host_for_v4(ntohl(((const struct sockaddr_in *) t)->sin_addr.s_addr));
    } else if (t->sa_family == AF_INET6) {
        host = fake_host_for_v6(&((const struct sockaddr_in6 *) t)->sin6_addr);
    }
    pthread_mutex_unlock(&g_fake_lock);
    return host;
}

// ---- fake-DNS responder (v4, 2026-11-20) --------------------------------------
//
// Closes the LAST forward-DNS class: raw-UDP/53 senders (Cronet/Chromium's async resolver
// and similar SDKs). They never call any Bionic resolver function — which is exactly why
// the v2/v3 hooks miss them — they hand-craft DNS packets and sendto() them to public
// name servers from inside the app process. With the guard up those queries were captured
// and dropped (the component's DNS silently died); with the guard down they leaked to the
// ISP in cleartext.
//
// Fix: a UDP/53 connect()/sendto() is rewritten to an in-process fake-DNS responder on
// loopback (dual-stack: one :: socket with V6ONLY=0 answers both 127.0.0.1 and ::1
// clients), which replies from the fake-IP table above. The query never leaves the phone
// (loopback is never captured by the guard; not even Tor is involved). The app then
// connect()s the fake IP and the normal ATYP=3 domain CONNECT makes the REAL resolution
// happen at the tunnel exit — same exit-geo answer, same privacy, zero extra infra.
// (This is the "fake-IP at packet level" option from the DNS plan: a DoH answer engine
// over the funnel would resolve the same names at the same exit, for an extra TLS client
// and a Java bridge — kept as the fallback plan only if some app proves fake-IPs unusable.)
//
// Delivery is kernel-mediated on purpose: the app's socket really talks to the responder
// over loopback, so recv/epoll readiness work without hooking them. Accepted risk (target
// class verified): unconnected sendto+recvfrom apps see the reply source 127.0.0.1:<port>
// instead of <server>:53 and would reject it — Chromium uses CONNECTed sockets and does
// not check. AAAA gets the fc00::idx twin; other qtypes get an empty NOERROR; names the
// bypass policy excludes (localhost/.local) and malformed queries get SERVFAIL — we never
// forward anything, fail-closed. DNS-over-TCP/53 is deliberately NOT faked: connect()
// takes it into the tunnel (ATYP=1 to the real server from the exit) which is already safe.

static pthread_once_t g_dns_once = PTHREAD_ONCE_INIT;
static int g_dns_fd = -1;                    // responder socket (dual-stack, random port)
static struct sockaddr_in g_dns4;            // 127.0.0.1:<port> for v4/v4-mapped clients
static struct sockaddr_in6 g_dns6;           // [::1]:<port> for v6-only clients

// Parses the (single) uncompressed QNAME at offset 12; lowercases it (fake-table keys come
// from getaddrinfo node names — RFC says case-insensitive) and reads qtype/qclass.
// Returns the question section's byte length, or -1 (malformed / compressed / too long).
static int dns_parse_question(const uint8_t *q, int qlen, char *host, size_t hostmax,
                              uint16_t *qtype, uint16_t *qclass) {
    size_t i = 12, hlen = 0;
    host[0] = '\0';
    while (true) {
        if (i >= (size_t) qlen) return -1;
        uint8_t l = q[i];
        if (l == 0) { i++; break; }
        if ((l & 0xC0) != 0) return -1; // no label compression allowed in a query
        if (i + 1 + l > (size_t) qlen) return -1;
        if (hlen + l + 2 >= hostmax) return -1;
        if (hlen) host[hlen++] = '.';
        for (uint8_t k = 1; k <= l; k++) {
            char c = (char) q[i + k];
            host[hlen++] = (c >= 'A' && c <= 'Z') ? (char) (c + 32) : c;
        }
        host[hlen] = '\0';
        i += 1 + l;
    }
    if (i + 4 > (size_t) qlen) return -1;
    *qtype = (uint16_t) ((q[i] << 8) | q[i + 1]);
    *qclass = (uint16_t) ((q[i + 2] << 8) | q[i + 3]);
    return (int) (i + 4 - 12);
}

// Builds the answer for query q (returns byte length, or 0 to drop). Never forwards.
static int dns_build_response(const uint8_t *q, int qlen, uint8_t *r, int rmax) {
    if (qlen < 12 || (q[2] & 0x80)) return 0; // too small, or it's already a response
    uint16_t qd = (uint16_t) ((q[4] << 8) | q[5]);
    char host[256];
    uint16_t qtype = 0, qclass = 1;
    int qsec = dns_parse_question(q, qlen, host, sizeof(host), &qtype, &qclass);
    bool servfail = (qd != 1 || qsec < 0 || !host[0] ||
                     strcmp(host, "localhost") == 0 || strstr(host, ".local") != nullptr);
    if (servfail) qsec = -1; // don't trust an unverified question section for echoing
    if (rmax < 512) return 0;

    memcpy(r, q, 2);                       // ID echoed
    r[2] = (uint8_t) (q[2] | 0x80);        // QR
    r[3] = servfail ? 0x82 : (uint8_t) (q[3] | 0x80); // RA (+SERVFAIL)
    r[4] = 0; r[5] = servfail ? 0 : 1;     // QDCOUNT
    r[6] = 0; r[7] = 0;                    // ANCOUNT
    r[8] = 0; r[9] = 0; r[10] = 0; r[11] = 0;
    size_t n = 12;
    if (servfail) return (int) n;

    memcpy(r + n, q + 12, (size_t) qsec);  // question echoed verbatim
    n += (size_t) qsec;

    if (qtype == 1 || qtype == 28) {       // A / AAAA -> fake-IP twins
        pthread_mutex_lock(&g_fake_lock);
        uint32_t idx = fake_assign(host);
        pthread_mutex_unlock(&g_fake_lock);
        r[n] = 0xC0; r[n + 1] = 0x0C;      // NAME = pointer to the question (offset 12)
        size_t a = n + 2;
        r[a] = (uint8_t) (qtype >> 8); r[a + 1] = (uint8_t) qtype;
        r[a + 2] = (uint8_t) (qclass >> 8); r[a + 3] = (uint8_t) qclass;
        r[a + 4] = 0; r[a + 5] = 0; r[a + 6] = 0; r[a + 7] = 60; // TTL 60s
        // a already counted the 2-byte name pointer; total = fixed 10 + rdata.
        if (qtype == 1) {
            uint32_t be = htonl(FAKE_V4_BASE + idx);
            r[a + 8] = 0; r[a + 9] = 4;
            memcpy(r + a + 10, &be, 4);
            n = a + 10 + 4;
        } else {
            r[a + 8] = 0; r[a + 9] = 16;
            memset(r + a + 10, 0, 16);
            r[a + 10] = 0xfc;
            uint32_t be = htonl(idx);
            memcpy(r + a + 10 + 12, &be, 4);
            n = a + 10 + 16;
        }
        r[7] = 1;                          // ANCOUNT
        LOGD("fake-DNS answered %s %s from table (query never left the phone)", host,
             qtype == 1 ? "A" : "AAAA");
    }
    // Any other qtype: NOERROR, zero answers (empty-as-bogus; fail-closed by content).
    return (int) n;
}

static void *dns_serve(void *unused) {
    (void) unused;
    uint8_t q[1024], r[1024];
    while (true) {
        struct sockaddr_storage from;
        socklen_t fl = sizeof(from);
        ssize_t n = recvfrom(g_dns_fd, q, sizeof(q), 0, (struct sockaddr *) &from, &fl);
        if (n <= 0) continue;
        int rl = dns_build_response(q, (int) n, r, sizeof(r));
        if (rl > 0) orig_sendto(g_dns_fd, r, (size_t) rl, 0, (struct sockaddr *) &from, fl);
    }
    return nullptr;
}

static void dns_start(void) {
    int fd = orig_socket(AF_INET6, SOCK_DGRAM, 0);
    if (fd < 0) {
        LOGW("fake-DNS: socket() failed, UDP/53 stays on the v1 pass-through policy");
        return;
    }
    int off = 0;
    setsockopt(fd, IPPROTO_IPV6, IPV6_V6ONLY, &off, sizeof(off)); // dual-stack: :: answers v4 too
    struct sockaddr_in6 any;
    memset(&any, 0, sizeof(any));
    any.sin6_family = AF_INET6; // all-zero address = wildcard, port 0 = kernel-picked
    socklen_t alen = sizeof(any);
    if (bind(fd, (struct sockaddr *) &any, sizeof(any)) != 0 ||
        getsockname(fd, (struct sockaddr *) &any, &alen) != 0) {
        LOGW("fake-DNS: bind failed, UDP/53 stays on the v1 pass-through policy");
        orig_close(fd);
        return;
    }
    memset(&g_dns4, 0, sizeof(g_dns4));
    g_dns4.sin_family = AF_INET;
    g_dns4.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    g_dns4.sin_port = any.sin6_port;
    g_dns6 = any;
    g_dns6.sin6_addr.s6_addr[15] = 1; // [::1]
    g_dns_fd = fd;
    pthread_t t;
    pthread_create(&t, nullptr, dns_serve, nullptr);
    pthread_setname_np(t, "FakeDns");
    LOGI("fake-DNS responder up on 127.0.0.1:%d / [::1]:%d", ntohs(g_dns4.sin_port),
         ntohs(g_dns4.sin_port));

    // Self-test: probe the responder through the REAL kernel loopback path (same socket
    // machinery an app's query will take), so delivery is proven per process instead of
    // waiting for some app to happen to emit raw UDP/53. Costs one fake-table slot for a
    // name in RFC-6761's .invalid TLD (no app can query it).
    int probe = orig_socket(AF_INET, SOCK_DGRAM, 0);
    if (probe >= 0) {
        static const uint8_t selfq[] = {
            0xCA, 0xFE, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            7, 'p', 'h', 'a', 'n', 't', 'o', 'm', 7, 'i', 'n', 'v', 'a', 'l', 'i', 'd',
            0,   0,    1,    0,    1};
        if (orig_sendto(probe, selfq, sizeof(selfq), 0, (const struct sockaddr *) &g_dns4,
                        sizeof(g_dns4)) == (ssize_t) sizeof(selfq)) {
            struct pollfd pfd;
            pfd.fd = probe;
            pfd.events = POLLIN;
            pfd.revents = 0;
            if (poll(&pfd, 1, 1000) > 0) {
                uint8_t rp[128];
                ssize_t n = recvfrom(probe, rp, sizeof(rp), 0, nullptr, nullptr);
                // "phantom.invalid" question is 21 bytes -> rdata starts at 12+21+2+10=45
                if (n >= 49 && rp[0] == 0xCA && rp[1] == 0xFE && (rp[2] & 0x80) &&
                    rp[6] == 0 && rp[7] == 1 && rp[45] == 198 && rp[46] == 18)
                    LOGI("fake-DNS self-test OK (loopback roundtrip, answer %u.%u.%u.%u)",
                         rp[45], rp[46], rp[47], rp[48]);
                else
                    LOGW("fake-DNS self-test: malformed answer (%zd bytes)", n);
            } else {
                LOGW("fake-DNS self-test TIMEOUT — responder thread not answering?");
            }
        }
        orig_close(probe);
    }
}

// Responder address matching the app's destination family (v4-mapped -> plain v4, mirroring
// the SOCKS unwrap rule; V6ONLY clients get ::1).
static const struct sockaddr *dns_pick_addr(const struct sockaddr *dst, socklen_t *l) {
    if (dst->sa_family == AF_INET) {
        *l = sizeof(g_dns4);
        return (const struct sockaddr *) &g_dns4;
    }
    const struct in6_addr *a6 = &((const struct sockaddr_in6 *) dst)->sin6_addr;
    if (IN6_IS_ADDR_V4MAPPED(a6)) {
        *l = sizeof(g_dns4);
        return (const struct sockaddr *) &g_dns4;
    }
    *l = sizeof(g_dns6);
    return (const struct sockaddr *) &g_dns6;
}

static struct addrinfo *make_ai(int family, int socktype, int protocol, uint32_t idx,
                                const char *host) {
    struct addrinfo *ai = (struct addrinfo *) calloc(1, sizeof(struct addrinfo));
    if (!ai) return nullptr;
    if (family == AF_INET) {
        struct sockaddr_in *sa = (struct sockaddr_in *) calloc(1, sizeof(struct sockaddr_in));
        if (!sa) { free(ai); return nullptr; }
        sa->sin_family = AF_INET;
        sa->sin_addr.s_addr = htonl(FAKE_V4_BASE + idx);
        ai->ai_family = AF_INET;
        ai->ai_addr = (struct sockaddr *) sa;
        ai->ai_addrlen = sizeof(struct sockaddr_in);
    } else {
        struct sockaddr_in6 *sa6 = (struct sockaddr_in6 *) calloc(1, sizeof(struct sockaddr_in6));
        if (!sa6) { free(ai); return nullptr; }
        sa6->sin6_family = AF_INET6;
        sa6->sin6_addr.s6_addr[0] = 0xfc;
        uint32_t be = htonl(idx);
        memcpy(&sa6->sin6_addr.s6_addr[12], &be, 4);
        ai->ai_family = AF_INET6;
        ai->ai_addr = (struct sockaddr *) sa6;
        ai->ai_addrlen = sizeof(struct sockaddr_in6);
    }
    ai->ai_socktype = socktype;
    ai->ai_protocol = protocol;
    ai->ai_flags = AI_CANONNAME;
    ai->ai_canonname = strdup(host);
    return ai;
}

static int (*orig_getaddrinfo)(const char *, const char *, const struct addrinfo *,
                               struct addrinfo **) = nullptr;
static int (*orig_getaddrinfofornet)(const char *, const char *, const struct addrinfo *,
                                     unsigned, unsigned, struct addrinfo **) = nullptr;

// True when this lookup must stay on the REAL resolver (bridge off, structurally local
// lookups, numeric hosts, mDNS). Shared by both Bionic entry points.
static bool fake_bypass_lookup(const char *node, const struct addrinfo *hints,
                               struct addrinfo **res) {
    if (!g_bridge_enabled || !node || !node[0] || !res) return true;
    if (hints && (hints->ai_flags & (AI_PASSIVE | AI_NUMERICHOST))) return true;
    struct in_addr p4;
    struct in6_addr p6;
    if (inet_pton(AF_INET, node, &p4) == 1 || inet_pton(AF_INET6, node, &p6) == 1) return true;
    // Local names must keep resolving locally (mDNS device discovery, loopback).
    if (strcmp(node, "localhost") == 0 || strcmp(node, "localhost.localdomain") == 0 ||
        strstr(node, ".local") != nullptr)
        return true;
    return false;
}

// Assigns fake addrs for `node` into *res. `via` names the entry point (test visibility).
// Returns 0, or EAI_MEMORY on alloc failure.
static int fake_build_result(const char *node, const struct addrinfo *hints,
                             struct addrinfo **res, const char *via) {
    uint32_t idx;
    pthread_mutex_lock(&g_fake_lock);
    idx = fake_assign(node);
    pthread_mutex_unlock(&g_fake_lock);

    int family = hints ? hints->ai_family : AF_UNSPEC;
    int socktype = hints ? hints->ai_socktype : 0;
    int families[2] = {AF_INET, AF_INET6};
    int nf = 2;
    if (family == AF_INET || family == AF_INET6) { families[0] = family; nf = 1; }
    int socktypes[2] = {SOCK_STREAM, SOCK_DGRAM};
    int ns = 2;
    if (socktype) { socktypes[0] = socktype; ns = 1; }

    struct addrinfo *head = nullptr, *tail = nullptr;
    for (int f = 0; f < nf; f++) {
        for (int s = 0; s < ns; s++) {
            int protocol = (socktypes[s] == SOCK_DGRAM) ? IPPROTO_UDP : IPPROTO_TCP;
            struct addrinfo *ai = make_ai(families[f], socktypes[s], protocol, idx, node);
            if (!ai) { freeaddrinfo(head); return EAI_MEMORY; }
            if (!tail) head = ai; else tail->ai_next = ai;
            tail = ai;
        }
    }
    if (!head) return EAI_MEMORY;
    *res = head;
    LOGD("fake-IP assigned %s -> 198.18.%u.%u (resolves at tunnel exit, via %s)", node,
         ((FAKE_V4_BASE + idx) >> 8) & 0xff, (FAKE_V4_BASE + idx) & 0xff, via);
    return 0;
}

static int new_getaddrinfo(const char *node, const char *service, const struct addrinfo *hints,
                           struct addrinfo **res) {
    if (fake_bypass_lookup(node, hints, res))
        return orig_getaddrinfo(node, service, hints, res);
    return fake_build_result(node, hints, res, "getaddrinfo");
}

// The entry point libcore's InetAddress.getAllByName actually calls (Java resolver class).
// netId/mark are only meaningful to the real resolver and are dropped on the fake-IP path.
static int new_getaddrinfofornet(const char *node, const char *service,
                                 const struct addrinfo *hints, unsigned netId, unsigned mark,
                                 struct addrinfo **res) {
    if (fake_bypass_lookup(node, hints, res))
        return orig_getaddrinfofornet(node, service, hints, netId, mark, res);
    return fake_build_result(node, hints, res, "android_getaddrinfofornet");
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
// `host` (when non-null) is a fake-IP hostname mapping: send it as SOCKS5 ATYP=3 so the proxy
// resolves the name itself (at the tunnel exit) instead of connecting to our fake IP.
static bool socks5_handshake(int fd, const struct sockaddr *target, const char *host,
                             const char *user, const char *pass, const char **reason) {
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

    uint8_t req[4 + 1 + 255 + 2];
    req[0] = 0x05;
    req[1] = 0x01; // CONNECT
    req[2] = 0x00;
    size_t len;
    if (host) {
        size_t hl = strlen(host);
        if (hl > 255) { *reason = "hostname too long for SOCKS5"; return false; }
        int port = addr_port(target);
        if (port <= 0) { *reason = "no port on fake-IP target"; return false; }
        uint16_t be_port = htons((uint16_t) port);
        req[3] = 0x03; // ATYP domain
        req[4] = (uint8_t) hl;
        memcpy(req + 5, host, hl);
        memcpy(req + 5 + hl, &be_port, 2);
        len = 5 + hl + 2;
    } else if (target->sa_family == AF_INET) {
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
        if (st.kind == STATE_STALE) {
            // Writer silent: the port in the file belongs to a dead sing-box (":black" was
            // killed). Refuse NOW instead of waiting out the bootstrap timeout — and unlike
            // dialing the frozen port, the app gets a clean ENETUNREACH it can retry on.
            LOGW("bridge heartbeat stale -> refusing connect (funnel writer presumed dead)");
            errno = ENETUNREACH;
            return -1;
        }
        if (st.kind == STATE_FAILED || st.kind == STATE_OFF) {
            LOGW("tunnel state=%s -> refusing connect (fail closed)", state_name(st.kind));
            errno = ENETUNREACH;
            return -1;
        }
        if (waited >= BRIDGE_WAIT_TIMEOUT_MS) {
            LOGW("tunnel not ready after %lld ms -> refusing connect", (long long) waited);
            errno = ENETUNREACH;
            return -1;
        }
        if (!logged_wait) {
            LOGI("tunnel not ready (state=%s), holding connect open (max %d ms)",
                 state_name(st.kind), BRIDGE_WAIT_TIMEOUT_MS);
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
    // Function-scope on purpose (static table pointer, safe to keep): used by both the
    // handshake and the log line below — see the dangling-frame lesson from 2026-11-18.
    const char *fake_host = fake_lookup_host(eff_target);

    const char *reason = "unknown";
    int rc = orig_connect(fd, proxy_addr, proxy_len);
    if (rc != 0) {
        // Tunnel socket disappeared (port closed between state read and connect): capture
        // errno NOW — strerror() after the fcntl below would print a stale value.
        reason = strerror(errno);
    } else {
        rc = socks5_handshake(fd, eff_target, fake_host, st.user, st.pass, &reason) ? 0 : -1;
    }

    if (had_nonblock) fcntl(fd, F_SETFL, flags);

    if (rc != 0) {
        LOGW("socks5 via 127.0.0.1:%d failed: %s", st.port, reason);
        errno = ECONNREFUSED;
        return -1;
    }
    if (fake_host) {
        LOGD("redirected %s:%d (domain, resolved at exit) via profile tunnel :%d", fake_host,
             addr_port(target), st.port);
        return 0;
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
        // v4 UDP policy: UDP/53 is answered locally by the fake-DNS responder (the query
        // never leaves the phone; see the responder section). Everything else
        // (QUIC/443, QUIC/853, NTP, ...) gets ECONNREFUSED so clients fall back to TCP fast
        // instead of hanging on a socket that will never answer.
        // TODO(udp): carry UDP through the tunnel via SOCKS5 UDP Associate (UoT) instead.
        int port = addr_port(addr);
        if (port == 53) {
            pthread_once(&g_dns_once, dns_start);
            if (g_dns_fd >= 0) {
                socklen_t rl;
                const struct sockaddr *ra = dns_pick_addr(addr, &rl);
                return orig_connect(fd, ra, rl);
            }
            return orig_connect(fd, addr, len); // responder dead: v1 pass-through
        }
        LOGD("UDP connect to port %d refused (v1 TCP-only bridge)", port);
        errno = ECONNREFUSED;
        return -1;
    }
    return connect_via_bridge(fd, addr, len);
}

static ssize_t new_sendto(int fd, const void *buf, size_t len, int flags,
                          const struct sockaddr *dst, socklen_t dst_len) {
    if (g_bridge_enabled && dst && fd_is_dgram(fd) &&
        (dst->sa_family == AF_INET || dst->sa_family == AF_INET6) && !is_loopback(dst)) {
        if (addr_port(dst) == 53) {
            // Unconnected raw resolvers (Cronet class): same local answer path as the
            // connect() rewrite — the query never leaves the phone.
            pthread_once(&g_dns_once, dns_start);
            if (g_dns_fd >= 0) {
                socklen_t rl;
                const struct sockaddr *ra = dns_pick_addr(dst, &rl);
                return orig_sendto(fd, buf, len, flags, ra, rl);
            }
        } else {
            errno = ECONNREFUSED;
            return -1;
        }
    }
    return orig_sendto(fd, buf, len, flags, dst, dst_len);
}

static ssize_t new_send(int fd, const void *buf, size_t len, int flags) {
    // Connected UDP was already refused at connect(); nothing extra to do here.
    return orig_send(fd, buf, len, flags);
}

// sendmsg was the documented v1 UDP bypass (Cronet variants send DNS via sendmsg).
// Same policy as new_sendto: UDP/53 -> fake-DNS responder, other UDP -> ECONNREFUSED.
static ssize_t new_sendmsg(int fd, const struct msghdr *msg, int flags) {
    if (g_bridge_enabled && msg && msg->msg_name && fd_is_dgram(fd)) {
        const struct sockaddr *dst = (const struct sockaddr *) msg->msg_name;
        if ((dst->sa_family == AF_INET || dst->sa_family == AF_INET6) && !is_loopback(dst)) {
            if (addr_port(dst) != 53) {
                errno = ECONNREFUSED;
                return -1;
            }
            pthread_once(&g_dns_once, dns_start);
            if (g_dns_fd >= 0) {
                struct msghdr m = *msg; // shallow copy: only msg_name/namelen change
                socklen_t rl;
                m.msg_name = (void *) dns_pick_addr(dst, &rl);
                m.msg_namelen = rl;
                return orig_sendmsg(fd, &m, flags);
            }
        }
    }
    return orig_sendmsg(fd, msg, flags);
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
    hook_libc(handle, "sendmsg", (void *) new_sendmsg, (void **) &orig_sendmsg);
    // Not in the mandatory set: without them the bridge still works in v1 IP-CONNECT mode,
    // just without DNS privacy for the in-process / Java resolvers.
    hook_libc(handle, "getaddrinfo", (void *) new_getaddrinfo, (void **) &orig_getaddrinfo);
    hook_libc(handle, "android_getaddrinfofornet", (void *) new_getaddrinfofornet,
              (void **) &orig_getaddrinfofornet);
    xdl_close(handle);

    if (!orig_connect || !orig_socket || !orig_close || !orig_sendto || !orig_send) {
        LOGW("incomplete hook set, bridge stays disabled");
        return;
    }
    g_bridge_enabled = true;
    LOGI("net bridge enabled (state file: %s)", g_state_path);
    // Start the fake-DNS responder eagerly (not on first UDP/53): it self-tests its
    // loopback delivery path at startup, which makes the per-process proof deterministic.
    pthread_once(&g_dns_once, dns_start);
}
