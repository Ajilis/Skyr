// JNI bridge between Skyr (io.github.ajilis.skyr.llm.NativeLlm) and llama.cpp: the notes model, and the embedding
// model that search reads meetings with (EmbeddingGemma).
//
// One notes model and one context at a time, used by one thread at a time (LocalLlm holds a lock); the same for the
// embedding model (LocalEmbedder). The context keeps what it
// last read: a prompt that starts like the previous one (the title after the notes) only reads what is new, as
// Yogurt's engine does. Text crosses as UTF-8 bytes both ways: Java's own "modified UTF-8" would mangle emoji, and a
// token can end in the middle of a character.
#include <jni.h>

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstdio>
#include <string>
#include <vector>

#include "ggml.h"
#include "llama.h"

#ifdef __ANDROID__
#include <android/log.h>
#endif

namespace {

const char * const TAG = "SkyrLlm";

void log_line(int level, const char * text) {
#ifdef __ANDROID__
    const int priority = level >= GGML_LOG_LEVEL_ERROR ? ANDROID_LOG_ERROR
                       : level >= GGML_LOG_LEVEL_WARN  ? ANDROID_LOG_WARN
                       : level >= GGML_LOG_LEVEL_INFO  ? ANDROID_LOG_INFO
                       : ANDROID_LOG_DEBUG;
    __android_log_write(priority, TAG, text);
#else
    fprintf(stderr, "%s: %s", TAG, text);
#endif
}

void to_log(enum ggml_log_level level, const char * text, void *) {
    // llama.cpp's debug lines are one per tensor: thousands at each load
    if (level == GGML_LOG_LEVEL_DEBUG) return;
    log_line(level, text);
}

struct Abort {
    std::atomic<bool> raised{false};
};

struct Llm {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    const llama_vocab * vocab = nullptr;
    /** what the context holds, in order: a new prompt that starts the same way reads only the rest */
    std::vector<llama_token> held;
    /** the flag of the call under way, read by llama.cpp between its steps */
    std::atomic<Abort *> abort{nullptr};
};

struct Embedder {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    const llama_vocab * vocab = nullptr;
    /** the length of each vector the model gives (after EmbeddingGemma's own projection) */
    int32_t dims = 0;
    std::atomic<Abort *> abort{nullptr};
};

/** [data]: the abort slot of an Llm or an Embedder */
bool should_abort(void * data) {
    Abort * a = static_cast<std::atomic<Abort *> *>(data)->load();
    return a != nullptr && a->raised.load();
}

Llm * as_llm(jlong handle) { return reinterpret_cast<Llm *>(handle); }

std::string bytes_of(JNIEnv * env, jbyteArray array) {
    const jsize n = env->GetArrayLength(array);
    std::string out((size_t) n, '\0');
    if (n > 0) env->GetByteArrayRegion(array, 0, n, reinterpret_cast<jbyte *>(&out[0]));
    return out;
}

jbyteArray to_bytes(JNIEnv * env, const std::string & s) {
    jbyteArray out = env->NewByteArray((jsize) s.size());
    if (out != nullptr && !s.empty()) env->SetByteArrayRegion(out, 0, (jsize) s.size(), reinterpret_cast<const jbyte *>(s.data()));
    return out;
}

void throw_java(JNIEnv * env, const std::string & message) {
    jclass cls = env->FindClass("java/lang/IllegalStateException");
    if (cls != nullptr) env->ThrowNew(cls, message.c_str());
}

/**
 * tokens of a text; [special]: the format's markers, read as control tokens; [add_special]: the start and end tokens
 * the model's tokenizer adds on its own (an embedding model wants them, a chat prompt brings its own)
 */
std::vector<llama_token> tokenize(const llama_vocab * vocab, const std::string & text, bool special, bool add_special = false) {
    if (text.empty()) return {};
    int32_t n = llama_tokenize(vocab, text.data(), (int32_t) text.size(), nullptr, 0, add_special, special);
    if (n == INT32_MIN) return {};
    if (n < 0) n = -n;
    std::vector<llama_token> out((size_t) n);
    const int32_t got = llama_tokenize(vocab, text.data(), (int32_t) text.size(), out.data(), n, add_special, special);
    out.resize(got > 0 ? (size_t) got : 0);
    return out;
}

std::string piece(const llama_vocab * vocab, llama_token token) {
    char buf[256];
    // special: control tags are written out, for ControlText to remove; a thought must not pass for the answer
    int32_t n = llama_token_to_piece(vocab, token, buf, sizeof(buf), 0, true);
    if (n >= 0) return std::string(buf, (size_t) n);
    std::string big((size_t) -n, '\0');
    n = llama_token_to_piece(vocab, token, &big[0], (int32_t) big.size(), 0, true);
    big.resize(n > 0 ? (size_t) n : 0);
    return big;
}

/** how many bytes of [s] end on a whole UTF-8 character (the rest waits for the next token) */
size_t complete_utf8(const std::string & s) {
    const size_t n = s.size();
    // look back at most 3 bytes for the first byte of a character
    for (size_t back = 1; back <= 4 && back <= n; back++) {
        const unsigned char c = (unsigned char) s[n - back];
        if ((c & 0xC0) == 0x80) continue;  // a continuation byte
        size_t len = c < 0x80 ? 1 : (c >> 5) == 0x6 ? 2 : (c >> 4) == 0xE ? 3 : (c >> 3) == 0x1E ? 4 : 1;
        return back >= len ? n : n - back;
    }
    return n;
}

/**
 * Reads [tokens] from position [from] on, [n_batch] at a time; logits only for the very last. Returns llama.cpp's
 * code: 0 done, 2 stopped, anything else a failure. What was read before a stop or failure stays in [llm->held].
 */
// reads tokens[from..] into the context a batch at a time; after each, tells [sink] how many of them are read
// (onRead(done, total): the reading of a long prompt takes minutes on a phone, and the screen shows how far it is)
int32_t read_in(Llm * llm, const std::vector<llama_token> & tokens, size_t from, JNIEnv * env, jobject sink, jmethodID on_read) {
    const size_t n_batch = llama_n_batch(llm->ctx);
    llama_batch_ext * batch = llama_batch_ext_init(llm->ctx);
    int32_t code = 0;
    for (size_t start = from; start < tokens.size(); start += n_batch) {
        const size_t end = std::min(tokens.size(), start + n_batch);
        llama_batch_ext_clear(batch);
        for (size_t i = start; i < end; i++) {
            const int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[i]);
            const llama_pos pos = (llama_pos) i;
            llama_batch_ext_set_pos(batch, idx, &pos);
            if (i == tokens.size() - 1) llama_batch_ext_set_output_logits(batch, idx, true);
        }
        code = llama_process(llm->ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
        if (code != 0) break;
        llm->held.insert(llm->held.end(), tokens.begin() + (long) start, tokens.begin() + (long) end);
        if (on_read != nullptr) {
            env->CallVoidMethod(sink, on_read, (jint) (end - from), (jint) (tokens.size() - from));
            if (env->ExceptionCheck()) env->ExceptionClear();
        }
        if (should_abort(&llm->abort)) { code = 2; break; }
    }
    llama_batch_ext_free(batch);
    return code;
}

}  // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_io_github_ajilis_skyr_llm_NativeLlm_setUpLogging(JNIEnv *, jobject) {
    llama_log_set(to_log, nullptr);
    llama_backend_init();
}

