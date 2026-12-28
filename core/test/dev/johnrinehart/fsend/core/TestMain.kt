package dev.johnrinehart.fsend.core

import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val PAYLOAD_REPEATS = 1024
private const val CODE_WAIT_SECONDS = 20L
private const val CLI_WAIT_SECONDS = 30L
private const val SERVER_READY_ATTEMPTS = 50
private const val SERVER_POLL_MS = 50L
private const val SAMPLE_KIB_BYTES = 2048L

fun main() {
    testJsonCodec()
    val fsendBin = System.getenv("FSEND_CLI_BIN")
    if (!fsendBin.isNullOrBlank()) {
        runCliInteropSuite(fsendBin)
    }
    println("All fsend-android core and interop tests passed.")
}

private fun testJsonCodec() {
    val req =
        SendRequest(
            paths = listOf("/tmp/a \"quote\".txt", "/tmp/b\\slash.bin"),
            text = "line1\nline2",
            deviceName = "Pixel 11 Pro XL",
            localOnly = true,
        )
    val encoded = BridgeCodec.encodeSendRequest(req)
    assertTrue(encoded.contains("\"localOnly\":true"))

    val ev =
        BridgeCodec.decodeEvent(
            "{\"type\":\"done\",\"phase\":\"completed\",\"peer\":\"framie\"," +
                "\"files\":[\"/tmp/x\"],\"bytes\":2048,\"totalBytes\":2048,\"verifiedFiles\":1}"
        )
    assertEquals("done", ev.type)
    assertEquals("framie", ev.peer)
    assertEquals(listOf("/tmp/x"), ev.files)
    assertEquals(1, ev.verifiedFiles)

    val offer =
        BridgeCodec.decodeOffer(
            "{\"peer\":\"framie\",\"displayName\":\"report.pdf\",\"route\":\"Direct\"," +
                "\"isText\":false,\"hasPassword\":false,\"fileCount\":1,\"totalBytes\":4096," +
                "\"files\":[{\"path\":\"report.pdf\",\"size\":4096,\"status\":\"new\"}]}"
        )
    assertEquals("report.pdf", offer.displayName)
    assertEquals(1, offer.files.size)
    assertEquals("2.0 KiB", BridgeCodec.formatBytes(SAMPLE_KIB_BYTES))
    assertEquals("shared-file.bin", BridgeCodec.sanitizeFileName(".."))
}

private fun pickFreeTcpPort(): Int =
    ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }

private fun pickFreeUdpPort(): Int =
    DatagramSocket(0, InetAddress.getByName("127.0.0.1")).use { it.localPort }

private fun runCliInteropSuite(fsendBin: String) {
    val workDir = Files.createTempDirectory("fsend-interop-").toFile()
    NativeBridge.load()
    val initErr =
        NativeBridge.nativeInit(
            File(workDir, "files").absolutePath,
            File(workDir, "cache").absolutePath,
            0,
        )
    assertEquals("", initErr)
    assertTrue(NativeBridge.nativeVersion().contains("fsend"))
    assertFalse(NativeBridge.nativeValidateCode("invalid-code"))

    val httpPort = pickFreeTcpPort()
    val relayPort = pickFreeUdpPort()
    val serverAddr = "http://127.0.0.1:$httpPort"
    val serverHome = File(workDir, "srv-home").apply { mkdirs() }
    val serverProc =
        ProcessBuilder(fsendBin, "server")
            .apply {
                environment()["HOME"] = serverHome.absolutePath
                environment()["XDG_CONFIG_HOME"] = File(serverHome, "cfg").absolutePath
                environment()["XDG_CACHE_HOME"] = File(serverHome, "cache").absolutePath
                environment()["FSEND_SERVER_ADDR"] = "127.0.0.1:$httpPort"
                environment()["FSEND_RELAY_ADDR"] = "127.0.0.1:$relayPort"
            }
            .redirectErrorStream(true)
            .start()
    try {
        waitForPort(httpPort)
        verifyJniSendToCliReceive(fsendBin, serverAddr, workDir)
        verifyCliSendToJniReceive(fsendBin, serverAddr, workDir)
        verifyCliTextToJniReceive(fsendBin, serverAddr, workDir)
    } finally {
        serverProc.destroyForcibly()
        workDir.deleteRecursively()
    }
}

