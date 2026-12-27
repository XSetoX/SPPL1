
#include <jni.h>
#include <string>
#include <cstdint>
#include <cstddef>
#include <cstdarg>
#include <vector>
#include <fstream>
#include <iterator>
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
static bool gameLoaded = false;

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

static retro_system_info systemInfo = {};
static std::vector<uint8_t> gameData;

static std::string systemDirectory;
static std::string saveDirectory;
static std::string contentDirectory;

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

        case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
            if (data && !systemDirectory.empty()) {
                *static_cast<const char**>(data) =
                    systemDirectory.c_str();
                return true;
            }
            return false;

        case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:
            if (data && !saveDirectory.empty()) {
                *static_cast<const char**>(data) =
                    saveDirectory.c_str();
                return true;
            }
            return false;

        case RETRO_ENVIRONMENT_GET_CONTENT_DIRECTORY:
            if (data && !contentDirectory.empty()) {
                *static_cast<const char**>(data) =
                    contentDirectory.c_str();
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
    // O envio dos quadros ao renderizador Android será integrado depois.
}

static void audioCallback(
    int16_t left,
    int16_t right
) {
    // O áudio Android será integrado depois.
}

static size_t audioBatchCallback(
    const int16_t* data,
    size_t frames
) {
    return frames;
}

static void inputPollCallback() {
    // Controles serão integrados depois.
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
    gameData.clear();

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

    systemInfo = {};
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_sppl1_emulator_MainActivity_nativeGetVersion(
    JNIEnv* env,
    jobject
) {
    return env->NewStringUTF("SPPL1 Native Engine 0.6");
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_sppl1_emulator_MainActivity_nativeSetDirectories(
    JNIEnv* env,
    jobject,
    jstring systemPath,
    jstring savePath,
    jstring contentPath
) {

    if (!systemPath || !savePath || !contentPath) {
        return env->NewStringUTF(
            "Erro: um ou mais caminhos são inválidos."
        );
    }

    const char* systemChars =
        env->GetStringUTFChars(systemPath, nullptr);

    const char* saveChars =
        env->GetStringUTFChars(savePath, nullptr);

    const char* contentChars =
        env->GetStringUTFChars(contentPath, nullptr);

    if (!systemChars || !saveChars || !contentChars) {

        if (systemChars) {
            env->ReleaseStringUTFChars(systemPath, systemChars);
        }

        if (saveChars) {
            env->ReleaseStringUTFChars(savePath, saveChars);
        }

        if (contentChars) {
            env->ReleaseStringUTFChars(contentPath, contentChars);
        }

        return env->NewStringUTF(
            "Erro ao acessar os caminhos das pastas."
        );
    }

    systemDirectory = systemChars;
    saveDirectory = saveChars;
    contentDirectory = contentChars;

    env->ReleaseStringUTFChars(systemPath, systemChars);
    env->ReleaseStringUTFChars(savePath, saveChars);
    env->ReleaseStringUTFChars(contentPath, contentChars);

    return env->NewStringUTF(
        "Diretórios do núcleo configurados."
    );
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

    coreGetSystemInfo(&systemInfo);

    coreInit();
    coreInitialized = true;

    std::string result =
        "Núcleo carregado e inicializado.";

    result += "\nAPI Libretro: ";
    result += std::to_string(version);

    result += "\nNúcleo: ";
    result += systemInfo.library_name
        ? systemInfo.library_name
        : "Desconhecido";

    result += "\nVersão: ";
    result += systemInfo.library_version
        ? systemInfo.library_version
        : "Desconhecida";

    result += "\nExtensões: ";
    result += systemInfo.valid_extensions
        ? systemInfo.valid_extensions
        : "Não informadas";

    result += "\nCarregamento de jogos: preparado";

    result += "\nDiretórios: configurados";

    return env->NewStringUTF(result.c_str());
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_sppl1_emulator_MainActivity_nativeLoadGame(
    JNIEnv* env,
    jobject,
    jstring path
) {

    if (!coreInitialized || !coreLoadGame) {
        return env->NewStringUTF(
            "O núcleo ainda não foi inicializado."
        );
    }

    if (gameLoaded && coreUnloadGame) {
        coreUnloadGame();

        gameLoaded = false;
        gameData.clear();
    }

    const char* gamePath =
        env->GetStringUTFChars(path, nullptr);

    if (!gamePath) {
        return env->NewStringUTF(
            "Caminho do jogo inválido."
        );
    }

    retro_game_info gameInfo = {};

    gameInfo.path = gamePath;

    if (!systemInfo.need_fullpath) {

        std::ifstream file(
            gamePath,
            std::ios::binary
        );

        if (!file) {

            env->ReleaseStringUTFChars(path, gamePath);

            return env->NewStringUTF(
                "Não foi possível abrir o arquivo do jogo."
            );
        }

        gameData.assign(
            std::istreambuf_iterator<char>(file),
            std::istreambuf_iterator<char>()
        );

        if (gameData.empty()) {

            env->ReleaseStringUTFChars(path, gamePath);

            return env->NewStringUTF(
                "O arquivo do jogo está vazio."
            );
        }

        gameInfo.data = gameData.data();
        gameInfo.size = gameData.size();
    }

    bool success = coreLoadGame(&gameInfo);

    env->ReleaseStringUTFChars(path, gamePath);

    if (!success) {

        gameData.clear();

        return env->NewStringUTF(
            "O núcleo recusou o arquivo do jogo."
        );
    }

    gameLoaded = true;

    retro_system_av_info avInfo = {};

    coreGetAVInfo(&avInfo);

    std::string result = "Jogo aceito pelo núcleo.";

    result += "\nLargura: ";
    result += std::to_string(avInfo.geometry.base_width);

    result += "\nAltura: ";
    result += std::to_string(avInfo.geometry.base_height);

    result += "\nTaxa de quadros: ";
    result += std::to_string(avInfo.timing.fps);

    result += "\nExecução dos quadros: ainda não iniciada";

    return env->NewStringUTF(result.c_str());
}
