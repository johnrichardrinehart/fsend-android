#include "jni_bridge.h"

#include <jni.h>
#include <jni_md.h>
#include <quirc.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>

extern char *FsendGoInitJSON(int sdk_int, char *config_json);
extern char *FsendGoVersion(void);
extern int FsendGoValidateCode(char *code);
extern char *FsendGoEncodeQR(char *payload);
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

static char *quirc_try_pass(struct quirc *qr, const uint8_t *luma, size_t count, bool invert) {
  uint8_t *buf = quirc_begin(qr, NULL, NULL);
  if (buf == NULL) {
    return NULL;
  }
  if (invert) {
    for (size_t i = 0; i < count; i++) {
      buf[i] = (uint8_t)(255U - luma[i]);
    }
  } else {
    for (size_t i = 0; i < count; i++) {
      buf[i] = luma[i];
    }
  }
  quirc_end(qr);

  int found = quirc_count(qr);
  if (found <= 0) {
    return NULL;
  }
  struct quirc_code *code = (struct quirc_code *)calloc(1U, sizeof(*code));
  struct quirc_data *data = (struct quirc_data *)calloc(1U, sizeof(*data));
  if (code == NULL || data == NULL) {
    free(code);
    free(data);
    return NULL;
  }
  char *decoded = NULL;
  for (int i = 0; i < found; i++) {
    quirc_extract(qr, i, code);
    quirc_decode_error_t err = quirc_decode(code, data);
    if (err == QUIRC_ERROR_DATA_ECC) {
      quirc_flip(code);
      err = quirc_decode(code, data);
    }
    if (err == QUIRC_SUCCESS && data->payload_len > 0 && data->payload_len < QUIRC_MAX_PAYLOAD) {
      size_t plen = (size_t)data->payload_len;
      decoded = (char *)malloc(plen + 1U);
      if (decoded != NULL) {
        for (size_t k = 0; k < plen; k++) {
          decoded[k] = (char)data->payload[k];
        }
        decoded[plen] = '\0';
      }
      break;
    }
  }
  free(code);
  free(data);
  return decoded;
}

char *fsend_quirc_decode_luma(const uint8_t *luma, int width, int height) {
  if (luma == NULL || width <= 0 || height <= 0 || width > 4096 || height > 4096) {
    return NULL;
  }
  struct quirc *qr = quirc_new();
  if (qr == NULL) {
    return NULL;
  }
  if (quirc_resize(qr, width, height) < 0) {
    quirc_destroy(qr);
    return NULL;
  }
  size_t count = (size_t)width * (size_t)height;
  char *decoded = quirc_try_pass(qr, luma, count, false);
  if (decoded == NULL) {
    decoded = quirc_try_pass(qr, luma, count, true);
  }
  quirc_destroy(qr);
  return decoded;
}

JNIEXPORT jstring JNICALL Java_dev_johnrinehart_fsend_core_NativeBridge_rawEncodeQr(
    JNIEnv *env, jclass clazz, jint flags, jstring payload) {
  (void)clazz;
  (void)flags;
  if (payload == NULL) {
    return (*env)->NewStringUTF(env, "");
  }
  const char *c_payload = (*env)->GetStringUTFChars(env, payload, NULL);
  if (c_payload == NULL) {
    return (*env)->NewStringUTF(env, "");
  }
  char *encoded = FsendGoEncodeQR((char *)c_payload);
  (*env)->ReleaseStringUTFChars(env, payload, c_payload);
  return take_go_string(env, encoded);
}

JNIEXPORT jstring JNICALL Java_dev_johnrinehart_fsend_core_NativeBridge_rawDecodeQrGrayscale(
    JNIEnv *env, jclass clazz, jint width, jbyteArray luma_bytes, jint height) {
  (void)clazz;
  if (luma_bytes == NULL || width <= 0 || height <= 0 || width > 4096 || height > 4096) {
    return (*env)->NewStringUTF(env, "");
  }
  jsize arr_len = (*env)->GetArrayLength(env, luma_bytes);
  int64_t needed = (int64_t)width * (int64_t)height;
  if ((int64_t)arr_len < needed) {
    return (*env)->NewStringUTF(env, "");
  }
  jbyte *elems = (*env)->GetByteArrayElements(env, luma_bytes, NULL);
  if (elems == NULL) {
    return (*env)->NewStringUTF(env, "");
  }
  char *decoded = fsend_quirc_decode_luma((const uint8_t *)elems, (int)width, (int)height);
  (*env)->ReleaseByteArrayElements(env, luma_bytes, elems, JNI_ABORT);
  return take_go_string(env, decoded);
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
