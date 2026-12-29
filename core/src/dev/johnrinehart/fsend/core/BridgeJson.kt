package dev.johnrinehart.fsend.core

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

data class SendRequest(
    val paths: List<String> = emptyList(),
    val text: String = "",
    val password: String = "",
    val server: String = "",
    val serverPassword: String = "",
    val deviceName: String = "",
    val localOnly: Boolean = false,
)

data class ReceiveRequest(
    val code: String,
    val destDir: String,
    val password: String = "",
    val server: String = "",
    val serverPassword: String = "",
    val deviceName: String = "",
    val localOnly: Boolean = false,
    val autoAccept: Boolean = false,
    val overwrite: Boolean = false,
)

data class BridgeEvent(
    val type: String,
    val phase: String = "",
    val code: String = "",
    val displayName: String = "",
    val peer: String = "",
    val route: String = "",
    val message: String = "",
    val text: String = "",
    val destDir: String = "",
    val files: List<String> = emptyList(),
    val bytes: Long = 0L,
    val totalBytes: Long = 0L,
    val totalFiles: Int = 0,
    val verifiedFiles: Int = 0,
)

data class OfferFile(val path: String, val size: Long, val status: String)

data class OfferSummary(
    val peer: String,
    val displayName: String,
    val route: String,
    val isText: Boolean,
    val hasPassword: Boolean,
    val fileCount: Int,
    val totalBytes: Long,
    val files: List<OfferFile>,
)

data class QrShareTarget(
    val code: String,
    val server: String = "",
    val localOnly: Boolean = false,
)

object QrCodec {
    fun formatUri(code: String, server: String, localOnly: Boolean): String {
        val cleanCode =
            URLEncoder.encode(BridgeCodec.normalizeCode(code), StandardCharsets.UTF_8.name())
        val sb = StringBuilder("fsend://recv?code=").append(cleanCode)
        if (localOnly) {
            sb.append("&local=1")
        } else {
            val trimmedServer = server.substringBefore(',').trim()
            if (
                trimmedServer.isNotEmpty() &&
                    !trimmedServer.equals("fsend.alzina.dev:443", ignoreCase = true)
            ) {
                val encSrv = URLEncoder.encode(trimmedServer, StandardCharsets.UTF_8.name())
                sb.append("&server=").append(encSrv)
            }
        }
        return sb.toString()
    }

    fun parsePayload(raw: String): QrShareTarget? {
        val trimmed = raw.trim()
        val lower = trimmed.lowercase(Locale.ROOT)
        return when {
            trimmed.isEmpty() -> null
            lower.startsWith("fsend://") -> parseFsendUri(trimmed)
            lower.startsWith("https://") || lower.startsWith("http://") ->
                parseHttpShareUri(trimmed)
            else -> parseCommandOrBareCode(trimmed)
        }
    }

    fun decodeMatrix(encoded: String): Array<BooleanArray>? {
        val sep = encoded.indexOf(':')
        val size = if (sep > 0) encoded.substring(0, sep).toIntOrNull() else null
        val bits = if (sep > 0) encoded.substring(sep + 1) else ""
        return if (size != null && size > 0 && bits.length == size * size) {
            Array(size) { y -> BooleanArray(size) { x -> bits[y * size + x] == '1' } }
        } else {
            null
        }
    }

    private fun parseFsendUri(uriStr: String): QrShareTarget? {
        val parsed = runCatching { URI(uriStr) }.getOrNull()
        val params = parseQueryParams(parsed?.rawQuery.orEmpty())
        val candidate =
            BridgeCodec.normalizeCode(
                params["code"].orEmpty().ifEmpty { parsed?.path.orEmpty().trim('/') }
            )
        return if (parsed != null && isPlausibleOrValidCode(candidate)) {
            val local = params["local"] == "1" || params["local"].equals("true", ignoreCase = true)
            QrShareTarget(
                code = candidate,
                server = params["server"].orEmpty().trim(),
                localOnly = local,
            )
        } else {
            null
        }
    }

