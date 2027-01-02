#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <dlfcn.h>
#include <mutex>
#include <sstream>
#include <string>
#include <vector>

#include "llama.h"

#define LOG_TAG "LoomisLlama"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

std::mutex g_mutex;
llama_model * g_model = nullptr;
llama_context * g_ctx = nullptr;
bool g_backend_ready = false;
std::atomic<bool> g_cancel{false};
std::string g_loaded_path;
int32_t g_n_ctx = 0;

bool probe_lib(const char * path) {
    void * h = dlopen(path, RTLD_LAZY | RTLD_LOCAL);
    if (h != nullptr) {
        dlclose(h);
        return true;
    }
    return false;
}

void ensure_backend() {
    if (!g_backend_ready) {
        llama_backend_init();
        g_backend_ready = true;
    }
}

void free_locked() {
    if (g_ctx != nullptr) {
        llama_free(g_ctx);
        g_ctx = nullptr;
    }
    if (g_model != nullptr) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    g_loaded_path.clear();
    g_n_ctx = 0;
}

std::string build_prompt(const llama_model * model, const std::string & sys, const std::string & user) {
    const char * tmpl = llama_model_chat_template(model, nullptr);
    llama_chat_message msgs[2];
    size_t n_msg = 0;
    if (!sys.empty()) {
        msgs[n_msg].role = "system";
        msgs[n_msg].content = sys.c_str();
        n_msg++;
    }
    msgs[n_msg].role = "user";
    msgs[n_msg].content = user.c_str();
    n_msg++;

    if (tmpl != nullptr) {
        int32_t need = llama_chat_apply_template(tmpl, msgs, n_msg, true, nullptr, 0);
        if (need > 0 && need < 65536) {
            std::string buf(static_cast<size_t>(need) + 1, '\0');
            int32_t written = llama_chat_apply_template(tmpl, msgs, n_msg, true, &buf[0], need + 1);
            if (written > 0) {
                buf.resize(static_cast<size_t>(written));
                return buf;
            }
        }
    }

    // Standard Qwen3 / ChatML fallback format.
    std::string out;
    if (!sys.empty()) {
        out += "<|im_start|>system\n";
        out += sys;
        out += "<|im_end|>\n";
    }
    out += "<|im_start|>user\n";
    out += user;
    out += "<|im_end|>\n<|im_start|>assistant\n";
    return out;
}

std::string jstring_to_std(JNIEnv * env, jstring s) {
    if (s == nullptr) return "";
    const char * chars = env->GetStringUTFChars(s, nullptr);
    if (chars == nullptr) return "";
    std::string out(chars);
    env->ReleaseStringUTFChars(s, chars);
    return out;
}

// Length of the longest complete UTF-8 prefix so NewStringUTF never receives a split multi-byte sequence.
size_t utf8_complete_len(const std::string & s) {
    size_t n = s.size();
    if (n == 0) return 0;
    size_t i = n;
    while (i > 0 && (static_cast<unsigned char>(s[i - 1]) & 0xC0) == 0x80) {
        --i;
    }
    if (i == 0) return 0;
    unsigned char lead = static_cast<unsigned char>(s[i - 1]);
    size_t expected = 1;
    if ((lead & 0xE0) == 0xC0) expected = 2;
    else if ((lead & 0xF0) == 0xE0) expected = 3;
    else if ((lead & 0xF8) == 0xF0) expected = 4;
    else if ((lead & 0x80) != 0) return i - 1;
    return (n - (i - 1) >= expected) ? n : (i - 1);
}

static void append_surrogate_cesu8(std::string & out, uint32_t u16) {
    out.push_back(static_cast<char>(0xE0 | (u16 >> 12)));
    out.push_back(static_cast<char>(0x80 | ((u16 >> 6) & 0x3F)));
    out.push_back(static_cast<char>(0x80 | (u16 & 0x3F)));
}

