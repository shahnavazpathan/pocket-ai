// JNI bridge for whisper.cpp: offline speech-to-text for English, Gujarati and Hindi.
#include <jni.h>
#include <android/log.h>
#include <string>
#include <vector>
#include <cstring>
#include <cmath>
#include "whisper.h"

#define TAG "PocketAI-whisper"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)

static std::string jstr(JNIEnv *env, jstring s) {
    if (!s) return "";
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string r(c);
    env->ReleaseStringUTFChars(s, c);
    return r;
}

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_pocketai_assistant_Whisper_nativeInit(JNIEnv *env, jclass, jstring path) {
    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    std::string p = jstr(env, path);
    whisper_context *ctx = whisper_init_from_file_with_params(p.c_str(), cp);
    LOGI("init %s -> %p", p.c_str(), ctx);
    return (jlong)ctx;
}

JNIEXPORT void JNICALL
Java_com_pocketai_assistant_Whisper_nativeFree(JNIEnv *, jclass, jlong h) {
    if (h) whisper_free((whisper_context *)h);
}

// langs: "en,gu,hi"; weights: priority of each language. Returns UTF-8 bytes "lang\ttext".
JNIEXPORT jbyteArray JNICALL
Java_com_pocketai_assistant_Whisper_nativeTranscribe(JNIEnv *env, jclass, jlong h, jfloatArray jpcm, jint threads,
                                                     jstring jlangs, jfloatArray jweights, jboolean translate) {
    whisper_context *ctx = (whisper_context *)h;
    if (!ctx) return nullptr;
    jsize n = env->GetArrayLength(jpcm);
    std::vector<float> pcm(n);
    env->GetFloatArrayRegion(jpcm, 0, n, pcm.data());
    std::string langs = jstr(env, jlangs);
    std::vector<float> weights(env->GetArrayLength(jweights));
    env->GetFloatArrayRegion(jweights, 0, (jsize)weights.size(), weights.data());

    int ctxlen = (int)std::ceil((double)n / 16000.0 * 50.0) + 64; // only encode the audio that was spoken
    auto run = [&](const char *language, bool tr, std::string &out) -> bool {
        whisper_full_params wp = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
        wp.n_threads = threads;
        wp.language = language;
        wp.detect_language = false;
        wp.translate = tr;
        wp.no_context = true;
        wp.single_segment = true;
        wp.no_timestamps = true;
        wp.print_special = false; wp.print_progress = false; wp.print_realtime = false; wp.print_timestamps = false;
        wp.suppress_blank = true;
        if (std::string(language) == "en") wp.initial_prompt = "Hey Nova, play a song on Metrolist.";
        if (ctxlen < 1500) wp.audio_ctx = ctxlen;
        out.clear();
        if (whisper_full(ctx, wp, pcm.data(), n) != 0) return false;
        int ns = whisper_full_n_segments(ctx);
        for (int i = 0; i < ns; i++) out += whisper_full_get_segment_text(ctx, i);
        return true;
    };

    // 1. English pass (fast). It also leaves the short audio window set, so the language check below is fast too.
    std::string text_en, out;
    run("en", false, text_en);

    // 2. which of the allowed languages is it? (weights = the user's priority)
    std::string lang = "en";
    std::vector<float> probs(whisper_lang_max_id() + 1, 0.f);
    if (whisper_lang_auto_detect(ctx, 0, threads, probs.data()) >= 0) {
        float best = -1; size_t start = 0; int k = 0;
        std::string all = langs + ",";
        for (size_t i = 0; i < all.size(); i++) {
            if (all[i] != ',') continue;
            std::string l = all.substr(start, i - start); start = i + 1;
            int id = whisper_lang_id(l.c_str());
            float w = k < (int)weights.size() ? weights[k] : 1.f; k++;
            float p = id >= 0 ? probs[id] : 0.f;
            if (l == "hi") { int ur = whisper_lang_id("ur"); if (ur >= 0) p += probs[ur]; } // spoken Hindi and Urdu sound the same
            if (p * w > best) { best = p * w; lang = l; }
            LOGI("lang %s p=%.3f", l.c_str(), p);
        }
    }

    // 3. Gujarati / Hindi: transcribe again in that language, translated to English
    if (lang == "en") out = text_en;
    else if (!run(lang.c_str(), translate, out)) out = text_en;
    std::string res = lang + "\t" + out;
    jbyteArray a = env->NewByteArray((jsize)res.size());
    env->SetByteArrayRegion(a, 0, (jsize)res.size(), (const jbyte *)res.data());
    return a;
}

} // extern "C"