    private fun parseHttpShareUri(uriStr: String): QrShareTarget? {
        val parsed = runCatching { URI(uriStr) }.getOrNull()
        val authority = parsed?.rawAuthority.orEmpty().trim()
        if (parsed == null || parsed.host.isNullOrEmpty() || authority.isEmpty()) {
            return null
        }
        val queryParams = parseQueryParams(parsed.rawQuery.orEmpty())
        val code = extractHttpCandidates(parsed, queryParams).firstOrNull(::isPlausibleOrValidCode)
        return if (code != null) {
            val defaultServer =
                if (parsed.scheme.equals("http", ignoreCase = true)) {
                    "http://$authority"
                } else {
                    authority
                }
            val server = queryParams["server"].orEmpty().trim().ifEmpty { defaultServer }
            QrShareTarget(code = code, server = server, localOnly = false)
        } else {
            null
        }
    }

    private fun extractHttpCandidates(parsed: URI, queryParams: Map<String, String>): List<String> {
        val out = ArrayList<String>()
        val rawFrag = parsed.rawFragment.orEmpty().trim()
        if (rawFrag.isNotEmpty()) {
            parseQueryParams(rawFrag)["code"]?.takeIf(String::isNotEmpty)?.let(out::add)
            val decodedFrag = URLDecoder.decode(rawFrag, StandardCharsets.UTF_8.name())
            out.add(decodedFrag.trimStart('/'))
        }
        queryParams["code"]?.takeIf(String::isNotEmpty)?.let(out::add)
        parsed.path.orEmpty().trim('/').takeIf(String::isNotEmpty)?.let(out::add)
        return out.map(BridgeCodec::normalizeCode)
    }

    private fun parseQueryParams(rawQuery: String): Map<String, String> {
        val params = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val key =
                URLDecoder.decode(
                    if (eq >= 0) pair.substring(0, eq) else pair,
                    StandardCharsets.UTF_8.name(),
                )
            val value =
                if (eq >= 0) {
                    URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8.name())
                } else {
                    ""
                }
            params[key.lowercase(Locale.ROOT)] = value
        }
        return params
    }

    private fun parseCommandOrBareCode(text: String): QrShareTarget? {
        val tokens = text.split(Regex("\\s+")).filter(String::isNotEmpty)
        var local = false
        var server = ""
        var code = ""
        var idx = 0
        while (idx < tokens.size) {
            val tok = tokens[idx]
            val lower = tok.lowercase(Locale.ROOT)
            when {
                lower == "--local" -> local = true
                lower == "--server" && idx + 1 < tokens.size -> {
                    server = tokens[idx + 1].trim()
                    idx++
                }
                lower.startsWith("--server=") -> server = tok.substringAfter('=').trim()
                isPlausibleOrValidCode(lower) -> code = lower
            }
            idx++
        }
        return if (code.isNotEmpty()) QrShareTarget(code, server, local) else null
    }

    private fun isPlausibleOrValidCode(code: String): Boolean =
        if (NativeBridge.isLibraryLoaded) {
            NativeBridge.nativeValidateCode(code)
        } else {
            code.matches(Regex("^[a-z0-9]{3}-[a-z0-9]{4}-[a-z0-9]{3}$"))
        }
}

object BridgeCodec {
    private const val KIB = 1024.0
    private const val MIB = 1024.0 * 1024.0
    private const val GIB = 1024.0 * 1024.0 * 1024.0
    private const val HEX_RADIX = 16
    private const val UNICODE_ESCAPE_LEN = 4
    private const val CONTROL_CHAR_LIMIT = 0x20
    private const val MAX_FILE_NAME_LEN = 180

    fun encodeInitConfig(filesDir: String, cacheDir: String): String = buildString {
        append('{')
        append("\"filesDir\":").append(JsonWriter.quote(filesDir)).append(',')
        append("\"cacheDir\":").append(JsonWriter.quote(cacheDir))
        append('}')
    }

    fun encodeSendRequest(req: SendRequest): String = buildString {
        append('{')
        append("\"paths\":").append(JsonWriter.stringList(req.paths)).append(',')
        append("\"text\":").append(JsonWriter.quote(req.text)).append(',')
        append("\"password\":").append(JsonWriter.quote(req.password)).append(',')
        append("\"server\":").append(JsonWriter.quote(req.server)).append(',')
        append("\"serverPassword\":").append(JsonWriter.quote(req.serverPassword)).append(',')
        append("\"deviceName\":").append(JsonWriter.quote(req.deviceName)).append(',')
        append("\"localOnly\":").append(req.localOnly)
        append('}')
    }