// Encodes valid Unicode into ART Modified UTF-8 (CESU-8) and drops invalid/NUL bytes so NewStringUTF never aborts.
std::string sanitize_utf8(const std::string & in) {
    std::string out;
    out.reserve(in.size());
    size_t i = 0;
    while (i < in.size()) {
        unsigned char c = static_cast<unsigned char>(in[i]);
        if (c == 0x00) {
            ++i;
        } else if (c < 0x80) {
            out.push_back(static_cast<char>(c));
            ++i;
        } else if (c >= 0xC2 && c <= 0xDF && i + 1 < in.size() &&
                   (static_cast<unsigned char>(in[i + 1]) & 0xC0) == 0x80) {
            out.append(in, i, 2);
            i += 2;
        } else if (c >= 0xE0 && c <= 0xEF && i + 2 < in.size() &&
                   (static_cast<unsigned char>(in[i + 1]) & 0xC0) == 0x80 &&
                   (static_cast<unsigned char>(in[i + 2]) & 0xC0) == 0x80) {
            uint32_t cp = ((c & 0x0F) << 12) |
                          ((static_cast<unsigned char>(in[i + 1]) & 0x3F) << 6) |
                          (static_cast<unsigned char>(in[i + 2]) & 0x3F);
            if (cp >= 0x800 && !(cp >= 0xD800 && cp <= 0xDFFF)) {
                out.append(in, i, 3);
            }
            i += 3;
        } else if (c >= 0xF0 && c <= 0xF4 && i + 3 < in.size() &&
                   (static_cast<unsigned char>(in[i + 1]) & 0xC0) == 0x80 &&
                   (static_cast<unsigned char>(in[i + 2]) & 0xC0) == 0x80 &&
                   (static_cast<unsigned char>(in[i + 3]) & 0xC0) == 0x80) {
            uint32_t cp = ((c & 0x07) << 18) |
                          ((static_cast<unsigned char>(in[i + 1]) & 0x3F) << 12) |
                          ((static_cast<unsigned char>(in[i + 2]) & 0x3F) << 6) |
                          (static_cast<unsigned char>(in[i + 3]) & 0x3F);
            if (cp >= 0x10000 && cp <= 0x10FFFF) {
                uint32_t u = cp - 0x10000;
                append_surrogate_cesu8(out, 0xD800 | (u >> 10));
                append_surrogate_cesu8(out, 0xDC00 | (u & 0x3FF));
            }
            i += 4;
        } else {
            ++i;
        }
    }
    return out;
}

std::atomic<bool> g_loaded{false};
std::atomic<uint64_t> g_cancel_gen{0};

} // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_loomis_stream_ai_LocalLlamaBridge_nativeBackendInfo(JNIEnv * env, jclass /*clazz*/) {
    bool gpu_offload = false;
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        ensure_backend();
        gpu_offload = llama_supports_gpu_offload();
    }
    bool has_vulkan = probe_lib("libvulkan.so") || probe_lib("/system/lib64/libvulkan.so");
    bool has_opencl = probe_lib("/vendor/lib64/libOpenCL.so") || probe_lib("libOpenCL.so");
    bool has_qnn_htp = probe_lib("/vendor/lib64/libQnnHtp.so") || probe_lib("/vendor/lib64/libcdsprpc.so");
    std::ostringstream oss;
    oss << "llama=v1.3.0"
        << ";gpu_offload=" << (gpu_offload ? "1" : "0")
        << ";vulkan=" << (has_vulkan ? "1" : "0")
        << ";opencl=" << (has_opencl ? "1" : "0")
        << ";qnn_htp=" << (has_qnn_htp ? "1" : "0")
        << ";loaded=" << (g_loaded.load(std::memory_order_acquire) ? "1" : "0");
    return env->NewStringUTF(oss.str().c_str());
}

