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
private const val INTEROP_SERVER_SECRET = "interop-server-secret-0123456789abcdef"
private const val QR_TEST_SCALE = 6
private const val QR_TEST_QUIET = 4
private const val LUMA_WHITE: Byte = -1
private const val LUMA_BLACK: Byte = 0

fun main() {
    testJsonCodec()
    testCodeHyphenator()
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

    val webTarget =
        assertNotNull(QrCodec.parsePayload("https://fsend.johnrinehart.dev/#abc-defg-jkm"))
    assertEquals("abc-defg-jkm", webTarget.code)
    assertEquals("fsend.johnrinehart.dev", webTarget.server)
    assertFalse(webTarget.localOnly)

    val httpTarget = assertNotNull(QrCodec.parsePayload("http://127.0.0.1:8446/?code=abc-defg-jkm"))
    assertEquals("abc-defg-jkm", httpTarget.code)
    assertEquals("http://127.0.0.1:8446", httpTarget.server)
}

private fun testCodeHyphenator() {
    assertEquals(HyphenatedCode("abc", 3), CodeHyphenator.format("abc", 3))
    assertEquals(HyphenatedCode("abc-d", 5), CodeHyphenator.format("abcd", 4))
    assertEquals(HyphenatedCode("abc-defg", 8), CodeHyphenator.format("abcdefg", 7))
    assertEquals(HyphenatedCode("abc-defg-h", 10), CodeHyphenator.format("abcdefgh", 8))
    assertEquals(
        HyphenatedCode("abc-defg-jkm", 12),
        CodeHyphenator.format("ABCDEFGJKM", 10),
    )
    assertEquals(
        HyphenatedCode("abc-defg-jkm", 12),
        CodeHyphenator.format("abc defg jkm", 12),
    )
    // Backspacing the 4th char leaves "abc-" in Editable -> strips trailing hyphen cleanly.
    assertEquals(HyphenatedCode("abc", 3), CodeHyphenator.format("abc-", 4))
    // Backspacing across the hyphen in "xyz-|pqrs" deletes 'z' -> "xyp-qrs" with cursor after "xy".
    assertEquals(
        HyphenatedCode("xyp-qrs", 2),
        CodeHyphenator.format("xyzpqrs", 3, deletedHyphenBeforeCursor = true),
    )
    // Typing "fsend:" character-by-character recovers cleanly into URI mode.
    var typed = HyphenatedCode("", 0)
    for (ch in "fsend:") {
        val next = typed.text + ch
        typed = CodeHyphenator.format(next, next.length)
    }
    assertEquals(HyphenatedCode("fsend:", 6), typed)
    val uri = "fsend://recv?code=abc-defg-jkm&server=fsend.johnrinehart.dev%3A443"
    assertEquals(HyphenatedCode(uri, uri.length), CodeHyphenator.format(uri, uri.length))
    val webUrl = "https://fsend.johnrinehart.dev/#abc-defg-jkm"
    assertEquals(
        HyphenatedCode(webUrl, webUrl.length),
        CodeHyphenator.format(webUrl, webUrl.length),
    )
}

private fun stampQrCell(luma: ByteArray, dim: Int, gx: Int, gy: Int) {
    for (dy in 0 until QR_TEST_SCALE) {
        val py = (gy + QR_TEST_QUIET) * QR_TEST_SCALE + dy
        for (dx in 0 until QR_TEST_SCALE) {
            luma[py * dim + (gx + QR_TEST_QUIET) * QR_TEST_SCALE + dx] = LUMA_BLACK
        }
    }
}

