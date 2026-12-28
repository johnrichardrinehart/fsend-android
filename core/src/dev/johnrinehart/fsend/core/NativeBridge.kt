package dev.johnrinehart.fsend.core

object NativeBridge {
    interface Callback {
        fun onEvent(eventJson: String)

        fun onAccept(offerJson: String): Boolean
    }

    val loaded: Boolean by lazy {
        System.loadLibrary("fsend_jni")
        true
    }

    val version: String
        get() {
            check(loaded)
            return rawVersion()
        }

    fun nativeInit(filesDir: String, cacheDir: String, sdkInt: Int): String {
        check(loaded)
        return rawInit(sdkInt, BridgeCodec.encodeInitConfig(filesDir, cacheDir))
    }

    fun nativeValidateCode(code: String): Boolean {
        check(loaded)
        return rawValidateCode(0, code)
    }

    fun nativeRun(sessionId: Long, reqJson: String, isSend: Boolean, callback: Callback): String {
        check(loaded)
        return rawRunSession(sessionId, reqJson, if (isSend) 1 else 0, callback)
    }

    fun nativeCancel(sessionId: Long) {
        check(loaded)
        rawCancel(sessionId)
    }

    @JvmStatic private external fun rawInit(sdkInt: Int, configJson: String): String

    @JvmStatic private external fun rawVersion(): String

    @JvmStatic private external fun rawValidateCode(flags: Int, code: String): Boolean

    @JvmStatic
    private external fun rawRunSession(
        sessionId: Long,
        reqJson: String,
        isSend: Int,
        callback: Callback,
    ): String

    @JvmStatic private external fun rawCancel(sessionId: Long)
}

fun NativeBridge.load() {
    check(loaded)
}

fun NativeBridge.nativeVersion(): String = version

fun NativeBridge.nativeRunSend(
    sessionId: Long,
    reqJson: String,
    callback: NativeBridge.Callback,
): String = nativeRun(sessionId, reqJson, isSend = true, callback = callback)

fun NativeBridge.nativeRunReceive(
    sessionId: Long,
    reqJson: String,
    callback: NativeBridge.Callback,
): String = nativeRun(sessionId, reqJson, isSend = false, callback = callback)
