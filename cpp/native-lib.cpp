
#include <jni.h>
#include <string>

extern "C"
JNIEXPORT jstring JNICALL
Java_com_sppl1_emulator_MainActivity_nativeGetVersion(
        JNIEnv* env,
        jobject /* this */) {

    std::string version = "SPPL1 Native Engine 0.1";

    return env->NewStringUTF(version.c_str());
}
