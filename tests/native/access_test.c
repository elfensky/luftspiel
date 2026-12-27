/* Which sender may do what: the real request code of UxPlay, with senders at any address and without sockets.
   run_tests.py turns the client half of UxPlay's srp.c on for this test. */
#include <arpa/inet.h>
#include <sys/socket.h>
#include <unistd.h>
#include <time.h>

static time_t now_s = 1000;
static int fake_clock(clockid_t id, struct timespec *ts) {
    (void) id;
    *ts = (struct timespec) { .tv_sec = now_s };
    return 0;
}

#include "httpd.c"
#define clock_gettime fake_clock
#include "raop.c"
#include "srp.h"
#undef clock_gettime

#define CHECK(x) do { if (!(x)) { printf("FAIL %s:%d %s\n", __FILE__, __LINE__, #x); exit(1); } } while (0)
#define PASS(text) puts("PASS " text)

static raop_t *raop;

/* what the app sees */
static struct { int plays, stops, resets, pins, dacp, formats, ct, spf; char pin[8]; } seen;
static struct { volatile int packets; int ct, len; unsigned char data[2048]; } heard;
static char known[64][64];
static int known_count;

static void on_audio(void *c, raop_ntp_t *n, audio_decode_struct *d) {
    heard.ct = d->ct;
    heard.len = d->data_len;
    if (heard.len <= (int) sizeof(heard.data)) memcpy(heard.data, d->data, heard.len);
    __sync_synchronize();
    heard.packets++;
}
static void on_format(void *c, unsigned char *ct, unsigned short *spf, bool *screen, bool *media, uint64_t *format) {
    seen.formats++;
    seen.ct = *ct;
    seen.spf = *spf;
}
static void on_video(void *c, raop_ntp_t *n, video_decode_struct *d) {}
static void on_reset(void *c, reset_type_t t) { seen.resets++; }
static void on_play(void *c, const char *location, const float position) { seen.plays++; }
static void on_stop(void *c) { seen.stops++; }
static void on_number(void *c, const float n) {}
static void on_wait(void *c) {}
static double on_volume(void *c) { return 0; }
static void on_dacp(void *c, const char *remote, const char *id) { seen.dacp++; }
static void on_info(void *c, playback_info_t *i) { memset(i, 0, sizeof(*i)); i->duration = 100; i->position = 1; }
static void on_pin(void *c, char *pin) { seen.pins++; snprintf(seen.pin, sizeof(seen.pin), "%s", pin); }
static bool is_known(void *c, const char *pk) {
    for (int i = 0; i < known_count; i++) if (!strcmp(known[i], pk)) return true;
    return false;
}
static void on_register(void *c, const char *id, const char *pk, const char *name) {
    if (!is_known(c, pk)) snprintf(known[known_count++], sizeof(known[0]), "%s", pk);
}
static void on_log(void *c, int level, const char *msg) {
    if (getenv("AIRPLAY_TEST_LOG")) printf("%d %s\n", level, msg);
    else CHECK(!*seen.pin || !strstr(msg, seen.pin));   /* the log of the app has no PIN */
}

static char keyfile[1024];
static dnssd_t *dnssd;

static void start(bool pin, bool nohold) {
    raop_callbacks_t cb = {
        .audio_process = on_audio, .video_process = on_video, .video_reset = on_reset, .display_pin = on_pin,
        .audio_set_client_volume = on_volume, .export_dacp = on_dacp, .on_video_play = on_play, .on_video_stop = on_stop,
        .on_video_scrub = on_number, .on_video_rate = on_number, .on_video_wait_ready = on_wait,
        .on_video_acquire_playback_info = on_info, .conn_feedback = on_wait, .audio_flush = on_wait,
        .audio_get_format = on_format,
    };
    /* as android_callbacks_fill does */
    if (pin) { cb.register_client = on_register; cb.check_register = is_known; }
    memset(&seen, 0, sizeof(seen));
    raop = raop_init(&cb);
    CHECK(raop);
    raop_set_log_callback(raop, on_log, NULL);
    raop_set_log_level(raop, getenv("AIRPLAY_TEST_LOG") ? LOGGER_DEBUG : LOGGER_ERR);
    raop_set_lang(raop, NULL, NULL, "en");
    raop_set_plist(raop, "hls", 1);
    raop_set_port(raop, 7000);
    CHECK(raop_init2(raop, nohold, "AA:BB:CC:DD:EE:FF", keyfile) == 0);
    if (pin) raop_set_plist(raop, "pin", 11234);    /* as nativeInit does, there with a random PIN */
    int err = 0;
    dnssd = dnssd_init("Test", 4, "\xAA\xBB\xCC\xDD\xEE\xFF", 6, pin, &err);
    CHECK(dnssd);
    raop_set_dnssd(raop, dnssd);
    raop->httpd->running = 0;
}

typedef http_connection_t *conn_p;

static void sweep(void) {   /* the start of each round of httpd_thread */
    for (int i = 0; i < raop->httpd->max_connections; i++) {
        conn_p c = &raop->httpd->connections[i];
        if (c->connected && c->pending_remove) httpd_remove_connection(raop->httpd, c, 0);
    }
}

static void stop(void) {
    raop_remove_known_connections(raop);
    for (int i = 0; i < raop->httpd->max_connections; i++) raop->httpd->connections[i].pending_remove = 1;
    sweep();
    raop_destroy(raop);
    dnssd_destroy(dnssd);
}

static conn_p from(const char *ip) {
    struct sockaddr_storage a = { 0 };
    struct sockaddr_in *v4 = (struct sockaddr_in *) &a;
    struct sockaddr_in6 *v6 = (struct sockaddr_in6 *) &a;
    if (inet_pton(AF_INET, ip, &v4->sin_addr) == 1) a.ss_family = AF_INET;
    else { CHECK(inet_pton(AF_INET6, ip, &v6->sin6_addr) == 1); a.ss_family = AF_INET6; if (!strncmp(ip, "fe80", 4)) v6->sin6_scope_id = 6; }
    int len; unsigned int zone;
    unsigned char *remote = netutils_get_address(&a, &len, &zone, NULL);
    for (int i = 0; i < raop->httpd->max_connections; i++) {
        if (raop->httpd->connections[i].connected) continue;
        CHECK(httpd_add_connection(raop->httpd, -1, remote, len, remote, len, zone) == 0);
        return &raop->httpd->connections[i];
    }
    CHECK(!"a free connection");
    return NULL;
}

