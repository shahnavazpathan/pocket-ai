// JNI bridge between the app (Java) and llama.cpp. Several models can be loaded at once (one handle each).
#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <mutex>
#include <string>
#include <vector>
#include <cstring>
#include "llama.h"
#include "mtmd.h"
#include "mtmd-helper.h"

#define TAG "PocketAI-llama"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

struct Inst {
    std::mutex mu;
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    const llama_vocab *vocab = nullptr;
    std::vector<llama_token> cached;   // tokens currently in the KV cache
    std::atomic<bool> stop{false};
    mtmd_context *mctx = nullptr; // vision ("eyes") for models that have an mmproj file
};

static std::once_flag g_backend;

static bool abort_cb(void *p) { return ((Inst *)p)->stop.load(); }

static void log_cb(enum ggml_log_level level, const char *text, void *) {
    if (level >= GGML_LOG_LEVEL_WARN) __android_log_print(ANDROID_LOG_WARN, TAG, "%s", text);
}

// Java strings -> UTF-8 via String.getBytes("UTF-8") to keep emoji and non-Latin scripts intact.
static std::string to_utf8(JNIEnv *env, jstring s) {
    if (!s) return std::string();
    jclass cls = env->FindClass("java/lang/String");
    jmethodID mid = env->GetMethodID(cls, "getBytes", "(Ljava/lang/String;)[B");
    jstring enc = env->NewStringUTF("UTF-8");
    jbyteArray arr = (jbyteArray)env->CallObjectMethod(s, mid, enc);
    jsize n = env->GetArrayLength(arr);
    std::string out(n, '\0');
    env->GetByteArrayRegion(arr, 0, n, (jbyte *)&out[0]);
    env->DeleteLocalRef(arr); env->DeleteLocalRef(enc); env->DeleteLocalRef(cls);
    return out;
}

static jbyteArray to_bytes(JNIEnv *env, const std::string &s) {
    jbyteArray a = env->NewByteArray((jsize)s.size());
    env->SetByteArrayRegion(a, 0, (jsize)s.size(), (const jbyte *)s.data());
    return a;
}

// Length of the longest prefix of s that is complete UTF-8.
static size_t utf8_complete(const std::string &s) {
    size_t n = s.size();
    if (n == 0) return 0;
    size_t i = n;
    int back = 0;
    while (i > 0 && back < 4) {
        unsigned char c = (unsigned char)s[i - 1];
        if ((c & 0xC0) != 0x80) {
            int need = (c < 0x80) ? 1 : ((c >> 5) == 0x6) ? 2 : ((c >> 4) == 0xE) ? 3 : ((c >> 3) == 0x1E) ? 4 : 1;
            return (back + 1 >= need) ? n : i - 1;
        }
        i--; back++;
    }
    return n;
}

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_pocketai_assistant_Llama_nativeLoad(JNIEnv *env, jclass, jstring jpath, jint nCtx, jint nThreads) {
    std::call_once(g_backend, [] { llama_log_set(log_cb, nullptr); llama_backend_init(); });
    std::string path = to_utf8(env, jpath);
    Inst *in = new Inst();
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    in->model = llama_model_load_from_file(path.c_str(), mp);
    if (!in->model) { LOGE("load failed: %s", path.c_str()); delete in; return 0; }
    in->vocab = llama_model_get_vocab(in->model);
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = nCtx;
    cp.n_batch = 512;
    cp.n_ubatch = 512;
    cp.n_threads = nThreads;
    cp.n_threads_batch = nThreads;
    cp.abort_callback = abort_cb;
    cp.abort_callback_data = in;
    cp.no_perf = true;
    in->ctx = llama_init_from_model(in->model, cp);
    if (!in->ctx) { LOGE("context failed"); llama_model_free(in->model); delete in; return 0; }
    LOGI("loaded %s ctx=%d threads=%d", path.c_str(), nCtx, nThreads);
    return (jlong)in;
}

