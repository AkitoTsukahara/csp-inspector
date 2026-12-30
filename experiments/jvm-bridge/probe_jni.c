#include <jni.h>
#include <stdint.h>

extern uint32_t csp_bridge_probe(uint32_t dynamic);

JNIEXPORT jint JNICALL Java_BridgeProbe_nativeProbe(JNIEnv *env, jclass type, jint dynamic) {
    (void)env;
    (void)type;
    return (jint)csp_bridge_probe((uint32_t)dynamic);
}
