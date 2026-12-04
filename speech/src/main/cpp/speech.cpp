// JNI bridge between Skyr (io.github.ajilis.skyr.speech.NativeSpeech) and whisper.cpp's two engines:
// whisper.h (Whisper) and parakeet.h (NVIDIA Parakeet TDT), the same pair Yogurt runs on computers.
//
// No callbacks into the JVM: cancelling sets a flag the engines read through their abort callbacks, and results come
// back as arrays of NativeTimed(startMs, endMs, utf8 bytes). Text is passed as bytes because a model can end a piece in
// the middle of a UTF-8 character, which would crash NewStringUTF.
#include <jni.h>
#include <android/log.h>

#include <atomic>
#include <cstdint>
#include <string>
#include <vector>

#include "ggml.h"
#include "whisper.h"
#include "parakeet.h"

#define TAG "SkyrSpeech"

namespace {

struct Abort {
    std::atomic<bool> raised{false};
};

bool aborted(void * data) {
    return static_cast<Abort *>(data)->raised.load();
}

void to_logcat(enum ggml_log_level level, const char * text, void *) {
    const int priority = level >= GGML_LOG_LEVEL_ERROR ? ANDROID_LOG_ERROR
                       : level >= GGML_LOG_LEVEL_WARN  ? ANDROID_LOG_WARN
                       : ANDROID_LOG_DEBUG;
    __android_log_write(priority, TAG, text);
}

struct Timed {
    int64_t start_ms;
    int64_t end_ms;
    std::string text;
};

jobjectArray to_java(JNIEnv * env, const std::vector<Timed> & items) {
    jclass cls = env->FindClass("io/github/ajilis/skyr/speech/NativeTimed");
    if (cls == nullptr) return nullptr;
    jmethodID ctor = env->GetMethodID(cls, "<init>", "(JJ[B)V");
    jobjectArray out = env->NewObjectArray((jsize) items.size(), cls, nullptr);
    for (jsize i = 0; i < (jsize) items.size(); i++) {
        const Timed & t = items[i];
        jbyteArray bytes = env->NewByteArray((jsize) t.text.size());
        env->SetByteArrayRegion(bytes, 0, (jsize) t.text.size(), reinterpret_cast<const jbyte *>(t.text.data()));
        jobject item = env->NewObject(cls, ctor, (jlong) t.start_ms, (jlong) t.end_ms, bytes);
        env->SetObjectArrayElement(out, i, item);
        env->DeleteLocalRef(item);
        env->DeleteLocalRef(bytes);
    }
    env->DeleteLocalRef(cls);
    return out;
}

// a copy, so the Java array isn't pinned for the seconds a model takes
std::vector<float> samples_of(JNIEnv * env, jfloatArray samples) {
    const jsize n = env->GetArrayLength(samples);
    std::vector<float> pcm((size_t) n);
    env->GetFloatArrayRegion(samples, 0, n, pcm.data());
    return pcm;
}

std::string string_of(JNIEnv * env, jstring s) {
    if (s == nullptr) return "";
    const char * chars = env->GetStringUTFChars(s, nullptr);
    std::string out(chars);
    env->ReleaseStringUTFChars(s, chars);
    return out;
}

// under a tenth of a second there is nothing to read, and nothing for the spectrogram to work on
constexpr size_t MIN_SAMPLES = 1600;

} // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_io_github_ajilis_skyr_speech_NativeSpeech_setUpLogging(JNIEnv *, jobject) {
    whisper_log_set(to_logcat, nullptr);
    parakeet_log_set(to_logcat, nullptr);
}

JNIEXPORT jstring JNICALL
Java_io_github_ajilis_skyr_speech_NativeSpeech_systemInfo(JNIEnv * env, jobject) {
    return env->NewStringUTF(whisper_print_system_info());
}

JNIEXPORT jlong JNICALL
Java_io_github_ajilis_skyr_speech_NativeSpeech_newAbort(JNIEnv *, jobject) {
    return reinterpret_cast<jlong>(new Abort());
}

JNIEXPORT void JNICALL
Java_io_github_ajilis_skyr_speech_NativeSpeech_raiseAbort(JNIEnv *, jobject, jlong abort) {
    reinterpret_cast<Abort *>(abort)->raised = true;
}

JNIEXPORT void JNICALL
Java_io_github_ajilis_skyr_speech_NativeSpeech_freeAbort(JNIEnv *, jobject, jlong abort) {
    delete reinterpret_cast<Abort *>(abort);
}

// ---- Whisper ----

JNIEXPORT jlong JNICALL
Java_io_github_ajilis_skyr_speech_NativeSpeech_whisperInit(JNIEnv * env, jobject, jstring model_path) {
    const std::string path = string_of(env, model_path);
    whisper_context_params params = whisper_context_default_params();
    params.use_gpu = false;
    return reinterpret_cast<jlong>(whisper_init_from_file_with_params(path.c_str(), params));
}