JNIEXPORT void JNICALL
Java_com_pocketai_assistant_Llama_nativeUnload(JNIEnv *, jclass, jlong h) {
    Inst *in = (Inst *)h;
    if (!in) return;
    in->stop = true;
    {
        std::lock_guard<std::mutex> lk(in->mu);
        if (in->mctx) mtmd_free(in->mctx);
        if (in->ctx) llama_free(in->ctx);
        if (in->model) llama_model_free(in->model);
        in->ctx = nullptr; in->model = nullptr;
    }
    delete in;
}

JNIEXPORT void JNICALL
Java_com_pocketai_assistant_Llama_nativeStop(JNIEnv *, jclass, jlong h) { if (h) ((Inst *)h)->stop = true; }

// roles/contents -> prompt text using the model's own chat template (ChatML fallback).
JNIEXPORT jbyteArray JNICALL
Java_com_pocketai_assistant_Llama_nativeFormat(JNIEnv *env, jclass, jlong h, jobjectArray roles, jobjectArray contents) {
    Inst *in = (Inst *)h;
    jsize n = env->GetArrayLength(roles);
    std::vector<std::string> r(n), c(n);
    std::vector<llama_chat_message> msgs(n);
    size_t total = 0;
    for (jsize i = 0; i < n; i++) {
        r[i] = to_utf8(env, (jstring)env->GetObjectArrayElement(roles, i));
        c[i] = to_utf8(env, (jstring)env->GetObjectArrayElement(contents, i));
        total += c[i].size() + 64;
    }
    for (jsize i = 0; i < n; i++) msgs[i] = {r[i].c_str(), c[i].c_str()};
    const char *tmpl = (in && in->model) ? llama_model_chat_template(in->model, nullptr) : nullptr;
    std::vector<char> buf(total * 2 + 1024);
    int len = llama_chat_apply_template(tmpl, msgs.data(), n, true, buf.data(), (int)buf.size());
    if (len > (int)buf.size()) {
        buf.resize(len + 16);
        len = llama_chat_apply_template(tmpl, msgs.data(), n, true, buf.data(), (int)buf.size());
    }
    std::string out;
    if (len < 0) {
        for (jsize i = 0; i < n; i++) out += "<|im_start|>" + r[i] + "\n" + c[i] + "<|im_end|>\n";
        out += "<|im_start|>assistant\n";
    } else out.assign(buf.data(), len);
    return to_bytes(env, out);
}

