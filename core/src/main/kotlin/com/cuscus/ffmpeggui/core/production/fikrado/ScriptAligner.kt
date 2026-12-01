package com.cuscus.ffmpeggui.core.production.fikrado

import com.cuscus.ffmpeggui.core.subtitles.SpokenWord

/**
 * Times the words of a known script against its recording, without a speech
 * model (none on the phone knows Somali): every word gets a share of the speech
 * in proportion to its length, and the pauses found in the recording are
 * skipped, so sentences land where the voice actually speaks them.
 *
 * Accuracy is a few hundred milliseconds, enough for word-by-word captions
 * when the narration follows the script.
 */
object ScriptAligner {
    private const val MIN_WORD_MS = 120L
    private const val BASE_WEIGHT = 2.0
    private const val SENTENCE_PAUSE = 5.0
    private const val CLAUSE_PAUSE = 2.5

    /** The script's words, as they will be shown. */
    fun words(script: String): List<String> =
        script.split(Regex("\\s+")).map { it.trim() }.filter { token -> token.any { it.isLetterOrDigit() } }

    /**
     * @param durationMs length of the recording
     * @param silences quiet stretches in the recording (ms ranges), e.g. from FFmpeg's silencedetect
     * @param offsetMs where the recording starts on the output clock
     */
    fun align(
        script: String,
        durationMs: Long,
        silences: List<LongRange> = emptyList(),
        offsetMs: Long = 0L,
    ): List<SpokenWord> {
        val words = words(script)
        if (words.isEmpty() || durationMs <= 0L) return emptyList()

        // The stretches where the voice speaks: the recording minus its pauses.
        val quiet = silences
            .map { maxOf(0L, it.first)..minOf(durationMs, it.last) }
            .filter { it.last - it.first >= 150L }
            .sortedBy { it.first }
        val speech = mutableListOf<LongRange>()
        var cursor = 0L
        quiet.forEach { pause ->
            if (pause.first > cursor) speech += cursor..pause.first
            cursor = maxOf(cursor, pause.last)
        }
        if (cursor < durationMs) speech += cursor..durationMs
        val spans = speech.filter { it.last > it.first }.ifEmpty { listOf(0L..durationMs) }
        val speechMs = spans.sumOf { it.last - it.first }.toDouble()
        // With pauses found in the recording, punctuation needs no time of its own.
        val pausesFromAudio = quiet.isNotEmpty()

        val weights = words.map { word ->
            val letters = word.count { it.isLetterOrDigit() }.toDouble()
            val pause = when {
                pausesFromAudio -> 0.0
                word.last() in ".?!" -> SENTENCE_PAUSE
                word.last() in ",;:" -> CLAUSE_PAUSE
                else -> 0.0
            }
            letters + BASE_WEIGHT to pause
        }
        val totalWeight = weights.sumOf { it.first + it.second }

        // Maps a position on the speech-only clock to the recording's clock.
        fun toRecording(speechPosition: Double): Long {
            var left = speechPosition
            for (span in spans) {
                val length = (span.last - span.first).toDouble()
                if (left <= length) return span.first + left.toLong()
                left -= length
            }
            return spans.last().last
        }

        val result = mutableListOf<SpokenWord>()
        var position = 0.0
        words.forEachIndexed { index, word ->
            val (weight, pause) = weights[index]
            val start = toRecording(position * speechMs / totalWeight)
            position += weight
            val end = maxOf(toRecording(position * speechMs / totalWeight), start + MIN_WORD_MS)
            position += pause
            result += SpokenWord(offsetMs + start, offsetMs + minOf(end, durationMs), word)
        }
        return result
    }

    /** FFmpeg's silencedetect arguments for [inputPath] (the log goes to stderr). */
    fun silenceDetectArguments(inputPath: String): List<String> =
        listOf("-hide_banner", "-nostats", "-i", inputPath, "-af", "silencedetect=n=-35dB:d=0.3", "-f", "null", "-")

    /** The quiet stretches silencedetect logged, in ms. A pause still open at the end runs to [durationMs]. */
    fun parseSilences(log: String, durationMs: Long): List<LongRange> {
        val result = mutableListOf<LongRange>()
        var open: Long? = null
        Regex("silence_(start|end): (-?[0-9.]+)").findAll(log).forEach { match ->
            val ms = ((match.groupValues[2].toDoubleOrNull() ?: return@forEach) * 1000).toLong().coerceAtLeast(0L)
            if (match.groupValues[1] == "start") open = ms
            else open?.let { start -> if (ms > start) result += start..ms; open = null }
        }
        open?.let { start -> if (durationMs > start) result += start..durationMs }
        return result
    }

    /** The sentences of a script, each with the index of its first word in [words]. */
    fun sentences(script: String): List<Pair<Int, String>> {
        val words = words(script)
        val result = mutableListOf<Pair<Int, String>>()
        var start = 0
        words.forEachIndexed { index, word ->
            if (word.last() in ".?!" || index == words.lastIndex) {
                result += start to words.subList(start, index + 1).joinToString(" ")
                start = index + 1
            }
        }
        return result
    }
}
