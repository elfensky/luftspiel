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
#undef clock_gettime

#define CHECK(x) do { if (!(x)) { printf("FAIL %s:%d %s\n", __FILE__, __LINE__, #x); exit(1); } } while (0)
#define PASS(text) puts("PASS " text)

static raop_t *raop;

/* what the app sees */
static struct { int plays, stops, resets, pins, dacp; char pin[8]; } seen;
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
static bool is_known(void *c, const char *pk) {
    for (int i = 0; i < known_count; i++) if (!strcmp(known[i], pk)) return true;
    return false;
}
static void on_register(void *c, const char *id, const char *pk, const char *name) {
    if (!is_known(c, pk)) snprintf(known[known_count++], sizeof(known[0]), "%s", pk);
}
static void on_log(void *c, int level, const char *msg) { if (getenv("AIRPLAY_TEST_LOG")) printf("%d %s\n", level, msg); }

static char keyfile[1024];
static dnssd_t *dnssd;

static void start(bool pin, bool nohold) {
    raop_callbacks_t cb = {
        .audio_process = on_audio, .video_process = on_video, .video_reset = on_reset, .display_pin = on_pin,
        .audio_set_client_volume = on_volume, .export_dacp = on_dacp, .on_video_play = on_play, .on_video_stop = on_stop,
        .on_video_scrub = on_number, .on_video_rate = on_number, .on_video_wait_ready = on_wait,
        .on_video_acquire_playback_info = on_info,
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
    if (pin) raop_set_plist(raop, "pin", 11234);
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

int main(int argc, char **argv) {
    CHECK(argc == 2);
    snprintf(keyfile, sizeof(keyfile), "%s", argv[1]);
    playlist_only_for_this_device();
    return 0;
}