static void leave(conn_p c) { httpd_remove_connection(raop->httpd, c, 0); }

static char body[65536], head[4096];     /* of the last answer */
static int body_len;

/* sends one request and returns the status, 0 without an answer */
static int ask(conn_p c, const char *line, const char *headers, const void *data, int len) {
    static char text[8192];
    int n = snprintf(text, sizeof(text), "%s\r\n%sContent-Length: %d\r\n\r\n", line, headers, len);
    memcpy(text + n, data ? data : "", len);
    CHECK(c->connected);
    http_request_t *request = http_request_init();
    http_request_add_data(request, text, n + len);
    CHECK(!http_request_has_error(request) && http_request_is_complete(request));
    http_response_t *response = NULL;
    raop->httpd->callbacks.conn_request(c->user_data, request, &response);
    http_request_destroy(request);
    int status = 0;
    body_len = 0;
    head[0] = 0;
    if (response) {
        int size;
        const char *answer = http_response_get_data(response, &size);
        const char *end = memmem(answer, size, "\r\n\r\n", 4);
        CHECK(end);
        status = atoi(strchr(answer, ' '));
        CHECK(end + 2 - answer < (int) sizeof(head));
        snprintf(head, sizeof(head), "%.*s", (int) (end + 2 - answer), answer);
        body_len = size - (int) (end + 4 - answer);
        CHECK(body_len < (int) sizeof(body));
        memcpy(body, end + 4, body_len);
        body[body_len] = 0;
        if (http_response_get_disconnect(response)) leave(c);
        http_response_destroy(response);
    }
    sweep();
    return status;
}

#define SESSION "X-Apple-Session-ID: 11111111-2222-3333-4444-555555555555\r\n"
#define CSEQ "CSeq: 1\r\n"
#define PLAYER "Host: localhost:7000\r\n"

static int play(conn_p c, const char *url) {
    char text[256];
    int n = snprintf(text, sizeof(text), "Content-Location: %s\nStart-Position: 0\n", url);
    return ask(c, "POST /play HTTP/1.1", SESSION, text, n);
}

static void playlist_only_for_this_device(void) {
    for (int pin = 0; pin < 2; pin++) {
        start(pin, true);
        const char *own[] = { "127.0.0.1", "127.8.9.1", "::1", "::ffff:127.0.0.1" };
        const char *other[] = { "10.0.0.7", "fe80::7", "::ffff:10.0.0.7", "2001:db8::1", "128.0.0.1" };
        for (int i = 0; i < 4; i++) {
            conn_p c = from(own[i]);
            /* no video is loaded: the handler itself says so */
            CHECK(ask(c, "GET /master.m3u8 HTTP/1.1", PLAYER, NULL, 0) == 404);
            CHECK(c->type == CONNECTION_TYPE_HLS);
        }
        for (int i = 0; i < 5; i++) {
            conn_p c = from(other[i]);
            CHECK(ask(c, "GET /master.m3u8 HTTP/1.1", PLAYER, NULL, 0) == 403);
            CHECK(body_len == 0 && c->type == CONNECTION_TYPE_UNKNOWN);
        }
        stop();
    }
    PASS("the playlist server answers only this device");
}

/* ---- a sender with its own key ---- */

struct SRPUser *srp_user_new(SRP_HashAlgorithm, SRP_NGType, const char *, const unsigned char *, int, const char *, const char *, int);
void srp_user_start_authentication(struct SRPUser *, const char **, const unsigned char **, int *);
void srp_user_process_challenge(struct SRPUser *, const unsigned char *, int, const unsigned char *, int, const unsigned char **, int *);
const unsigned char *srp_user_get_session_key(struct SRPUser *, int *);
void srp_user_delete(struct SRPUser *);

typedef struct { const char *id; ed25519_key_t *key; unsigned char pk[ED25519_KEY_SIZE]; } sender_t;

static sender_t new_sender(const char *id) {
    int result;
    sender_t s = { .id = id, .key = ed25519_key_generate(id, "", &result) };
    ed25519_key_get_raw(s.pk, s.key);
    return s;
}

static void derive(const char *salt, const unsigned char *secret, int len, unsigned char out[16]) {
    unsigned char hash[64];
    sha_ctx_t *ctx = sha_init();
    sha_update(ctx, (const unsigned char *) salt, strlen(salt));
    sha_update(ctx, secret, len);
    sha_final(ctx, hash, NULL);
    sha_destroy(ctx);
    memcpy(out, hash, 16);
}

/* RAOP: the control connection has CSeq. VIDEO: an AirPlay video connection has the session ID */
#define RAOP CSEQ
#define VIDEO SESSION

static bool verify(conn_p c, sender_t *s, const char *headers) {
    unsigned char data[68] = { 1 }, secret[32], key[16], iv[16], msg[64], zero[64] = { 0 };
    x25519_key_t *ours = x25519_key_generate();
    x25519_key_get_raw(data + 4, ours);
    memcpy(data + 36, s->pk, 32);
    memcpy(msg, data + 4, 32);
    CHECK(ask(c, "POST /pair-verify RTSP/1.0", headers, data, 68) == 200);
    bool accepted = body_len == 96;
    if (accepted) {
        x25519_key_t *theirs = x25519_key_from_raw((unsigned char *) body);
        x25519_derive_secret(secret, ours, theirs);
        x25519_key_destroy(theirs);
        memcpy(msg + 32, body, 32);
        derive("Pair-Verify-AES-Key", secret, 32, key);
        derive("Pair-Verify-AES-IV", secret, 32, iv);
        memset(data, 0, 4);
        ed25519_sign(data + 4, 64, msg, 64, s->key);
        aes_ctx_t *aes = aes_ctr_init(key, iv);
        aes_ctr_encrypt(aes, zero, zero, 64);
        aes_ctr_encrypt(aes, data + 4, data + 4, 64);
        aes_ctr_destroy(aes);
        CHECK(ask(c, "POST /pair-verify RTSP/1.0", headers, data, 68) == 200);
    }
    x25519_key_destroy(ours);
    return accepted;
}