JNIEXPORT void JNICALL
Java_io_github_ajilis_skyr_speech_NativeSpeech_whisperFree(JNIEnv *, jobject, jlong context) {
    whisper_free(reinterpret_cast<whisper_context *>(context));
}

/** Whisper's lines with their times; null when the model failed or was stopped. language: an ISO code, or null to detect it. */
JNIEXPORT jobjectArray JNICALL
Java_io_github_ajilis_skyr_speech_NativeSpeech_whisperTranscribe(
        JNIEnv * env, jobject, jlong context, jlong abort, jfloatArray samples, jstring language, jint threads) {
    auto * ctx = reinterpret_cast<whisper_context *>(context);
    auto * stop = reinterpret_cast<Abort *>(abort);
    const std::vector<float> pcm = samples_of(env, samples);
    if (pcm.size() < MIN_SAMPLES) return to_java(env, {});
    const std::string lang = language != nullptr ? string_of(env, language) : "auto";

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.n_threads        = threads;
    params.translate        = false;
    params.no_context       = true;
    params.single_segment   = false;
    params.print_progress   = false;
    params.print_realtime   = false;
    params.print_special    = false;
    params.print_timestamps = false;
    params.suppress_blank   = true;
    params.language         = lang.c_str();
    params.abort_callback           = aborted;
    params.abort_callback_user_data = stop;
    params.encoder_begin_callback   = [](whisper_context *, whisper_state *, void * data) { return !aborted(data); };
    params.encoder_begin_callback_user_data = stop;

    if (whisper_full(ctx, params, pcm.data(), (int) pcm.size()) != 0 || stop->raised) return nullptr;

    std::vector<Timed> lines;
    const int n = whisper_full_n_segments(ctx);
    for (int i = 0; i < n; i++) {
        // whisper's times are in hundredths of a second
        lines.push_back({whisper_full_get_segment_t0(ctx, i) * 10, whisper_full_get_segment_t1(ctx, i) * 10,
                         whisper_full_get_segment_text(ctx, i)});
    }
    return to_java(env, lines);
}

// ---- Parakeet ----

JNIEXPORT jlong JNICALL
Java_io_github_ajilis_skyr_speech_NativeSpeech_parakeetInit(JNIEnv * env, jobject, jstring model_path) {
    const std::string path = string_of(env, model_path);
    parakeet_context_params params = parakeet_context_default_params();
    params.use_gpu = false;
    return reinterpret_cast<jlong>(parakeet_init_from_file_with_params(path.c_str(), params));
}

JNIEXPORT void JNICALL
Java_io_github_ajilis_skyr_speech_NativeSpeech_parakeetFree(JNIEnv *, jobject, jlong context) {
    parakeet_free(reinterpret_cast<parakeet_context *>(context));
}

/**
 * Parakeet's subwords ("▁Bon", "jour", ".") with their times, which Kotlin assembles into lines (PieceLines):
 * parakeet_full gives one segment for the whole input, so the times live on the tokens. Null when it failed or was stopped.
 */
JNIEXPORT jobjectArray JNICALL
Java_io_github_ajilis_skyr_speech_NativeSpeech_parakeetTranscribe(
        JNIEnv * env, jobject, jlong context, jlong abort, jfloatArray samples, jint threads) {
    auto * ctx = reinterpret_cast<parakeet_context *>(context);
    auto * stop = reinterpret_cast<Abort *>(abort);
    const std::vector<float> pcm = samples_of(env, samples);
    if (pcm.size() < MIN_SAMPLES) return to_java(env, {});

    parakeet_full_params params = parakeet_full_default_params(PARAKEET_SAMPLING_GREEDY);
    params.n_threads  = threads;
    params.no_context = true;
    params.abort_callback           = aborted;
    params.abort_callback_user_data = stop;
    params.encoder_begin_callback   = [](parakeet_context *, parakeet_state *, void * data) { return !aborted(data); };
    params.encoder_begin_callback_user_data = stop;

    if (parakeet_full(ctx, params, pcm.data(), (int) pcm.size()) != 0 || stop->raised) return nullptr;

    std::vector<Timed> pieces;
    const int n = parakeet_full_n_segments(ctx);
    for (int i = 0; i < n; i++) {
        const int tokens = parakeet_full_n_tokens(ctx, i);
        for (int j = 0; j < tokens; j++) {
            const parakeet_token_data d = parakeet_full_get_token_data(ctx, i, j);
            const char * piece = parakeet_token_to_str(ctx, d.id);
            // times are in spectrogram frames of 10 ms
            pieces.push_back({d.t0 * 10, d.t1 * 10, piece != nullptr ? piece : ""});
        }
    }
    return to_java(env, pieces);
}

} // extern "C"
