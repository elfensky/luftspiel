/* The real android_raop_callbacks.c against a fake JVM that keeps the names of the called methods. */
#include <assert.h>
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
static jstring text(JNIEnv *e, const char *s) { (void)e; return (jstring)s; }
static const struct JNINativeInterface functions = {
    .GetJavaVM = get_jvm, .ExceptionCheck = no_exception, .NewGlobalRef = same, .DeleteGlobalRef = forget,
    .DeleteLocalRef = forget, .GetObjectClass = same, .GetMethodID = method, .CallVoidMethod = call, .NewStringUTF = text,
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

int main(void) {
    env = &functions;
    jvm = &invoke;
    android_callbacks_init(&ctx, &env, &ctx);
    android_callbacks_fill(&cbs, &ctx);
    ctx.audio_engine = (AudioEngine *)&ctx; /* never read here */
    a_flush_and_the_first_sound_after_it_reach_the_app();
    android_callbacks_destroy(&ctx, &env);
    puts("callbacks: ok");
    return 0;
}