static int ask_pin(conn_p c, const char *headers) { return ask(c, "POST /pair-pin-start RTSP/1.0", headers, NULL, 0); }

static int setup_pin(conn_p c, const char *headers, plist_t dict) {
    char *data, all[512];
    uint32_t len;
    snprintf(all, sizeof(all), "%sContent-Type: application/x-apple-binary-plist\r\n", headers);
    plist_to_bin(dict, &data, &len);
    int status = ask(c, "POST /pair-setup-pin RTSP/1.0", all, data, len);
    plist_mem_free(data);
    plist_free(dict);
    return status;
}

/* types this PIN on the sender. Returns the last status: 200 if the receiver accepts the PIN */
static int type_pin(conn_p c, sender_t *s, const char *pin, const char *headers) {
    plist_t dict = plist_new_dict();
    plist_dict_set_item(dict, "method", plist_new_string("pin"));
    plist_dict_set_item(dict, "user", plist_new_string(s->id));
    int status = setup_pin(c, headers, dict);
    if (status != 200) return status;

    plist_t answer = NULL;
    char *salt = NULL, *B = NULL;
    uint64_t salt_len = 0, B_len = 0;
    plist_from_bin(body, body_len, &answer);
    plist_get_data_val(plist_dict_get_item(answer, "salt"), &salt, &salt_len);
    plist_get_data_val(plist_dict_get_item(answer, "pk"), &B, &B_len);
    plist_free(answer);
    CHECK(salt && B);
    const char *name;
    const unsigned char *A, *M = NULL;
    int A_len, M_len, K_len;
    struct SRPUser *user = srp_user_new(SRP_SHA, SRP_NG, s->id, (const unsigned char *) pin, strlen(pin), NULL, NULL, 1);
    srp_user_start_authentication(user, &name, &A, &A_len);
    srp_user_process_challenge(user, (unsigned char *) salt, salt_len, (unsigned char *) B, B_len, &M, &M_len);
    CHECK(M);
    dict = plist_new_dict();
    plist_dict_set_item(dict, "pk", plist_new_data((const char *) A, A_len));
    plist_dict_set_item(dict, "proof", plist_new_data((const char *) M, M_len));
    status = setup_pin(c, headers, dict);
    if (status == 200) {
        unsigned char key[16], iv[16], epk[32], tag[16];
        const unsigned char *K = srp_user_get_session_key(user, &K_len);
        derive("Pair-Setup-AES-Key", K, K_len, key);
        derive("Pair-Setup-AES-IV", K, K_len, iv);
        iv[15]++;
        CHECK(gcm_encrypt(s->pk, 32, epk, key, iv, tag) == 32);
        dict = plist_new_dict();
        plist_dict_set_item(dict, "epk", plist_new_data((const char *) epk, 32));
        plist_dict_set_item(dict, "authTag", plist_new_data((const char *) tag, 16));
        status = setup_pin(c, headers, dict);
    }
    srp_user_delete(user);
    free(salt);
    free(B);
    return status;
}

static const char *wrong_pin(void) { return strcmp(seen.pin, "1111") ? "1111" : "2222"; }
static int setup(conn_p c) { return ask(c, "SETUP rtsp://192.0.2.1/1 RTSP/1.0", CSEQ, NULL, 0); }
static int info(conn_p c) { return ask(c, "GET /info RTSP/1.0", CSEQ, NULL, 0); }

/* a sender with a control connection, as an iPhone makes it: with the PIN if the receiver does not know its key */
static conn_p control(const char *ip, sender_t *s) {
    conn_p c = from(ip);
    CHECK(info(c) == 200);
    if (!verify(c, s, RAOP)) {
        CHECK(ask_pin(c, RAOP) == 200);
        CHECK(type_pin(c, s, seen.pin, RAOP) == 200);
        CHECK(verify(c, s, RAOP));
    }
    CHECK(setup(c) == 200);
    CHECK(c->type == CONNECTION_TYPE_RAOP);
    return c;
}

#define FILM "http://192.0.2.9/film.mp4"

/* every request that can change or read a session */
static const char *const video_requests[] = {
    "POST /play HTTP/1.1", "POST /stop HTTP/1.1", "POST /reverse HTTP/1.1", "POST /rate?value=0 HTTP/1.1",
    "POST /scrub?position=5 HTTP/1.1", "POST /action HTTP/1.1", "GET /playback-info HTTP/1.1",
    "PUT /setProperty?actionAtItemEnd HTTP/1.1", "POST /getProperty?playbackErrorLog HTTP/1.1", "GET /other HTTP/1.1",
};
static const char *const control_requests[] = {
    "SETUP rtsp://192.0.2.1/1 RTSP/1.0", "RECORD rtsp://192.0.2.1/1 RTSP/1.0", "FLUSH rtsp://192.0.2.1/1 RTSP/1.0",
    "TEARDOWN rtsp://192.0.2.1/1 RTSP/1.0", "SET_PARAMETER rtsp://192.0.2.1/1 RTSP/1.0",
    "GET_PARAMETER rtsp://192.0.2.1/1 RTSP/1.0", "POST /feedback RTSP/1.0", "POST /audioMode RTSP/1.0",
    "POST /fp-setup RTSP/1.0", "POST /other RTSP/1.0", "ANNOUNCE rtsp://192.0.2.1/1 RTSP/1.0",
};
#define COUNT(list) (int) (sizeof(list) / sizeof(list[0]))
#define REMOTE "Active-Remote: 1\r\nDACP-ID: 2\r\n"

