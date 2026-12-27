
#include <jni.h>
#include <string>
#include <dlfcn.h>

static void* coreHandle = nullptr;

extern "C"
JNIEXPORT jstring JNICALL
Java_com_sppl1_emulator_MainActivity_nativeGetVersion(
        JNIEnv* env,
        jobject) {

    return env->NewStringUTF("SPPL1 Native Engine 0.2");
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_sppl1_emulator_MainActivity_nativeLoadCore(
        JNIEnv* env,
        jobject,
        jstring path) {

    const char* corePath = env->GetStringUTFChars(path, nullptr);

    if (coreHandle != nullptr) {
        dlclose(coreHandle);
        coreHandle = nullptr;
    }

    dlerror();
    coreHandle = dlopen(corePath, RTLD_NOW | RTLD_LOCAL);

    env->ReleaseStringUTFChars(path, corePath);

    if (coreHandle == nullptr) {
        const char* error = dlerror();
        return env->NewStringUTF(error ? error : "Erro desconhecido");
    }

    const char* functions[] = {
        "retro_api_version",
        "retro_set_environment",
        "retro_set_video_refresh",
        "retro_set_audio_sample",
        "retro_set_audio_sample_batch",
        "retro_set_input_poll",
        "retro_set_input_state",
        "retro_init",
        "retro_deinit",
        "retro_get_system_info",
        "retro_get_system_av_info",
        "retro_load_game",
        "retro_unload_game",
        "retro_run"
    };

    for (const char* function : functions) {
        dlerror();

        if (dlsym(coreHandle, function) == nullptr) {
            std::string error = "Função Libretro ausente: ";
            error += function;
            dlclose(coreHandle);
            coreHandle = nullptr;
            return env->NewStringUTF(error.c_str());
        }
    }

    using ApiVersion = unsigned (*)();

    auto apiVersion = reinterpret_cast<ApiVersion>(
        dlsym(coreHandle, "retro_api_version")
    );

    std::string result = "PCSX-ReARMed carregado! ";
    result += "API Libretro: ";
    result += std::to_string(apiVersion());

    result += " | Funções essenciais encontradas: 14";

    return env->NewStringUTF(result.c_str());
}
