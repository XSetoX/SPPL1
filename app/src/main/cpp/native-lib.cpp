
#include <jni.h>
#include <string>
#include <cstdint>
#include <cstddef>
#include <cstdarg>
#include <dlfcn.h>
#include <android/log.h>

#define LOG_TAG "SPPL1-Core"

#define RETRO_ENVIRONMENT_GET_CAN_DUPE 3
#define RETRO_ENVIRONMENT_GET_LOG_INTERFACE 27
#define RETRO_ENVIRONMENT_GET_INPUT_BITMASKS 51

using retro_environment_t = bool (*)(unsigned, void*);
using retro_video_refresh_t = void (*)(const void*, unsigned, unsigned, size_t);
using retro_audio_sample_t = void (*)(int16_t, int16_t);
using retro_audio_sample_batch_t = size_t (*)(const int16_t*, size_t);
using retro_input_poll_t = void (*)();
using retro_input_state_t = int16_t (*)(unsigned, unsigned, unsigned, unsigned);
using retro_log_printf_t = void (*)(int, const char*, ...);

struct retro_log_callback {
    retro_log_printf_t log;
};

struct retro_system_info {
    const char* library_name;
    const char* library_version;
    const char* valid_extensions;
    bool need_fullpath;
    bool block_extract;
};

using retro_api_version_t = unsigned (*)();
using retro_set_environment_t = void (*)(retro_environment_t);
using retro_set_video_refresh_t = void (*)(retro_video_refresh_t);
using retro_set_audio_sample_t = void (*)(retro_audio_sample_t);
using retro_set_audio_sample_batch_t = void (*)(retro_audio_sample_batch_t);
using retro_set_input_poll_t = void (*)(retro_input_poll_t);
using retro_set_input_state_t = void (*)(retro_input_state_t);
using retro_init_t = void (*)();
using retro_deinit_t = void (*)();
using retro_get_system_info_t = void (*)(retro_system_info*);

static void* coreHandle = nullptr;
static bool coreInitialized = false;

static retro_api_version_t coreApiVersion = nullptr;
static retro_set_environment_t coreSetEnvironment = nullptr;
static retro_set_video_refresh_t coreSetVideo = nullptr;
static retro_set_audio_sample_t coreSetAudio = nullptr;
static retro_set_audio_sample_batch_t coreSetAudioBatch = nullptr;
static retro_set_input_poll_t coreSetInputPoll = nullptr;
static retro_set_input_state_t coreSetInputState = nullptr;
static retro_init_t coreInit = nullptr;
static retro_deinit_t coreDeinit = nullptr;
static retro_get_system_info_t coreGetSystemInfo = nullptr;

static void coreLog(int level, const char* format, ...) {
    va_list args;
    va_start(args, format);
    __android_log_vprint(
        ANDROID_LOG_INFO,
        LOG_TAG,
        format,
        args
    );
    va_end(args);
}

static bool environmentCallback(unsigned command, void* data) {
    switch (command) {
        case RETRO_ENVIRONMENT_GET_CAN_DUPE:
            if (data) {
                *static_cast<bool*>(data) = true;
                return true;
            }
            return false;

        case RETRO_ENVIRONMENT_GET_LOG_INTERFACE:
            if (data) {
                auto* callback =
                    static_cast<retro_log_callback*>(data);
                callback->log = coreLog;
                return true;
            }
            return false;

        case RETRO_ENVIRONMENT_GET_INPUT_BITMASKS:
            if (data) {
                *static_cast<bool*>(data) = true;
                return true;
            }
            return false;

        default:
            return false;
    }
}

static void videoCallback(
    const void* data,
    unsigned width,
    unsigned height,
    size_t pitch
) {
    // A imagem será encaminhada ao renderizador numa próxima etapa.
}

static void audioCallback(int16_t left, int16_t right) {
    // O áudio será encaminhado ao sistema Android numa próxima etapa.
}

static size_t audioBatchCallback(
    const int16_t* data,
    size_t frames
) {
    return frames;
}

static void inputPollCallback() {
    // A leitura dos controles será implementada numa próxima etapa.
}