/* a sender that did not pair tries everything, on one connection and on many */
static void nothing_works_for(const char *ip) {
    int plays = seen.plays, stops = seen.stops, resets = seen.resets, dacp = seen.dacp;
    const char *headers[] = { SESSION REMOTE, REMOTE, CSEQ REMOTE };
    conn_p same = from(ip);
    for (int h = 0; h < 3; h++) for (int i = 0; i < COUNT(video_requests); i++) {
        conn_p c = from(ip);
        CHECK(ask(c, video_requests[i], headers[h], NULL, 0) == 403);
        CHECK(ask(same, video_requests[i], headers[h], NULL, 0) == 403);
        CHECK(c->type == CONNECTION_TYPE_UNKNOWN && same->type == CONNECTION_TYPE_UNKNOWN);
        leave(c);
    }
    for (int i = 0; i < COUNT(control_requests); i++) {
        conn_p c = from(ip);
        CHECK(ask(c, control_requests[i], CSEQ REMOTE, NULL, 0) == 401);
        CHECK(ask(c, control_requests[i], SESSION REMOTE, NULL, 0) == 401);
        CHECK(ask(same, control_requests[i], CSEQ REMOTE, NULL, 0) == 401);
        CHECK(c->type == CONNECTION_TYPE_UNKNOWN && same->type == CONNECTION_TYPE_UNKNOWN);
        leave(c);
    }
    bool pending = raop->hls_pending;
    CHECK(ask(same, "GET /server-info HTTP/1.1", SESSION REMOTE, NULL, 0) == 200);
    CHECK(raop->hls_pending == pending && same->type == CONNECTION_TYPE_UNKNOWN);
    leave(same);
    CHECK(seen.plays == plays && seen.stops == stops && seen.resets == resets && seen.dacp == dacp);
}

static void sender_without_the_pin(void) {
    sender_t stranger = new_sender("22:22:22:22:22:22");
    known_count = 0;
    start(true, true);
    nothing_works_for("192.0.2.66");
    nothing_works_for("fe80::66");
    conn_p c = from("192.0.2.66");
    CHECK(info(c) == 200 && ask(c, "OPTIONS * RTSP/1.0", CSEQ, NULL, 0) == 200);
    CHECK(!verify(c, &stranger, RAOP) && setup(c) == 401);
    CHECK(!verify(c, &stranger, VIDEO));
    /* a key that is known, without the signature */
    sender_t owner = new_sender("11:11:11:11:11:11");
    leave(control("192.0.2.10", &owner));
    unsigned char data[68] = { 1 };
    memset(data + 4, 9, 32);
    memcpy(data + 36, owner.pk, 32);
    c = from("192.0.2.66");
    CHECK(ask(c, "POST /pair-verify RTSP/1.0", VIDEO, data, 68) == 200 && body_len == 96);
    memset(data, 0, 68);
    ask(c, "POST /pair-verify RTSP/1.0", VIDEO, data, 68);
    c = from("192.0.2.66");
    CHECK(play(c, FILM) == 403 && seen.plays == 0);
    nothing_works_for("192.0.2.66");
    stop();
    PASS("with the PIN on, a sender that did not pair gets only discovery and pairing");
}

static void paired_sender(void) {
    known_count = 0;
    sender_t phone = new_sender("11:11:11:11:11:11");
    for (int restart = 0; restart < 2; restart++) {
        start(true, true);
        conn_p c = control("192.0.2.10", &phone);
        CHECK(seen.pins == (restart ? 0 : 1));
        for (int i = 0; i < COUNT(control_requests); i++)
            if (strncmp(control_requests[i], "TEARDOWN", 8) && strncmp(control_requests[i], "ANNOUNCE", 8)) CHECK(ask(c, control_requests[i], CSEQ, NULL, 0) != 401);

        /* video connections as an iPhone makes them: each proves the key, here all over IPv6 */
        conn_p events = from("fe80::10"), video = from("fe80::10");
        CHECK(verify(video, &phone, VIDEO));
        CHECK(ask(video, "GET /server-info HTTP/1.1", SESSION, NULL, 0) == 200);
        CHECK(verify(events, &phone, VIDEO));
        CHECK(ask(events, "POST /reverse HTTP/1.1", SESSION, NULL, 0) == 101);
        CHECK(play(video, FILM) == 200 && seen.plays == 1);
        CHECK(ask(video, "GET /playback-info HTTP/1.1", SESSION, NULL, 0) == 200);
        CHECK(video->type == CONNECTION_TYPE_AIRPLAY && events->type == CONNECTION_TYPE_EVENT);
        leave(video);
        leave(events);

        /* video connections without pairing, from the address of the control connection */
        events = from("192.0.2.10"), video = from("192.0.2.10");
        CHECK(ask(video, "GET /server-info HTTP/1.1", SESSION, NULL, 0) == 200);
        CHECK(ask(events, "POST /reverse HTTP/1.1", SESSION, NULL, 0) == 101);
        CHECK(play(video, FILM) == 200 && seen.plays == 2);
        /* the address opens only video, never the control connection */
        conn_p other = from("192.0.2.10");
        CHECK(setup(other) == 401);
        CHECK(ask(other, "POST /stop HTTP/1.1", CSEQ, NULL, 0) == 403);
        CHECK(ask(video, "TEARDOWN rtsp://192.0.2.1/1 RTSP/1.0", CSEQ, NULL, 0) != 200);
        CHECK(c->connected && video->connected && events->connected);
        /* the player of the receiver */
        CHECK(ask(from("127.0.0.1"), "GET /master.m3u8 HTTP/1.1", PLAYER, NULL, 0) == 404);
        stop();
    }
    PASS("a paired sender has mirroring, sound and video, over IPv4 and IPv6, also after a restart without a PIN");
}

static void address_expires(void) {
    known_count = 0;
    sender_t phone = new_sender("11:11:11:11:11:11");
    start(true, true);
    leave(control("192.0.2.10", &phone));
    conn_p video = from("192.0.2.10");
    CHECK(play(video, FILM) == 200);
    now_s += 11 * 3600;
    CHECK(play(from("192.0.2.10"), FILM) == 200);   /* use of the address keeps it */
    now_s += 11 * 3600;
    CHECK(play(from("192.0.2.10"), FILM) == 200);
    now_s += 13 * 3600;
    CHECK(play(from("192.0.2.10"), FILM) == 403);
    CHECK(play(video, FILM) == 200);                /* but not a connection that was accepted */
    /* 20 more senders: the oldest address goes, the newest stays */
    for (int i = 1; i <= 20; i++) {
        char ip[32], id[32];
        snprintf(ip, sizeof(ip), "192.0.2.%d", 100 + i);
        snprintf(id, sizeof(id), "33:33:33:33:33:%02d", i);
        sender_t s = new_sender(id);
        now_s++;
        leave(control(ip, &s));
        conn_p v = from(ip);
        CHECK(play(v, FILM) == 200);
        leave(v);
    }
    CHECK(play(from("192.0.2.101"), FILM) == 403);
    stop();
    PASS("the address of a paired sender expires after 12 hours without use");
}

