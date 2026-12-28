#ifndef FSEND_JNI_BRIDGE_H
#define FSEND_JNI_BRIDGE_H

#include <jni.h>
#include <jni_md.h>
#include <stdbool.h>
#include <stdint.h>

struct fsend_jni_target {
  JNIEnv *env;
  jobject callback;
  jmethodID on_event_mid;
  jmethodID on_accept_mid;
};

void fsend_jni_emit_event_take(const struct fsend_jni_target *target, char *event_json);

bool fsend_jni_ask_accept_take(const struct fsend_jni_target *target, char *offer_json);

JNIEXPORT jstring JNICALL Java_dev_johnrinehart_fsend_core_NativeBridge_rawInit(
    JNIEnv *env, jclass clazz, jint sdk_int, jstring config_json);

JNIEXPORT jstring JNICALL Java_dev_johnrinehart_fsend_core_NativeBridge_rawVersion(JNIEnv *env,
                                                                                   jclass clazz);

JNIEXPORT jboolean JNICALL Java_dev_johnrinehart_fsend_core_NativeBridge_rawValidateCode(
    JNIEnv *env, jclass clazz, jint flags, jstring code);

JNIEXPORT jstring JNICALL Java_dev_johnrinehart_fsend_core_NativeBridge_rawRunSession(
    JNIEnv *env, jclass clazz, jlong session_id, jstring req_json, jint is_send, jobject callback);

JNIEXPORT void JNICALL Java_dev_johnrinehart_fsend_core_NativeBridge_rawCancel(JNIEnv *env,
                                                                               jclass clazz,
                                                                               jlong session_id);

#endif
