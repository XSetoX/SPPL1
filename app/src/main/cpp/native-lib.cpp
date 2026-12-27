
#include <jni.h>
#include <string>
#include <cstdint>
#include <cstddef>
#include <cstdarg>
#include <dlfcn.h>
#include <android/log.h>
#include <libretro.h>

#define LOG_TAG "SPPL1-Core"

using retro_api_version_fn = unsigned (*)();
using retro_set_environment_fn = void (*)(retro_environment_t);
using retro_set_video_fn = void (*)(retro_video_refresh_t);
using retro_set_audio_fn = void (*)(retro_audio_sample_t);
using retro_set_audio_batch_fn = void (*)(retro_audio_sample_batch_t);
using retro_set_input_poll_fn = void (*)(retro_input_poll_t);
using retro_set_input_state_fn = void (*)(retro_input_state_t);
using retro_init_fn = void (*)();
using retro_deinit_fn = void (*)();
using retro_get_system_info_fn = void (*)(retro_system_info*);
using retro_load_game_fn = bool (*)(const retro_game_info*);
using retro_unload_game_fn = void (*)();
using retro_run_fn = void (*)();
using retro_get_system_av_info_fn = void (*)(retro_system_av_info*);

static void* coreHandle = nullptr;
static bool coreInitialized = false;

static retro_api_version_fn coreApiVersion = nullptr;
static retro_set_environment_fn coreSetEnvironment = nullptr;
static retro_set_video_fn coreSetVideo = nullptr;
static retro_set_audio_fn coreSetAudio = nullptr;
static retro_set_audio_batch_fn coreSetAudioBatch = nullptr;
static retro_set_input_poll_fn coreSetInputPoll = nullptr;
static retro_set_input_state_fn coreSetInputState = nullptr;
static retro_init_fn coreInit = nullptr;
static retro_deinit_fn coreDeinit = nullptr;
static retro_get_system_info_fn coreGetSystemInfo = nullptr;
static retro_load_game_fn coreLoadGame = nullptr;
static retro_unload_game_fn coreUnloadGame = nullptr;
static retro_run_fn coreRun = nullptr;
static retro_get_system_av_info_fn coreGetAVInfo = nullptr;

static bool gameLoaded = false;

static void coreLog(
    enum retro_log_level level,
    const char* format,
    ...
) {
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

static bool environmentCallback(
    unsigned command,
    void* data
) {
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

        case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT:
            if (data) {
                auto format =
                    *static_cast<enum retro_pixel_format*>(data);

                return format == RETRO_PIXEL_FORMAT_0RGB1555 ||
                       format == RETRO_PIXEL_FORMAT_RGB565 ||
                       format == RETRO_PIXEL_FORMAT_XRGB8888;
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
    // Integração com o renderizador Android será feita depois.
}

static void audioCallback(
    int16_t left,
    int16_t right
) {
    // Integração com o áudio Android será feita depois.
}

static size_t audioBatchCallback(
    const int16_t* data,
    size_t frames
) {
    return frames;
}

static void inputPollCallback() {
    // Controles serão integrados posteriormente.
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
    if (gameLoaded && coreUnloadGame) {
        coreUnloadGame();
    }

    gameLoaded = false;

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
    coreLoadGame = nullptr;
    coreUnloadGame = nullptr;
    coreRun = nullptr;
    coreGetAVInfo = nullptr;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_sppl1_emulator_MainActivity_nativeGetVersion(
    JNIEnv* env,
    jobject
) {
    return env->NewStringUTF("SPPL1 Native Engine 0.4");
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
        return env->NewStringUTF(
            "Caminho do núcleo inválido."
        );
    }

    dlerror();

    coreHandle = dlopen(
        corePath,
        RTLD_NOW | RTLD_LOCAL
    );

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
    LOAD_FUNCTION(coreLoadGame, "retro_load_game")
    LOAD_FUNCTION(coreUnloadGame, "retro_unload_game")
    LOAD_FUNCTION(coreRun, "retro_run")
    LOAD_FUNCTION(coreGetAVInfo, "retro_get_system_av_info")

    #undef LOAD_FUNCTION

    unsigned version = coreApiVersion();

    if (version != RETRO_API_VERSION) {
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

    retro_system_info info = {};

    coreGetSystemInfo(&info);

    coreInit();
    coreInitialized = true;

    std::string result =
        "Núcleo carregado e inicializado.";

    result += "\nAPI Libretro: ";
    result += std::to_string(version);

    result += "\nNúcleo: ";
    result += info.library_name
        ? info.library_name
        : "Desconhecido";

    result += "\nVersão: ";
    result += info.library_version
        ? info.library_version
        : "Desconhecida";

    result += "\nExtensões: ";
    result += info.valid_extensions
        ? info.valid_extensions
        : "Não informadas";

    result += "\nInterface de carregamento: pronta";
    result += "\nExecução de jogos: ainda não ativada";

    __android_log_print(
        ANDROID_LOG_INFO,
        LOG_TAG,
        "%s",
        result.c_str()
    );

    return env->NewStringUTF(result.c_str());
}