JNIEXPORT jstring JNICALL
Java_io_github_ajilis_skyr_llm_NativeLlm_systemInfo(JNIEnv * env, jobject) {
    return env->NewStringUTF(llama_print_system_info());
}

JNIEXPORT jlong JNICALL
Java_io_github_ajilis_skyr_llm_NativeLlm_newAbort(JNIEnv *, jobject) {
    return reinterpret_cast<jlong>(new Abort());
}

JNIEXPORT void JNICALL
Java_io_github_ajilis_skyr_llm_NativeLlm_raiseAbort(JNIEnv *, jobject, jlong abort) {
    if (abort != 0) reinterpret_cast<Abort *>(abort)->raised.store(true);
}

JNIEXPORT void JNICALL
Java_io_github_ajilis_skyr_llm_NativeLlm_freeAbort(JNIEnv *, jobject, jlong abort) {
    delete reinterpret_cast<Abort *>(abort);
}

/** 0 when the model can't be loaded or the context doesn't fit */
JNIEXPORT jlong JNICALL
Java_io_github_ajilis_skyr_llm_NativeLlm_load(JNIEnv * env, jobject, jstring path, jint context_size, jint threads) {
    const char * p = env->GetStringUTFChars(path, nullptr);
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;  // the processor: phone graphics would need Vulkan drivers F-Droid can't promise
    llama_model * model = llama_model_load_from_file(p, mp);
    env->ReleaseStringUTFChars(path, p);
    if (model == nullptr) return 0;

    auto * llm = new Llm();
    llm->model = model;
    llm->vocab = llama_model_get_vocab(model);

    llama_context_params cp = llama_context_default_params();
    const int32_t trained = llama_model_n_ctx_train(model);
    cp.n_ctx = (uint32_t) (trained > 0 ? std::min<int32_t>(context_size, trained) : context_size);
    cp.n_batch = 512;
    cp.n_ubatch = 512;
    cp.n_threads = threads;
    cp.n_threads_batch = threads;
    // Gemma's sliding-window layers keep the whole context too: the next prompt can then reuse what was read (the
    // title after the notes) instead of reading the transcript again. A few hundred MB more for Gemma 4 E2B at 8k.
    cp.swa_full = true;
    cp.abort_callback = should_abort;
    cp.abort_callback_data = &llm->abort;
    cp.no_perf = false;
    llm->ctx = llama_init_from_model(model, cp);
    if (llm->ctx == nullptr) {
        llama_model_free(model);
        delete llm;
        return 0;
    }
    return reinterpret_cast<jlong>(llm);
}

