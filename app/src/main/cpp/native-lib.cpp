#include <jni.h>
#include <string>
#include <algorithm>
#include <cstdint>

extern "C" JNIEXPORT jstring JNICALL
Java_com_zyvo_oracamera_imaging_NativeImagingEngine_nativeVersion(JNIEnv* env, jclass) {
    return env->NewStringUTF("ora-imaging-engine-1.0");
}

// Simple in-place Y-plane contrast/brightness adjust for NV21 buffer (demo-safe baseline).
extern "C" JNIEXPORT void JNICALL
Java_com_zyvo_oracamera_imaging_NativeImagingEngine_enhanceNv21(
        JNIEnv* env, jclass, jbyteArray data_, jint width, jint height,
        jfloat contrast, jfloat brightness) {
    if (data_ == nullptr) return;
    jsize len = env->GetArrayLength(data_);
    jbyte* data = env->GetByteArrayElements(data_, nullptr);
    if (!data) return;
    const int ySize = width * height;
    const int limit = std::min<int>(ySize, len);
    const float c = contrast;
    const float b = brightness;
    for (int i = 0; i < limit; i++) {
        int v = static_cast<uint8_t>(data[i]);
        int out = static_cast<int>((v - 128) * c + 128 + b);
        out = std::max(0, std::min(255, out));
        data[i] = static_cast<jbyte>(static_cast<uint8_t>(out));
    }
    env->ReleaseByteArrayElements(data_, data, 0);
}