JNIEXPORT jboolean JNICALL
Java_com_loomis_stream_ai_LocalLlamaBridge_nativeLoadModel(
    JNIEnv * env,
    jclass /*clazz*/,
    jstring jpath,
    jint n_ctx,
    jint n_threads,
    jint n_gpu_layers,
    jboolean use_mmap
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    ensure_backend();
    g_cancel.store(false);

    std::string path = jstring_to_std(env, jpath);
    if (path.empty()) {
        LOGE("Model path is empty");
        return JNI_FALSE;
    }

    g_loaded.store(false, std::memory_order_release);
    free_locked();

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = llama_supports_gpu_offload() ? n_gpu_layers : 0;
    mparams.load_mode = use_mmap ? LLAMA_LOAD_MODE_MMAP : LLAMA_LOAD_MODE_NONE;

    LOGI("Loading GGUF model: %s (gpu_layers=%d, mmap=%d)", path.c_str(), mparams.n_gpu_layers, (int)use_mmap);
    g_model = llama_model_load_from_file(path.c_str(), mparams);
    if (g_model == nullptr) {
        LOGE("Failed to load GGUF model: %s", path.c_str());
        return JNI_FALSE;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(n_ctx > 256 ? n_ctx : 1024);
    cparams.n_batch = static_cast<uint32_t>(cparams.n_ctx < 512 ? cparams.n_ctx : 512);
    cparams.n_ubatch = 256;
    cparams.n_threads = n_threads > 0 ? n_threads : 4;
    cparams.n_threads_batch = n_threads > 0 ? n_threads : 4;

    g_ctx = llama_init_from_model(g_model, cparams);
    if (g_ctx == nullptr) {
        LOGE("Failed to create llama context");
        llama_model_free(g_model);
        g_model = nullptr;
        return JNI_FALSE;
    }

    g_loaded_path = path;
    g_n_ctx = static_cast<int32_t>(llama_n_ctx(g_ctx));
    g_loaded.store(true, std::memory_order_release);
    LOGI("Model loaded cleanly (ctx=%d, threads=%d)", g_n_ctx, cparams.n_threads);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_loomis_stream_ai_LocalLlamaBridge_nativeUnloadModel(JNIEnv * /*env*/, jclass /*clazz*/) {
    g_cancel.store(true);
    g_cancel_gen.fetch_add(1, std::memory_order_release);
    std::lock_guard<std::mutex> lock(g_mutex);
    g_loaded.store(false, std::memory_order_release);
    free_locked();
    LOGI("Model unloaded");
}

JNIEXPORT jboolean JNICALL
Java_com_loomis_stream_ai_LocalLlamaBridge_nativeIsLoaded(JNIEnv * /*env*/, jclass /*clazz*/) {
    return g_loaded.load(std::memory_order_acquire) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_loomis_stream_ai_LocalLlamaBridge_nativeModelInfo(JNIEnv * env, jclass /*clazz*/) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_model == nullptr || g_ctx == nullptr) {
        return env->NewStringUTF("");
    }
    char desc[256];
    std::memset(desc, 0, sizeof(desc));
    llama_model_desc(g_model, desc, sizeof(desc));
    uint64_t params = llama_model_n_params(g_model);
    uint64_t bytes = llama_model_size(g_model);
    std::ostringstream oss;
    oss << desc << " | " << (params / 1000000ULL) << "M params | "
        << (bytes / (1024ULL * 1024ULL)) << " MB | ctx " << g_n_ctx;
    return env->NewStringUTF(oss.str().c_str());
}

JNIEXPORT void JNICALL
Java_com_loomis_stream_ai_LocalLlamaBridge_nativeCancel(JNIEnv * /*env*/, jclass /*clazz*/) {
    g_cancel.store(true);
    g_cancel_gen.fetch_add(1, std::memory_order_release);
}

JNIEXPORT jstring JNICALL
Java_com_loomis_stream_ai_LocalLlamaBridge_nativeGenerate(
    JNIEnv * env,
    jclass /*clazz*/,
    jstring jsystem,
    jstring juser,
    jint max_tokens,
    jfloat temperature,
    jfloat top_p,
    jint top_k,
    jobject callback
) {
    const uint64_t my_cancel_gen = g_cancel_gen.load(std::memory_order_acquire);
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_model == nullptr || g_ctx == nullptr) {
        return env->NewStringUTF("ERROR: No local GGUF model loaded");
    }
    if (g_cancel_gen.load(std::memory_order_acquire) != my_cancel_gen) {
        return env->NewStringUTF("");
    }
    g_cancel.store(false);
    std::string sys = jstring_to_std(env, jsystem);
    std::string user = jstring_to_std(env, juser);
    std::string prompt = build_prompt(g_model, sys, user);

    const llama_vocab * vocab = llama_model_get_vocab(g_model);
    int32_t max_prompt = static_cast<int32_t>(prompt.size()) + 16;
    std::vector<llama_token> tokens(static_cast<size_t>(max_prompt));
    int32_t n_prompt = llama_tokenize(
        vocab,
        prompt.c_str(),
        static_cast<int32_t>(prompt.size()),
        tokens.data(),
        max_prompt,
        true,
        true
    );
    if (n_prompt <= 0) {
        return env->NewStringUTF("ERROR: Failed to tokenize prompt");
    }
    tokens.resize(static_cast<size_t>(n_prompt));

    int32_t ctx_limit = static_cast<int32_t>(llama_n_ctx(g_ctx));
    if (n_prompt >= ctx_limit - 16) {
        int32_t keep = ctx_limit - 128;
        if (keep < 16) keep = 16;
        if (static_cast<int32_t>(tokens.size()) > keep) {
            tokens.erase(tokens.begin(), tokens.end() - keep);
            n_prompt = static_cast<int32_t>(tokens.size());
        }
    }

    llama_memory_clear(llama_get_memory(g_ctx), false);

    llama_batch_ext * batch = llama_batch_ext_init(g_ctx);
    if (batch == nullptr) {
        return env->NewStringUTF("ERROR: Could not allocate batch");
    }

    // Feed prompt in chunks so batch capacity is never exceeded.
    const int32_t chunk = 256;
    for (int32_t off = 0; off < n_prompt; off += chunk) {
        if (g_cancel.load() || g_cancel_gen.load(std::memory_order_acquire) != my_cancel_gen) {
            llama_batch_ext_free(batch);
            return env->NewStringUTF("");
        }
        llama_batch_ext_clear(batch);
        int32_t end = (off + chunk < n_prompt) ? (off + chunk) : n_prompt;
        int32_t last_idx = 0;
        for (int32_t i = off; i < end; ++i) {
            int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[static_cast<size_t>(i)]);
            if (idx < 0) {
                llama_batch_ext_free(batch);
                return env->NewStringUTF("ERROR: Batch overflow while encoding prompt");
            }
            llama_pos pos = static_cast<llama_pos>(i);
            llama_batch_ext_set_pos(batch, idx, &pos);
            last_idx = idx;
        }
        if (end == n_prompt) {
            llama_batch_ext_set_output_logits(batch, last_idx, true);
        }
        int32_t rc = llama_process(g_ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
        if (rc != 0) {
            llama_batch_ext_free(batch);
            return env->NewStringUTF("ERROR: llama_process failed on prompt");
        }
    }

    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler * smpl = llama_sampler_chain_init(sparams);
    if (temperature <= 0.01f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(smpl, llama_sampler_init_top_k(top_k > 0 ? top_k : 40));
        llama_sampler_chain_add(smpl, llama_sampler_init_top_p(top_p > 0.05f ? top_p : 0.9f, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(1337));
    }

    jmethodID on_token = nullptr;
    if (callback != nullptr) {
        jclass cb_cls = env->GetObjectClass(callback);
        if (cb_cls != nullptr) {
            on_token = env->GetMethodID(cb_cls, "onToken", "(Ljava/lang/String;)V");
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                on_token = nullptr;
            }
            env->DeleteLocalRef(cb_cls);
        }
    }

    std::string result;
    std::string pending_utf8;
    int32_t limit = max_tokens > 0 ? max_tokens : 256;
    if (n_prompt + limit >= ctx_limit) {
        limit = ctx_limit - n_prompt - 4;
    }
    if (limit < 1) limit = 1;

    char piece[256];
    for (int32_t step = 0; step < limit; ++step) {
        if (g_cancel.load() || g_cancel_gen.load(std::memory_order_acquire) != my_cancel_gen) break;
        llama_token tok = llama_sampler_sample(smpl, g_ctx, -1);
        if (tok < 0 || llama_vocab_is_eog(vocab, tok)) break;
        llama_sampler_accept(smpl, tok);

        int32_t n = llama_token_to_piece(vocab, tok, piece, static_cast<int32_t>(sizeof(piece)) - 1, 0, false);
        if (n > 0) {
            pending_utf8.append(piece, static_cast<size_t>(n));
            size_t emit_len = utf8_complete_len(pending_utf8);
            if (emit_len > 0) {
                std::string chunk_str = sanitize_utf8(pending_utf8.substr(0, emit_len));
                pending_utf8.erase(0, emit_len);
                if (!chunk_str.empty()) {
                    result += chunk_str;
                    if (on_token != nullptr && callback != nullptr) {
                        jstring jpiece = env->NewStringUTF(chunk_str.c_str());
                        if (jpiece != nullptr) {
                            env->CallVoidMethod(callback, on_token, jpiece);
                            env->DeleteLocalRef(jpiece);
                            if (env->ExceptionCheck()) {
                                env->ExceptionClear();
                                break;
                            }
                        }
                    }
                }
            }
        }

        if (step + 1 < limit) {
            llama_batch_ext_clear(batch);
            int32_t idx = llama_batch_ext_add_token(batch, 0, tok);
            if (idx < 0) break;
            llama_pos pos = static_cast<llama_pos>(n_prompt + step);
            llama_batch_ext_set_pos(batch, idx, &pos);
            llama_batch_ext_set_output_logits(batch, idx, true);
            if (llama_process(g_ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
                LOGW("llama_process stopped at step %d", step);
                break;
            }
        }
    }

    llama_sampler_free(smpl);
    llama_batch_ext_free(batch);
    return env->NewStringUTF(sanitize_utf8(result).c_str());
}

} // extern "C"
