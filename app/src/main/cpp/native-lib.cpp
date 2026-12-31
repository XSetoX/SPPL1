
#include <jni.h>
#include <string>
#include <cstdint>
#include <cstddef>
#include <cstring>
#include <cstdio>
#include <cctype>
#include <cstdarg>
#include <vector>
#include <array>
#include <fstream>
#include <iterator>
#include <dlfcn.h>
#include <mutex>
#include <thread>
#include <atomic>
#include <chrono>
#include <algorithm>
#include <condition_variable>
#include <map>

#include <android/log.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>

#include <SLES/OpenSLES.h>
#include <SLES/OpenSLES_Android.h>

#include <libretro.h>

#define LOG_TAG "SPPL1-Core"
#define AUDIO_BUFFER_FRAMES 2048
#define AUDIO_QUEUE_BUFFERS 3
#define AUDIO_RING_SAMPLES 65536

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
using retro_serialize_size_fn = size_t (*)();
using retro_serialize_fn = bool (*)(void*, size_t);
using retro_unserialize_fn = bool (*)(const void*, size_t);
using retro_get_memory_data_fn = void* (*)(unsigned);
using retro_get_memory_size_fn = size_t (*)(unsigned);
using retro_cheat_reset_fn = void (*)();
using retro_cheat_set_fn = void (*)(unsigned, bool, const char*);

// --------------------------------------------------
// ESTADO GLOBAL DO NÚCLEO
// --------------------------------------------------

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
static retro_serialize_size_fn coreSerializeSize = nullptr;
static retro_serialize_fn coreSerialize = nullptr;
static retro_unserialize_fn coreUnserialize = nullptr;
static retro_get_memory_data_fn coreGetMemoryData = nullptr;
static retro_get_memory_size_fn coreGetMemorySize = nullptr;
static retro_cheat_reset_fn coreCheatReset = nullptr;
static retro_cheat_set_fn coreCheatSet = nullptr;
static std::mutex coreExecutionMutex;
static std::mutex coreOptionsMutex;
static std::map<std::string, std::string> coreOptions;
static bool coreVariablesUpdated = false;

static retro_system_info systemInfo = {};
static std::vector<uint8_t> gameData;

static std::string systemDirectory;
static std::string saveDirectory;
static std::string contentDirectory;

static std::string activeSaveRamPath;
static std::string saveRamStatus = "Cartão de memória ainda não utilizado.";

static bool saveRamToDisk() {
    if (!gameLoaded || !coreGetMemoryData || !coreGetMemorySize || activeSaveRamPath.empty()) {
        saveRamStatus = "Este núcleo não disponibilizou a memória de salvamento.";
        return false;
    }
    void* memory = coreGetMemoryData(RETRO_MEMORY_SAVE_RAM);
    const size_t size = coreGetMemorySize(RETRO_MEMORY_SAVE_RAM);
    if (!memory || size == 0 || size > 64u * 1024u * 1024u) {
        saveRamStatus = "O núcleo ainda não disponibilizou dados do cartão.";
        return false;
    }
    const std::string temporaryPath = activeSaveRamPath + ".tmp";
    std::ofstream output(temporaryPath, std::ios::binary | std::ios::trunc);
    if (!output) {
        saveRamStatus = "Não foi possível criar o arquivo do cartão.";
        return false;
    }
    output.write(static_cast<const char*>(memory), static_cast<std::streamsize>(size));
    output.flush();
    const bool written = output.good();
    output.close();
    if (!written) {
        std::remove(temporaryPath.c_str());
        saveRamStatus = "Falha ao gravar os dados do cartão.";
        return false;
    }
    if (std::rename(temporaryPath.c_str(), activeSaveRamPath.c_str()) != 0) {
        std::remove(activeSaveRamPath.c_str());
        if (std::rename(temporaryPath.c_str(), activeSaveRamPath.c_str()) != 0) {
            std::remove(temporaryPath.c_str());
            saveRamStatus = "Não foi possível finalizar o arquivo do cartão.";
            return false;
        }
    }
    saveRamStatus = "Cartão de memória salvo (" + std::to_string(size) + " bytes).";
    return true;
}

static void loadRamFromDisk() {
    if (!gameLoaded || !coreGetMemoryData || !coreGetMemorySize || activeSaveRamPath.empty()) {
        saveRamStatus = "O núcleo não oferece acesso ao cartão de memória.";
        return;
    }
    void* memory = coreGetMemoryData(RETRO_MEMORY_SAVE_RAM);
    const size_t memorySize = coreGetMemorySize(RETRO_MEMORY_SAVE_RAM);
    if (!memory || memorySize == 0 || memorySize > 64u * 1024u * 1024u) {
        saveRamStatus = "O núcleo não disponibilizou o cartão após carregar o jogo.";
        return;
    }
    std::ifstream input(activeSaveRamPath, std::ios::binary);
    if (!input) {
        saveRamStatus = "Cartão novo: ainda não existe arquivo de salvamento.";
        return;
    }
    input.seekg(0, std::ios::end);
    const std::streamoff fileSize = input.tellg();
    input.seekg(0, std::ios::beg);
    if (fileSize <= 0) {
        saveRamStatus = "Arquivo de cartão vazio; será criado um novo.";
        return;
    }
    const size_t bytes = std::min(static_cast<size_t>(fileSize), memorySize);
    input.read(static_cast<char*>(memory), static_cast<std::streamsize>(bytes));
    if (!input.good() && !input.eof()) {
        saveRamStatus = "Falha ao ler o cartão de memória existente.";
        return;
    }
    saveRamStatus = "Cartão de memória carregado (" + std::to_string(bytes) + " bytes).";
}

static std::string makeSaveRamPath(const char* gamePath) {
    std::string name = gamePath ? gamePath : "playstation";
    const size_t slash = name.find_last_of("/\\");
    if (slash != std::string::npos) name = name.substr(slash + 1);
    const size_t dot = name.find_last_of('.');
    if (dot != std::string::npos) name = name.substr(0, dot);
    for (char& ch : name) {
        if (!(std::isalnum(static_cast<unsigned char>(ch)) || ch == '-' || ch == '_')) ch = '_';
    }
    if (name.empty()) name = "playstation";
    return saveDirectory + "/" + name + ".srm";
}

