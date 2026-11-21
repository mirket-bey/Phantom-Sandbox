// Host-side unit test for the NetBridge fake-DNS message builder.
// Compiles the REAL NetBridge.cpp against host libc with tiny stubs (android/log +
// Dobby/xdl link stubs); dns_build_response / fake table are statics, visible because we
// include the .cpp directly. From this directory:
//   g++ -std=gnu++17 -I stubs -I ../../Bcore/src/main/cpp test_fakedns.cpp -o /tmp/fakedns -lpthread && /tmp/fakedns
// It has earned its keep once already: it caught a 2-byte response-truncation bug
// (the 2-byte name pointer was left out of the length arithmetic) before it shipped.
#include <cstdarg>
#include <cstdio>
#include <cstring>

extern "C" int __android_log_print(int prio, const char *tag, const char *fmt, ...) {
    va_list ap;
    va_start(ap, fmt);
    fprintf(stderr, "[%s] ", tag);
    vfprintf(stderr, fmt, ap);
    fprintf(stderr, "\n");
    va_end(ap);
    return 0;
}

// Link stubs for the hooking engine (never called by these tests; dobby.h macros the
// symbol names, so the same names here resolve to the same symbols).
extern "C" {
void *xdl_open(const char *, int) { return nullptr; }
void *xdl_close(void *) { return nullptr; }
void *xdl_dsym(void *, const char *, size_t *) { return nullptr; }
int DobbyHook(void *, void *, void **) { return -1; }
}

#include "../../Bcore/src/main/cpp/Hook/NetBridge.cpp"

// ---- helpers ------------------------------------------------------------------

static int g_pass = 0, g_fail = 0;
#define CHECK(cond, name)                                                                      \
    do {                                                                                       \
        if (cond) { g_pass++; printf("  PASS %s\n", name); }                                   \
        else { g_fail++; printf("  FAIL %s (line %d)\n", name, __LINE__); }                    \
    } while (0)

static uint16_t be16(const uint8_t *p) { return (uint16_t) ((p[0] << 8) | p[1]); }

// Builds a DNS query for name/qtype. Returns total length.
static int build_query(uint8_t *q, const char *name, uint16_t qtype, uint16_t qdcount = 1,
                       bool with_opt = false) {
    memset(q, 0, 512);
    q[0] = 0xBE; q[1] = 0xEF;             // ID
    q[2] = 0x01; q[3] = 0x00;             // standard query, RD
    q[4] = (uint8_t) (qdcount >> 8); q[5] = (uint8_t) qdcount;
    size_t n = 12;
    const char *s = name;
    while (*s) {
        const char *dot = strchr(s, '.');
        size_t l = dot ? (size_t) (dot - s) : strlen(s);
        q[n++] = (uint8_t) l;
        memcpy(q + n, s, l);
        n += l;
        if (!dot) break;
        s = dot + 1;
    }
    q[n++] = 0;                            // root label
    q[n++] = (uint8_t) (qtype >> 8); q[n++] = (uint8_t) qtype;
    q[n++] = 0; q[n++] = 1;                // IN class
    if (qdcount > 1) {                     // filler second question
        q[n++] = 3; memcpy(q + n, "xyz", 3); n += 3; q[n++] = 0;
        q[n++] = 0; q[n++] = 1; q[n++] = 0; q[n++] = 1;
    }
    if (with_opt) {                        // EDNS0 OPT in authority section
        q[8] = 0; q[9] = 1;                // ARCOUNT = 1
        q[n++] = 0;                        // empty name
        q[n++] = 0; q[n++] = 41;           // TYPE OPT
        q[n++] = 4; q[n++] = 0;            // payload 4096
        q[n++] = 0; q[n++] = 0; q[n++] = 0; q[n++] = 0;
        q[n++] = 0; q[n++] = 0;            // rdlen 0
    }
    return (int) n;
}

static int answer(const uint8_t *q, int qlen, uint8_t *r) {
    return dns_build_response(q, qlen, r, 1024);
}

