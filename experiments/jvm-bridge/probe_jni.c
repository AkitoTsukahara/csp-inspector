#include <jni.h>
#include <stdint.h>

extern uint32_t csp_bridge_probe(uint32_t dynamic);

JNIEXPORT jint JNICALL Java_BridgeProbe_nativeProbe(JNIEnv *env, jclass type, jint dynamic) {
    (void)env;
    (void)type;
    return (jint)csp_bridge_probe((uint32_t)dynamic);
}

#include <stdlib.h>

extern int32_t csp_bridge_evaluate(const uint8_t *data, size_t length, uint32_t dynamic);

JNIEXPORT jint JNICALL Java_BridgeProbe_nativeEvaluate(
        JNIEnv *env, jclass type, jbyteArray policy, jint dynamic) {
    (void)type;
    if (policy == NULL || dynamic < 0 || dynamic > 1) {
        return -1;
    }
    jsize size = (*env)->GetArrayLength(env, policy);
    if (size <= 0 || size > 64 * 1024) {
        return -1;
    }
    jbyte *data = malloc((size_t)size);
    if (data == NULL) {
        return -3;
    }
    (*env)->GetByteArrayRegion(env, policy, 0, size, data);
    jint result = -3;
    if (!(*env)->ExceptionCheck(env)) {
        result = (jint)csp_bridge_evaluate((const uint8_t *)data, (size_t)size, (uint32_t)dynamic);
    }
    free(data);
    return result;
}