JNIEXPORT void JNICALL
Java_io_github_ajilis_skyr_llm_NativeLlm_free(JNIEnv *, jobject, jlong handle) {
    Llm * llm = as_llm(handle);
    if (llm == nullptr) return;
    llama_free(llm->ctx);
    llama_model_free(llm->model);
    delete llm;
}

/** the model file's general.architecture: "gemma4", "qwen3"… */
JNIEXPORT jstring JNICALL
Java_io_github_ajilis_skyr_llm_NativeLlm_architecture(JNIEnv * env, jobject, jlong handle) {
    char buf[128] = {0};
    if (llama_model_meta_val_str(as_llm(handle)->model, "general.architecture", buf, sizeof(buf)) < 0) buf[0] = '\0';
    return env->NewStringUTF(buf);
}

JNIEXPORT jint JNICALL
Java_io_github_ajilis_skyr_llm_NativeLlm_contextSize(JNIEnv *, jobject, jlong handle) {
    return (jint) llama_n_ctx(as_llm(handle)->ctx);
}

/** tokens in a text, as words (no markers, no start-of-text token) */
JNIEXPORT jint JNICALL
Java_io_github_ajilis_skyr_llm_NativeLlm_count(JNIEnv * env, jobject, jlong handle, jbyteArray text) {
    return (jint) tokenize(as_llm(handle)->vocab, bytes_of(env, text), false).size();
}

/**
 * Writes the answer to a prompt given in [parts] ([special]: the format's markers). [sink].onText gets each whole
 * UTF-8 piece as it is written. Returns the whole answer, or null when stopped; throws when the model fails.
 */
