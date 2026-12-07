#include <android/data_space.h>
#include <android/native_window_jni.h>
#include <dlfcn.h>
#include <stdint.h>

typedef int32_t (*SetDataspace)(ANativeWindow *, int32_t);
typedef int32_t (*GetDataspace)(ANativeWindow *);

JNIEXPORT jboolean JNICALL
Java_cn_shiguang_tv_HdrWindow_nativeTag(JNIEnv *env, jclass cls, jobject output, jint transfer) {
    (void)cls;
    if (!output || (transfer != 7 && transfer != 6)) return JNI_FALSE;
    // Resolve API 28 symbols lazily to keep this library loadable at minSdk 26.
    ANativeWindow *window = ANativeWindow_fromSurface(env, output);
    if (!window) return JNI_FALSE;
    int ok = 0;
    void *lib = dlopen("libnativewindow.so", RTLD_NOW | RTLD_LOCAL);
    if (lib) {
        SetDataspace set = (SetDataspace)dlsym(lib, "ANativeWindow_setBuffersDataSpace");
        GetDataspace get = (GetDataspace)dlsym(lib, "ANativeWindow_getBuffersDataSpace");
        // MediaFormat transfer values differ from ADataSpace's bit field values.
        const int32_t target = transfer == 7 ? ADATASPACE_BT2020_HLG : ADATASPACE_BT2020_PQ;
        ok = set && get && set(window, target) == 0 && get(window) == target;
        dlclose(lib);
    }
    ANativeWindow_release(window);
    return ok ? JNI_TRUE : JNI_FALSE;
}