// Generates a reply. cb.onToken(byte[]) returns false to stop. Returns 0 ok, <0 error.
JNIEXPORT jint JNICALL
Java_com_pocketai_assistant_Llama_nativeGenerate(JNIEnv *env, jclass, jlong h, jstring jprompt, jint maxTokens,
                                                 jfloat temp, jfloat topP, jobject cb) {
    Inst *in = (Inst *)h;
    if (!in) return -1;
    std::lock_guard<std::mutex> lk(in->mu);
    if (!in->ctx) return -1;
    in->stop = false;
    jclass cbc = env->GetObjectClass(cb);
    jmethodID onTok = env->GetMethodID(cbc, "onToken", "([B)Z");

    std::string prompt = to_utf8(env, jprompt);
    int n = -llama_tokenize(in->vocab, prompt.c_str(), (int)prompt.size(), nullptr, 0, true, true);
    std::vector<llama_token> toks(n);
    if (llama_tokenize(in->vocab, prompt.c_str(), (int)prompt.size(), toks.data(), n, true, true) < 0) return -2;

    const int n_ctx = (int)llama_n_ctx(in->ctx);
    if ((int)toks.size() + maxTokens + 16 >= n_ctx) { // keep the start (system prompt) and the newest part
        int keep = std::min((int)toks.size(), 64);
        int tail = n_ctx - keep - maxTokens - 16;
        if (tail < 64) tail = n_ctx / 2;
        std::vector<llama_token> t2(toks.begin(), toks.begin() + keep);
        t2.insert(t2.end(), toks.end() - std::min(tail, (int)toks.size() - keep), toks.end());
        toks.swap(t2);
    }

    size_t common = 0;
    while (common < in->cached.size() && common < toks.size() && in->cached[common] == toks[common]) common++;
    if (common == toks.size() && common > 0) common--;
    llama_memory_t mem = llama_get_memory(in->ctx);
    if (!llama_memory_seq_rm(mem, 0, (llama_pos)common, -1)) { llama_memory_clear(mem, true); common = 0; }
    in->cached.resize(common);

    llama_batch_ext *batch = llama_batch_ext_init(in->ctx);
    const int nb = (int)llama_n_batch(in->ctx);
    size_t pos = common;
    int rc = 0;
    while (pos < toks.size()) {
        int cnt = std::min((int)(toks.size() - pos), nb);
        llama_batch_ext_clear(batch);
        for (int i = 0; i < cnt; i++) {
            int idx = llama_batch_ext_add_token(batch, 0, toks[pos + i]);
            llama_pos p = (llama_pos)(pos + i);
            llama_batch_ext_set_pos(batch, idx, &p);
        }
        llama_batch_ext_set_output_logits(batch, cnt - 1, pos + cnt == toks.size());
        rc = llama_process(in->ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
        if (rc != 0) break;
        in->cached.insert(in->cached.end(), toks.begin() + pos, toks.begin() + pos + cnt);
        pos += cnt;
    }
    if (rc != 0 || in->stop) {
        llama_batch_ext_free(batch);
        llama_memory_clear(mem, true); in->cached.clear();
        bool stopped = in->stop;
        in->stop = false;
        return stopped ? 0 : -3;
    }

    llama_sampler *smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(smpl, llama_sampler_init_penalties(llama_vocab_n_tokens(in->vocab), 64, 1.1f, 0.0f, 0.0f));
    if (temp <= 0.01f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(smpl, llama_sampler_init_top_p(topP, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_min_p(0.05f, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(temp));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    std::string pending;
    for (int i = 0; i < maxTokens && !in->stop; i++) {
        llama_token t = llama_sampler_sample(smpl, in->ctx, -1);
        if (llama_vocab_is_eog(in->vocab, t)) break;
        char buf[256];
        int k = llama_token_to_piece(in->vocab, t, buf, sizeof(buf), 0, false);
        if (k > 0) pending.append(buf, k);
        size_t ok = utf8_complete(pending);
        if (ok > 0) {
            jbyteArray arr = to_bytes(env, pending.substr(0, ok));
            jboolean cont = env->CallBooleanMethod(cb, onTok, arr);
            env->DeleteLocalRef(arr);
            pending.erase(0, ok);
            if (!cont) break;
        }
        if ((int)in->cached.size() + 1 >= n_ctx) break;
        llama_batch_ext_clear(batch);
        int idx = llama_batch_ext_add_token(batch, 0, t);
        llama_pos p = (llama_pos)in->cached.size();
        llama_batch_ext_set_pos(batch, idx, &p);
        llama_batch_ext_set_output_logits(batch, idx, true);
        if (llama_process(in->ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) { rc = -4; break; }
        in->cached.push_back(t);
    }
    if (in->stop) { llama_memory_clear(mem, true); in->cached.clear(); }
    llama_sampler_free(smpl);
    llama_batch_ext_free(batch);
    in->stop = false;
    return rc;
}


// Loads the vision projector (mmproj) for this model. Returns true on success.
JNIEXPORT jboolean JNICALL
Java_com_pocketai_assistant_Llama_nativeLoadVision(JNIEnv *env, jclass, jlong h, jstring jpath, jint threads) {
    Inst *in = (Inst *)h;
    if (!in || !in->model) return JNI_FALSE;
    std::lock_guard<std::mutex> lk(in->mu);
    if (in->mctx) return JNI_TRUE;
    std::string path = to_utf8(env, jpath);
    mtmd_context_params p = mtmd_context_params_default();
    p.use_gpu = false;
    p.n_threads = threads;
    p.print_timings = false;
    p.warmup = false;
    in->mctx = mtmd_init_from_file(path.c_str(), in->model, p);
    LOGI("vision %s -> %p", path.c_str(), in->mctx);
    return in->mctx ? JNI_TRUE : JNI_FALSE;
}

// Like nativeGenerate, but the prompt contains one image marker (<__media__>) filled with the given image file bytes.
JNIEXPORT jint JNICALL
Java_com_pocketai_assistant_Llama_nativeGenerateImage(JNIEnv *env, jclass, jlong h, jstring jprompt, jbyteArray jimg,
                                                      jint maxTokens, jfloat temp, jfloat topP, jobject cb) {
    Inst *in = (Inst *)h;
    if (!in || !in->ctx || !in->mctx) return -1;
    std::lock_guard<std::mutex> lk(in->mu);
    in->stop = false;
    jclass cbc = env->GetObjectClass(cb);
    jmethodID onTok = env->GetMethodID(cbc, "onToken", "([B)Z");
    std::string prompt = to_utf8(env, jprompt);
    jsize n = env->GetArrayLength(jimg);
    std::vector<unsigned char> img(n);
    env->GetByteArrayRegion(jimg, 0, n, (jbyte *)img.data());

    llama_memory_t mem = llama_get_memory(in->ctx);
    llama_memory_clear(mem, true);
    in->cached.clear(); // the cache now holds an image: text prompts must start fresh

    mtmd_helper_bitmap_wrapper bw = mtmd_helper_bitmap_init_from_buf(in->mctx, img.data(), img.size(), false, mtmd_helper_init_opt_default());
    if (!bw.bitmap) { LOGE("image decode failed"); return -5; }
    mtmd_input_chunks *chunks = mtmd_input_chunks_init();
    mtmd_input_text txt{prompt.c_str(), prompt.size(), true, true};
    const mtmd_bitmap *bmps[1] = {bw.bitmap};
    int rc = mtmd_tokenize(in->mctx, chunks, &txt, bmps, 1);
    llama_pos n_past = 0;
    if (rc == 0) rc = mtmd_helper_eval_chunks(in->mctx, in->ctx, chunks, 0, 0, (int32_t)llama_n_batch(in->ctx), true, &n_past);
    mtmd_input_chunks_free(chunks);
    mtmd_bitmap_free(bw.bitmap);
    if (rc != 0 || in->stop) { llama_memory_clear(mem, true); in->stop = false; LOGE("image eval rc=%d", rc); return rc != 0 ? -6 : 0; }

    llama_sampler *smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(smpl, llama_sampler_init_penalties(llama_vocab_n_tokens(in->vocab), 64, 1.1f, 0.0f, 0.0f));
    if (temp <= 0.01f) llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    else {
        llama_sampler_chain_add(smpl, llama_sampler_init_top_p(topP, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_min_p(0.05f, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(temp));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }
    llama_batch_ext *batch = llama_batch_ext_init(in->ctx);
    const int n_ctx = (int)llama_n_ctx(in->ctx);
    std::string pending;
    rc = 0;
    for (int i = 0; i < maxTokens && !in->stop; i++) {
        llama_token t = llama_sampler_sample(smpl, in->ctx, -1);
        if (llama_vocab_is_eog(in->vocab, t)) break;
        char buf[256];
        int k = llama_token_to_piece(in->vocab, t, buf, sizeof(buf), 0, false);
        if (k > 0) pending.append(buf, k);
        size_t ok = utf8_complete(pending);
        if (ok > 0) {
            jbyteArray arr = to_bytes(env, pending.substr(0, ok));
            jboolean cont = env->CallBooleanMethod(cb, onTok, arr);
            env->DeleteLocalRef(arr);
            pending.erase(0, ok);
            if (!cont) break;
        }
        if (n_past + 1 >= n_ctx) break;
        llama_batch_ext_clear(batch);
        int idx = llama_batch_ext_add_token(batch, 0, t);
        llama_pos p = n_past;
        llama_batch_ext_set_pos(batch, idx, &p);
        llama_batch_ext_set_output_logits(batch, idx, true);
        if (llama_process(in->ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) { rc = -4; break; }
        n_past++;
    }
    llama_sampler_free(smpl);
    llama_batch_ext_free(batch);
    llama_memory_clear(mem, true);
    in->cached.clear();
    in->stop = false;
    return rc;
}

} // extern "C"
