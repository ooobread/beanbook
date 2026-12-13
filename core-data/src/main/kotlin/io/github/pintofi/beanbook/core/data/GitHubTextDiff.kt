package io.github.pintofi.beanbook.core.data

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * Compact UTF-8 line diff for previewing conflicts between the local file and GitHub's version.
 */
object GitHubTextDiff {

    private const val MAX_DIFF_LINES = 1_500
    private const val MAX_OUTPUT_LINES = 160
    private const val CONTEXT_LINES = 2

    enum class LineKind { CONTEXT, ADDED, REMOVED }

    data class DiffLine(val kind: LineKind, val text: String)

    sealed interface DiffResult {
        data object Binary : DiffResult
        data object Identical : DiffResult
        data class TooLarge(val localLines: Int, val remoteLines: Int) : DiffResult
        data class Lines(val lines: List<DiffLine>, val truncated: Boolean) : DiffResult
    }

    fun compute(localBytes: ByteArray?, remoteBytes: ByteArray?): DiffResult {
        val localText = localBytes?.let(::decodeUtf8)
        val remoteText = remoteBytes?.let(::decodeUtf8)
        if ((localBytes != null && localText == null) || (remoteBytes != null && remoteText == null)) {
            return DiffResult.Binary
        }
        val a = localText.orEmpty().lines()
        val b = remoteText.orEmpty().lines()
        if (a == b) return DiffResult.Identical
        if (a.size > MAX_DIFF_LINES || b.size > MAX_DIFF_LINES) {
            return DiffResult.TooLarge(a.size, b.size)
        }

        val raw = lcsDiff(a, b)
        val keep = BooleanArray(raw.size)
        raw.forEachIndexed { idx, line ->
            if (line.kind != LineKind.CONTEXT) {
                val from = (idx - CONTEXT_LINES).coerceAtLeast(0)
                val to = (idx + CONTEXT_LINES).coerceAtMost(raw.lastIndex)
                for (i in from..to) keep[i] = true
            }
        }
        val filtered = raw.filterIndexed { idx, _ -> keep[idx] }
        val truncated = filtered.size > MAX_OUTPUT_LINES
        return DiffResult.Lines(
            lines = if (truncated) filtered.take(MAX_OUTPUT_LINES) else filtered,
            truncated = truncated,
        )
    }

    private fun decodeUtf8(bytes: ByteArray): String? {
        if (bytes.any { it == 0.toByte() }) return null
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            null
        }
    }

    private fun lcsDiff(a: List<String>, b: List<String>): List<DiffLine> {
        val m = a.size
        val n = b.size
        val dp = Array(m + 1) { IntArray(n + 1) }
        for (i in m - 1 downTo 0) {
            for (j in n - 1 downTo 0) {
                dp[i][j] = if (a[i] == b[j]) {
                    dp[i + 1][j + 1] + 1
                } else {
                    maxOf(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }
        val out = ArrayList<DiffLine>(m + n)
        var i = 0
        var j = 0
        while (i < m && j < n) {
            when {
                a[i] == b[j] -> {
                    out += DiffLine(LineKind.CONTEXT, a[i])
                    i++
                    j++
                }
                dp[i + 1][j] >= dp[i][j + 1] -> {
                    out += DiffLine(LineKind.REMOVED, a[i])
                    i++
                }
                else -> {
                    out += DiffLine(LineKind.ADDED, b[j])
                    j++
                }
            }
        }
        while (i < m) out += DiffLine(LineKind.REMOVED, a[i++])
        while (j < n) out += DiffLine(LineKind.ADDED, b[j++])
        return out
    }
}
