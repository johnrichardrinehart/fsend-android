package dev.johnrinehart.fsend.core

data class HyphenatedCode(val text: String, val cursor: Int)

object CodeHyphenator {
    private const val GROUP_FIRST = 3
    private const val GROUP_SECOND_END = 7
    private const val MAX_CODE_CHARS = 10
    private const val FSEND_URI_SCHEME = "fsend"

    fun format(
        raw: String,
        cursor: Int,
        deletedHyphenBeforeCursor: Boolean = false,
    ): HyphenatedCode {
        val clampedCursor = cursor.coerceIn(0, raw.length)
        val uriCandidate = recoverUriMode(raw, clampedCursor)
        if (uriCandidate != null) {
            return uriCandidate
        }

        var alnumBeforeCursor = countAlnumBefore(raw, clampedCursor)
        val chars = extractLowerAlnum(raw)
        if (deletedHyphenBeforeCursor && alnumBeforeCursor in 1..chars.length) {
            chars.deleteCharAt(alnumBeforeCursor - 1)
            alnumBeforeCursor--
        }
        if (chars.length > MAX_CODE_CHARS) {
            chars.setLength(MAX_CODE_CHARS)
        }
        val targetAlnum = alnumBeforeCursor.coerceIn(0, chars.length)
        val formatted = buildHyphenated(chars)
        val mappedCursor = mapCursorToFormatted(targetAlnum, chars.length, formatted.length)
        return HyphenatedCode(formatted, mappedCursor)
    }

    private fun recoverUriMode(raw: String, cursor: Int): HyphenatedCode? {
        val hasGroupHyphen = raw.length > GROUP_FIRST && raw[GROUP_FIRST] == '-'
        val collapsed =
            if (hasGroupHyphen) {
                raw.removeRange(GROUP_FIRST, GROUP_FIRST + 1)
            } else {
                raw
            }
        val lower = collapsed.lowercase()
        return when {
            hasGroupHyphen &&
                (lower.startsWith("$FSEND_URI_SCHEME:") ||
                    lower.startsWith("$FSEND_URI_SCHEME/")) -> {
                val adj = if (cursor > GROUP_FIRST) cursor - 1 else cursor
                HyphenatedCode(collapsed, adj.coerceIn(0, collapsed.length))
            }
            isPassthroughMode(raw) -> HyphenatedCode(raw, cursor)
            else -> null
        }
    }

    private fun isPassthroughMode(raw: String): Boolean =
        raw.contains(':') ||
            raw.contains('/') ||
            raw.contains('?') ||
            raw.contains('=') ||
            raw.contains("--")

    private fun countAlnumBefore(raw: String, limit: Int): Int {
        var count = 0
        for (i in 0 until limit) {
            if (raw[i].isLetterOrDigit()) {
                count++
            }
        }
        return count
    }

    private fun extractLowerAlnum(raw: String): StringBuilder {
        val out = StringBuilder(MAX_CODE_CHARS)
        for (ch in raw) {
            if (ch.isLetterOrDigit()) {
                out.append(ch.lowercaseChar())
            }
        }
        return out
    }

    private fun buildHyphenated(chars: CharSequence): String = buildString {
        for (i in chars.indices) {
            if (i == GROUP_FIRST || i == GROUP_SECOND_END) {
                append('-')
            }
            append(chars[i])
        }
    }

    private fun mapCursorToFormatted(
        targetAlnum: Int,
        alnumLen: Int,
        formattedLen: Int,
    ): Int {
        var pos = targetAlnum
        if (targetAlnum > GROUP_FIRST && alnumLen > GROUP_FIRST) {
            pos++
        }
        if (targetAlnum > GROUP_SECOND_END && alnumLen > GROUP_SECOND_END) {
            pos++
        }
        return pos.coerceIn(0, formattedLen)
    }
}
