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

extern int32_t csp_bridge_inline(const uint8_t *data, size_t length, uint32_t flags);
typedef int32_t (*EvaluateFn)(const uint8_t *, size_t, uint32_t);

static jint evaluate_buffer(JNIEnv *env, jbyteArray request, jint flags, EvaluateFn evaluate) {
    if (request == NULL || flags < 0) {
        return -1;
    }
    jsize size = (*env)->GetArrayLength(env, request);
    if (size <= 0 || size > 64 * 1024) {
        return -1;
    }
    jbyte *data = malloc((size_t)size);
    if (data == NULL) {
        return -3;
    }
    (*env)->GetByteArrayRegion(env, request, 0, size, data);
    jint result = -3;
    if (!(*env)->ExceptionCheck(env)) {
        result = (jint)evaluate((const uint8_t *)data, (size_t)size, (uint32_t)flags);
    }
    free(data);
    return result;
}

JNIEXPORT jint JNICALL Java_BridgeProbe_nativeEvaluate(
        JNIEnv *env, jclass type, jbyteArray request, jint dynamic) {
    (void)type;
    return evaluate_buffer(env, request, dynamic, csp_bridge_evaluate);
}

JNIEXPORT jint JNICALL Java_BridgeProbe_nativeInline(
        JNIEnv *env, jclass type, jbyteArray request, jint flags) {
    (void)type;
    return evaluate_buffer(env, request, flags, csp_bridge_inline);
}

extern int32_t csp_bridge_external(const uint8_t *data, size_t length, uint32_t flags);

JNIEXPORT jint JNICALL Java_BridgeProbe_nativeExternal(
        JNIEnv *env, jclass type, jbyteArray request, jint flags) {
    (void)type;
    return evaluate_buffer(env, request, flags, csp_bridge_external);
}

JNIEXPORT jint JNICALL Java_dev_cspinspector_adapter_nativecore_RustBindings_evaluate(
        JNIEnv *env, jclass type, jbyteArray request, jint dynamic) {
    return Java_BridgeProbe_nativeEvaluate(env, type, request, dynamic);
}

JNIEXPORT jint JNICALL Java_dev_cspinspector_adapter_nativecore_RustBindings_inline(
        JNIEnv *env, jclass type, jbyteArray request, jint flags) {
    return Java_BridgeProbe_nativeInline(env, type, request, flags);
}

JNIEXPORT jint JNICALL Java_dev_cspinspector_adapter_nativecore_RustBindings_external(
        JNIEnv *env, jclass type, jbyteArray request, jint flags) {
    return Java_BridgeProbe_nativeExternal(env, type, request, flags);
}