static void running_session(void) {
    for (int nohold = 0; nohold < 2; nohold++) {
        known_count = 0;
        sender_t phone = new_sender("11:11:11:11:11:11"), guest = new_sender("22:22:22:22:22:22");
        start(true, nohold);
        conn_p c = control("192.0.2.10", &phone), video = from("192.0.2.10");
        CHECK(play(video, FILM) == 200);
        int resets = seen.resets, pins = seen.pins;
        nothing_works_for("192.0.2.66");
        conn_p other = from("192.0.2.66");
        CHECK(info(other) == (nohold ? 200 : 409));
        CHECK(ask_pin(other, CSEQ) == (nohold ? 200 : 409));
        CHECK(ask_pin(other, SESSION) == (nohold ? 200 : 409));
        CHECK(seen.pins == pins + 2 * nohold);      /* no PIN over a film that nobody can replace */
        CHECK(c->connected && video->connected && seen.resets == resets && seen.stops == 0);
        if (nohold) {
            /* "Allow new connections": the guest takes over, but only with the PIN */
            CHECK(type_pin(other, &guest, seen.pin, RAOP) == 200);
            CHECK(c->connected && video->connected);
            CHECK(verify(other, &guest, RAOP));
            CHECK(c->connected && video->connected);
            CHECK(setup(other) == 200);
            CHECK(!c->connected && !video->connected && other->connected);
        }
        stop();
    }
    PASS("a sender that did not pair cannot end or change a session");
}

static void pairing_without_setup(void) {
    known_count = 0;
    sender_t phone = new_sender("11:11:11:11:11:11");
    start(true, true);
    conn_p c = from("192.0.2.10");
    CHECK(ask_pin(c, RAOP) == 200 && type_pin(c, &phone, seen.pin, RAOP) == 200);
    leave(c);
    c = from("fe80::10");
    CHECK(verify(c, &phone, VIDEO) && play(c, FILM) == 200);
    stop();
    PASS("the key is known from the proof of the PIN, not only from the first SETUP");
}

static int try_wrong(const char *ip, sender_t *s, int times) {
    int status = 0;
    for (int i = 0; i < times; i++) {
        conn_p c = from(ip);
        status = type_pin(c, s, wrong_pin(), RAOP);
        leave(c);
    }
    return status;
}

static int try_right(const char *ip, sender_t *s) {
    conn_p c = from(ip);
    int status = type_pin(c, s, seen.pin, RAOP);
    leave(c);
    return status;
}

static void limit_of_tries(void) {
    known_count = 0;
    sender_t stranger = new_sender("22:22:22:22:22:22"), phone = new_sender("11:11:11:11:11:11"), tablet = new_sender("44:44:44:44:44:44");
    start(true, true);
    leave(control("192.0.2.20", &tablet));
    char first[8];
    strcpy(first, seen.pin);

    conn_p c = from("192.0.2.66");
    CHECK(ask_pin(c, RAOP) == 200);
    int pins = seen.pins;
    CHECK(try_wrong("192.0.2.66", &stranger, 4) == 470);
    CHECK(seen.pins == pins && !strcmp(first, seen.pin));
    try_wrong("192.0.2.66", &stranger, 1);
    CHECK(seen.pins == pins + 1 && strcmp(first, seen.pin) && strlen(seen.pin) == 4);   /* a new PIN on the screen */
    CHECK(try_right("192.0.2.66", &stranger) == 470);       /* now even the right one is refused */
    CHECK(ask_pin(c, RAOP) == 470 && seen.pins == pins + 1);
    CHECK(!verify(c, &stranger, RAOP));

    CHECK(try_right("192.0.2.10", &phone) == 200);          /* the owner does not wait for a stranger */
    leave(control("192.0.2.20", &tablet));                  /* a sender that paired before needs no PIN */

    now_s += 59;
    CHECK(try_right("192.0.2.66", &stranger) == 470);
    now_s += 1;
    CHECK(ask_pin(c, RAOP) == 200);
    try_wrong("192.0.2.66", &stranger, 5);                  /* the second pause is longer */
    now_s += 119;
    CHECK(try_right("192.0.2.66", &stranger) == 470);
    now_s += 1;
    CHECK(try_right("192.0.2.66", &stranger) == 200);
    try_wrong("192.0.2.66", &stranger, 4);                  /* the right PIN starts the count again */
    CHECK(try_right("192.0.2.66", &stranger) == 200);
    leave(c);

    /* one device for a day */
    now_s += 24 * 3600;
    int tries = 0;
    for (int minute = 0; minute < 24 * 60; minute++, now_s += 60) {
        for (;;) {
            conn_p t = from("192.0.2.66");
            bool paused = ask_pin(t, RAOP) == 470;
            leave(t);
            if (paused) break;
            CHECK(try_wrong("192.0.2.66", &stranger, 1) == 470 && ++tries < 1000);
        }
        if (minute % 60 == 0) { known_count = 0; CHECK(try_right("192.0.2.10", &phone) == 200); }
    }
    printf("     one device: %d tries in one day\n", tries);
    CHECK(tries <= 150);
    stop();

    /* a device that changes its address: a limit for all, but not for long */
    start(true, true);
    now_s += 3600;
    ask_pin(from("192.0.2.66"), RAOP);
    for (int i = 0; i < 25; i++) {
        char ip[32];
        snprintf(ip, sizeof(ip), "2001:db8::%x", 0x100 + i);
        CHECK(try_wrong(ip, &stranger, 1) == 470);
    }
    known_count = 0;
    CHECK(try_right("2001:db8::999", &stranger) == 470 && try_right("192.0.2.10", &phone) == 470);
    now_s += 600;
    CHECK(try_right("192.0.2.10", &phone) == 200);
    stop();
    PASS("5 wrong PINs pause only that sender, longer each time, and change the PIN; 25 from all senders pause everybody for 10 minutes");
}

static void many_pairings(void) {
    start(true, true);
    for (int i = 0; i < 1000; i++) {
        known_count = 0;
        sender_t s = new_sender("11:11:11:11:11:11");
        conn_p c = from("192.0.2.10");
        CHECK(ask_pin(c, RAOP) == 200 && type_pin(c, &s, seen.pin, RAOP) == 200 && verify(c, &s, RAOP));
        leave(c);
    }
    stop();
    PASS("1000 pairings with the right PIN: no refusal and no pause");
}

