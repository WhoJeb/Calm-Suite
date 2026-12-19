// JNI for app.calm.maps.data.voice.VoskNative: Vosk's C API (vosk_api.h), resolved at run time from libvosk.so.
// Results come back as UTF-8 bytes (Vosk's JSON), decoded on the Kotlin side.
#include <jni.h>
#include <dlfcn.h>
#include <stdint.h>
#include <string.h>
#include <android/log.h>

#define TAG "CalmVosk"

typedef struct VoskModel VoskModel;
typedef struct VoskRecognizer VoskRecognizer;

static void (*p_set_log_level)(int);
static VoskModel *(*p_model_new)(const char *);
static void (*p_model_free)(VoskModel *);
static int (*p_model_find_word)(VoskModel *, const char *);
static VoskRecognizer *(*p_recognizer_new)(VoskModel *, float);
static void (*p_recognizer_free)(VoskRecognizer *);
static int (*p_accept_waveform_s)(VoskRecognizer *, const short *, int);
static const char *(*p_partial_result)(VoskRecognizer *);
static const char *(*p_result)(VoskRecognizer *);
static const char *(*p_final_result)(VoskRecognizer *);

#define FIND(var, name) \
    do { \
        *(void **)(&var) = dlsym(lib, name); \
        if (!var) { __android_log_print(ANDROID_LOG_ERROR, TAG, "missing %s", name); return JNI_FALSE; } \
    } while (0)

JNIEXPORT jboolean JNICALL
Java_app_calm_maps_data_voice_VoskNative_bind(JNIEnv *env, jobject self) {
    (void)env; (void)self;
    if (p_final_result) return JNI_TRUE;
    // Already loaded by System.loadLibrary("vosk"): this finds that copy.
    void *lib = dlopen("libvosk.so", RTLD_NOW);
    if (!lib) {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "dlopen: %s", dlerror());
        return JNI_FALSE;
    }
    FIND(p_set_log_level, "vosk_set_log_level");
    FIND(p_model_new, "vosk_model_new");
    FIND(p_model_free, "vosk_model_free");
    FIND(p_model_find_word, "vosk_model_find_word");
    FIND(p_recognizer_new, "vosk_recognizer_new");
    FIND(p_recognizer_free, "vosk_recognizer_free");
    FIND(p_accept_waveform_s, "vosk_recognizer_accept_waveform_s");
    FIND(p_partial_result, "vosk_recognizer_partial_result");
    FIND(p_result, "vosk_recognizer_result");
    FIND(p_final_result, "vosk_recognizer_final_result");
    p_set_log_level(-1);
    return JNI_TRUE;
}

JNIEXPORT jlong JNICALL
Java_app_calm_maps_data_voice_VoskNative_modelNew(JNIEnv *env, jobject self, jstring path) {
    (void)self;
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    VoskModel *m = p_model_new(p);
    (*env)->ReleaseStringUTFChars(env, path, p);
    return (jlong)(intptr_t)m;
}

JNIEXPORT void JNICALL
Java_app_calm_maps_data_voice_VoskNative_modelFree(JNIEnv *env, jobject self, jlong model) {
    (void)env; (void)self;
    if (model) p_model_free((VoskModel *)(intptr_t)model);
}

JNIEXPORT jboolean JNICALL
Java_app_calm_maps_data_voice_VoskNative_modelHasWord(JNIEnv *env, jobject self, jlong model, jstring word) {
    (void)self;
    const char *w = (*env)->GetStringUTFChars(env, word, NULL);
    int id = p_model_find_word((VoskModel *)(intptr_t)model, w);
    (*env)->ReleaseStringUTFChars(env, word, w);
    return id >= 0 ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jlong JNICALL
Java_app_calm_maps_data_voice_VoskNative_recognizerNew(JNIEnv *env, jobject self, jlong model, jfloat rate) {
    (void)env; (void)self;
    return (jlong)(intptr_t)p_recognizer_new((VoskModel *)(intptr_t)model, rate);
}

JNIEXPORT void JNICALL
Java_app_calm_maps_data_voice_VoskNative_recognizerFree(JNIEnv *env, jobject self, jlong rec) {
    (void)env; (void)self;
    if (rec) p_recognizer_free((VoskRecognizer *)(intptr_t)rec);
}

JNIEXPORT jint JNICALL
Java_app_calm_maps_data_voice_VoskNative_acceptWaveform(JNIEnv *env, jobject self, jlong rec, jshortArray data, jint length) {
    (void)self;
    jshort *samples = (*env)->GetShortArrayElements(env, data, NULL);
    int r = p_accept_waveform_s((VoskRecognizer *)(intptr_t)rec, samples, length);
    (*env)->ReleaseShortArrayElements(env, data, samples, JNI_ABORT);
    return r;
}

static jbyteArray bytes(JNIEnv *env, const char *s) {
    if (!s) s = "";
    jsize n = (jsize)strlen(s);
    jbyteArray out = (*env)->NewByteArray(env, n);
    if (out) (*env)->SetByteArrayRegion(env, out, 0, n, (const jbyte *)s);
    return out;
}

JNIEXPORT jbyteArray JNICALL
Java_app_calm_maps_data_voice_VoskNative_partialResult(JNIEnv *env, jobject self, jlong rec) {
    (void)self;
    return bytes(env, p_partial_result((VoskRecognizer *)(intptr_t)rec));
}

JNIEXPORT jbyteArray JNICALL
Java_app_calm_maps_data_voice_VoskNative_result(JNIEnv *env, jobject self, jlong rec) {
    (void)self;
    return bytes(env, p_result((VoskRecognizer *)(intptr_t)rec));
}

JNIEXPORT jbyteArray JNICALL
Java_app_calm_maps_data_voice_VoskNative_finalResult(JNIEnv *env, jobject self, jlong rec) {
    (void)self;
    return bytes(env, p_final_result((VoskRecognizer *)(intptr_t)rec));
}
