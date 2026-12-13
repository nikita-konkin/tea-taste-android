#include <jni.h>

#include "chat.h"
#include "llama.h"

#include <algorithm>
#include <cmath>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

namespace {
constexpr int batch_size = 256;
struct Runtime {
    std::unique_ptr<llama_model, decltype(&llama_model_free)> model{nullptr, llama_model_free};
    std::unique_ptr<llama_context, decltype(&llama_free)> ctx{nullptr, llama_free};
    common_chat_templates_ptr chat;
    std::unique_ptr<llama_batch_ext, decltype(&llama_batch_ext_free)> batch{nullptr, llama_batch_ext_free};
    int position = 0;

    const llama_vocab * vocab() const { return llama_model_get_vocab(model.get()); }
};

Runtime & runtime(jlong handle) { return *reinterpret_cast<Runtime *>(handle); }

std::string str(JNIEnv * env, jbyteArray bytes) {
    std::string value(env->GetArrayLength(bytes), '\0');
    env->GetByteArrayRegion(bytes, 0, value.size(), reinterpret_cast<jbyte *>(value.data()));
    return value;
}

jbyteArray bytes(JNIEnv * env, const std::string & value) {
    auto result = env->NewByteArray(value.size());
    if (result) env->SetByteArrayRegion(result, 0, value.size(), reinterpret_cast<const jbyte *>(value.data()));
    return result;
}

void failure(JNIEnv * env, const std::exception & error) {
    if (!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), error.what());
}

std::vector<llama_token> tokens(JNIEnv * env, jintArray array) {
    std::vector<llama_token> result(env->GetArrayLength(array));
    env->GetIntArrayRegion(array, 0, result.size(), result.data());
    return result;
}

std::vector<llama_token> tokenize(const llama_vocab * vocab, const std::string & prompt) {
    std::vector<llama_token> ids(prompt.size() + 2);
    const auto count = llama_tokenize(vocab, prompt.data(), prompt.size(), ids.data(), ids.size(), true, true);
    if (count <= 0) throw std::runtime_error("Could not tokenize rendered chat");
    ids.resize(count);
    return ids;
}

std::string token_piece(const llama_vocab * vocab, llama_token token) {
    std::string piece(32, '\0');
    int count = llama_token_to_piece(vocab, token, piece.data(), piece.size(), 0, false);
    if (count < 0) {
        piece.resize(-count);
        count = llama_token_to_piece(vocab, token, piece.data(), piece.size(), 0, false);
    }
    if (count < 0) throw std::runtime_error("Could not decode output token");
    piece.resize(count);
    return piece;
}

struct Stop {
    JNIEnv * env;
    jobject flag;
    jmethodID get;

    Stop(JNIEnv * env, jobject flag)
        : env(env), flag(flag), get(env->GetMethodID(env->GetObjectClass(flag), "get", "()Z")) {}
    bool requested() const { return env->CallBooleanMethod(flag, get); }
};