static ANativeWindow* videoWindow = nullptr;
static std::mutex videoMutex;

static std::atomic<bool> emulationRunning(false);
static std::atomic<bool> emulationPaused(false);
static std::atomic<float> emulationSpeed(1.0f);
static std::thread emulationThread;

static retro_pixel_format currentPixelFormat =
    RETRO_PIXEL_FORMAT_0RGB1555;

// --------------------------------------------------
// DIAGNÓSTICO DE VÍDEO
// --------------------------------------------------

static std::atomic<uint64_t> videoCallbacks(0);
static std::atomic<uint64_t> videoNullFrames(0);
static std::atomic<uint64_t> videoWithoutSurface(0);
static std::atomic<uint64_t> videoLockFailures(0);
static std::atomic<uint64_t> videoPostFailures(0);
static std::atomic<uint64_t> videoPresentedFrames(0);

static std::atomic<unsigned> videoWidth(0);
static std::atomic<unsigned> videoHeight(0);
static std::atomic<unsigned> videoLastPitch(0);
static std::atomic<int> videoLastFormat(0);
static std::atomic<int> videoLastGeometryResult(0);
static std::atomic<int> videoLastBufferWidth(0);
static std::atomic<int> videoLastBufferHeight(0);
static std::atomic<int> videoLastStride(0);
static std::atomic<int> videoLastRenderWidth(0);
static std::atomic<int> videoLastRenderHeight(0);

static int configuredWindowWidth = 0;
static int configuredWindowHeight = 0;

// Último quadro RGBA válido para suporte a RETRO_ENVIRONMENT_GET_CAN_DUPE.
static std::vector<uint8_t> lastVideoFrame;
static unsigned lastVideoFrameWidth = 0;
static unsigned lastVideoFrameHeight = 0;

static void updateVideoGeometry(
    unsigned width,
    unsigned height
) {
    if (width == 0 || height == 0) {
        return;
    }

    videoWidth.store(width);
    videoHeight.store(height);
}

static void resetVideoGeometry() {
    videoWidth.store(0);
    videoHeight.store(0);
    videoLastPitch.store(0);
}

static void resetVideoDiagnostics() {
    videoCallbacks.store(0);
    videoNullFrames.store(0);
    videoWithoutSurface.store(0);
    videoLockFailures.store(0);
    videoPostFailures.store(0);
    videoPresentedFrames.store(0);

    videoLastPitch.store(0);
    lastVideoFrame.clear();
    lastVideoFrameWidth = 0;
    lastVideoFrameHeight = 0;
    videoLastFormat.store(
        static_cast<int>(currentPixelFormat)
    );

    videoLastGeometryResult.store(0);
    videoLastBufferWidth.store(0);
    videoLastBufferHeight.store(0);
    videoLastStride.store(0);
    videoLastRenderWidth.store(0);
    videoLastRenderHeight.store(0);
}

// --------------------------------------------------
// CONTROLES LIBRETRO
// --------------------------------------------------

static std::array<std::atomic<bool>, 16> joypadButtons = {};

static void resetJoypad() {
    for (auto& button : joypadButtons) {
        button.store(false);
    }
}

// --------------------------------------------------
// AUDIO NATIVO OPENSL ES
// --------------------------------------------------

static SLObjectItf audioEngineObject = nullptr;
static SLEngineItf audioEngine = nullptr;
static SLObjectItf audioOutputMixObject = nullptr;
static SLObjectItf audioPlayerObject = nullptr;
static SLPlayItf audioPlayInterface = nullptr;
static SLAndroidSimpleBufferQueueItf audioBufferQueue = nullptr;

static std::array<
    std::array<int16_t, AUDIO_BUFFER_FRAMES * 2>,
    AUDIO_QUEUE_BUFFERS
> audioBuffers = {};

static std::array<int16_t, AUDIO_RING_SAMPLES> audioRing = {};

static size_t audioReadPosition = 0;
static size_t audioWritePosition = 0;
static size_t audioSamplesAvailable = 0;
static size_t audioNextBuffer = 0;

static std::mutex audioMutex;
static std::atomic<bool> audioReady(false);

static std::mutex audioCallbackMutex;
static std::condition_variable audioCallbackCondition;
static bool audioClosing = true;
static size_t audioCallbacksActive = 0;

static void pushAudioSamples(
    const int16_t* samples,
    size_t count
) {
    if (!samples || count == 0) {
        return;
    }

    std::lock_guard<std::mutex> lock(audioMutex);

    for (size_t i = 0; i < count; ++i) {
        if (audioSamplesAvailable >= AUDIO_RING_SAMPLES) {
            audioReadPosition =
                (audioReadPosition + 1) % AUDIO_RING_SAMPLES;
            --audioSamplesAvailable;
        }

        audioRing[audioWritePosition] = samples[i];

        audioWritePosition =
            (audioWritePosition + 1) % AUDIO_RING_SAMPLES;

        ++audioSamplesAvailable;
    }
}

static void fillAudioBuffer(size_t index) {
    if (!audioBufferQueue || index >= AUDIO_QUEUE_BUFFERS) {
        return;
    }

    auto& buffer = audioBuffers[index];
    buffer.fill(0);

    {
        std::lock_guard<std::mutex> lock(audioMutex);

        size_t count = std::min(
            buffer.size(),
            audioSamplesAvailable
        );

        for (size_t i = 0; i < count; ++i) {
            buffer[i] = audioRing[audioReadPosition];

            audioReadPosition =
                (audioReadPosition + 1) % AUDIO_RING_SAMPLES;
        }

        audioSamplesAvailable -= count;
    }

    SLresult result = (*audioBufferQueue)->Enqueue(
        audioBufferQueue,
        buffer.data(),
        static_cast<SLuint32>(
            buffer.size() * sizeof(int16_t)
        )
    );

    if (result != SL_RESULT_SUCCESS) {
        __android_log_print(
            ANDROID_LOG_ERROR,
            LOG_TAG,
            "Erro ao adicionar buffer de áudio: %d",
            result
        );
    }
}

