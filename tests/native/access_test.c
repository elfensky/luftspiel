/* Which sender may do what: the real request code of UxPlay, with senders at any address and without sockets.
   run_tests.py turns the client half of UxPlay's srp.c on for this test. */
#include <arpa/inet.h>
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
static struct { int plays, stops, resets, pins, dacp; char pin[8]; int questions, id; char name[300], address[64]; } seen;
static char known[64][64];
static int known_count;

static void on_audio(void *c, raop_ntp_t *n, audio_decode_struct *d) {}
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
static void on_question(void *c, int id, const char *name, const char *address) {
    seen.questions++;
    seen.id = id;
    snprintf(seen.name, sizeof(seen.name), "%s", name ? name : "(none)");
    snprintf(seen.address, sizeof(seen.address), "%s", address);
}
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

static bool each_time;  /* "Ask for the PIN each time" */
static bool question;   /* "Ask on this screen" */

static void start(bool pin, bool nohold) {
    raop_callbacks_t cb = {
        .audio_process = on_audio, .video_process = on_video, .video_reset = on_reset, .display_pin = on_pin,
        .audio_set_client_volume = on_volume, .export_dacp = on_dacp, .on_video_play = on_play, .on_video_stop = on_stop,
        .on_video_scrub = on_number, .on_video_rate = on_number, .on_video_wait_ready = on_wait,
        .on_video_acquire_playback_info = on_info, .ask_user = on_question, .conn_feedback = on_wait, .audio_flush = on_wait,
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
    CHECK(raop_set_plist(raop, "pin_each_time", each_time) == 0);
    CHECK(raop_set_plist(raop, "ask", question) == 0);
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

static char body[65536];
static int body_len;

#define HELD -1     /* no answer yet: the user must answer first */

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
    if (c->held) {      /* httpd_thread gives the request again. Here, the test does it */
        CHECK(!response);
        c->held = 0;
        return HELD;
    }
    int status = 0;
    body_len = 0;
    if (response) {
        int size;
        const char *answer = http_response_get_data(response, &size);
        const char *end = memmem(answer, size, "\r\n\r\n", 4);
        CHECK(end);
        status = atoi(strchr(answer, ' '));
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
    "POST /fp-setup RTSP/1.0", "POST /other RTSP/1.0",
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
            if (strncmp(control_requests[i], "TEARDOWN", 8)) CHECK(ask(c, control_requests[i], CSEQ, NULL, 0) != 401);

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

/* ---- "Ask for the PIN each time" ---- */

static bool accepts(const char *ip, sender_t *s) {
    conn_p c = from(ip);
    bool accepted = verify(c, s, VIDEO);
    leave(c);
    return accepted;
}

static void one_pin_for_one_session(void) {
    known_count = 0;
    sender_t pad = new_sender("11:11:11:11:11:11"), phone = new_sender("22:22:22:22:22:22");
    start(true, true);

    /* an iPad closes its connection while the user types the PIN, and here also after it */
    conn_p c = from("192.0.2.10");
    CHECK(info(c) == 200 && !verify(c, &pad, RAOP) && ask_pin(c, RAOP) == 200);
    leave(c);
    char typed[8];
    strcpy(typed, seen.pin);
    now_s += 100;
    CHECK(try_right("192.0.2.10", &pad) == 200);
    now_s += 59;
    c = control("192.0.2.10", &pad);
    CHECK(seen.pins == 1 && known_count == 0);      /* one question, and nothing to store */

    /* hours later in the same session: sound and video on new connections, over IPv6 and without pair-verify */
    now_s += 3 * 3600;
    CHECK(accepts("fe80::10", &pad));
    conn_p video = from("192.0.2.10");
    CHECK(play(video, FILM) == 200);
    leave(c);
    now_s += 3 * 3600;
    CHECK(accepts("192.0.2.10", &pad) && play(video, FILM) == 200);     /* the open video holds the session */
    leave(video);
    now_s += 59;
    CHECK(accepts("192.0.2.10", &pad));
    now_s += 59;
    CHECK(play(from("192.0.2.10"), FILM) == 200);
    stop();

    /* another sender with a longer session does not keep the first one */
    start(true, true);
    leave(control("192.0.2.10", &pad));
    c = control("192.0.2.20", &phone);
    CHECK(seen.pins == 2);
    now_s += 60;
    CHECK(!accepts("192.0.2.10", &pad) && !accepts("fe80::10", &pad) && accepts("192.0.2.20", &phone));
    nothing_works_for("192.0.2.10");
    /* a public key without the proof does not extend a session */
    leave(c);
    unsigned char data[68] = { 1 };
    memset(data + 4, 9, 32);
    memcpy(data + 36, phone.pk, 32);
    c = from("192.0.2.66");
    now_s += 30;
    CHECK(ask(c, "POST /pair-verify RTSP/1.0", VIDEO, data, 68) == 200 && body_len == 96);
    now_s += 30;
    CHECK(!accepts("192.0.2.20", &phone));
    stop();
    PASS("the PIN each time: one PIN for all connections of a session, and a new one 60 seconds after its end");
}

static void a_pin_works_once(void) {
    sender_t phone = new_sender("11:11:11:11:11:11"), stored = new_sender("22:22:22:22:22:22");
    start(true, true);
    /* a sender that was stored before the switch is asked too */
    known_count = 0;
    on_register(NULL, "", "", "");
    char *pk64;
    ed25519_pk_to_base64(stored.pk, &pk64);
    on_register(NULL, "", pk64, "");
    free(pk64);
    CHECK(!accepts("192.0.2.20", &stored));

    /* an iPhone sends its saved PIN before it asks the user: 100 sessions without a pause */
    char saved[8] = "0000";
    for (int i = 0; i < 100; i++) {
        conn_p c = from("192.0.2.10");
        CHECK(!verify(c, &phone, RAOP));
        CHECK(type_pin(c, &phone, saved, RAOP) == 470);
        leave(c);
        int pins = seen.pins;
        c = control("192.0.2.10", &phone);
        CHECK(seen.pins == pins + 1);       /* the new PIN shows only when a sender asks for it */
        CHECK(strcmp(saved, seen.pin));
        strcpy(saved, seen.pin);
        leave(c);
        now_s += 61;
    }
    CHECK(known_count == 2);
    stop();
    PASS("the PIN each time: a PIN works once, also for a sender that saved it or was stored before");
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

/* ---- "Ask on this screen" ---- */

static void answer(bool accept) { raop_answer_client(raop, seen.id, accept); }

/* the first SETUP of a client, which has its name */
static int setup_as(conn_p c, const char *name) {
    plist_t dict = plist_new_dict();
    char *data;
    uint32_t len;
    if (name) plist_dict_set_item(dict, "name", plist_new_string(name));
    plist_to_bin(dict, &data, &len);
    int status = ask(c, "SETUP rtsp://192.0.2.1/1 RTSP/1.0", CSEQ, data, len);
    plist_mem_free(data);
    plist_free(dict);
    return status;
}

/* a client up to its SETUP: it can pair and prepare without an answer */
static conn_p paired(const char *ip, sender_t *s) {
    conn_p c = from(ip);
    CHECK(info(c) == 200 && verify(c, s, RAOP) && ask(c, "POST /fp-setup RTSP/1.0", CSEQ, NULL, 0) == 400);
    return c;
}

static void the_user_accepts(void) {
    sender_t phone = new_sender("11:11:11:11:11:11");
    start(false, true);
    conn_p c = paired("192.0.2.10", &phone);
    CHECK(seen.questions == 0 && c->type == CONNECTION_TYPE_UNKNOWN);   /* a client that only looks makes no question */
    CHECK(setup_as(c, "Anna's iPhone") == HELD && seen.questions == 1);
    CHECK(!strcmp(seen.name, "Anna's iPhone") && !strcmp(seen.address, "192.0.2.10"));
    now_s += 29;
    CHECK(setup_as(c, "Anna's iPhone") == HELD && seen.questions == 1);
    answer(true);
    CHECK(setup_as(c, "Anna's iPhone") == 200 && c->type == CONNECTION_TYPE_RAOP);

    /* sound and video of the same session, also over IPv6 and hours later */
    now_s += 3 * 3600;
    conn_p video = from("fe80::10"), events = from("192.0.2.10");
    CHECK(verify(video, &phone, VIDEO) && play(video, FILM) == 200);
    CHECK(ask(events, "POST /reverse HTTP/1.1", SESSION, NULL, 0) == 101);
    leave(c); leave(video); leave(events);
    now_s += 59;
    c = paired("192.0.2.10", &phone);
    CHECK(setup_as(c, "x") == 200);
    leave(c);
    now_s += 60;
    c = paired("192.0.2.10", &phone);
    CHECK(seen.questions == 1 && setup_as(c, NULL) == HELD && seen.questions == 2 && !strcmp(seen.name, "(none)"));
    stop();
    PASS("ask: \"Allow\" opens one session, for all its connections, and a new session is a new question");
}

/* an Apple client can end its connection before the user answers */
static void the_client_does_not_wait(void) {
    sender_t phone = new_sender("11:11:11:11:11:11"), other = new_sender("22:22:22:22:22:22");
    for (int late = 0; late < 2; late++) {
        start(false, true);
        conn_p c = paired("192.0.2.10", &phone);
        CHECK(setup_as(c, "A") == HELD);
        leave(c);
        now_s += 20;
        answer(true);
        now_s += late ? 60 : 59;
        c = paired("fe80::10", &phone);
        CHECK(setup_as(c, "A") == (late ? HELD : 200) && seen.questions == 1 + late);
        if (!late) {
            leave(c);
            c = paired("192.0.2.20", &other);                   /* the answer is only for the client of the question */
            CHECK(setup_as(c, "B") == HELD);
        }
        stop();
    }
    PASS("ask: a client that left before \"Allow\" is accepted for 1 minute");
}

static void the_user_refuses(void) {
    sender_t phone = new_sender("11:11:11:11:11:11"), other = new_sender("22:22:22:22:22:22");
    for (int silent = 0; silent < 2; silent++) {                /* silent: the app gives no answer at all */
        start(false, true);
        conn_p c = paired("192.0.2.10", &phone), second = paired("192.0.2.20", &other);
        CHECK(setup_as(c, "A") == HELD);
        CHECK(setup_as(second, "B") == 401 && seen.questions == 1 && !strcmp(seen.name, "A"));  /* one question at a time */
        if (silent) now_s += 35; else answer(false);
        CHECK(setup_as(c, "A") == 401 && c->type == CONNECTION_TYPE_UNKNOWN);
        CHECK(play(from("192.0.2.10"), FILM) == 403);
        CHECK(setup_as(second, "B") == 401);
        now_s += 10;
        CHECK(setup_as(c, "A") == 401 && seen.questions == 1);
        CHECK(setup_as(second, "B") == HELD && seen.questions == 2 && !strcmp(seen.name, "B"));
        raop_answer_client(raop, seen.id - 1, true);            /* a late answer to the first question does nothing */
        CHECK(setup_as(second, "B") == HELD);
        answer(true);
        CHECK(setup_as(second, "B") == 200);
        now_s += 50;
        CHECK(setup_as(c, "A") == HELD && seen.questions == 3);
        CHECK(second->connected && seen.plays == 0);
        stop();
    }

    /* many devices that try all the time, for an hour */
    start(false, true);
    for (int second = 0; second < 3600; second++, now_s++) {
        for (int i = 0; i < 40; i++) {
            char ip[32];
            snprintf(ip, sizeof(ip), "192.0.2.%d", 100 + i);
            conn_p c = from(ip);
            int before = seen.questions;
            int status = i % 2 ? play(c, FILM) : setup_as(c, "x");
            CHECK(status == HELD || status == (i % 2 ? 403 : 401));
            leave(c);
            if (seen.questions > before) answer(false);
        }
    }
    printf("     40 devices for one hour: %d questions\n", seen.questions);
    CHECK(seen.questions <= 360);
    stop();
    PASS("ask: after \"Refuse\" or no answer, that client waits 1 minute and every other client 10 seconds");
}

static void a_video_is_a_question_too(void) {
    sender_t phone = new_sender("11:11:11:11:11:11");
    start(false, true);
    conn_p video = from("192.0.2.10"), events = from("192.0.2.10");
    CHECK(verify(video, &phone, VIDEO));
    CHECK(ask(video, "GET /server-info HTTP/1.1", SESSION REMOTE, NULL, 0) == 200 && seen.questions == 0);
    /* only the start of a video makes a question */
    const char *other[] = { "POST /stop HTTP/1.1", "GET /playback-info HTTP/1.1", "POST /rate?value=0 HTTP/1.1", "POST /scrub?position=5 HTTP/1.1",
                            "PUT /setProperty?actionAtItemEnd HTTP/1.1", "POST /action HTTP/1.1" };
    for (int i = 0; i < 6; i++) CHECK(ask(video, other[i], SESSION REMOTE, NULL, 0) == 403);
    for (int i = 1; i < COUNT(control_requests); i++) {
        conn_p c = from("192.0.2.10");
        if (!strstr(control_requests[i], "fp-setup")) CHECK(ask(c, control_requests[i], CSEQ REMOTE, NULL, 0) == 401);
        leave(c);
    }
    CHECK(seen.questions == 0);
    CHECK(ask(events, "POST /reverse HTTP/1.1", SESSION, NULL, 0) == HELD);
    CHECK(play(video, FILM) == HELD && seen.questions == 1 && !strcmp(seen.name, "(none)") && !strcmp(seen.address, "192.0.2.10"));
    CHECK(seen.plays == 0 && seen.dacp == 0 && seen.stops == 0 && seen.resets == 0);
    answer(true);
    CHECK(ask(events, "POST /reverse HTTP/1.1", SESSION, NULL, 0) == 101 && play(video, FILM) == 200 && seen.plays == 1);
    CHECK(ask(from("127.0.0.1"), "GET /master.m3u8 HTTP/1.1", PLAYER, NULL, 0) == 404);     /* the player of the receiver */
    stop();
    PASS("ask: an AirPlay video waits for the same answer, also without a name");
}

static void a_question_during_a_session(void) {
    sender_t phone = new_sender("11:11:11:11:11:11"), guest = new_sender("22:22:22:22:22:22");
    for (int nohold = 0; nohold < 2; nohold++) {
        start(false, nohold);
        conn_p c = paired("192.0.2.10", &phone);
        CHECK(setup_as(c, "A") == HELD);
        answer(true);
        CHECK(setup_as(c, "A") == 200);
        conn_p video = from("192.0.2.10");
        CHECK(play(video, FILM) == 200);
        int resets = seen.resets;
        conn_p other = from("192.0.2.66");
        CHECK(info(other) == (nohold ? 200 : 409));
        CHECK(verify(other, &guest, VIDEO));
        CHECK(setup_as(other, "B") == (nohold ? HELD : 401));
        CHECK(play(from("192.0.2.66"), FILM) == (nohold ? HELD : 403));
        CHECK(seen.questions == 1 + nohold);                    /* no question about a session that nobody can replace */
        CHECK(ask(c, "POST /feedback RTSP/1.0", CSEQ, NULL, 0) == 200);
        CHECK(c->connected && video->connected && seen.resets == resets && seen.stops == 0 && seen.plays == 1);
        if (nohold) {
            answer(true);
            CHECK(setup_as(other, "B") == 200);
            CHECK(!c->connected && !video->connected && other->connected);
        }
        stop();
    }
    PASS("ask: the running session stays until \"Allow\"");
}

/* two devices with one address, for example behind a VPN: a client that proves its key is known by its key */
static void a_shared_address(void) {
    sender_t phone = new_sender("11:11:11:11:11:11"), guest = new_sender("22:22:22:22:22:22");
    start(false, true);
    conn_p c = paired("192.0.2.10", &phone);
    CHECK(setup_as(c, "A") == HELD);
    answer(true);
    CHECK(setup_as(c, "A") == 200);
    conn_p other = paired("192.0.2.10", &guest);
    CHECK(setup_as(other, "B") == HELD && seen.questions == 2 && c->connected);
    answer(false);
    CHECK(setup_as(other, "B") == 401 && c->connected);
    /* some clients never pair: only the address is known */
    conn_p old = from("192.0.2.30");
    now_s += 10;
    CHECK(setup_as(old, "Old") == HELD);
    answer(true);
    CHECK(setup_as(old, "Old") == 200);
    /* a PIN that nobody can see gives no access */
    now_s += 100;
    conn_p sly = from("192.0.2.40");
    CHECK(ask_pin(sly, RAOP) == 200 && type_pin(sly, &guest, seen.pin, RAOP) == 200 && verify(sly, &guest, RAOP));
    CHECK(setup_as(sly, "Sly") == HELD);
    stop();
    PASS("ask: a client is known by its key, and without a key by its address");
}

/* ---- the real thread and sockets: a client that waits must not stop the others ---- */

static int dial(unsigned short port) {
    struct sockaddr_in a = { .sin_family = AF_INET, .sin_port = htons(port), .sin_addr.s_addr = htonl(INADDR_LOOPBACK) };
    int fd = socket(AF_INET, SOCK_STREAM, 0);
    struct timeval limit = { .tv_sec = 5 };
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &limit, sizeof(limit));
    CHECK(connect(fd, (struct sockaddr *) &a, sizeof(a)) == 0);
    return fd;
}
static void say(int fd, const char *line) {
    char text[256];
    int n = snprintf(text, sizeof(text), "%s\r\nCSeq: 1\r\nContent-Length: 0\r\n\r\n", line);
    CHECK(send(fd, text, n, 0) == n);
}
static int hear(int fd) {
    char text[4096];
    int n = recv(fd, text, sizeof(text) - 1, 0);
    CHECK(n > 0);
    text[n] = 0;
    return atoi(strchr(text, ' '));
}
static bool quiet(int fd) { char c; return recv(fd, &c, 1, MSG_PEEK | MSG_DONTWAIT) == -1; }

static void others_do_not_wait(void) {
    start(false, true);
    unsigned short port = 0;
    CHECK(raop_start_httpd(raop, &port) == 1 && port);
    int waits = dial(port);
    say(waits, "SETUP rtsp://192.0.2.1/1 RTSP/1.0");
    for (int i = 0; i < 3; i++) {
        int other = dial(port);
        say(other, "OPTIONS * RTSP/1.0");
        CHECK(hear(other) == 200);
        close(other);
        usleep(700000);
    }
    CHECK(quiet(waits) && seen.questions == 1);
    int gone = dial(port);
    say(gone, "SETUP rtsp://192.0.2.1/1 RTSP/1.0");
    usleep(300000);
    close(gone);
    usleep(2500000);
    CHECK(raop->httpd->open_connections == 1);                  /* a client that leaves while it waits is seen */
    answer(true);
    CHECK(hear(waits) == 200 && seen.questions == 1);
    say(waits, "OPTIONS * RTSP/1.0");                           /* the connection continues */
    CHECK(hear(waits) == 200);
    close(waits);
    usleep(1500000);
    now_s += 100;
    waits = dial(port);
    say(waits, "SETUP rtsp://192.0.2.1/1 RTSP/1.0");
    usleep(300000);
    CHECK(seen.questions == 2);
    raop_stop_httpd(raop);                                      /* the receiver stops while the question is open */
    close(waits);
    raop_destroy(raop);
    dnssd_destroy(dnssd);
    PASS("ask: other clients get their answers while one waits, and the receiver can stop");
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
    each_time = true;
    without_pin();
    sender_without_the_pin();
    running_session();
    pairing_without_setup();
    one_pin_for_one_session();
    a_pin_works_once();
    each_time = false;
    question = true;
    the_user_accepts();
    the_client_does_not_wait();
    the_user_refuses();
    a_video_is_a_question_too();
    a_question_during_a_session();
    a_shared_address();
    others_do_not_wait();
    return 0;
}
