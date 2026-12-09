#include "prores_export.h"

#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <libavutil/error.h>

typedef struct {
    JNIEnv *env;
    jobject callback;
    jmethodID report;
} ProgressCallback;

static int report(void *opaque, int percent) {
    ProgressCallback *progress = opaque;
    JNIEnv *env = progress->env;
    if ((*env)->ExceptionCheck(env)) return 0;
    jboolean keep_going = (*env)->CallBooleanMethod(env, progress->callback, progress->report, (jint) percent);
    return !(*env)->ExceptionCheck(env) && keep_going;
}

static char *copy_path(JNIEnv *env, jbyteArray bytes) {
    jsize size = (*env)->GetArrayLength(env, bytes);
    if (size < 1) return NULL;
    char *path = malloc((size_t) size + 1);
    if (!path) return NULL;
    (*env)->GetByteArrayRegion(env, bytes, 0, size, (jbyte *) path);
    if ((*env)->ExceptionCheck(env) || memchr(path, 0, (size_t) size)) {
        free(path);
        return NULL;
    }
    path[size] = '\0';
    return path;
}

JNIEXPORT jstring JNICALL Java_com_aftab_gradelab_editor_ProResEncoder_encodeNative(
    JNIEnv *env, jobject encoder, jbyteArray source, jbyteArray destination, jboolean hq,
    jboolean fast_start, jint proxy_edge, jobject callback) {
    (void) encoder;
    char *input = copy_path(env, source);
    char *output = (*env)->ExceptionCheck(env) ? NULL : copy_path(env, destination);
    int result = AVERROR(EINVAL);
    if (input && output && callback) {
        jclass type = (*env)->GetObjectClass(env, callback);
        ProgressCallback progress = {env, callback, type ? (*env)->GetMethodID(env, type, "report", "(I)Z") : NULL};
        if (progress.report) {
            result = proxy_edge ?
                (proxy_edge < 0 ? gradelab_camera_proxy(input, output, -proxy_edge, report, &progress)
                    : gradelab_log_proxy(input, output, proxy_edge, report, &progress)) :
                gradelab_prores_export(input, output, hq, fast_start, report, &progress);
        }
        if (type) (*env)->DeleteLocalRef(env, type);
    }
    free(output);
    free(input);
    if (result >= 0 || (*env)->ExceptionCheck(env)) return NULL;
    char error[AV_ERROR_MAX_STRING_SIZE];
    av_strerror(result, error, sizeof(error));
    return (*env)->NewStringUTF(env, error);
}

JNIEXPORT jboolean JNICALL Java_com_aftab_gradelab_editor_ProResEncoder_hasLogSourceEncoder(
    JNIEnv *env, jobject encoder) {
    (void) env;
    (void) encoder;
    return gradelab_log_proxy_available() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jlongArray JNICALL Java_com_aftab_gradelab_editor_ProResEncoder_inspectNative(
    JNIEnv *env, jobject encoder, jbyteArray source) {
    (void) encoder;
    char *path = copy_path(env, source);
    if (!path) return NULL;
    int64_t info[ProResInfoCount] = {0};
    int result = gradelab_prores_inspect(path, info);
    free(path);
    if (result < 0) return NULL;
    jlong values[ProResInfoCount];
    for (int index = 0; index < ProResInfoCount; index++) values[index] = (jlong) info[index];
    jlongArray output = (*env)->NewLongArray(env, ProResInfoCount);
    if (output) (*env)->SetLongArrayRegion(env, output, 0, ProResInfoCount, values);
    return output;
}