    fun encodeReceiveRequest(req: ReceiveRequest): String = buildString {
        append('{')
        append("\"code\":").append(JsonWriter.quote(normalizeCode(req.code))).append(',')
        append("\"destDir\":").append(JsonWriter.quote(req.destDir)).append(',')
        append("\"password\":").append(JsonWriter.quote(req.password)).append(',')
        append("\"server\":").append(JsonWriter.quote(req.server)).append(',')
        append("\"serverPassword\":").append(JsonWriter.quote(req.serverPassword)).append(',')
        append("\"deviceName\":").append(JsonWriter.quote(req.deviceName)).append(',')
        append("\"localOnly\":").append(req.localOnly).append(',')
        append("\"autoAccept\":").append(req.autoAccept).append(',')
        append("\"overwrite\":").append(req.overwrite)
        append('}')
    }

    fun decodeEvent(raw: String): BridgeEvent {
        val map = JsonReader(raw).readObject()
        val eventType = JsonMaps.str(map, "type").ifEmpty { JsonMaps.str(map, "event") }
        return BridgeEvent(
            type = eventType,
            phase = JsonMaps.str(map, "phase"),
            code = JsonMaps.str(map, "code"),
            displayName = JsonMaps.str(map, "displayName"),
            peer = JsonMaps.str(map, "peer"),
            route = JsonMaps.str(map, "route"),
            message = JsonMaps.str(map, "message"),
            text = JsonMaps.str(map, "text"),
            destDir = JsonMaps.str(map, "destDir"),
            files = JsonMaps.strList(map, "files"),
            bytes = JsonMaps.longVal(map, "bytes"),
            totalBytes = JsonMaps.longVal(map, "totalBytes"),
            totalFiles = JsonMaps.intVal(map, "totalFiles"),
            verifiedFiles = JsonMaps.intVal(map, "verifiedFiles"),
        )
    }

    fun decodeOffer(raw: String): OfferSummary {
        val map = JsonReader(raw).readObject()
        val rawFiles = (map["files"] as? List<*>).orEmpty()
        val parsedFiles = rawFiles.mapNotNull { item ->
            (item as? Map<*, *>)?.let { obj ->
                OfferFile(
                    path = obj["path"] as? String ?: "",
                    size = (obj["size"] as? Number)?.toLong() ?: 0L,
                    status = obj["status"] as? String ?: "",
                )
            }
        }
        return OfferSummary(
            peer = JsonMaps.str(map, "peer"),
            displayName = JsonMaps.str(map, "displayName"),
            route = JsonMaps.str(map, "route"),
            isText = JsonMaps.boolVal(map, "isText"),
            hasPassword = JsonMaps.boolVal(map, "hasPassword"),
            fileCount = JsonMaps.intVal(map, "fileCount"),
            totalBytes = JsonMaps.longVal(map, "totalBytes"),
            files = parsedFiles,
        )
    }

    fun normalizeCode(raw: String): String = raw.trim().lowercase(Locale.ROOT)