static void audioQueueCallback(
    SLAndroidSimpleBufferQueueItf queue,
    void* context
) {
    (void)queue;
    (void)context;

    {
        std::lock_guard<std::mutex> lock(audioCallbackMutex);

        if (audioClosing || !audioReady.load()) {
            return;
        }

        ++audioCallbacksActive;
    }

    size_t index = audioNextBuffer;

    audioNextBuffer =
        (audioNextBuffer + 1) % AUDIO_QUEUE_BUFFERS;

    fillAudioBuffer(index);

    {
        std::lock_guard<std::mutex> lock(audioCallbackMutex);

        if (audioCallbacksActive > 0) {
            --audioCallbacksActive;
        }

        if (audioCallbacksActive == 0) {
            audioCallbackCondition.notify_all();
        }
    }
}

static void closeAudio() {
    {
        std::lock_guard<std::mutex> lock(audioCallbackMutex);
        audioClosing = true;
        audioReady.store(false);
    }

    if (audioPlayInterface) {
        (*audioPlayInterface)->SetPlayState(
            audioPlayInterface,
            SL_PLAYSTATE_STOPPED
        );
    }

    if (audioBufferQueue) {
        (*audioBufferQueue)->RegisterCallback(
            audioBufferQueue,
            nullptr,
            nullptr
        );

        (*audioBufferQueue)->Clear(audioBufferQueue);
    }

    {
        std::unique_lock<std::mutex> lock(audioCallbackMutex);

        audioCallbackCondition.wait(
            lock,
            [] {
                return audioCallbacksActive == 0;
            }
        );
    }

    if (audioPlayerObject) {
        (*audioPlayerObject)->Destroy(audioPlayerObject);
    }

    audioPlayerObject = nullptr;
    audioPlayInterface = nullptr;
    audioBufferQueue = nullptr;

    if (audioOutputMixObject) {
        (*audioOutputMixObject)->Destroy(audioOutputMixObject);
    }

    audioOutputMixObject = nullptr;

    if (audioEngineObject) {
        (*audioEngineObject)->Destroy(audioEngineObject);
    }

    audioEngineObject = nullptr;
    audioEngine = nullptr;

    audioNextBuffer = 0;

    {
        std::lock_guard<std::mutex> lock(audioMutex);

        audioReadPosition = 0;
        audioWritePosition = 0;
        audioSamplesAvailable = 0;

        audioRing.fill(0);
    }
}

static bool initializeAudio(double sampleRate) {
    closeAudio();

    if (sampleRate < 8000.0 || sampleRate > 192000.0) {
        sampleRate = 44100.0;
    }

    SLresult result = slCreateEngine(
        &audioEngineObject,
        0,
        nullptr,
        0,
        nullptr,
        nullptr
    );

    if (result != SL_RESULT_SUCCESS) {
        closeAudio();
        return false;
    }

    result = (*audioEngineObject)->Realize(
        audioEngineObject,
        SL_BOOLEAN_FALSE
    );

    if (result != SL_RESULT_SUCCESS) {
        closeAudio();
        return false;
    }

    result = (*audioEngineObject)->GetInterface(
        audioEngineObject,
        SL_IID_ENGINE,
        &audioEngine
    );

    if (result != SL_RESULT_SUCCESS) {
        closeAudio();
        return false;
    }

    result = (*audioEngine)->CreateOutputMix(
        audioEngine,
        &audioOutputMixObject,
        0,
        nullptr,
        nullptr
    );

    if (result != SL_RESULT_SUCCESS) {
        closeAudio();
        return false;
    }

    result = (*audioOutputMixObject)->Realize(
        audioOutputMixObject,
        SL_BOOLEAN_FALSE
    );

    if (result != SL_RESULT_SUCCESS) {
        closeAudio();
        return false;
    }

    SLDataLocator_AndroidSimpleBufferQueue bufferLocator = {
        SL_DATALOCATOR_ANDROIDSIMPLEBUFFERQUEUE,
        AUDIO_QUEUE_BUFFERS
    };

    SLDataFormat_PCM audioFormat = {
        SL_DATAFORMAT_PCM,
        2,
        static_cast<SLuint32>(sampleRate * 1000.0),
        SL_PCMSAMPLEFORMAT_FIXED_16,
        SL_PCMSAMPLEFORMAT_FIXED_16,
        SL_SPEAKER_FRONT_LEFT | SL_SPEAKER_FRONT_RIGHT,
        SL_BYTEORDER_LITTLEENDIAN
    };

    SLDataSource audioSource = {
        &bufferLocator,
        &audioFormat
    };

    SLDataLocator_OutputMix outputLocator = {
        SL_DATALOCATOR_OUTPUTMIX,
        audioOutputMixObject
    };

    SLDataSink audioSink = {
        &outputLocator,
        nullptr
    };

    const SLInterfaceID interfaceIds[] = {
        SL_IID_ANDROIDSIMPLEBUFFERQUEUE
    };

    const SLboolean interfaceRequired[] = {
        SL_BOOLEAN_TRUE
    };

    result = (*audioEngine)->CreateAudioPlayer(
        audioEngine,
        &audioPlayerObject,
        &audioSource,
        &audioSink,
        1,
        interfaceIds,
        interfaceRequired
    );

    if (result != SL_RESULT_SUCCESS) {
        closeAudio();
        return false;
    }

    result = (*audioPlayerObject)->Realize(
        audioPlayerObject,
        SL_BOOLEAN_FALSE
    );

    if (result != SL_RESULT_SUCCESS) {
        closeAudio();
        return false;
    }

    result = (*audioPlayerObject)->GetInterface(
        audioPlayerObject,
        SL_IID_PLAY,
        &audioPlayInterface
    );

    if (result != SL_RESULT_SUCCESS) {
        closeAudio();
        return false;
    }

    result = (*audioPlayerObject)->GetInterface(
        audioPlayerObject,
        SL_IID_ANDROIDSIMPLEBUFFERQUEUE,
        &audioBufferQueue
    );

    if (result != SL_RESULT_SUCCESS) {
        closeAudio();
        return false;
    }

    result = (*audioBufferQueue)->RegisterCallback(
        audioBufferQueue,
        audioQueueCallback,
        nullptr
    );

    if (result != SL_RESULT_SUCCESS) {
        closeAudio();
        return false;
    }

    audioNextBuffer = 0;

    for (size_t i = 0; i < AUDIO_QUEUE_BUFFERS; ++i) {
        fillAudioBuffer(i);
    }

    {
        std::lock_guard<std::mutex> lock(audioCallbackMutex);
        audioCallbacksActive = 0;
        audioClosing = false;
        audioReady.store(true);
    }

    result = (*audioPlayInterface)->SetPlayState(
        audioPlayInterface,
        SL_PLAYSTATE_PLAYING
    );

    if (result != SL_RESULT_SUCCESS) {
        closeAudio();
        return false;
    }

    __android_log_print(
        ANDROID_LOG_INFO,
        LOG_TAG,
        "Áudio OpenSL ES iniciado: %.0f Hz",
        sampleRate
    );

    return true;
}