static int16_t inputStateCallback(
    unsigned port,
    unsigned device,
    unsigned index,
    unsigned id
) {
    return 0;
}

static void closeCore() {
    if (coreInitialized && coreDeinit) {
        coreDeinit();
    }

    coreInitialized = false;

    if (coreHandle) {
        dlclose(coreHandle);
    }

    coreHandle = nullptr;

    coreApiVersion = nullptr;
    coreSetEnvironment = nullptr;
    coreSetVideo = nullptr;
    coreSetAudio = nullptr;
    coreSetAudioBatch = nullptr;
    coreSetInputPoll = nullptr;
    coreSetInputState = nullptr;
    coreInit = nullptr;
    coreDeinit = nullptr;
    coreGetSystemInfo = nullptr;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_sppl1_emulator_MainActivity_nativeGetVersion(
    JNIEnv* env,
    jobject
) {
    return env->NewStringUTF("SPPL1 Native Engine 0.3");
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_sppl1_emulator_MainActivity_nativeLoadCore(
    JNIEnv* env,
    jobject,
    jstring path
) {
    closeCore();

    const char* corePath =
        env->GetStringUTFChars(path, nullptr);

    if (!corePath) {
        return env->NewStringUTF("Caminho do núcleo inválido.");
    }

    dlerror();
    coreHandle = dlopen(corePath, RTLD_NOW | RTLD_LOCAL);

    env->ReleaseStringUTFChars(path, corePath);

    if (!coreHandle) {
        const char* error = dlerror();
        std::string message = "Erro ao abrir núcleo: ";
        message += error ? error : "desconhecido";
        return env->NewStringUTF(message.c_str());
    }

    #define LOAD_FUNCTION(variable, name) \
        variable = reinterpret_cast<decltype(variable)>( \
            dlsym(coreHandle, name) \
        ); \
        if (!variable) { \
            std::string error = "Função ausente: "; \
            error += name; \
            closeCore(); \
            return env->NewStringUTF(error.c_str()); \
        }

    LOAD_FUNCTION(coreApiVersion, "retro_api_version")
    LOAD_FUNCTION(coreSetEnvironment, "retro_set_environment")
    LOAD_FUNCTION(coreSetVideo, "retro_set_video_refresh")
    LOAD_FUNCTION(coreSetAudio, "retro_set_audio_sample")
    LOAD_FUNCTION(coreSetAudioBatch, "retro_set_audio_sample_batch")
    LOAD_FUNCTION(coreSetInputPoll, "retro_set_input_poll")
    LOAD_FUNCTION(coreSetInputState, "retro_set_input_state")
    LOAD_FUNCTION(coreInit, "retro_init")
    LOAD_FUNCTION(coreDeinit, "retro_deinit")
    LOAD_FUNCTION(coreGetSystemInfo, "retro_get_system_info")

    #undef LOAD_FUNCTION

    unsigned apiVersion = coreApiVersion();

    if (apiVersion != 1) {
        closeCore();
        return env->NewStringUTF(
            "Versão da API Libretro incompatível."
        );
    }

    coreSetEnvironment(environmentCallback);
    coreSetVideo(videoCallback);
    coreSetAudio(audioCallback);
    coreSetAudioBatch(audioBatchCallback);
    coreSetInputPoll(inputPollCallback);
    coreSetInputState(inputStateCallback);

    coreInit();
    coreInitialized = true;

    retro_system_info info = {};

    coreGetSystemInfo(&info);

    std::string result = "Núcleo inicializado com sucesso!";
    result += "\nAPI Libretro: ";
    result += std::to_string(apiVersion);

    result += "\nNúcleo: ";
    result += info.library_name ? info.library_name : "Desconhecido";

    result += "\nVersão: ";
    result += info.library_version ? info.library_version : "Desconhecida";

    result += "\nExtensões: ";
    result += info.valid_extensions ? info.valid_extensions : "Não informadas";

    result += "\nCallbacks registrados: 6";

    __android_log_print(
        ANDROID_LOG_INFO,
        LOG_TAG,
        "%s",
        result.c_str()
    );

    return env->NewStringUTF(result.c_str());
}