static void without_pin(void) {
    known_count = 0;
    sender_t a = new_sender("11:11:11:11:11:11");
    start(false, true);
    conn_p c = from("192.0.2.10"), video = from("fe80::77");
    CHECK(info(c) == 200 && c->type == CONNECTION_TYPE_RAOP);
    CHECK(setup(c) == 200);
    CHECK(play(video, FILM) == 200 && video->type == CONNECTION_TYPE_AIRPLAY && seen.plays == 1);
    CHECK(ask(video, "POST /stop HTTP/1.1", SESSION REMOTE, NULL, 0) == 200 && seen.stops == 1 && seen.dacp == 1);
    CHECK(ask(video, "GET /server-info HTTP/1.1", SESSION, NULL, 0) == 200 && raop->hls_pending);
    /* any sender takes over with its first request */
    conn_p next = from("192.0.2.11");
    CHECK(info(next) == 200 && !c->connected && next->type == CONNECTION_TYPE_RAOP);
    CHECK(verify(next, &a, RAOP));
    for (int i = 0; i < 40; i++) {
        conn_p p = from("192.0.2.12");
        CHECK(ask_pin(p, SESSION) == 200 && type_pin(p, &a, wrong_pin(), SESSION) == 470);
        leave(p);
    }
    conn_p p = from("192.0.2.12");
    CHECK(ask_pin(p, SESSION) == 200 && type_pin(p, &a, seen.pin, SESSION) == 200);
    stop();
    PASS("with the PIN off, every sender has access and no limit applies");
}

/* ---- senders of the first AirPlay version, as PipeWire and libraop write their requests ---- */

#define SDP(format) "v=0\r\no=iTunes 3413821438 0 IN IP4 127.0.0.1\r\ns=iTunes\r\nc=IN IP4 127.0.0.1\r\nt=0 0\r\n" \
                    "m=audio 0 RTP/AVP 96\r\n" format
#define ALAC_FORMAT "a=rtpmap:96 AppleLossless\r\na=fmtp:96 352 0 16 40 10 14 2 255 0 0 44100\r\n"
#define PCM_FORMAT "a=rtpmap:96 L16/44100/2\r\n"
#define PORTS "Transport: RTP/AVP/UDP;unicast;interleaved=0-1;mode=record;control_port=6001;timing_port=6002\r\n"

static int announce(conn_p c, const char *sdp, int len) {
    return ask(c, "ANNOUNCE rtsp://127.0.0.1/3413821438 RTSP/1.0", CSEQ "Content-Type: application/sdp\r\n", sdp, len);
}
static int old_setup(conn_p c, const char *transport) {
    char headers[512];
    snprintf(headers, sizeof(headers), CSEQ "%s", transport);
    return ask(c, "SETUP rtsp://127.0.0.1/3413821438 RTSP/1.0", headers, NULL, 0);
}
static int port_of(const char *key) {
    const char *line = strstr(head, "\r\nTransport: RTP/AVP/UDP;unicast;"), *value = line ? strstr(line, key) : NULL;
    return value ? atoi(value + strlen(key)) : 0;
}
/* no sound code was reached: no format for the app, no session with sockets */
static bool silent(conn_p c) {
    raop_conn_t *conn = c->user_data;
    return !seen.formats && !conn->raop_rtp && !conn->raop_ntp;
}

static void old_sender_bad_requests(void) {
    static const char *const formats[] = {
        "", "a=rtpmap:96 AppleLossless\r\n", "a=fmtp:96 352 0 16 40 10 14 2 255 0 0 44100\r\n",
        "a=rtpmap:96 mpeg4-generic/44100/2\r\n", "a=rtpmap:96 L16/48000/2\r\n", "a=rtpmap:96 L24/44100/2\r\n",
        "a=rtpmap:96 L16/44100/6\r\n", "a=rtpmap:96 L16/44100/2x\r\n",
        "a=rtpmap:96 AppleLossless\r\na=fmtp:96 352 0 24 40 10 14 2 255 0 0 44100\r\n",
        "a=rtpmap:96 AppleLossless\r\na=fmtp:96 0 0 16 40 10 14 2 255 0 0 44100\r\n",
        "a=rtpmap:96 AppleLossless\r\na=fmtp:96 4294967295 0 16 40 10 14 2 255 0 0 44100\r\n",
        "a=rtpmap:96 AppleLossless\r\na=fmtp:96 352 0 16 40 10 14 8 255 0 0 44100\r\n",
        /* with encryption, also with a key that cannot be read */
        ALAC_FORMAT "a=rsaaeskey:AAAAAAAAAAAAAAAAAAAAAA\r\na=aesiv:AAAAAAAAAAAAAAAAAAAAAA\r\n",
        PCM_FORMAT "a=fpaeskey:!\r\n", PCM_FORMAT "a=aesiv:\r\n",
    };
    static const char *const transports[] = {
        "", "Transport: \r\n", "Transport: RTP/AVP/UDP;unicast;mode=record\r\n",
        "Transport: RTP/AVP/TCP;unicast;interleaved=0-1;mode=record;control_port=6001;timing_port=6002\r\n",
        "Transport: RTP/AVP/UDP;control_port=6001\r\n", "Transport: RTP/AVP/UDP;timing_port=6002\r\n",
        "Transport: RTP/AVP/UDP;control_port=0;timing_port=6002\r\n",
        "Transport: RTP/AVP/UDP;control_port=6001;timing_port=65536\r\n",
        "Transport: RTP/AVP/UDP;control_port=-1;timing_port=6002\r\n",
        "Transport: RTP/AVP/UDP;control_port=6001;timing_port=99999999999999999999999\r\n",
        "Transport: RTP/AVP/UDP;control_port= 6001;timing_port=6002\r\n",
        "Transport: RTP/AVP/UDP;control_port=6001x;timing_port=6002\r\n",
        "Transport: RTP/AVP/UDP;control_port=;timing_port=\r\n",
    };
    start(false, true);
    conn_p c = from("127.0.0.1");
    for (int i = 0; i < COUNT(formats); i++) {
        char sdp[1024];
        snprintf(sdp, sizeof(sdp), SDP("%s"), formats[i]);
        CHECK(announce(c, sdp, strlen(sdp)) == 415 && silent(c));
    }
    static char big[5000];
    snprintf(big, sizeof(big), SDP(ALAC_FORMAT));
    int len = strlen(big);
    memset(big + len, '\n', sizeof(big) - len);
    CHECK(announce(c, NULL, 0) == 400 && announce(c, big, sizeof(big)) == 400);
    for (int i = 1; i < len; i++) CHECK(announce(c, big, i) == 415);                /* cut at each place */
    for (int i = 0; i < len; i++) { char part = big[i]; big[i] = 0; announce(c, big, len); big[i] = part; }
    CHECK(silent(c));

    CHECK(announce(c, big, len) == 200);
    for (int i = 0; i < COUNT(transports); i++) CHECK(old_setup(c, transports[i]) == 461 && silent(c));
    CHECK(ask(c, "FLUSH rtsp://127.0.0.1/1 RTSP/1.0", CSEQ "RTP-Info: seq=1;rtptime=2\r\n", NULL, 0) == 200);
    CHECK(ask(c, "TEARDOWN rtsp://127.0.0.1/1 RTSP/1.0", CSEQ, NULL, 0) == 200);
    stop();
    PASS("an old sender with an unknown format, with encryption or with a bad port gets a refusal");
}