int main() {
    uint8_t q[512], r[1024];

    printf("A record gets a fake-IP, header well-formed\n");
    int qlen = build_query(q, "example.com", 1);
    int rl = answer(q, qlen, r);
    CHECK(rl > 0, "A: response produced");
    CHECK(r[0] == 0xBE && r[1] == 0xEF, "A: ID echoed");
    CHECK((r[2] & 0x80) && (r[3] & 0x80), "A: QR + RA set");
    CHECK(be16(r + 4) == 1 && be16(r + 6) == 1, "A: QDCOUNT=1 ANCOUNT=1");
    CHECK(be16(r + 10) == 0, "A: ARCOUNT=0 (OPT dropped)");
    // question section of "example.com": 8+4+1 name bytes + 4 type/class = 17
    CHECK(qlen == 12 + 17 && memcmp(r + 12, q + 12, 17) == 0, "A: question echoed");
    size_t a = 12 + 17;
    CHECK(r[a] == 0xC0 && r[a + 1] == 0x0C, "A: NAME is pointer 0xC00C");
    CHECK(be16(r + a + 2) == 1 && be16(r + a + 4) == 1, "A: type A class IN");
    CHECK(r[a + 6] == 0 && r[a + 7] == 0 && r[a + 8] == 0 && r[a + 9] == 60, "A: TTL 60");
    CHECK(be16(r + a + 10) == 4, "A: RDLENGTH 4");
    uint32_t ip = ((uint32_t) r[a + 12] << 24) | ((uint32_t) r[a + 13] << 16) |
                  ((uint32_t) r[a + 14] << 8) | r[a + 15];
    char ipstr[32];
    snprintf(ipstr, sizeof(ipstr), "%u.%u.%u.%u", r[a + 12], r[a + 13], r[a + 14], r[a + 15]);
    printf("    answered %s\n", ipstr);
    CHECK(ip == FAKE_V4_BASE, "A: fake-IP is 198.18.0.1 (first slot)");
    CHECK((size_t) rl == a + 16, "A: no trailing garbage (exact length)");

    printf("table consistency: connect(fake-IP) must map back to the hostname\n");
    pthread_mutex_lock(&g_fake_lock);
    const char *back = fake_host_for_v4(ip);
    pthread_mutex_unlock(&g_fake_lock);
    CHECK(back && strcmp(back, "example.com") == 0, "fake_host_for_v4 round-trip");

    printf("AAAA gets the fc00 twin of the SAME slot\n");
    qlen = build_query(q, "example.com", 28);
    rl = answer(q, qlen, r);
    a = 12 + (size_t) (qlen - 12);
    CHECK(be16(r + 6) == 1, "AAAA: ANCOUNT=1");
    CHECK(be16(r + a + 2) == 28, "AAAA: type AAAA");
    CHECK(be16(r + a + 10) == 16, "AAAA: RDLENGTH 16");
    CHECK(r[a + 12] == 0xfc && r[a + 13] == 0 && r[a + 14] == 0 && r[a + 15] == 0,
          "AAAA: ULA prefix fc00::");
    uint32_t idx6 = ((uint32_t) r[a + 12 + 12] << 24) | ((uint32_t) r[a + 12 + 13] << 16) |
                    ((uint32_t) r[a + 12 + 14] << 8) | r[a + 12 + 15];
    CHECK(idx6 == 0, "AAAA: same idx as the A answer (idx 0)");

    printf("same name is idempotent (stable slot)\n");
    qlen = build_query(q, "example.com", 1);
    rl = answer(q, qlen, r);
    a = 12 + (size_t) (qlen - 12);
    CHECK(r[a + 12] == 198 && r[a + 13] == 18 && r[a + 14] == 0 && r[a + 15] == 1,
          "second A query returns the same fake-IP");

    printf("new name gets the next slot\n");
    qlen = build_query(q, "other.example.net", 1);
    rl = answer(q, qlen, r);
    a = 12 + (size_t) (qlen - 12);
    CHECK(r[a + 15] == 2, "other.example.net -> 198.18.0.2");

    printf("EDNS0 OPT queries still answered (ARCOUNT stripped)\n");
    qlen = build_query(q, "edns.example.com", 1, 1, true);
    rl = answer(q, qlen, r);
    CHECK(rl > 0 && be16(r + 6) == 1 && be16(r + 10) == 0, "OPT: answered, OPT not echoed");

    printf("other qtypes: NOERROR, empty answer\n");
    qlen = build_query(q, "mx.example.com", 15); // MX
    rl = answer(q, qlen, r);
    CHECK(rl > 0 && (r[3] & 0x0F) == 0 && be16(r + 6) == 0 && be16(r + 4) == 1,
          "MX: NOERROR ANCOUNT=0 QDCOUNT=1");

    printf("fail-closed cases -> SERVFAIL\n");
    qlen = build_query(q, "localhost", 1);
    rl = answer(q, qlen, r);
    CHECK(rl > 0 && (r[3] & 0x0F) == 2 && be16(r + 6) == 0, "localhost -> SERVFAIL");

    qlen = build_query(q, "LocalHost", 1);
    rl = answer(q, qlen, r);
    CHECK(rl > 0 && (r[3] & 0x0F) == 2, "LocalHost -> SERVFAIL (case-insensitive bypass)");

    qlen = build_query(q, "two.example.com", 1, 2);
    rl = answer(q, qlen, r);
    CHECK(rl > 0 && (r[3] & 0x0F) == 2 && be16(r + 4) == 0, "QDCOUNT=2 -> SERVFAIL");

    uint8_t bad[32];
    memset(bad, 0, sizeof(bad));
    bad[0] = 1; bad[1] = 2; bad[3] = 0;      // query flags
    bad[4] = 0; bad[5] = 1;                   // QDCOUNT=1
    bad[12] = 0xC1; bad[13] = 0x0C;           // compressed label pointer in a QUERY
    rl = answer(bad, 20, r);
    CHECK(rl > 0 && (r[3] & 0x0F) == 2, "compressed QNAME -> SERVFAIL");

    bad[12] = 5; memcpy(bad + 13, "hello", 5); bad[18] = 0; // name hello
    bad[19] = 0; bad[20] = 0; bad[21] = 1; bad[22] = 0; bad[23] = 1;
    qlen = 24;
    rl = answer(bad, 22, r);                   // truncated mid qtype/qclass
    CHECK(rl > 0 && (r[3] & 0x0F) == 2, "truncated question -> SERVFAIL");

    printf("responses to responses are dropped\n");
    qlen = build_query(q, "resp.example.com", 1);
    q[2] |= 0x80;                              // QR set -> it's a response
    rl = answer(q, qlen, r);
    CHECK(rl == 0, "response input -> dropped");

    // ---- bridge-state heartbeat staleness ------------------------------------------------
    // The MIUI orphan class: ":black" dies with the screen off, the READY file stays on disk
    // with a dead port behind it. read_state() must decay such a READY to STATE_STALE (and
    // port=-1) purely from a stale updatedAt, while a fresh READY, a future-dated updatedAt
    // (clock jump back must not fake death), a missing updatedAt (upgrade compat: old file),
    // and non-READY states (OFF stays OFF, not "stale") all keep their meaning.
    printf("bridge READY decays to STALE when the writer stops heart-beating\n");
    char state_path[] = "/tmp/phantom-bridge-test.json";
    strcpy(g_state_path, state_path);

    // Helper: write a state file with an explicit updatedAt, then force cache revalidation
    // (the 250ms cache would otherwise hide the rewrite; staleness itself is judged at
    // return-time, so the reset only controls the FILE read, not the decay).
    auto write_state = [&](const char *state, int port, long long updated_ms) {
        FILE *f = fopen(state_path, "w");
        fprintf(f, "{\"state\":\"%s\",\"port\":%d,\"user\":\"\",\"pass\":\"\","
                   "\"updatedAt\":%lld}", state, port, updated_ms);
        fclose(f);
        g_cache_valid = false;
    };
    auto stale_read = [&]() {
        g_cache_valid = false; // judge at fresh-file + return-time wall clock
        return read_state();
    };

    long long now = now_real_ms();
    write_state("ready", 38000, now);
    BridgeState st = stale_read();
    CHECK(st.kind == STATE_READY && st.port == 38000, "fresh READY stays READY with its port");

    write_state("ready", 38000, now - BRIDGE_STALE_MS - 1000);
    st = stale_read();
    CHECK(st.kind == STATE_STALE && st.port == -1, "READY older than window -> STALE, port gone");

    write_state("ready", 38000, now + 60000); // clock jumped back: beacon is "from the future"
    st = stale_read();
    CHECK(st.kind == STATE_READY && st.port == 38000, "future updatedAt -> fresh, not fake death");

    write_state("ready", 38000, 0); // pre-heartbeat file (upgrade window): keep trusting
    st = stale_read();
    CHECK(st.kind == STATE_READY && st.port == 38000, "updatedAt=0 (no beacon) -> READY kept");

    write_state("off", -1, now - BRIDGE_STALE_MS - 1000);
    st = stale_read();
    CHECK(st.kind == STATE_OFF, "old updatedAt does NOT turn OFF into STALE");

    write_state("ready", 38000, now);
    st = read_state(); // fresh READY served from the 250ms cache...
    CHECK(st.kind == STATE_READY, "cached READY is fine while heartbeat is fresh");
    { // ...and decays to STALE from the SAME cached snapshot once the window passes:
        // simulate by rewinding the stored beacon past the window without touching the file.
        pthread_mutex_lock(&g_state_lock);
        g_cached.updated_ms = now_real_ms() - BRIDGE_STALE_MS - 1;
        g_cache_valid = true;
        g_cache_read_ms = now_ms(); // force cache hit
        pthread_mutex_unlock(&g_state_lock);
        st = read_state();
        CHECK(st.kind == STATE_STALE && st.port == -1, "cached READY decays to STALE between reads");
    }

    // json_long robustness: missing key -> 0 fallback (never crash, never garbage)
    {
        const char *no_ts = "{\"state\":\"ready\",\"port\":38000}";
        CHECK(json_long(no_ts, "updatedAt", 0) == 0, "json_long: missing key -> fallback");
        const char *with_ts = "{\"updatedAt\":1700000000123,\"state\":\"ready\"}";
        CHECK(json_long(with_ts, "updatedAt", -1) == 1700000000123LL,
              "json_long: 13-digit epoch parses exactly");
        CHECK(json_long(with_ts, "updatedAt", -1) < 0x7FFFFFFFFFFFFFFFLL, "json_long sane range");
    }
    remove(state_path);

    printf("\n%d passed, %d failed\n", g_pass, g_fail);
    return g_fail ? 1 : 0;
}