private fun waitForPort(port: Int) {
    repeat(SERVER_READY_ATTEMPTS) {
        val connected =
            try {
                java.net.Socket("127.0.0.1", port).use { true }
            } catch (_: java.io.IOException) {
                false
            }
        if (connected) {
            return
        }
        Thread.sleep(SERVER_POLL_MS)
    }
    error("Timed out waiting for local fsend server on port $port")
}

private fun verifyJniSendToCliReceive(fsendBin: String, serverAddr: String, workDir: File) {
    val srcDir = File(workDir, "jni-send").apply { mkdirs() }
    val dstDir = File(workDir, "cli-recv").apply { mkdirs() }
    val payload = "kotlin-jni-to-fsend-cli-payload\n".repeat(PAYLOAD_REPEATS).encodeToByteArray()
    val srcFile = File(srcDir, "from-android.bin").apply { writeBytes(payload) }

    val codeRef = AtomicReference<String>()
    val codeLatch = CountDownLatch(1)
    val sendErrRef = AtomicReference<String>()

    val senderThread = Thread {
        val reqJson =
            BridgeCodec.encodeSendRequest(
                SendRequest(
                    paths = listOf(srcFile.absolutePath),
                    server = serverAddr,
                    deviceName = "android-test",
                )
            )
        val err =
            NativeBridge.nativeRunSend(
                1L,
                reqJson,
                object : NativeBridge.Callback {
                    override fun onEvent(eventJson: String) {
                        val ev = BridgeCodec.decodeEvent(eventJson)
                        if (ev.type == "code") {
                            codeRef.set(ev.code)
                            codeLatch.countDown()
                        }
                    }

                    override fun onAccept(offerJson: String): Boolean = true
                },
            )
        sendErrRef.set(err)
    }
    senderThread.start()
    assertTrue(
        codeLatch.await(CODE_WAIT_SECONDS, TimeUnit.SECONDS),
        "Timed out waiting for JNI code",
    )
    val code = assertNotNull(codeRef.get())
    assertTrue(NativeBridge.nativeValidateCode(code))

    val cliHome = File(workDir, "cli-home-1").apply { mkdirs() }
    val proc =
        ProcessBuilder(
                fsendBin,
                "--server",
                serverAddr,
                "--yes",
                "--quiet",
                "--out",
                dstDir.absolutePath,
                code,
            )
            .apply {
                environment()["HOME"] = cliHome.absolutePath
                environment()["XDG_CONFIG_HOME"] = File(cliHome, "cfg").absolutePath
                environment()["XDG_CACHE_HOME"] = File(cliHome, "cache").absolutePath
            }
            .redirectErrorStream(true)
            .start()
    val out = proc.inputStream.bufferedReader().readText()
    assertTrue(proc.waitFor(CLI_WAIT_SECONDS, TimeUnit.SECONDS), "CLI receiver timed out")
    assertEquals(0, proc.exitValue(), "CLI receiver failed: $out")

    senderThread.join(TimeUnit.SECONDS.toMillis(CLI_WAIT_SECONDS))
    assertEquals("", sendErrRef.get())
    assertContentEquals(payload, File(dstDir, "from-android.bin").readBytes())
}

