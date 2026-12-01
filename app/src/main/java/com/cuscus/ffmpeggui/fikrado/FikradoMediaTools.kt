package com.cuscus.ffmpeggui.fikrado

import android.content.Context
import android.net.Uri
import com.cuscus.ffmpeggui.core.command.FfmpegCommand
import com.cuscus.ffmpeggui.core.engine.ExecutionResult
import com.cuscus.ffmpeggui.core.engine.FfmpegExecutor
import com.cuscus.ffmpeggui.core.production.fikrado.EditBrief
import com.cuscus.ffmpeggui.core.production.fikrado.FikradoAdvice
import com.cuscus.ffmpeggui.core.production.fikrado.PlannerMedia
import com.cuscus.ffmpeggui.core.production.fikrado.ScriptAligner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * The work the FIKRADO studio needs besides the export: finding the pauses of a
 * narration (FFmpeg's silencedetect, on the phone) and asking the online
 * assistant (Claude) for advice, only when the user turned it on.
 */
class FikradoMediaTools(
    context: Context,
    private val executor: FfmpegExecutor,
) {
    private val appContext = context.applicationContext

    /** The quiet stretches of the recording at [uri]; empty when they cannot be found. */
    suspend fun silences(uri: Uri, durationMs: Long): List<LongRange> {
        val copy = File(appContext.cacheDir, "fikrado-voice-" + System.nanoTime())
        return try {
            withContext(Dispatchers.IO) {
                appContext.contentResolver.openInputStream(uri)?.use { input -> copy.outputStream().use { input.copyTo(it) } }
            } ?: return emptyList()
            val log = StringBuilder()
            val result = executor.execute(FfmpegCommand(ScriptAligner.silenceDetectArguments(copy.absolutePath))) { fragment ->
                synchronized(log) { log.append(fragment) }
            }
            if (result is ExecutionResult.Cancelled) return emptyList()
            ScriptAligner.parseSilences(synchronized(log) { log.toString() }, durationMs)
        } catch (e: Exception) {
            emptyList()
        } finally {
            copy.delete()
        }
    }

    /** Asks Claude to shape the brief. Throws with a readable message when it cannot. */
    suspend fun advise(key: String, brief: EditBrief, media: List<PlannerMedia>, voiceMs: Long?): FikradoAdvice =
        withContext(Dispatchers.IO) {
            require(key.isNotBlank()) { "Ku dar furaha Claude (API key) gudaha Brand Kit." }
            val connection = (URL(API_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20_000
                readTimeout = 90_000
                doOutput = true
                setRequestProperty("content-type", "application/json")
                setRequestProperty("x-api-key", key)
                setRequestProperty("anthropic-version", "2023-06-01")
            }
            try {
                connection.outputStream.use { it.write(FikradoAdvice.requestBody(brief, media, voiceMs).toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                if (code !in 200..299) {
                    val reason = runCatching { FikradoAdvice.responseText(body) }.exceptionOrNull()?.message
                    throw IllegalStateException("Claude: ${reason ?: "khalad $code"}")
                }
                FikradoAdvice.parse(FikradoAdvice.responseText(body), media.size)
            } finally {
                connection.disconnect()
            }
        }

    private companion object {
        const val API_URL = "https://api.anthropic.com/v1/messages"
    }
}
