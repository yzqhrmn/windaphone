// JNI bridge between the keyboard and whisper.cpp. Three calls: load a model, transcribe a
// buffer of 16 kHz mono float samples in a given language, free the model.
#include <jni.h>
#include <string>
#include <android/log.h>
#include "whisper.h"

#define TAG "WP81Whisper"

extern "C" JNIEXPORT jlong JNICALL
Java_rocks_gorjan_gokixp_wp81_keyboard_WhisperNative_load(JNIEnv *env, jobject, jstring path) {
    const char *p = env->GetStringUTFChars(path, nullptr);
    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false;
    cparams.flash_attn = true;
    whisper_context *ctx = whisper_init_from_file_with_params(p, cparams);
    env->ReleaseStringUTFChars(path, p);
    if (!ctx) __android_log_print(ANDROID_LOG_ERROR, TAG, "could not load model");
    return reinterpret_cast<jlong>(ctx);
}

extern "C" JNIEXPORT void JNICALL
Java_rocks_gorjan_gokixp_wp81_keyboard_WhisperNative_free(JNIEnv *, jobject, jlong handle) {
    if (handle) whisper_free(reinterpret_cast<whisper_context *>(handle));
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_rocks_gorjan_gokixp_wp81_keyboard_WhisperNative_transcribe(
        JNIEnv *env, jobject, jlong handle, jfloatArray samples, jstring language, jint threads,
        jstring prompt, jint beam) {
    auto *ctx = reinterpret_cast<whisper_context *>(handle);
    if (!ctx) return env->NewByteArray(0);

    const char *lang = env->GetStringUTFChars(language, nullptr);
    std::string langCopy(lang);
    env->ReleaseStringUTFChars(language, lang);

    const char *pr = env->GetStringUTFChars(prompt, nullptr);
    std::string promptCopy(pr);
    env->ReleaseStringUTFChars(prompt, pr);

    whisper_full_params params = whisper_full_default_params(
            beam > 1 ? WHISPER_SAMPLING_BEAM_SEARCH : WHISPER_SAMPLING_GREEDY);
    if (beam > 1) params.beam_search.beam_size = beam;
    // A sentence in the target language nudges spelling and vocabulary toward it.
    if (!promptCopy.empty()) params.initial_prompt = promptCopy.c_str();
    params.n_threads = threads;
    params.language = langCopy.c_str();
    params.detect_language = false;
    params.translate = false;
    params.no_context = true;
    params.no_timestamps = true;
    params.single_segment = false;
    params.print_special = false;
    params.print_progress = false;
    params.print_realtime = false;
    params.print_timestamps = false;
    params.suppress_blank = true;
    params.suppress_nst = true;

    jsize n = env->GetArrayLength(samples);
    // The encoder normally reads a fixed 30 s window (1500 positions, 50 per second). For a
    // short phrase most of that is padding, so read only what was spoken, plus a margin.
    int audioCtx = (int) ((long long) n * 50 / 16000) + 128;
    if (audioCtx < 1500) params.audio_ctx = audioCtx;
    jfloat *data = env->GetFloatArrayElements(samples, nullptr);
    int rc = whisper_full(ctx, params, data, n);
    env->ReleaseFloatArrayElements(samples, data, JNI_ABORT);
    if (rc != 0) {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "whisper_full failed: %d", rc);
        return env->NewByteArray(0);
    }

    std::string text;
    int segments = whisper_full_n_segments(ctx);
    for (int i = 0; i < segments; i++) text += whisper_full_get_segment_text(ctx, i);
    // Raw UTF-8 bytes, decoded on the Kotlin side: NewStringUTF wants modified UTF-8 and
    // aborts on characters outside the BMP.
    jbyteArray out = env->NewByteArray((jsize) text.size());
    env->SetByteArrayRegion(out, 0, (jsize) text.size(), reinterpret_cast<const jbyte *>(text.data()));
    return out;
}