// --------------------------------------------------
// CICLO DE EMULAÇÃO
// --------------------------------------------------

static void stopEmulation() {
    emulationRunning.store(false);
    emulationSpeed.store(1.0f);
    emulationPaused.store(false);

    if (emulationThread.joinable()) {
        if (emulationThread.get_id() ==
            std::this_thread::get_id()) {
            emulationThread.detach();
        } else {
            emulationThread.join();
        }
    }
}

static void startEmulation(double fps) {
    stopEmulation();

    if (!gameLoaded || !coreRun) {
        return;
    }

    if (fps < 1.0 || fps > 1000.0) {
        fps = 60.0;
    }

    emulationPaused.store(false);
    emulationRunning.store(true);

    emulationThread = std::thread([fps]() {
        using Clock = std::chrono::steady_clock;

        auto nextFrame = Clock::now();
        auto nextSave = nextFrame + std::chrono::seconds(5);

        while (emulationRunning.load()) {
            if (emulationPaused.load()) {
                std::this_thread::sleep_for(
                    std::chrono::milliseconds(5)
                );
                nextFrame = Clock::now();
                continue;
            }

            if (!coreRun || !gameLoaded) {
                break;
            }

            {
                std::lock_guard<std::mutex> coreLock(coreExecutionMutex);
                if (!emulationRunning.load() || emulationPaused.load()) {
                    continue;
                }
                coreRun();
                const auto saveCheck = Clock::now();
                if (saveCheck >= nextSave) {
                    saveRamToDisk();
                    nextSave = saveCheck + std::chrono::seconds(5);
                }
            }

            const double effectiveFps = fps * std::clamp(
                static_cast<double>(emulationSpeed.load()), 1.0, 4.0
            );
            auto frameDuration =
                std::chrono::duration_cast<Clock::duration>(
                    std::chrono::duration<double>(1.0 / effectiveFps)
                );
            nextFrame += frameDuration;

            auto now = Clock::now();

            if (nextFrame > now) {
                std::this_thread::sleep_until(nextFrame);
            } else {
                nextFrame = now;
            }
        }

        emulationRunning.store(false);
    });
}

// --------------------------------------------------
// LIBRETRO
// --------------------------------------------------

static void coreLog(
    enum retro_log_level level,
    const char* format,
    ...
) {
    (void)level;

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
        case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION:
            if (data) {
                *static_cast<unsigned*>(data) = 0;
                return true;
            }
            return false;

        case RETRO_ENVIRONMENT_SET_VARIABLES:
            if (data) {
                auto* variables = static_cast<retro_variable*>(data);
                std::lock_guard<std::mutex> lock(coreOptionsMutex);
                for (retro_variable* item = variables; item && item->key; ++item) {
                    if (!item->value) continue;
                    std::string definition(item->value);
                    const size_t separator = definition.find(';');
                    if (separator == std::string::npos) continue;
                    std::string choices = definition.substr(separator + 1);
                    const size_t first = choices.find_first_not_of(" \\t");
                    if (first != std::string::npos) choices.erase(0, first);
                    const size_t end = choices.find('|');
                    std::string defaultValue = choices.substr(0, end);
                    if (!defaultValue.empty()) {
                        coreOptions[item->key] = defaultValue;
                    }
                }
                coreVariablesUpdated = true;
                return true;
            }
            return false;

        case RETRO_ENVIRONMENT_GET_VARIABLE:
            if (data) {
                auto* variable = static_cast<retro_variable*>(data);
                std::lock_guard<std::mutex> lock(coreOptionsMutex);
                auto found = coreOptions.find(variable->key ? variable->key : "");
                if (found == coreOptions.end()) return false;
                variable->value = found->second.c_str();
                return true;
            }
            return false;

        case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE:
            if (data) {
                std::lock_guard<std::mutex> lock(coreOptionsMutex);
                *static_cast<bool*>(data) = coreVariablesUpdated;
                coreVariablesUpdated = false;
                return true;
            }
            return false;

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
                    *static_cast<retro_pixel_format*>(data);

                if (format == RETRO_PIXEL_FORMAT_0RGB1555 ||
                    format == RETRO_PIXEL_FORMAT_RGB565 ||
                    format == RETRO_PIXEL_FORMAT_XRGB8888) {

                    currentPixelFormat = format;
                    videoLastFormat.store(
                        static_cast<int>(format)
                    );
                    return true;
                }
            }
            return false;

        default:
            return false;
    }
}

// --------------------------------------------------
// CONVERSÃO DE PIXELS
// --------------------------------------------------

static void convertPixel(
    const uint8_t* source,
    uint8_t* destination
) {
    uint8_t red = 0;
    uint8_t green = 0;
    uint8_t blue = 0;

    if (currentPixelFormat == RETRO_PIXEL_FORMAT_XRGB8888) {
        uint32_t pixel = 0;
        std::memcpy(&pixel, source, sizeof(pixel));

        red = (pixel >> 16) & 0xFF;
        green = (pixel >> 8) & 0xFF;
        blue = pixel & 0xFF;

    } else {
        uint16_t pixel = 0;
        std::memcpy(&pixel, source, sizeof(pixel));

        if (currentPixelFormat == RETRO_PIXEL_FORMAT_RGB565) {
            red = ((pixel >> 11) & 0x1F) * 255 / 31;
            green = ((pixel >> 5) & 0x3F) * 255 / 63;
            blue = (pixel & 0x1F) * 255 / 31;
        } else {
            red = ((pixel >> 10) & 0x1F) * 255 / 31;
            green = ((pixel >> 5) & 0x1F) * 255 / 31;
            blue = (pixel & 0x1F) * 255 / 31;
        }
    }

    destination[0] = red;
    destination[1] = green;
    destination[2] = blue;
    destination[3] = 255;
}

