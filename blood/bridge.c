#include <jni.h>
#include "seliaink.h"

JNIEXPORT jint JNICALL Java_com_majkeylab_seliadocs_editor_StrokeKernel_version(
    JNIEnv *env, jobject self) {
    (void)env;
    (void)self;
    return 1;
}

// Do not pin the heap with GetPrimitiveArrayCritical during a long gesture.
// Zero means the caller must discard the result and retry with Kotlin.
JNIEXPORT jint JNICALL Java_com_majkeylab_seliadocs_editor_StrokeKernel_evaluate(
    JNIEnv *env, jobject self, jfloatArray path, jfloatArray gesture,
    jfloat radius, jboolean lasso, jbyteArray mask) {
    (void)self;
    if (!path || !gesture || (mask && lasso)) return 0;
    jsize n = (*env)->GetArrayLength(env, path);
    jsize m = (*env)->GetArrayLength(env, gesture);
    jsize count = mask ? (*env)->GetArrayLength(env, mask) : 0;
    jfloat *p = (*env)->GetFloatArrayElements(env, path, NULL);
    if (!p) return 0;
    jfloat *g = (*env)->GetFloatArrayElements(env, gesture, NULL);
    jint result = 0;
    if (g) {
        if (mask) {
            jbyte *bits = (*env)->GetByteArrayElements(env, mask, NULL);
            if (bits) {
                result = erase_mask(p, n, g, m, radius, (uint8_t *)bits, count);
                (*env)->ReleaseByteArrayElements(env, mask, bits, result == 1 ? 0 : JNI_ABORT);
            }
        } else {
            result = stroke_query(p, n, g, m, radius, lasso == JNI_TRUE);
        }
        (*env)->ReleaseFloatArrayElements(env, gesture, g, JNI_ABORT);
    }
    (*env)->ReleaseFloatArrayElements(env, path, p, JNI_ABORT);
    return result;
}
