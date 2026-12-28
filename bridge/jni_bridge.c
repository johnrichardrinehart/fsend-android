#include "jni_bridge.h"

#include <jni.h>
#include <jni_md.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>

extern char *FsendGoInitJSON(int sdk_int, char *config_json);
extern char *FsendGoVersion(void);
extern int FsendGoValidateCode(char *code);
extern char *FsendGoRunSession(int64_t session_id, char *req_json, int is_send,
                               const struct fsend_jni_target *target);
extern void FsendGoCancel(int64_t session_id);

void fsend_jni_emit_event_take(const struct fsend_jni_target *target, char *event_json) {
  if (event_json == NULL) {
    return;
  }
  if (target == NULL || target->env == NULL || target->callback == NULL ||
      target->on_event_mid == NULL) {
    free(event_json);
    return;
  }
  JNIEnv *env = target->env;
  jstring jpayload = (*env)->NewStringUTF(env, event_json);
  free(event_json);
  if (jpayload == NULL) {
    if ((*env)->ExceptionCheck(env) == JNI_TRUE) {
      (*env)->ExceptionClear(env);
    }
    return;
  }
  (*env)->CallVoidMethod(env, target->callback, target->on_event_mid, jpayload);
  if ((*env)->ExceptionCheck(env) == JNI_TRUE) {
    (*env)->ExceptionClear(env);
  }
  (*env)->DeleteLocalRef(env, jpayload);
}

bool fsend_jni_ask_accept_take(const struct fsend_jni_target *target, char *offer_json) {
  if (offer_json == NULL) {
    return false;
  }
  if (target == NULL || target->env == NULL || target->callback == NULL ||
      target->on_accept_mid == NULL) {
    free(offer_json);
    return false;
  }
  JNIEnv *env = target->env;
  jstring jpayload = (*env)->NewStringUTF(env, offer_json);
  free(offer_json);
  if (jpayload == NULL) {
    if ((*env)->ExceptionCheck(env) == JNI_TRUE) {
      (*env)->ExceptionClear(env);
    }
    return false;
  }
  jboolean accepted =
      (*env)->CallBooleanMethod(env, target->callback, target->on_accept_mid, jpayload);
  if ((*env)->ExceptionCheck(env) == JNI_TRUE) {
    (*env)->ExceptionClear(env);
    accepted = JNI_FALSE;
  }
  (*env)->DeleteLocalRef(env, jpayload);
  return accepted == JNI_TRUE;
}

static jstring take_go_string(JNIEnv *env, char *str) {
  if (str == NULL) {
    return (*env)->NewStringUTF(env, "");
  }
  jstring out = (*env)->NewStringUTF(env, str);
  free(str);
  return out;
}

JNIEXPORT jstring JNICALL Java_dev_johnrinehart_fsend_core_NativeBridge_rawInit(
    JNIEnv *env, jclass clazz, jint sdk_int, jstring config_json) {
  (void)clazz;
  if (config_json == NULL) {
    return (*env)->NewStringUTF(env, "missing init config JSON");
  }
  const char *c_cfg = (*env)->GetStringUTFChars(env, config_json, NULL);
  if (c_cfg == NULL) {
    return (*env)->NewStringUTF(env, "failed to read init config JSON");
  }
  char *err_str = FsendGoInitJSON((int)sdk_int, (char *)c_cfg);
  (*env)->ReleaseStringUTFChars(env, config_json, c_cfg);
  return take_go_string(env, err_str);
}

JNIEXPORT jstring JNICALL Java_dev_johnrinehart_fsend_core_NativeBridge_rawVersion(JNIEnv *env,
                                                                                   jclass clazz) {
  (void)clazz;
  return take_go_string(env, FsendGoVersion());
}

JNIEXPORT jboolean JNICALL Java_dev_johnrinehart_fsend_core_NativeBridge_rawValidateCode(
    JNIEnv *env, jclass clazz, jint flags, jstring code) {
  (void)clazz;
  (void)flags;
  if (code == NULL) {
    return JNI_FALSE;
  }
  const char *c_code = (*env)->GetStringUTFChars(env, code, NULL);
  if (c_code == NULL) {
    return JNI_FALSE;
  }
  int valid = FsendGoValidateCode((char *)c_code);
  (*env)->ReleaseStringUTFChars(env, code, c_code);
  return valid != 0 ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL Java_dev_johnrinehart_fsend_core_NativeBridge_rawRunSession(
    JNIEnv *env, jclass clazz, jlong session_id, jstring req_json, jint is_send, jobject callback) {
  (void)clazz;
  if (req_json == NULL) {
    return (*env)->NewStringUTF(env, "missing request JSON");
  }
  struct fsend_jni_target target = {
      .env = env,
      .callback = callback,
      .on_event_mid = NULL,
      .on_accept_mid = NULL,
  };
  if (callback != NULL) {
    jclass cb_cls = (*env)->GetObjectClass(env, callback);
    if (cb_cls != NULL) {
      target.on_event_mid = (*env)->GetMethodID(env, cb_cls, "onEvent", "(Ljava/lang/String;)V");
      if ((*env)->ExceptionCheck(env) == JNI_TRUE) {
        (*env)->ExceptionClear(env);
        target.on_event_mid = NULL;
      }
      target.on_accept_mid = (*env)->GetMethodID(env, cb_cls, "onAccept", "(Ljava/lang/String;)Z");
      if ((*env)->ExceptionCheck(env) == JNI_TRUE) {
        (*env)->ExceptionClear(env);
        target.on_accept_mid = NULL;
      }
      (*env)->DeleteLocalRef(env, cb_cls);
    }
  }

  const char *c_req = (*env)->GetStringUTFChars(env, req_json, NULL);
  if (c_req == NULL) {
    return (*env)->NewStringUTF(env, "failed to read request JSON");
  }
  char *err_str = FsendGoRunSession((int64_t)session_id, (char *)c_req, (int)is_send, &target);
  (*env)->ReleaseStringUTFChars(env, req_json, c_req);
  return take_go_string(env, err_str);
}

JNIEXPORT void JNICALL Java_dev_johnrinehart_fsend_core_NativeBridge_rawCancel(JNIEnv *env,
                                                                               jclass clazz,
                                                                               jlong session_id) {
  (void)env;
  (void)clazz;
  FsendGoCancel((int64_t)session_id);
}