// --------------------------------------------------
// CALLBACK DE VÍDEO
// --------------------------------------------------

static void videoCallback(
    const void* data,
    unsigned width,
    unsigned height,
    size_t pitch
) {
    videoCallbacks.fetch_add(1);

    if (width == 0 || height == 0 ||
        width > 8192 || height > 8192) {
        videoNullFrames.fetch_add(1);
        return;
    }

    const bool duplicateFrame = (data == nullptr);

    size_t bytesPerPixel =
        currentPixelFormat == RETRO_PIXEL_FORMAT_XRGB8888
            ? 4 : 2;

    if (!duplicateFrame &&
        pitch < static_cast<size_t>(width) * bytesPerPixel) {
        videoNullFrames.fetch_add(1);
        return;
    }

    updateVideoGeometry(width, height);

    if (!duplicateFrame) {
        videoLastPitch.store(
            static_cast<unsigned>(
                std::min(pitch, static_cast<size_t>(UINT32_MAX))
            )
        );
    }

    videoLastFormat.store(static_cast<int>(currentPixelFormat));

    std::lock_guard<std::mutex> lock(videoMutex);

    const size_t rgbaSize =
        static_cast<size_t>(width) *
        static_cast<size_t>(height) * 4;

    if (duplicateFrame) {
        // Libretro permite data == nullptr para repetir o quadro anterior.
        if (lastVideoFrame.empty() ||
            lastVideoFrameWidth != width ||
            lastVideoFrameHeight != height ||
            lastVideoFrame.size() != rgbaSize) {
            videoNullFrames.fetch_add(1);
            return;
        }
    } else {
        const uint8_t* source =
            static_cast<const uint8_t*>(data);

        lastVideoFrame.resize(rgbaSize);

        for (unsigned y = 0; y < height; ++y) {
            const uint8_t* sourceRow = source +
                static_cast<size_t>(y) * pitch;

            uint8_t* destinationRow = lastVideoFrame.data() +
                static_cast<size_t>(y) *
                static_cast<size_t>(width) * 4;

            for (unsigned x = 0; x < width; ++x) {
                convertPixel(
                    sourceRow + static_cast<size_t>(x) * bytesPerPixel,
                    destinationRow + static_cast<size_t>(x) * 4
                );
            }
        }

        lastVideoFrameWidth = width;
        lastVideoFrameHeight = height;
    }

    if (!videoWindow) {
        videoWithoutSurface.fetch_add(1);
        return;
    }

    if (configuredWindowWidth != static_cast<int>(width) ||
        configuredWindowHeight != static_cast<int>(height)) {

        int result = ANativeWindow_setBuffersGeometry(
            videoWindow,
            static_cast<int32_t>(width),
            static_cast<int32_t>(height),
            WINDOW_FORMAT_RGBA_8888
        );

        videoLastGeometryResult.store(result);

        if (result != 0) {
            __android_log_print(
                ANDROID_LOG_ERROR,
                LOG_TAG,
                "Falha setBuffersGeometry: %d",
                result
            );
            return;
        }

        configuredWindowWidth = static_cast<int>(width);
        configuredWindowHeight = static_cast<int>(height);
    }

    ANativeWindow_Buffer buffer = {};

    int lockResult = ANativeWindow_lock(
        videoWindow,
        &buffer,
        nullptr
    );

    if (lockResult != 0) {
        videoLockFailures.fetch_add(1);
        return;
    }

    videoLastBufferWidth.store(buffer.width);
    videoLastBufferHeight.store(buffer.height);
    videoLastStride.store(buffer.stride);

    uint8_t* destination =
        static_cast<uint8_t*>(buffer.bits);

    if (!destination || buffer.stride <= 0 ||
        buffer.width <= 0 || buffer.height <= 0) {

        ANativeWindow_unlockAndPost(videoWindow);
        videoPostFailures.fetch_add(1);
        return;
    }

    // Limpa o buffer inteiro e desenha o quadro completo, preservando a proporção.
    // A cópia antiga limitava largura/altura com min(), podendo cortar o quadro
    // quando o buffer Android retornava dimensões diferentes das solicitadas.
    const size_t destinationPixels =
        static_cast<size_t>(buffer.stride) *
        static_cast<size_t>(buffer.height);
    std::memset(destination, 0, destinationPixels * 4);
    for (size_t pixel = 0; pixel < destinationPixels; ++pixel) {
        destination[pixel * 4 + 3] = 255;
    }

    unsigned renderWidth = static_cast<unsigned>(buffer.width);
    unsigned renderHeight = static_cast<unsigned>(buffer.height);
    const uint64_t targetAspectLeft =
        static_cast<uint64_t>(buffer.width) * height;
    const uint64_t targetAspectRight =
        static_cast<uint64_t>(buffer.height) * width;

    if (targetAspectLeft > targetAspectRight) {
        renderWidth = static_cast<unsigned>(
            static_cast<uint64_t>(buffer.height) * width / height
        );
    } else {
        renderHeight = static_cast<unsigned>(
            static_cast<uint64_t>(buffer.width) * height / width
        );
    }

    renderWidth = std::max(1u, std::min(
        renderWidth, static_cast<unsigned>(buffer.width)
    ));
    renderHeight = std::max(1u, std::min(
        renderHeight, static_cast<unsigned>(buffer.height)
    ));

    const unsigned offsetX =
        (static_cast<unsigned>(buffer.width) - renderWidth) / 2;
    const unsigned offsetY =
        (static_cast<unsigned>(buffer.height) - renderHeight) / 2;

    for (unsigned y = 0; y < renderHeight; ++y) {
        const unsigned sourceY = static_cast<unsigned>(
            static_cast<uint64_t>(y) * height / renderHeight
        );
        const uint8_t* sourceRow = lastVideoFrame.data() +
            static_cast<size_t>(sourceY) * width * 4;
        uint8_t* destinationRow = destination +
            (static_cast<size_t>(y + offsetY) * buffer.stride + offsetX) * 4;

        for (unsigned x = 0; x < renderWidth; ++x) {
            const unsigned sourceX = static_cast<unsigned>(
                static_cast<uint64_t>(x) * width / renderWidth
            );
            std::memcpy(
                destinationRow + static_cast<size_t>(x) * 4,
                sourceRow + static_cast<size_t>(sourceX) * 4,
                4
            );
        }
    }

    videoLastRenderWidth.store(static_cast<int>(renderWidth));
    videoLastRenderHeight.store(static_cast<int>(renderHeight));

    int postResult = ANativeWindow_unlockAndPost(videoWindow);

    if (postResult == 0) {
        videoPresentedFrames.fetch_add(1);
    } else {
        videoPostFailures.fetch_add(1);
    }
}

