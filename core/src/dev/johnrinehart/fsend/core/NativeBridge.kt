package dev.johnrinehart.fsend.core

object NativeBridge {
    interface Callback {
        fun onEvent(eventJson: String)

        fun onAccept(offerJson: String): Boolean
    }

    @Volatile
    var isLibraryLoaded: Boolean = false
        private set

    val loaded: Boolean by lazy {
        System.loadLibrary("fsend_jni")
        isLibraryLoaded = true
        true
    }

    @JvmStatic external fun rawInit(sdkInt: Int, configJson: String): String

    @JvmStatic external fun rawVersion(): String

    @JvmStatic external fun rawValidateCode(flags: Int, code: String): Boolean

    @JvmStatic external fun rawEncodeQr(flags: Int, payload: String): String

    @JvmStatic
    external fun rawDecodeQrGrayscale(width: Int, lumaBytes: ByteArray, height: Int): String

    @JvmStatic
    external fun rawRunSession(
        sessionId: Long,
        reqJson: String,
        isSend: Int,
        callback: Callback,
    ): String

    @JvmStatic external fun rawCancel(sessionId: Long)
}

fun NativeBridge.load() {
    check(loaded)
}

fun NativeBridge.nativeVersion(): String {
    check(loaded)
    return rawVersion()
}

fun NativeBridge.nativeInit(filesDir: String, cacheDir: String, sdkInt: Int): String {
    check(loaded)
    return rawInit(sdkInt, BridgeCodec.encodeInitConfig(filesDir, cacheDir))
}

fun NativeBridge.nativeValidateCode(code: String): Boolean {
    check(loaded)
    return rawValidateCode(0, code)
}

fun NativeBridge.nativeEncodeQr(payload: String): String {
    check(loaded)
    return rawEncodeQr(0, payload)
}

fun NativeBridge.nativeDecodeQrGrayscale(lumaBytes: ByteArray, width: Int, height: Int): String {
    check(loaded)
    return rawDecodeQrGrayscale(width, lumaBytes, height)
}

fun NativeBridge.nativeCancel(sessionId: Long) {
    check(loaded)
    rawCancel(sessionId)
}

fun NativeBridge.nativeRunSend(
    sessionId: Long,
    reqJson: String,
    callback: NativeBridge.Callback,
): String {
    check(loaded)
    return rawRunSession(sessionId, reqJson, 1, callback)
}

fun NativeBridge.nativeRunReceive(
    sessionId: Long,
    reqJson: String,
    callback: NativeBridge.Callback,
): String {
    check(loaded)
    return rawRunSession(sessionId, reqJson, 0, callback)
}