void evaluate(Runtime & state, llama_token * ids, int count, const Stop & stop) {
    for (int i = 0; i < count; i += batch_size) {
        if (stop.requested()) throw std::runtime_error("Stopped");
        const auto size = std::min(batch_size, count - i);
        auto * batch = state.batch.get();
        llama_batch_ext_clear(batch);
        for (int j = 0; j < size; ++j) {
            const auto index = llama_batch_ext_add_token(batch, 0, ids[i + j]);
            const llama_pos pos = state.position + j;
            if (index < 0 || !llama_batch_ext_set_pos(batch, index, &pos) ||
                    !llama_batch_ext_set_output_logits(batch, index, j + 1 == size)) {
                throw std::runtime_error("Could not prepare llama batch");
            }
        }
        if (llama_process(state.ctx.get(), LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
            throw std::runtime_error("llama_process failed");
        }
        state.position += size;
    }
}

llama_token greedy_under_grammar(Runtime & state, llama_sampler * grammar,
                                std::vector<llama_token_data> & candidates) {
    const auto * logits = llama_get_logits_ith(state.ctx.get(), -1);
    if (!logits) throw std::runtime_error("Missing llama logits");
    auto best = std::max_element(logits, logits + candidates.size());
    if (!std::isfinite(*best)) return LLAMA_TOKEN_NULL;
    llama_token_data choice{static_cast<llama_token>(best - logits), *best, 0.0f};
    llama_token_data_array one{&choice, 1, -1, false};
    llama_sampler_apply(grammar, &one);
    if (std::isfinite(choice.logit)) return choice.id;

    // Most steps need only check the unconstrained winner. Search the entire
    // vocabulary only when the grammar masks that token out.
    for (size_t i = 0; i < candidates.size(); ++i) {
        candidates[i] = {static_cast<llama_token>(i), logits[i], 0.0f};
    }
    llama_token_data_array all{candidates.data(), candidates.size(), -1, false};
    llama_sampler_apply(grammar, &all);
    if (all.size == 0) return LLAMA_TOKEN_NULL;
    const auto * allowed = std::max_element(all.data, all.data + all.size,
        [](const auto & a, const auto & b) { return a.logit < b.logit; });
    return std::isfinite(allowed->logit) ? allowed->id : LLAMA_TOKEN_NULL;
}
} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_ru_teaform_llm_Native_load(JNIEnv * env, jobject, jbyteArray path, jint context, jint threads) {
    try {
        static const bool initialized = [] { llama_backend_init(); return true; }();
        (void) initialized;
        auto state = std::make_unique<Runtime>();
        auto model = llama_model_default_params();
        model.load_mode = LLAMA_LOAD_MODE_MMAP;
        model.n_gpu_layers = 0;
        state->model.reset(llama_model_load_from_file(str(env, path).c_str(), model));
        if (!state->model) throw std::runtime_error("Could not mmap GGUF model");
        const char * source = llama_model_chat_template(state->model.get(), nullptr);
        if (!source || !*source) throw std::runtime_error("GGUF model has no default chat template");
        state->chat = common_chat_templates_init(state->model.get(), source);

        auto params = llama_context_default_params();
        params.n_ctx = context;
        params.n_seq_max = 1;
        params.n_batch = std::min(context, batch_size);
        params.n_ubatch = params.n_batch;
        params.n_threads = threads;
        params.n_threads_batch = threads;
        state->ctx.reset(llama_init_from_model(state->model.get(), params));
        if (!state->ctx) throw std::runtime_error("Could not create llama context");
        state->batch.reset(llama_batch_ext_init(state->ctx.get()));
        if (!state->batch) throw std::runtime_error("Could not create llama batch");
        return reinterpret_cast<jlong>(state.release());
    } catch (const std::exception & error) {
        failure(env, error);
        return 0;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_ru_teaform_llm_Native_release(JNIEnv *, jobject, jlong handle) {
    delete reinterpret_cast<Runtime *>(handle);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_ru_teaform_llm_Native_buildId(JNIEnv * env, jobject) {
    return bytes(env, TEA_LLAMA_BUILD);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_ru_teaform_llm_Native_templateSource(JNIEnv * env, jobject, jlong handle) {
    return bytes(env, llama_model_chat_template(runtime(handle).model.get(), nullptr));
}

extern "C" JNIEXPORT jintArray JNICALL
Java_ru_teaform_llm_Native_chatTokens(JNIEnv * env, jobject, jlong handle, jbyteArray system, jbyteArray user) {
    try {
        auto & state = runtime(handle);
        common_chat_templates_inputs chat;
        common_chat_msg system_message, user_message;
        system_message.role = "system";
        system_message.content = str(env, system);
        user_message.role = "user";
        user_message.content = str(env, user);
        chat.messages = {system_message, user_message};
        chat.enable_thinking = false;
        chat.force_pure_content = true;
        const auto ids = tokenize(state.vocab(), common_chat_templates_apply(state.chat.get(), chat).prompt.str());
        auto out = env->NewIntArray(ids.size());
        if (out) env->SetIntArrayRegion(out, 0, ids.size(), ids.data());
        return out;
    } catch (const std::exception & error) {
        failure(env, error);
        return nullptr;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_ru_teaform_llm_Native_reset(JNIEnv *, jobject, jlong handle) {
    auto & state = runtime(handle);
    llama_memory_clear(llama_get_memory(state.ctx.get()), true);
    state.position = 0;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_ru_teaform_llm_Native_loadPrefix(JNIEnv * env, jobject, jlong handle, jbyteArray path, jintArray prefix) {
    auto & state = runtime(handle);
    try {
        auto expected = tokens(env, prefix);
        std::vector<llama_token> actual(expected.size());
        size_t count = 0;
        if (llama_state_load_file(state.ctx.get(), str(env, path).c_str(), actual.data(), actual.size(), &count)
                && count == expected.size() && actual == expected) {
            state.position = count;
            return JNI_TRUE;
        }
    } catch (const std::exception &) {
        // An unreadable or incompatible cache is a miss.
    }
    return JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_ru_teaform_llm_Native_savePrefix(JNIEnv * env, jobject, jlong handle, jbyteArray path, jintArray prefix) {
    try {
        auto & state = runtime(handle);
        auto expected = tokens(env, prefix);
        return state.position == static_cast<int>(expected.size()) &&
               llama_state_save_file(state.ctx.get(), str(env, path).c_str(), expected.data(), expected.size());
    } catch (const std::exception &) {
        return JNI_FALSE;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_ru_teaform_llm_Native_evaluate(JNIEnv * env, jobject, jlong handle, jintArray input, jobject stop) {
    try {
        auto & state = runtime(handle);
        auto ids = tokens(env, input);
        evaluate(state, ids.data(), ids.size(), Stop(env, stop));
        llama_synchronize(state.ctx.get());
    } catch (const std::exception & error) {
        failure(env, error);
    }
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_ru_teaform_llm_Native_generate(JNIEnv * env, jobject, jlong handle, jbyteArray grammar,
                                   jint limit, jobject stop_flag, jintArray metadata) {
    try {
        auto & state = runtime(handle);
        auto grammar_text = str(env, grammar);
        auto * vocab = state.vocab();
        std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)> constraint(
            llama_sampler_init_grammar(vocab, grammar_text.c_str(), "root"), llama_sampler_free);
        if (!constraint) throw std::runtime_error("Invalid GBNF grammar");

        const Stop stop(env, stop_flag);
        std::string output;
        std::vector<llama_token_data> candidates(llama_vocab_n_tokens(vocab));
        jint metrics[2] = {};
        for (int i = 0; i < limit && !stop.requested(); ++i) {
            auto token = greedy_under_grammar(state, constraint.get(), candidates);
            if (token == LLAMA_TOKEN_NULL) {
                metrics[1] = -1;
                break;
            }
            if (llama_vocab_is_eog(vocab, token)) {
                metrics[1] = 1;
                break;
            }
            llama_sampler_accept(constraint.get(), token);
            output += token_piece(vocab, token);
            ++metrics[0];
            if (i + 1 < limit) evaluate(state, &token, 1, stop);
        }
        env->SetIntArrayRegion(metadata, 0, 2, metrics);
        return bytes(env, output);
    } catch (const std::exception & error) {
        failure(env, error);
        return nullptr;
    }
}
