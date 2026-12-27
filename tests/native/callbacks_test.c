/* The real android_raop_callbacks.c against a fake JVM that keeps the names of the called methods. */
#include <assert.h>
#include <stdatomic.h>
#include <unistd.h>
#include "android_raop_callbacks.c"

static char calls[1024];
static JNIEnv env;
static JavaVM jvm;
static jint get_jvm(JNIEnv *e, JavaVM **out) { (void)e; *out = &jvm; return 0; }
static jint get_env(JavaVM *vm, void **out, jint version) { (void)vm; (void)version; *out = &env; return 0; }
static jboolean no_exception(JNIEnv *e) { (void)e; return 0; }
static jobject same(JNIEnv *e, jobject o) { (void)e; return o; }
static void forget(JNIEnv *e, jobject o) { (void)e; (void)o; }
static jmethodID method(JNIEnv *e, jclass c, const char *name, const char *type) { (void)e; (void)c; (void)type; return name; }
static void call(JNIEnv *e, jobject o, jmethodID name, ...) { (void)e; (void)o; strcat(strcat(calls, name), " "); }
static char name_bytes[1024];
static jbyteArray new_bytes(JNIEnv *e, jint len) { (void)e; assert(len < 1024); memset(name_bytes, 0, 1024); return name_bytes; }
static void set_bytes(JNIEnv *e, jbyteArray a, jint from, jint len, const jbyte *b) { (void)e; memcpy((char *)a + from, b, len); }
static jstring text(JNIEnv *e, const char *s) { (void)e; return (jstring)s; }
static const struct JNINativeInterface functions = {
    .GetJavaVM = get_jvm, .ExceptionCheck = no_exception, .NewGlobalRef = same, .DeleteGlobalRef = forget,
    .DeleteLocalRef = forget, .GetObjectClass = same, .GetMethodID = method, .CallVoidMethod = call, .NewStringUTF = text,
    .NewByteArray = new_bytes, .SetByteArrayRegion = set_bytes,
};
static const struct JNIInvokeInterface invoke = { .GetEnv = get_env };

void audio_engine_decode(AudioEngine *engine, const uint8_t *data, int len, int ct, int64_t pts) {
    (void)engine; (void)data; (void)len; (void)ct; (void)pts;
}
void audio_engine_flush(AudioEngine *engine) { (void)engine; }
void raop_remove_hls_connections(raop_t *raop) { (void)raop; }

static android_callback_ctx_t ctx;
static raop_callbacks_t cbs;

static void expect(const char *names) {
    if (strcmp(calls, names)) { fprintf(stderr, "expected \"%s\", got \"%s\"\n", names, calls); abort(); }
    calls[0] = 0;
}

static void sound(int len) {
    unsigned char packet[4] = { 0 };
    audio_decode_struct data = { .data = packet, .data_len = len };
    cbs.audio_process(&ctx, NULL, &data);
}

static void a_flush_and_the_first_sound_after_it_reach_the_app(void) {
    sound(4);
    expect("");
    cbs.audio_flush(&ctx);
    expect("onAudioFlush ");
    sound(0);
    expect("");
    sound(4);
    expect("onAudioResume ");
    sound(4);
    expect("");
}

static atomic_int answered;
static void *hold_play(void *arg) { (void)arg; cbs.on_video_wait_ready(&ctx); answered = 1; return NULL; }

/* /play of a new video: the sender waits for the answer */
static pthread_t play(void) {
    pthread_t httpd;
    answered = 0;
    cbs.on_video_play(&ctx, "http://10.0.0.2/a.mp4", 0.0f);
    pthread_create(&httpd, NULL, hold_play, NULL);
    usleep(100000);
    assert(!answered);
    return httpd;
}

static void answers_within_a_second(pthread_t httpd) {
    for (int i = 0; i < 100 && !answered; i++) usleep(10000);
    assert(answered);
    pthread_join(httpd, NULL);
}

static void a_video_that_is_over_before_it_is_ready_ends_the_wait(void) {
    pthread_t httpd = play();
    android_callbacks_end_play_wait(&ctx);
    answers_within_a_second(httpd);
    playback_info_t info = { 0 };
    cbs.on_video_acquire_playback_info(&ctx, &info);
    assert(!info.ready_to_play);
}

static void the_end_of_the_last_video_does_not_end_the_wait_of_the_next(void) {
    android_callbacks_end_play_wait(&ctx);
    pthread_t httpd = play();
    /* the player reports the end of the old video late */
    android_callbacks_update_playback_info(&ctx, 0.0, -1.0, 0.0f, 0, 0);
    usleep(100000);
    assert(!answered);
    android_callbacks_update_playback_info(&ctx, 0.0, 60.0, 0.0f, 1, 0);
    answers_within_a_second(httpd);
}

static void the_last_report_of_the_old_video_does_not_count_for_the_next(void) {
    pthread_t httpd = play();
    android_callbacks_update_playback_info(&ctx, 30.0, 90.0, 1.0f, 1, 0);
    usleep(100000);
    assert(!answered);
    /* the player starts each video with "not ready" */
    android_callbacks_update_playback_info(&ctx, 0.0, 0.0, 0.0f, 0, 0);
    android_callbacks_update_playback_info(&ctx, 0.0, 60.0, 0.0f, 1, 0);
    answers_within_a_second(httpd);
}

static void the_name_of_a_sender_is_short_or_empty(void) {
    calls[0] = 0;
    char longest[1000];
    memset(longest, 'x', sizeof(longest));
    longest[999] = 0;
    cbs.ask_user(&ctx, 1, longest, "10.0.0.2");
    expect("onAskSender ");
    assert(strlen(name_bytes) == 256);
    cbs.ask_user(&ctx, 2, NULL, "10.0.0.2");
    expect("onAskSender ");
    assert(!name_bytes[0]);
}

int main(void) {
    env = &functions;
    jvm = &invoke;
    android_callbacks_init(&ctx, &env, &ctx);
    android_callbacks_fill(&cbs, &ctx);
    ctx.audio_engine = (AudioEngine *)&ctx; /* never read here */
    a_flush_and_the_first_sound_after_it_reach_the_app();
    a_video_that_is_over_before_it_is_ready_ends_the_wait();
    the_end_of_the_last_video_does_not_end_the_wait_of_the_next();
    the_last_report_of_the_old_video_does_not_count_for_the_next();
    the_name_of_a_sender_is_short_or_empty();
    android_callbacks_destroy(&ctx, &env);
    puts("callbacks: ok");
    return 0;
}