// --------------------------------------------------
// CALLBACKS DE ÁUDIO LIBRETRO
// --------------------------------------------------

static void audioCallback(int16_t left, int16_t right) {
    if (emulationSpeed.load() > 1.01f) return;
    int16_t samples[2] = { left, right };
    pushAudioSamples(samples, 2);
}

static size_t audioBatchCallback(
    const int16_t* data,
    size_t frames
) {
    if (!data || frames == 0) {
        return 0;
    }

    if (emulationSpeed.load() > 1.01f) return frames;
    pushAudioSamples(data, frames * 2);
    return frames;
}

// --------------------------------------------------
// CONTROLES
// --------------------------------------------------

static void inputPollCallback() {
}

static int16_t inputStateCallback(
    unsigned port,
    unsigned device,
    unsigned index,
    unsigned id
) {
    if (port != 0 ||
        device != RETRO_DEVICE_JOYPAD ||
        index != 0 ||
        id >= joypadButtons.size()) {
        return 0;
    }

    return joypadButtons[id].load() ? 1 : 0;
}

// --------------------------------------------------
// ENCERRAR SOMENTE O JOGO
// --------------------------------------------------

static void stopGameInternal() {
    stopEmulation();
    closeAudio();
    resetJoypad();
    {
        std::lock_guard<std::mutex> lock(coreExecutionMutex);
        if (gameLoaded) saveRamToDisk();
        if (gameLoaded && coreUnloadGame) coreUnloadGame();
        gameLoaded = false;
        gameData.clear();
    }
    activeSaveRamPath.clear();
    resetVideoGeometry();
}

// --------------------------------------------------
// ENCERRAMENTO COMPLETO DO NÚCLEO
// --------------------------------------------------

static void closeCore() {
    stopGameInternal();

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
    coreSerializeSize = nullptr;
    coreSerialize = nullptr;
    coreUnserialize = nullptr;
    coreGetMemoryData = nullptr;
    coreGetMemorySize = nullptr;
    coreCheatReset = nullptr;
    coreCheatSet = nullptr;

    systemInfo = {};
    { std::lock_guard<std::mutex> lock(coreOptionsMutex); coreOptions.clear(); coreVariablesUpdated = false; }
}

// --------------------------------------------------
// VERSÃO DO MOTOR
// --------------------------------------------------

extern "C"
JNIEXPORT jstring JNICALL
Java_com_sppl1_emulator_MainActivity_nativeGetVersion(
    JNIEnv* env,
    jobject
) {
    return env->NewStringUTF(
        "SPPL1 Native Engine 1.4 - Speed Control"
    );
}

// --------------------------------------------------
// RESOLUÇÃO ATUAL
// --------------------------------------------------

extern "C"
JNIEXPORT jintArray JNICALL
Java_com_sppl1_emulator_MainActivity_nativeGetVideoGeometry(
    JNIEnv* env,
    jobject
) {
    jint dimensions[2] = {
        static_cast<jint>(videoWidth.load()),
        static_cast<jint>(videoHeight.load())
    };

    jintArray result = env->NewIntArray(2);

    if (!result) {
        return nullptr;
    }

    env->SetIntArrayRegion(result, 0, 2, dimensions);
    return result;
}

// --------------------------------------------------
// DIAGNÓSTICOS DO VÍDEO
// Ordem:
// 0 callbacks
// 1 quadros apresentados
// 2 callbacks sem superfície
// 3 falhas de lock
// 4 falhas de apresentação
// 5 quadros nulos/inválidos
// 6 formato de pixel
// 7 último pitch
// 8 resultado setBuffersGeometry
// 9 largura do buffer
// 10 altura do buffer
// 11 stride
// 12 largura efetivamente renderizada
// 13 altura efetivamente renderizada
// --------------------------------------------------

extern "C"
JNIEXPORT jintArray JNICALL
Java_com_sppl1_emulator_MainActivity_nativeGetVideoDiagnostics(
    JNIEnv* env,
    jobject
) {
    jint values[14] = {
        static_cast<jint>(videoCallbacks.load()),
        static_cast<jint>(videoPresentedFrames.load()),
        static_cast<jint>(videoWithoutSurface.load()),
        static_cast<jint>(videoLockFailures.load()),
        static_cast<jint>(videoPostFailures.load()),
        static_cast<jint>(videoNullFrames.load()),
        static_cast<jint>(videoLastFormat.load()),
        static_cast<jint>(videoLastPitch.load()),
        static_cast<jint>(videoLastGeometryResult.load()),
        static_cast<jint>(videoLastBufferWidth.load()),
        static_cast<jint>(videoLastBufferHeight.load()),
        static_cast<jint>(videoLastStride.load()),
        static_cast<jint>(videoLastRenderWidth.load()),
        static_cast<jint>(videoLastRenderHeight.load())
    };

    jintArray result = env->NewIntArray(14);

    if (!result) {
        return nullptr;
    }

    env->SetIntArrayRegion(result, 0, 14, values);
    return result;
}

// --------------------------------------------------
// ESTADO DOS BOTÕES
// --------------------------------------------------

extern "C"
JNIEXPORT void JNICALL
Java_com_sppl1_emulator_MainActivity_nativeSetButtonState(
    JNIEnv*,
    jobject,
    jint button,
    jboolean pressed
) {
    if (button < 0 ||
        button >= static_cast<jint>(joypadButtons.size())) {
        return;
    }

    joypadButtons[button].store(pressed == JNI_TRUE);
}

