#include <jni.h>

extern "C" JNIEXPORT jstring JNICALL
Java_com_subs_app_MainActivityKt_nativeEngineVersion(JNIEnv* env, jclass) {
    return env->NewStringUTF("0.1.0 / scaffold");
}