private fun verifyCliSendToJniReceive(fsendBin: String, serverAddr: String, workDir: File) {
    val srcDir = File(workDir, "cli-send").apply { mkdirs() }
    val dstDir = File(workDir, "jni-recv").apply { mkdirs() }
    val payload = "fsend-cli-to-kotlin-jni-payload\n".repeat(PAYLOAD_REPEATS).encodeToByteArray()
    val srcFile = File(srcDir, "from-cli.bin").apply { writeBytes(payload) }

    val cliHome = File(workDir, "cli-home-2").apply { mkdirs() }
    val proc =
        ProcessBuilder(fsendBin, "--server", serverAddr, "--json", srcFile.absolutePath)
            .apply {
                environment()["HOME"] = cliHome.absolutePath
                environment()["XDG_CONFIG_HOME"] = File(cliHome, "cfg").absolutePath
                environment()["XDG_CACHE_HOME"] = File(cliHome, "cache").absolutePath
            }
            .start()

    val reader = BufferedReader(InputStreamReader(proc.inputStream))
    var shareCode: String? = null
    while (shareCode == null) {
        val line = reader.readLine() ?: break
        val ev = BridgeCodec.decodeEvent(line)
        if (ev.type == "code" && ev.code.isNotEmpty()) {
            shareCode = ev.code
        }
    }
    val resolvedCode = assertNotNull(shareCode, "CLI sender did not emit JSON code event")

    val sawOffer = AtomicReference<OfferSummary>()
    val reqJson =
        BridgeCodec.encodeReceiveRequest(
            ReceiveRequest(
                code = resolvedCode,
                destDir = dstDir.absolutePath,
                server = serverAddr,
                deviceName = "android-receiver",
                autoAccept = false,
            )
        )
    val err =
        NativeBridge.nativeRunReceive(
            2L,
            reqJson,
            object : NativeBridge.Callback {
                override fun onEvent(eventJson: String) = Unit

                override fun onAccept(offerJson: String): Boolean {
                    sawOffer.set(BridgeCodec.decodeOffer(offerJson))
                    return true
                }
            },
        )
    assertEquals("", err)
    assertTrue(proc.waitFor(CLI_WAIT_SECONDS, TimeUnit.SECONDS))
    assertEquals(0, proc.exitValue())
    assertEquals("from-cli.bin", assertNotNull(sawOffer.get()).displayName)
    assertContentEquals(payload, File(dstDir, "from-cli.bin").readBytes())
}

private fun verifyCliTextToJniReceive(fsendBin: String, serverAddr: String, workDir: File) {
    val dstDir = File(workDir, "jni-text-recv").apply { mkdirs() }
    val cliHome = File(workDir, "cli-home-3").apply { mkdirs() }
    val expectedText = "post-quantum wormhole greeting from fsend CLI"
    val proc =
        ProcessBuilder(fsendBin, "--server", serverAddr, "--json", "--text", expectedText)
            .apply {
                environment()["HOME"] = cliHome.absolutePath
                environment()["XDG_CONFIG_HOME"] = File(cliHome, "cfg").absolutePath
                environment()["XDG_CACHE_HOME"] = File(cliHome, "cache").absolutePath
            }
            .start()

    val reader = BufferedReader(InputStreamReader(proc.inputStream))
    var shareCode: String? = null
    while (shareCode == null) {
        val line = reader.readLine() ?: break
        val ev = BridgeCodec.decodeEvent(line)
        if (ev.type == "code" && ev.code.isNotEmpty()) {
            shareCode = ev.code
        }
    }
    val resolvedCode = assertNotNull(shareCode)
    val gotText = AtomicReference("")
    val err =
        NativeBridge.nativeRunReceive(
            3L,
            BridgeCodec.encodeReceiveRequest(
                ReceiveRequest(
                    code = resolvedCode,
                    destDir = dstDir.absolutePath,
                    server = serverAddr,
                    deviceName = "android-text-rx",
                    autoAccept = true,
                )
            ),
            object : NativeBridge.Callback {
                override fun onEvent(eventJson: String) {
                    val ev = BridgeCodec.decodeEvent(eventJson)
                    if (ev.type == "done") {
                        gotText.set(ev.text)
                    }
                }

                override fun onAccept(offerJson: String): Boolean = true
            },
        )
    assertEquals("", err)
    assertTrue(proc.waitFor(CLI_WAIT_SECONDS, TimeUnit.SECONDS))
    assertEquals(expectedText, gotText.get())
}