JNIEXPORT jbyteArray JNICALL
Java_io_github_ajilis_skyr_llm_NativeLlm_generate(
        JNIEnv * env, jobject, jlong handle, jlong abort, jobjectArray parts, jbooleanArray special, jint max_tokens,
        jfloat temperature, jfloat top_p, jint top_k, jfloat min_p, jint repeat_last_n, jfloat repeat_penalty,
        jfloat presence_penalty, jobject sink) {
    Llm * llm = as_llm(handle);
    llm->abort.store(reinterpret_cast<Abort *>(abort));

    // the prompt, as tokens
    std::vector<llama_token> prompt;
    if (llama_vocab_get_add_bos(llm->vocab)) prompt.push_back(llama_vocab_bos(llm->vocab));
    const jsize n_parts = env->GetArrayLength(parts);
    jboolean * is_special = env->GetBooleanArrayElements(special, nullptr);
    for (jsize i = 0; i < n_parts; i++) {
        auto part = static_cast<jbyteArray>(env->GetObjectArrayElement(parts, i));
        std::vector<llama_token> t = tokenize(llm->vocab, bytes_of(env, part), is_special[i] == JNI_TRUE);
        prompt.insert(prompt.end(), t.begin(), t.end());
        env->DeleteLocalRef(part);
    }
    env->ReleaseBooleanArrayElements(special, is_special, JNI_ABORT);

    const size_t n_ctx = llama_n_ctx(llm->ctx);
    if (prompt.empty()) {
        llm->abort.store(nullptr);
        throw_java(env, "an empty prompt");
        return nullptr;
    }
    if (prompt.size() + 1 >= n_ctx) {
        llm->abort.store(nullptr);
        throw_java(env, "the prompt has " + std::to_string(prompt.size()) + " tokens, the context " + std::to_string(n_ctx));
        return nullptr;
    }

    // what the context already holds of it; the last token is always read again, for its logits
    size_t same = 0;
    while (same < llm->held.size() && same < prompt.size() && llm->held[same] == prompt[same]) same++;
    if (same == prompt.size()) same--;
    llama_memory_t memory = llama_get_memory(llm->ctx);
    // a sliding-window cache that let go of the tokens the reused part ends on can't be reused (llama-server's check)
    const int32_t n_swa = llama_model_n_swa(llm->model);
    const llama_pos oldest = llama_memory_seq_pos_min(memory, 0);
    if (same > 0 && n_swa > 0 && oldest > 0 && oldest > (llama_pos) same - n_swa) same = 0;
    // always, even when all of held is reused: a stopped read can leave tokens past it in the cache
    if (same == 0 || !llama_memory_seq_rm(memory, 0, (llama_pos) same, -1)) {
        // nothing to reuse, or a cache that can't drop its end: start again from nothing
        llama_memory_clear(memory, true);
        same = 0;
    }
    llm->held.resize(same);

    jclass sink_class = env->GetObjectClass(sink);
    jmethodID on_text = env->GetMethodID(sink_class, "onText", "([B)V");
    jmethodID on_read = env->GetMethodID(sink_class, "onRead", "(II)V");
    if (on_read == nullptr) env->ExceptionClear();
    env->DeleteLocalRef(sink_class);

    const int64_t t0 = ggml_time_us();
    int32_t code = read_in(llm, prompt, same, env, sink, on_read);
    if (code != 0) {
        llm->abort.store(nullptr);
        if (code == 2) return nullptr;
        // what a failed read left in the cache is unknown: forget it all
        llama_memory_clear(memory, true);
        llm->held.clear();
        throw_java(env, "the notes model failed reading the prompt (" + std::to_string(code) + ")");
        return nullptr;
    }
    const int64_t t1 = ggml_time_us();

    // sampling as the model's makers recommend (Sampling.kt); top-k first keeps the penalties off the whole vocabulary
    llama_sampler * chain = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (top_k > 0) llama_sampler_chain_add(chain, llama_sampler_init_top_k(top_k));
    llama_sampler_chain_add(chain, llama_sampler_init_penalties(llama_vocab_n_tokens(llm->vocab), repeat_last_n, repeat_penalty, 0.0f, presence_penalty));
    if (top_p < 1.0f) llama_sampler_chain_add(chain, llama_sampler_init_top_p(top_p, 1));
    if (min_p > 0.0f) llama_sampler_chain_add(chain, llama_sampler_init_min_p(min_p, 1));
    llama_sampler_chain_add(chain, llama_sampler_init_temp(temperature));
    llama_sampler_chain_add(chain, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    std::string answer, pending;
    int written = 0;
    bool stopped = false;
    llama_batch_ext * batch = llama_batch_ext_init(llm->ctx);
    while (written < max_tokens && llm->held.size() + 1 < n_ctx) {
        const llama_token token = llama_sampler_sample(chain, llm->ctx, -1);
        if (llama_vocab_is_eog(llm->vocab, token)) break;
        const std::string text = piece(llm->vocab, token);
        answer += text;
        pending += text;
        const size_t whole = complete_utf8(pending);
        if (whole > 0) {
            jbyteArray bytes = to_bytes(env, pending.substr(0, whole));
            env->CallVoidMethod(sink, on_text, bytes);
            env->DeleteLocalRef(bytes);
            pending.erase(0, whole);
            if (env->ExceptionCheck()) { stopped = true; break; }
        }
        written++;

        llama_batch_ext_clear(batch);
        const int32_t idx = llama_batch_ext_add_token(batch, 0, token);
        const llama_pos pos = (llama_pos) llm->held.size();
        llama_batch_ext_set_pos(batch, idx, &pos);
        llama_batch_ext_set_output_logits(batch, idx, true);
        code = llama_process(llm->ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
        if (code != 0) break;
        llm->held.push_back(token);
        if (should_abort(&llm->abort)) { stopped = true; break; }
    }
    llama_batch_ext_free(batch);
    llama_sampler_free(chain);
    llm->abort.store(nullptr);

    const int64_t t2 = ggml_time_us();
    char line[200];
    snprintf(line, sizeof(line), "read %zu of %zu tokens in %.1f s, wrote %d in %.1f s (%.1f/s)\n",
             prompt.size() - same, prompt.size(), (t1 - t0) / 1e6, written, (t2 - t1) / 1e6,
             written / std::max(1e-3, (t2 - t1) / 1e6));
    log_line(GGML_LOG_LEVEL_INFO, line);

    if (env->ExceptionCheck()) return nullptr;
    if (stopped || code == 2) return nullptr;
    if (code != 0) {
        llama_memory_clear(memory, true);
        llm->held.clear();
        throw_java(env, "the notes model failed writing (" + std::to_string(code) + ")");
        return nullptr;
    }
    if (!pending.empty()) {
        jbyteArray bytes = to_bytes(env, pending);
        env->CallVoidMethod(sink, on_text, bytes);
        env->DeleteLocalRef(bytes);
    }
    return to_bytes(env, answer);
}

/**
 * The embedding model, 0 when it can't be loaded. A text is read whole in one step (the model looks both ways), so
 * the step is as long as the context; the vector is the model's own pooling of the text (the mean for
 * EmbeddingGemma), or the mean for a model that names none.
 */
JNIEXPORT jlong JNICALL
Java_io_github_ajilis_skyr_llm_NativeLlm_loadEmbedder(JNIEnv * env, jobject, jstring path, jint context_size, jint threads) {
    const char * p = env->GetStringUTFChars(path, nullptr);
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    llama_model * model = llama_model_load_from_file(p, mp);
    env->ReleaseStringUTFChars(path, p);
    if (model == nullptr) return 0;

    auto * e = new Embedder();
    e->model = model;
    e->vocab = llama_model_get_vocab(model);

    llama_context_params cp = llama_context_default_params();
    const int32_t trained = llama_model_n_ctx_train(model);
    cp.n_ctx = (uint32_t) (trained > 0 ? std::min<int32_t>(context_size, trained) : context_size);
    cp.n_batch = cp.n_ctx;
    cp.n_ubatch = cp.n_ctx;
    cp.n_seq_max = 1;
    cp.n_threads = threads;
    cp.n_threads_batch = threads;
    cp.embeddings = true;
    cp.pooling_type = LLAMA_POOLING_TYPE_UNSPECIFIED;
    cp.abort_callback = should_abort;
    cp.abort_callback_data = &e->abort;
    e->ctx = llama_init_from_model(model, cp);
    if (e->ctx != nullptr && llama_pooling_type(e->ctx) == LLAMA_POOLING_TYPE_NONE) {
        // a model that doesn't say how to pool: one vector per text all the same
        llama_free(e->ctx);
        cp.pooling_type = LLAMA_POOLING_TYPE_MEAN;
        e->ctx = llama_init_from_model(model, cp);
    }
    if (e->ctx == nullptr) {
        llama_model_free(model);
        delete e;
        return 0;
    }
    e->dims = llama_model_n_embd_out(model);
    return reinterpret_cast<jlong>(e);
}

JNIEXPORT void JNICALL
Java_io_github_ajilis_skyr_llm_NativeLlm_freeEmbedder(JNIEnv *, jobject, jlong handle) {
    auto * e = reinterpret_cast<Embedder *>(handle);
    if (e == nullptr) return;
    llama_free(e->ctx);
    llama_model_free(e->model);
    delete e;
}

/** the length of each vector */
JNIEXPORT jint JNICALL
Java_io_github_ajilis_skyr_llm_NativeLlm_embedderDims(JNIEnv *, jobject, jlong handle) {
    return (jint) reinterpret_cast<Embedder *>(handle)->dims;
}

/**
 * The vectors of [texts] (UTF-8), one after the other: texts × dims floats, as the model gives them (search cuts and
 * normalizes them). A text longer than the context is cut to it. Null when stopped through [abort]; throws when the
 * model fails.
 */
JNIEXPORT jfloatArray JNICALL
Java_io_github_ajilis_skyr_llm_NativeLlm_embed(JNIEnv * env, jobject, jlong handle, jlong abort, jobjectArray texts) {
    auto * e = reinterpret_cast<Embedder *>(handle);
    e->abort.store(reinterpret_cast<Abort *>(abort));
    const jsize n = env->GetArrayLength(texts);
    const size_t room = llama_n_ubatch(e->ctx);
    std::vector<float> out((size_t) n * (size_t) e->dims, 0.0f);
    llama_batch_ext * batch = llama_batch_ext_init(e->ctx);
    std::string failure;
    bool stopped = false;
    for (jsize k = 0; k < n && failure.empty() && !stopped; k++) {
        auto text = static_cast<jbyteArray>(env->GetObjectArrayElement(texts, k));
        std::vector<llama_token> tokens = tokenize(e->vocab, bytes_of(env, text), false, true);
        env->DeleteLocalRef(text);
        if (tokens.empty()) continue;  // nothing to read: a vector of zeros, which matches nothing
        if (tokens.size() > room) {
            // cut to the context, keeping the end-of-text token the model was trained to see last
            const llama_token last = tokens.back();
            tokens.resize(room);
            if (llama_vocab_get_add_eos(e->vocab)) tokens.back() = last;
        }
        llama_memory_clear(llama_get_memory(e->ctx), true);
        llama_batch_ext_clear(batch);
        for (size_t i = 0; i < tokens.size(); i++) {
            const int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[i]);
            const llama_pos pos = (llama_pos) i;
            llama_batch_ext_set_pos(batch, idx, &pos);
            llama_batch_ext_set_output_embd(batch, idx, true);
        }
        const int32_t code = llama_process(e->ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
        if (code == 2 || should_abort(&e->abort)) { stopped = true; break; }
        if (code != 0) { failure = "the embedding model failed (" + std::to_string(code) + ")"; break; }
        const float * v = llama_get_embeddings_seq(e->ctx, 0);
        if (v == nullptr) { failure = "the embedding model gave no vector"; break; }
        std::copy(v, v + e->dims, out.begin() + (long) k * e->dims);
    }
    llama_batch_ext_free(batch);
    e->abort.store(nullptr);
    if (!failure.empty()) {
        throw_java(env, failure);
        return nullptr;
    }
    if (stopped) return nullptr;
    jfloatArray result = env->NewFloatArray((jsize) out.size());
    if (result != nullptr && !out.empty()) env->SetFloatArrayRegion(result, 0, (jsize) out.size(), out.data());
    return result;
}

}  // extern "C"