static void old_sender_and_pin(void) {
    known_count = 0;
    sender_t phone = new_sender("11:11:11:11:11:11");
    start(true, true);
    const char *sdp[] = { SDP(ALAC_FORMAT), SDP(PCM_FORMAT) };
    for (int i = 0; i < 2; i++) {
        conn_p c = from("127.0.0.1");
        CHECK(announce(c, sdp[i], strlen(sdp[i])) == 401 && old_setup(c, PORTS) == 401);
        CHECK(ask(c, "RECORD rtsp://127.0.0.1/1 RTSP/1.0", CSEQ, NULL, 0) == 401);
        CHECK(silent(c) && c->type == CONNECTION_TYPE_UNKNOWN);
        leave(c);
    }
    /* a paired phone does not open the old way: not for its address and not on its own connection */
    conn_p c = control("127.0.0.1", &phone), other = from("127.0.0.1");
    CHECK(announce(other, sdp[0], strlen(sdp[0])) == 401 && old_setup(other, PORTS) == 401 && silent(other));
    CHECK(announce(c, sdp[0], strlen(sdp[0])) == 401);
    CHECK(old_setup(c, PORTS) == 200 && !port_of(";server_port=") && silent(c));
    CHECK(c->connected && seen.resets == 0);
    stop();
    PASS("with the PIN on, the old way without a PIN is closed before any sound code");
}

static int udp(int *port) {
    struct sockaddr_in a = { .sin_family = AF_INET, .sin_addr.s_addr = htonl(INADDR_LOOPBACK) };
    socklen_t len = sizeof(a);
    struct timeval wait = { .tv_sec = 2 };
    int fd = socket(AF_INET, SOCK_DGRAM, 0);
    CHECK(fd >= 0 && !bind(fd, (struct sockaddr *) &a, len) && !getsockname(fd, (struct sockaddr *) &a, &len));
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &wait, sizeof(wait));
    *port = ntohs(a.sin_port);
    return fd;
}
static void send_to(int fd, int port, const void *data, int len) {
    struct sockaddr_in a = { .sin_family = AF_INET, .sin_addr.s_addr = htonl(INADDR_LOOPBACK), .sin_port = htons(port) };
    CHECK(sendto(fd, data, len, 0, (struct sockaddr *) &a, sizeof(a)) == len);
}
static void send_sound(int fd, int port, int seq, const unsigned char *sound, int len) {
    unsigned char packet[2048] = { 0x80, 0x60, seq >> 8, seq, 0, 0, seq * 352 >> 8, seq * 352 };
    memcpy(packet + 12, sound, len);
    send_to(fd, port, packet, 12 + len);
}
static bool hears(int packets) {
    for (int i = 0; i < 200 && heard.packets < packets; i++) usleep(10000);
    return heard.packets == packets;
}

