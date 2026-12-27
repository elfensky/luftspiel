/* A stop of the mirroring while the app keeps the frame thread in video_process: the app must hear of the stop
 * before raop_rtp_mirror_stop waits for that thread. It must also accept the second report, from the thread. */
#include <arpa/inet.h>
#include <pthread.h>
#include <stdio.h>
#include <unistd.h>
#include "raop_rtp_mirror.c"

/* No encryption, clock negotiation or plist is exercised here. */
struct mirror_buffer_s { int unused; };
mirror_buffer_t *mirror_buffer_init(logger_t *logger, const unsigned char *key) {
    (void)logger; (void)key; return calloc(1, sizeof(mirror_buffer_t));
}
void mirror_buffer_init_aes(mirror_buffer_t *b, const uint64_t *id) { (void)b; (void)id; }
void mirror_buffer_decrypt(mirror_buffer_t *b, unsigned char *in, unsigned char *out, int len) {
    (void)b; memcpy(out, in, (size_t)len);
}
void mirror_buffer_destroy(mirror_buffer_t *b) { free(b); }
char *utils_data_to_string(const unsigned char *data, int size, int width) {
    (void)data; (void)size; (void)width; return strdup("");
}
uint64_t raop_ntp_get_local_time(void) { return 0; }
uint64_t raop_ntp_timestamp_to_nano_seconds(raop_ntp_t *ntp, uint64_t ts) { (void)ntp; return ts; }
uint64_t raop_ntp_convert_remote_time(raop_ntp_t *ntp, uint64_t ts) { (void)ntp; return ts; }
void raop_ntp_set_video_arrival_offset(raop_ntp_t *ntp, const uint64_t *offset) { (void)ntp; (void)offset; }
q32_32_t raop_ntp_adjust_remote_timestamp_offset(raop_ntp_t *ntp, q32_32_t ts, bool add_seconds_1900_to_1970) {
    (void)ntp; (void)add_seconds_1900_to_1970; return ts;
}

void plist_free(plist_t plist) { (void)plist; }
plist_err_t plist_to_xml(plist_t plist, char **xml, uint32_t *len) { (void)plist; (void)xml; (void)len; return PLIST_ERR_SUCCESS; }
plist_err_t plist_from_bin(const char *bin, uint32_t len, plist_t *plist) { (void)bin; (void)len; (void)plist; return PLIST_ERR_SUCCESS; }

static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t changed = PTHREAD_COND_INITIALIZER;
static int waiting, stops, frames;

static void video_process(void *cls, raop_ntp_t *ntp, video_decode_struct *data) {
    (void)cls; (void)ntp; (void)data;
    pthread_mutex_lock(&lock);
    waiting = 1;
    pthread_cond_broadcast(&changed);
    while (!stops) pthread_cond_wait(&changed, &lock);
    frames++;
    pthread_mutex_unlock(&lock);
}

static void mirror_video_running(void *cls, bool running) {
    (void)cls;
    pthread_mutex_lock(&lock);
    if (running) waiting = stops = 0; else stops++;
    pthread_cond_broadcast(&changed);
    pthread_mutex_unlock(&lock);
}

int main(void) {
    alarm(20);  /* without the report, the stop never returns */
    logger_t *logger = logger_init();
    raop_callbacks_t callbacks = {0};
    callbacks.video_process = video_process;
    callbacks.mirror_video_running = mirror_video_running;
    const unsigned char key[16] = {0};
    raop_rtp_mirror_t *mirror = raop_rtp_mirror_init(logger, &callbacks, NULL, "127.0.0.1", 4, key);
    assert(mirror);
    for (int round = 1; round <= 20; round++) {
        unsigned short port = 0;
        raop_rtp_mirror_start(mirror, &port, 0);
        int fd = socket(AF_INET, SOCK_STREAM, 0);
        struct sockaddr_in to = {0};
        to.sin_family = AF_INET;
        to.sin_port = htons(port);
        to.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
        assert(connect(fd, (struct sockaddr *)&to, sizeof(to)) == 0);
        /* a packet with one NAL unit of 4 bytes */
        unsigned char packet[128 + 8] = {8};
        packet[128 + 3] = 4;
        packet[128 + 4] = 0x65;
        assert(write(fd, packet, sizeof(packet)) == (ssize_t)sizeof(packet));
        pthread_mutex_lock(&lock);
        while (!waiting) pthread_cond_wait(&changed, &lock);
        pthread_mutex_unlock(&lock);
        raop_rtp_mirror_stop(mirror);
        assert(frames == round && stops == 2);
        raop_rtp_mirror_stop(mirror);  /* a second stop reports nothing */
        assert(stops == 2);
        close(fd);
    }
    raop_rtp_mirror_destroy(mirror);
    logger_destroy(logger);
    puts("mirror stop: 20 stops with a waiting frame passed");
    return 0;
}