private fun verifyJniQrRoundTrip() {
    val uri = QrCodec.formatUri("jyw-hceh-duc", "fsend.johnrinehart.dev:443", false)
    val encoded = NativeBridge.nativeEncodeQr(uri)
    val grid = assertNotNull(QrCodec.decodeMatrix(encoded))
    val n = grid.size
    val dim = (n + QR_TEST_QUIET * 2) * QR_TEST_SCALE
    val luma = ByteArray(dim * dim) { LUMA_WHITE }
    for (gy in 0 until n) {
        for (gx in 0 until n) {
            if (grid[gy][gx]) {
                stampQrCell(luma, dim, gx, gy)
            }
        }
    }
    val decoded = NativeBridge.nativeDecodeQrGrayscale(luma, dim, dim)
    assertEquals(uri, decoded)
    val parsed = assertNotNull(QrCodec.parsePayload(decoded))
    assertEquals("jyw-hceh-duc", parsed.code)
    assertEquals("fsend.johnrinehart.dev:443", parsed.server)
    assertFalse(parsed.localOnly)

    val webShare = "https://fsend.johnrinehart.dev/#jyw-hceh-duc"
    val webGrid = assertNotNull(QrCodec.decodeMatrix(NativeBridge.nativeEncodeQr(webShare)))
    val webDim = (webGrid.size + QR_TEST_QUIET * 2) * QR_TEST_SCALE
    val webLuma = ByteArray(webDim * webDim) { LUMA_WHITE }
    for (gy in webGrid.indices) {
        for (gx in webGrid.indices) {
            if (webGrid[gy][gx]) stampQrCell(webLuma, webDim, gx, gy)
        }
    }
    val webDecoded = NativeBridge.nativeDecodeQrGrayscale(webLuma, webDim, webDim)
    assertEquals(webShare, webDecoded)
    val webParsed = assertNotNull(QrCodec.parsePayload(webDecoded))
    assertEquals("jyw-hceh-duc", webParsed.code)
    assertEquals("fsend.johnrinehart.dev", webParsed.server)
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
    val pwFile =
        File(workDir, "server-password.secret").apply { writeText("$INTEROP_SERVER_SECRET\n") }
    val serverProc =
        ProcessBuilder(fsendBin, "server")
            .apply {
                environment()["HOME"] = serverHome.absolutePath
                environment()["XDG_CONFIG_HOME"] = File(serverHome, "cfg").absolutePath
                environment()["XDG_CACHE_HOME"] = File(serverHome, "cache").absolutePath
                environment()["FSEND_SERVER_ADDR"] = "127.0.0.1:$httpPort"
                environment()["FSEND_RELAY_ADDR"] = "127.0.0.1:$relayPort"
                environment()["FSEND_SERVER_PASSWORD_FILE"] = pwFile.absolutePath
            }
            .redirectErrorStream(true)
            .start()
    try {
        waitForPort(httpPort)
        verifyJniQrRoundTrip()
        verifyJniSendToCliReceive(fsendBin, serverAddr, pwFile, workDir)
        verifyCliSendToJniReceive(fsendBin, serverAddr, pwFile, workDir)
        verifyCliTextToJniReceive(fsendBin, serverAddr, pwFile, workDir)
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

private fun startAuthedCli(
    fsendBin: String,
    pwFile: File,
    cliHome: File,
    vararg args: String,
): Process =
    ProcessBuilder(listOf(fsendBin) + args)
        .apply {
            environment()["HOME"] = cliHome.absolutePath
            environment()["XDG_CONFIG_HOME"] = File(cliHome, "cfg").absolutePath
            environment()["XDG_CACHE_HOME"] = File(cliHome, "cache").absolutePath
            environment()["FSEND_SERVER_PASSWORD_FILE"] = pwFile.absolutePath
        }
        .start()

private fun readEmittedCode(proc: Process): String {
    val reader = BufferedReader(InputStreamReader(proc.inputStream))
    while (true) {
        val line = reader.readLine() ?: break
        val ev = BridgeCodec.decodeEvent(line)
        if (ev.type == "code" && ev.code.isNotEmpty()) {
            return ev.code
        }
    }
    error("CLI sender did not emit JSON code event")
}

private fun assertUnauthenticatedRejected(code: String, serverAddr: String, workDir: File) {
    val unauthDir = File(workDir, "jni-unauth").apply { mkdirs() }
    val unauthErr =
        NativeBridge.nativeRunReceive(
            20L,
            BridgeCodec.encodeReceiveRequest(
                ReceiveRequest(
                    code = code,
                    destDir = unauthDir.absolutePath,
                    server = serverAddr,
                    deviceName = "android-unauth",
                    autoAccept = true,
                )
            ),
            object : NativeBridge.Callback {
                override fun onEvent(eventJson: String) = Unit

                override fun onAccept(offerJson: String): Boolean = true
            },
        )
    assertTrue(unauthErr.isNotEmpty(), "Expected password-gated server to reject missing password")
}

private fun verifyJniSendToCliReceive(
    fsendBin: String,
    serverAddr: String,
    pwFile: File,
    workDir: File,
) {
    val srcDir = File(workDir, "jni-send").apply { mkdirs() }
    val dstDir = File(workDir, "cli-recv").apply { mkdirs() }
    val payload = "kotlin-jni-to-fsend-cli-payload\n".repeat(PAYLOAD_REPEATS).encodeToByteArray()
    val srcFile = File(srcDir, "from-android.bin").apply { writeBytes(payload) }

    val codeRef = AtomicReference<String>()
    val codeLatch = CountDownLatch(1)
    val sendErrRef = AtomicReference<String>()

    val senderThread = Thread {
        val req =
            SendRequest(
                paths = listOf(srcFile.absolutePath),
                server = serverAddr,
                serverPassword = INTEROP_SERVER_SECRET,
                deviceName = "android-test",
            )
        val err =
            NativeBridge.nativeRunSend(
                1L,
                BridgeCodec.encodeSendRequest(req),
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
    assertTrue(codeLatch.await(CODE_WAIT_SECONDS, TimeUnit.SECONDS), "Timed out waiting for code")
    val code = assertNotNull(codeRef.get())
    assertTrue(NativeBridge.nativeValidateCode(code))

    val cliHome = File(workDir, "cli-home-1").apply { mkdirs() }
    val proc =
        startAuthedCli(
            fsendBin,
            pwFile,
            cliHome,
            "--server",
            serverAddr,
            "--yes",
            "--quiet",
            "--out",
            dstDir.absolutePath,
            code,
        )
    assertTrue(proc.waitFor(CLI_WAIT_SECONDS, TimeUnit.SECONDS), "CLI receiver timed out")
    assertEquals(0, proc.exitValue())

    senderThread.join(TimeUnit.SECONDS.toMillis(CLI_WAIT_SECONDS))
    assertEquals("", sendErrRef.get())
    assertContentEquals(payload, File(dstDir, "from-android.bin").readBytes())
}

private fun verifyCliSendToJniReceive(
    fsendBin: String,
    serverAddr: String,
    pwFile: File,
    workDir: File,
) {
    val srcDir = File(workDir, "cli-send").apply { mkdirs() }
    val dstDir = File(workDir, "jni-recv").apply { mkdirs() }
    val payload = "fsend-cli-to-kotlin-jni-payload\n".repeat(PAYLOAD_REPEATS).encodeToByteArray()
    val srcFile = File(srcDir, "from-cli.bin").apply { writeBytes(payload) }

    val cliHome = File(workDir, "cli-home-2").apply { mkdirs() }
    val proc =
        startAuthedCli(fsendBin, pwFile, cliHome, "--server", serverAddr, "--json", srcFile.path)
    val resolvedCode = readEmittedCode(proc)

    assertUnauthenticatedRejected(resolvedCode, serverAddr, workDir)

    val sawOffer = AtomicReference<OfferSummary>()
    val reqJson =
        BridgeCodec.encodeReceiveRequest(
            ReceiveRequest(
                code = resolvedCode,
                destDir = dstDir.absolutePath,
                server = serverAddr,
                serverPassword = INTEROP_SERVER_SECRET,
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

private fun verifyCliTextToJniReceive(
    fsendBin: String,
    serverAddr: String,
    pwFile: File,
    workDir: File,
) {
    val dstDir = File(workDir, "jni-text-recv").apply { mkdirs() }
    val cliHome = File(workDir, "cli-home-3").apply { mkdirs() }
    val expectedText = "post-quantum encrypted greeting from fsend CLI"
    val proc =
        startAuthedCli(
            fsendBin,
            pwFile,
            cliHome,
            "--server",
            serverAddr,
            "--json",
            "--text",
            expectedText,
        )
    val resolvedCode = readEmittedCode(proc)
    val gotText = AtomicReference("")
    val err =
        NativeBridge.nativeRunReceive(
            3L,
            BridgeCodec.encodeReceiveRequest(
                ReceiveRequest(
                    code = resolvedCode,
                    destDir = dstDir.absolutePath,
                    server = serverAddr,
                    serverPassword = INTEROP_SERVER_SECRET,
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
