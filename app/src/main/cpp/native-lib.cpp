#include <jni.h>
#include <string>
#include <dlfcn.h>

static void* coreHandle = nullptr;

extern "C"
JNIEXPORT jstring JNICALL
Java_com_sppl1_emulator_MainActivity_nativeGetVersion(
        JNIEnv* env,
        jobject) {

    std::string version = "SPPL1 Native Engine 0.1";
    return env->NewStringUTF(version.c_str());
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

    coreHandle = dlopen(corePath, RTLD_NOW | RTLD_LOCAL);

    env->ReleaseStringUTFChars(path, corePath);

    if (coreHandle == nullptr) {
        const char* error = dlerror();
        std::string message = "Erro ao carregar núcleo: ";
        message += error ? error : "desconhecido";
        return env->NewStringUTF(message.c_str());
    }

    using ApiVersion = unsigned (*)();

    auto apiVersion = reinterpret_cast<ApiVersion>(
        dlsym(coreHandle, "retro_api_version")
    );

    if (apiVersion == nullptr) {
        dlclose(coreHandle);
        coreHandle = nullptr;
        return env->NewStringUTF(
            "Biblioteca aberta, mas a função Libretro não foi encontrada."
        );
    }

    std::string message = "PCSX-ReARMed carregado! Libretro API: ";
    message += std::to_string(apiVersion());

    return env->NewStringUTF(message.c_str());
}