    fun sanitizeFileName(raw: String): String {
        val cleaned =
            raw.trim()
                .replace('/', '_')
                .replace('\\', '_')
                .filter { it.code >= CONTROL_CHAR_LIMIT }
                .take(MAX_FILE_NAME_LEN)
        return if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") {
            "shared-file.bin"
        } else {
            cleaned
        }
    }

    fun formatBytes(bytes: Long): String =
        when {
            bytes >= GIB.toLong() -> String.format(Locale.US, "%.2f GiB", bytes / GIB)
            bytes >= MIB.toLong() -> String.format(Locale.US, "%.1f MiB", bytes / MIB)
            bytes >= KIB.toLong() -> String.format(Locale.US, "%.1f KiB", bytes / KIB)
            else -> "$bytes B"
        }

    private object JsonMaps {
        fun str(map: Map<String, Any?>, key: String): String = map[key] as? String ?: ""

        fun strList(map: Map<String, Any?>, key: String): List<String> =
            (map[key] as? List<*>)?.filterIsInstance<String>().orEmpty()

        fun boolVal(map: Map<String, Any?>, key: String): Boolean = map[key] as? Boolean ?: false

        fun longVal(map: Map<String, Any?>, key: String): Long =
            (map[key] as? Number)?.toLong() ?: 0L

        fun intVal(map: Map<String, Any?>, key: String): Int = (map[key] as? Number)?.toInt() ?: 0
    }

    private object JsonWriter {
        fun quote(value: String): String = buildString {
            append('"')
            for (ch in value) {
                when (ch) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\b' -> append("\\b")
                    '\u000C' -> append("\\f")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else ->
                        if (ch.code < CONTROL_CHAR_LIMIT) {
                            append(String.format(Locale.US, "\\u%04x", ch.code))
                        } else {
                            append(ch)
                        }
                }
            }
            append('"')
        }

        fun stringList(items: List<String>): String =
            items.joinToString(separator = ",", prefix = "[", postfix = "]") { quote(it) }
    }

    private class JsonReader(private val input: String) {
        private var pos: Int = 0

        fun readObject(): Map<String, Any?> {
            expect('{')
            val out = LinkedHashMap<String, Any?>()
            if (peekNonWhitespace() == '}') {
                pos++
            } else {
                while (pos < input.length) {
                    val key = readString()
                    expect(':')
                    out[key] = readValue()
                    if (peekNonWhitespace() == ',') {
                        pos++
                    } else {
                        expect('}')
                        break
                    }
                }
            }
            return out
        }

        private fun readValue(): Any? =
            when (val ch = peekNonWhitespace()) {
                '"' -> readString()
                '{' -> readObject()
                '[' -> readArray()
                't',
                'f',
                'n' -> readLiteral()
                else -> {
                    require(ch == '-' || ch.isDigit()) { "Unexpected JSON token '$ch' at $pos" }
                    readNumber()
                }
            }

        private fun readArray(): List<Any?> {
            expect('[')
            val list = ArrayList<Any?>()
            if (peekNonWhitespace() == ']') {
                pos++
            } else {
                while (pos < input.length) {
                    list.add(readValue())
                    if (peekNonWhitespace() == ',') {
                        pos++
                    } else {
                        expect(']')
                        break
                    }
                }
            }
            return list
        }

        private fun readString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < input.length) {
                val ch = input[pos++]
                if (ch == '"') {
                    break
                }
                sb.append(if (ch == '\\') readEscape() else ch)
            }
            return sb.toString()
        }

        private fun readEscape(): Char {
            require(pos < input.length) { "Unterminated escape in JSON" }
            return when (val esc = input[pos++]) {
                '"',
                '\\',
                '/' -> esc
                'b' -> '\b'
                'f' -> '\u000C'
                'n' -> '\n'
                'r' -> '\r'
                't' -> '\t'
                'u' -> {
                    val end = pos + UNICODE_ESCAPE_LEN
                    require(end <= input.length) { "Short unicode escape at $pos" }
                    val code = input.substring(pos, end).toInt(HEX_RADIX)
                    pos = end
                    code.toChar()
                }
                else -> error("Unknown escape '\\$esc'")
            }
        }

        private fun readLiteral(): Any? =
            when {
                input.startsWith("true", pos) -> {
                    pos += "true".length
                    true
                }
                input.startsWith("false", pos) -> {
                    pos += "false".length
                    false
                }
                else -> {
                    require(input.startsWith("null", pos)) { "Invalid literal at $pos" }
                    pos += "null".length
                    null
                }
            }

        private fun readNumber(): Number {
            val start = pos
            while (pos < input.length && input[pos] in "-+0123456789.eE") {
                pos++
            }
            val token = input.substring(start, pos)
            return if ('.' in token || 'e' in token || 'E' in token) {
                token.toDouble()
            } else {
                token.toLong()
            }
        }

        private fun peekNonWhitespace(): Char {
            while (pos < input.length && input[pos].isWhitespace()) {
                pos++
            }
            require(pos < input.length) { "Unexpected end of JSON input" }
            return input[pos]
        }

        private fun expect(expected: Char) {
            val actual = peekNonWhitespace()
            require(actual == expected) { "Expected '$expected' at $pos, found '$actual'" }
            pos++
        }
    }
}