/* the whole way over UDP. The sound is not encrypted: it must arrive byte for byte */
static void old_sender_plays(const char *format, int ct, int len) {
    char sdp[1024], headers[256];
    unsigned char sound[1500], sync[20] = { 0x90, 0xd4, 0, 7, 0, 0, 0, 0, 0, 0, 0, 1 }, clock[32];
    int control_port, timing_port;
    int control = udp(&control_port), timing = udp(&timing_port);
    for (int i = 0; i < len; i++) sound[i] = i * 7 + 1;
    memset(&heard, 0, sizeof(heard));
    start(false, true);
    conn_p c = from("127.0.0.1");
    CHECK(ask(c, "OPTIONS * RTSP/1.0", CSEQ "Apple-Challenge: AAAAAAAAAAAAAAAAAAAAAA\r\n", NULL, 0) == 200);
    snprintf(sdp, sizeof(sdp), SDP("%s"), format);
    snprintf(headers, sizeof(headers), "Transport: RTP/AVP/UDP;unicast;interleaved=0-1;mode=record;control_port=%d;timing_port=%d\r\n",
             control_port, timing_port);
    for (int again = 0; again < 2; again++) {       /* the second time without a TEARDOWN, after a refused ANNOUNCE */
        if (again) CHECK(announce(c, sdp, 20) == 415);
        CHECK(announce(c, sdp, strlen(sdp)) == 200 && old_setup(c, headers) == 200);
        CHECK(strstr(head, "\r\nSession: 1\r\n") && !strstr(head, "plist"));
        CHECK(seen.formats == again + 1 && seen.ct == ct && seen.spf == 352);
        CHECK(((raop_conn_t *) c->user_data)->raop_rtp_mirror == NULL);
        int data = port_of(";server_port="), to_control = port_of(";control_port="), to_timing = port_of(";timing_port=");
        CHECK(data && to_control && to_timing);
        CHECK(ask(c, "RECORD rtsp://127.0.0.1/1 RTSP/1.0", CSEQ "Range: npt=0-\r\nRTP-Info: seq=1;rtptime=352\r\n", NULL, 0) == 200);
        CHECK(strstr(head, "\r\nAudio-Latency: "));
        CHECK(ask(c, "SET_PARAMETER rtsp://127.0.0.1/1 RTSP/1.0", CSEQ "Content-Type: text/parameters\r\n", "volume: -15.0\r\n", 15) == 200);
        CHECK(recv(timing, clock, sizeof(clock), 0) == 32 && clock[1] == 0xd2);     /* the receiver asks for the time */

        int first = heard.packets;
        send_to(control, to_control, sync, 20);
        usleep(50000);
        send_sound(control, data, 1, sound, len);
        CHECK(hears(first + 1) && heard.ct == ct && heard.len == len && !memcmp(heard.data, sound, len));
        send_sound(control, data, 2, sound, 32);    /* silence in ALAC is short: 44 bytes with the header */
        CHECK(hears(first + 2) && heard.len == 32);
        /* packet 3 is lost: the receiver asks again at the control port of the sender */
        send_sound(control, data, 4, sound, len);
        unsigned char lost[16];
        CHECK(recv(control, lost, sizeof(lost), 0) == 8 && lost[1] == 0xd5 && lost[5] == 3 && lost[7] == 1);
        unsigned char again_3[2048] = { 0x80, 0xd6, 0, 1, 0x80, 0x60, 0, 3 };
        memcpy(again_3 + 16, sound, len);
        send_to(control, to_control, again_3, 16 + len);
        CHECK(hears(first + 4));
        while (recv(control, lost, sizeof(lost), MSG_DONTWAIT) > 0) {}
        CHECK(ask(c, "FLUSH rtsp://127.0.0.1/1 RTSP/1.0", CSEQ "RTP-Info: seq=9;rtptime=3168\r\n", NULL, 0) == 200);
        usleep(50000);
        send_sound(control, data, 8, sound, len);   /* from before the FLUSH */
        send_sound(control, data, 9, sound, len);
        CHECK(hears(first + 5));
    }
    CHECK(c->may_be_silent);
    CHECK(ask(c, "TEARDOWN rtsp://127.0.0.1/1 RTSP/1.0", CSEQ, NULL, 0) == 200);
    CHECK(((raop_conn_t *) c->user_data)->raop_rtp == NULL);

    /* the next sender, an iPhone, takes over and has the present way */
    CHECK(announce(c, sdp, strlen(sdp)) == 200 && old_setup(c, headers) == 200);
    conn_p next = from("192.0.2.10");
    CHECK(info(next) == 200 && !c->connected && setup(next) == 200 && strstr(head, "plist") && !next->may_be_silent);
    stop();
    close(control);
    close(timing);
}

/* the real server: PipeWire can play for hours without a request, other silent connections still end after 60 s */
static void old_sender_is_silent(void) {
    int port = 0, rtp, fd = socket(AF_INET, SOCK_STREAM, 0);
    int control = udp(&rtp);
    unsigned short server = 0;
    char text[1024], answer[1024];
    start(false, true);
    CHECK(httpd_start(raop->httpd, &server) >= 0);
    port = server;
    struct sockaddr_in a = { .sin_family = AF_INET, .sin_addr.s_addr = htonl(INADDR_LOOPBACK), .sin_port = htons(port) };
    CHECK(!connect(fd, (struct sockaddr *) &a, sizeof(a)));
    struct timeval wait = { .tv_sec = 5 };
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &wait, sizeof(wait));
    for (int i = 0; i < 2; i++) {
        int n = i ? snprintf(text, sizeof(text), "SETUP rtsp://127.0.0.1/1 RTSP/1.0\r\nCSeq: 2\r\nTransport: RTP/AVP/UDP;"
                             "unicast;interleaved=0-1;mode=record;control_port=%d;timing_port=%d\r\n\r\n", rtp, rtp)
                  : snprintf(text, sizeof(text), "ANNOUNCE rtsp://127.0.0.1/1 RTSP/1.0\r\nCSeq: 1\r\nContent-Type: application/sdp\r\n"
                             "Content-Length: %d\r\n\r\n%s", (int) strlen(SDP(ALAC_FORMAT)), SDP(ALAC_FORMAT));
        CHECK(send(fd, text, n, 0) == n);
        CHECK((n = recv(fd, answer, sizeof(answer) - 1, 0)) > 0);
        answer[n] = 0;
        CHECK(!strncmp(answer, "RTSP/1.0 200 OK\r\n", 17));
    }
    conn_p c = &raop->httpd->connections[0];
    CHECK(c->connected && c->may_be_silent);
    c->last_active -= 3600;
    sleep(3);
    CHECK(c->connected);
    c->may_be_silent = false;
    for (int i = 0; i < 50 && c->connected; i++) usleep(100000);
    CHECK(!c->connected && recv(fd, answer, sizeof(answer), 0) == 0);
    httpd_stop(raop->httpd);
    stop();
    close(fd);
    close(control);
    PASS("an old sender that plays without requests stays connected");
}

static void old_sender_after_apple(void) {
    start(false, true);
    conn_p c = from("127.0.0.1");
    raop_conn_t *conn = c->user_data;
    conn->raop_ntp = (raop_ntp_t *) conn;           /* a running session of an Apple device */
    CHECK(announce(c, SDP(PCM_FORMAT), strlen(SDP(PCM_FORMAT))) == 455 && !conn->sdp);
    conn->raop_ntp = NULL;
    stop();
    PASS("ANNOUNCE cannot change a session of an Apple device");
}

int main(int argc, char **argv) {
    CHECK(argc == 2);
    snprintf(keyfile, sizeof(keyfile), "%s", argv[1]);
    playlist_only_for_this_device();
    without_pin();
    sender_without_the_pin();
    paired_sender();
    address_expires();
    running_session();
    pairing_without_setup();
    limit_of_tries();
    many_pairings();
    old_sender_bad_requests();
    old_sender_and_pin();
    old_sender_after_apple();
    if (getenv("AIRPLAY_TEST_UDP")) {
        old_sender_plays(ALAC_FORMAT, 2, 1416);
        old_sender_plays(PCM_FORMAT, 1, 1408);
        PASS("an old sender plays ALAC and PCM without encryption: clock, volume, lost packet, FLUSH, TEARDOWN");
        old_sender_is_silent();
    }
    return 0;
}