// --------------------------------------------------
// PAUSAR / RETOMAR EMULAÇÃO
// --------------------------------------------------

extern "C"
JNIEXPORT void JNICALL
Java_com_sppl1_emulator_MainActivity_nativeSetEmulationPaused(
    JNIEnv*,
    jobject,
    jboolean paused
) {
    emulationPaused.store(paused == JNI_TRUE);
}

extern "C"
JNIEXPORT void JNICALL
Java_com_sppl1_emulator_MainActivity_nativeSetEmulationSpeed(
    JNIEnv*,
    jobject,
    jfloat speed
) {
    const float safeSpeed = std::clamp(speed, 1.0f, 4.0f);
    emulationSpeed.store(safeSpeed);
}

// --------------------------------------------------
// PARAR JOGO SEM DESCARREGAR O NÚCLEO
// --------------------------------------------------

extern "C"
JNIEXPORT jstring JNICALL
Java_com_sppl1_emulator_MainActivity_nativeStopGame(
    JNIEnv* env,
    jobject
) {
    stopGameInternal();

    return env->NewStringUTF(
        "Jogo encerrado. Núcleo permanece carregado."
    );
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_com_sppl1_emulator_MainActivity_nativeSetCoreOption(
    JNIEnv* env,
    jobject,
    jstring key,
    jstring value
) {
    if (!key || !value) return JNI_FALSE;
    const char* keyChars = env->GetStringUTFChars(key, nullptr);
    const char* valueChars = env->GetStringUTFChars(value, nullptr);
    if (!keyChars || !valueChars) {
        if (keyChars) env->ReleaseStringUTFChars(key, keyChars);
        if (valueChars) env->ReleaseStringUTFChars(value, valueChars);
        return JNI_FALSE;
    }
    bool updated = false;
    {
        std::lock_guard<std::mutex> executionLock(coreExecutionMutex);
        std::lock_guard<std::mutex> optionsLock(coreOptionsMutex);
        auto found = coreOptions.find(keyChars);
        if (found != coreOptions.end()) {
            found->second = valueChars;
            coreVariablesUpdated = true;
            updated = true;
        }
    }
    env->ReleaseStringUTFChars(key, keyChars);
    env->ReleaseStringUTFChars(value, valueChars);
    return updated ? JNI_TRUE : JNI_FALSE;
}

// --------------------------------------------------
// GRAVAR CARTÃO DE MEMÓRIA SOB DEMANDA
// --------------------------------------------------

extern "C"
JNIEXPORT jstring JNICALL
Java_com_sppl1_emulator_MainActivity_nativeFlushSaveRam(
    JNIEnv* env,
    jobject
) {
    std::lock_guard<std::mutex> lock(coreExecutionMutex);
    if (!gameLoaded) return env->NewStringUTF("Nenhum jogo carregado para salvar.");
    saveRamToDisk();
    return env->NewStringUTF(saveRamStatus.c_str());
}

// --------------------------------------------------
// SAVE STATES E CHEATS
// --------------------------------------------------

extern "C"
JNIEXPORT jstring JNICALL
Java_com_sppl1_emulator_MainActivity_nativeSaveState(
    JNIEnv* env,
    jobject,
    jstring path
) {
    if (!gameLoaded || !coreSerializeSize || !coreSerialize || !path) {
        return env->NewStringUTF("Save State não suportado pelo núcleo ou jogo não carregado.");
    }

    const char* chars = env->GetStringUTFChars(path, nullptr);
    if (!chars) return env->NewStringUTF("Caminho de salvamento inválido.");
    std::string filePath(chars);
    env->ReleaseStringUTFChars(path, chars);

    std::lock_guard<std::mutex> lock(coreExecutionMutex);
    const size_t size = coreSerializeSize();
    if (size == 0 || size > 256u * 1024u * 1024u) {
        return env->NewStringUTF("O núcleo informou um tamanho de estado inválido.");
    }

    std::vector<uint8_t> state(size);
    if (!coreSerialize(state.data(), state.size())) {
        return env->NewStringUTF("O núcleo não conseguiu criar o Save State.");
    }

    std::ofstream output(filePath, std::ios::binary | std::ios::trunc);
    if (!output) return env->NewStringUTF("Não foi possível criar o arquivo de estado.");
    output.write(reinterpret_cast<const char*>(state.data()),
                 static_cast<std::streamsize>(state.size()));
    if (!output.good()) return env->NewStringUTF("Falha ao gravar o Save State.");
    return env->NewStringUTF("Save State salvo com sucesso.");
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_sppl1_emulator_MainActivity_nativeLoadState(
    JNIEnv* env,
    jobject,
    jstring path
) {
    if (!gameLoaded || !coreUnserialize || !path) {
        return env->NewStringUTF("Load State não suportado pelo núcleo ou jogo não carregado.");
    }

    const char* chars = env->GetStringUTFChars(path, nullptr);
    if (!chars) return env->NewStringUTF("Caminho do estado inválido.");
    std::string filePath(chars);
    env->ReleaseStringUTFChars(path, chars);

    std::ifstream input(filePath, std::ios::binary);
    if (!input) return env->NewStringUTF("Nenhum Save State encontrado neste slot.");
    std::vector<uint8_t> state(
        (std::istreambuf_iterator<char>(input)),
        std::istreambuf_iterator<char>()
    );
    if (state.empty() || state.size() > 256u * 1024u * 1024u) {
        return env->NewStringUTF("Arquivo de estado vazio ou inválido.");
    }

    std::lock_guard<std::mutex> lock(coreExecutionMutex);
    const bool loaded = coreUnserialize(state.data(), state.size());
    return env->NewStringUTF(
        loaded ? "Save State carregado com sucesso."
               : "O núcleo recusou este arquivo de estado."
    );
}

extern "C"
JNIEXPORT void JNICALL
Java_com_sppl1_emulator_MainActivity_nativeSetCheat(
    JNIEnv* env,
    jobject,
    jint index,
    jboolean enabled,
    jstring code
) {
    if (!gameLoaded || !coreCheatSet || index < 0 || !code) return;
    const char* chars = env->GetStringUTFChars(code, nullptr);
    if (!chars) return;
    {
        std::lock_guard<std::mutex> lock(coreExecutionMutex);
        coreCheatSet(static_cast<unsigned>(index), enabled == JNI_TRUE, chars);
    }
    env->ReleaseStringUTFChars(code, chars);
}

extern "C"
JNIEXPORT void JNICALL
Java_com_sppl1_emulator_MainActivity_nativeResetCheats(
    JNIEnv*,
    jobject
) {
    if (!gameLoaded || !coreCheatReset) return;
    std::lock_guard<std::mutex> lock(coreExecutionMutex);
    coreCheatReset();
}

// --------------------------------------------------
// SUPERFÍCIE DE VÍDEO
// --------------------------------------------------

extern "C"
JNIEXPORT jstring JNICALL
Java_com_sppl1_emulator_MainActivity_nativeSetSurface(
    JNIEnv* env,
    jobject,
    jobject surface
) {
    ANativeWindow* newWindow = nullptr;

    if (surface) {
        newWindow = ANativeWindow_fromSurface(env, surface);

        if (!newWindow) {
            return env->NewStringUTF(
                "Erro ao conectar a superfície de vídeo."
            );
        }

        ANativeWindow_setBuffersGeometry(
            newWindow,
            0,
            0,
            WINDOW_FORMAT_RGBA_8888
        );
    }

    {
        std::lock_guard<std::mutex> lock(videoMutex);

        if (videoWindow) {
            ANativeWindow_release(videoWindow);
        }

        videoWindow = newWindow;

        configuredWindowWidth = 0;
        configuredWindowHeight = 0;
    }

    return env->NewStringUTF(
        newWindow
            ? "Superfície de vídeo conectada."
            : "Superfície de vídeo desconectada."
    );
}

// --------------------------------------------------
// DIRETÓRIOS
// --------------------------------------------------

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

// --------------------------------------------------
// CARREGAMENTO DO NÚCLEO
// --------------------------------------------------

extern "C"
JNIEXPORT jstring JNICALL
Java_com_sppl1_emulator_MainActivity_nativeLoadCore(
    JNIEnv* env,
    jobject,
    jstring path
) {
    closeCore();

    if (!path) {
        return env->NewStringUTF("Caminho do núcleo inválido.");
    }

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
    variable = reinterpret_cast<decltype(variable)>(dlsym(coreHandle, name)); \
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

    coreSerializeSize = reinterpret_cast<retro_serialize_size_fn>(
        dlsym(coreHandle, "retro_serialize_size")
    );
    coreSerialize = reinterpret_cast<retro_serialize_fn>(
        dlsym(coreHandle, "retro_serialize")
    );
    coreUnserialize = reinterpret_cast<retro_unserialize_fn>(
        dlsym(coreHandle, "retro_unserialize")
    );
    coreGetMemoryData = reinterpret_cast<retro_get_memory_data_fn>(
        dlsym(coreHandle, "retro_get_memory_data")
    );
    coreGetMemorySize = reinterpret_cast<retro_get_memory_size_fn>(
        dlsym(coreHandle, "retro_get_memory_size")
    );
    coreCheatReset = reinterpret_cast<retro_cheat_reset_fn>(
        dlsym(coreHandle, "retro_cheat_reset")
    );
    coreCheatSet = reinterpret_cast<retro_cheat_set_fn>(
        dlsym(coreHandle, "retro_cheat_set")
    );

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

    std::string result = "Núcleo carregado e inicializado.";

    result += "\nAPI Libretro: ";
    result += std::to_string(version);

    result += "\nNúcleo: ";
    result += systemInfo.library_name
        ? systemInfo.library_name : "Desconhecido";

    result += "\nVersão: ";
    result += systemInfo.library_version
        ? systemInfo.library_version : "Desconhecida";

    result += "\nExtensões: ";
    result += systemInfo.valid_extensions
        ? systemInfo.valid_extensions : "Não informadas";

    result += "\nRenderizador Android: preparado";
    result += "\nÁudio OpenSL ES: preparado";
    result += "\nControles virtuais: preparados";
    result += "\nDiagnóstico de vídeo: preparado";
    result += "\nPausa e encerramento: preparados";

    return env->NewStringUTF(result.c_str());
}

// --------------------------------------------------
// CARREGAMENTO DO JOGO
// --------------------------------------------------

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

    stopGameInternal();
    resetVideoDiagnostics();

    if (!path) {
        return env->NewStringUTF("Caminho do jogo inválido.");
    }

    const char* gamePath =
        env->GetStringUTFChars(path, nullptr);

    if (!gamePath) {
        return env->NewStringUTF("Caminho do jogo inválido.");
    }

    retro_game_info gameInfo = {};
    gameInfo.path = gamePath;

    if (!systemInfo.need_fullpath) {
        std::ifstream file(gamePath, std::ios::binary);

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

    const std::string requestedSavePath = makeSaveRamPath(gamePath);
    bool success = coreLoadGame(&gameInfo);

    env->ReleaseStringUTFChars(path, gamePath);

    if (!success) {
        gameData.clear();

        return env->NewStringUTF(
            "O núcleo recusou o arquivo do jogo."
        );
    }

    gameLoaded = true;
    activeSaveRamPath = requestedSavePath;
    loadRamFromDisk();

    retro_system_av_info avInfo = {};
    coreGetAVInfo(&avInfo);

    updateVideoGeometry(
        avInfo.geometry.base_width,
        avInfo.geometry.base_height
    );

    double fps = avInfo.timing.fps;
    double sampleRate = avInfo.timing.sample_rate;

    bool audioStarted = initializeAudio(sampleRate);

    startEmulation(fps);

    std::string result = "Jogo aceito pelo núcleo.";

    result += "\nLargura inicial: ";
    result += std::to_string(videoWidth.load());

    result += "\nAltura inicial: ";
    result += std::to_string(videoHeight.load());

    result += "\nTaxa de quadros: ";
    result += std::to_string(fps);

    result += "\nFrequência de áudio: ";
    result += std::to_string(sampleRate);

    result += "\nÁudio OpenSL ES: ";
    result += audioStarted ? "iniciado" : "indisponível";

    result += "\nControles virtuais: ativos";
    result += "\nDiagnóstico de vídeo: ativo";
    result += "\nCiclo de emulação: iniciado";

    return env->NewStringUTF(result.c_str());
}
