package com.cuscus.ffmpeggui.fikrado

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import com.cuscus.ffmpeggui.core.production.fikrado.CardSpec
import com.cuscus.ffmpeggui.core.production.fikrado.FikradoBrand
import com.cuscus.ffmpeggui.core.production.fikrado.StepKind
import com.cuscus.ffmpeggui.production.AndroidFfmpegProductionJobFactory
import java.io.File

/**
 * The FIKRADO brand on the phone: the font files (bundled, SIL OFL), the official
 * logo the user picked once (never redrawn: it is used as the file it is), the
 * Claude key for the online assistant, and the drawing of the brand's cards.
 */
class FikradoBrandKit(context: Context) {
    private val appContext = context.applicationContext
    private val root = File(appContext.filesDir, "fikrado").apply { mkdirs() }
    private val fontDir = File(root, "fonts")
    private val prefs = appContext.getSharedPreferences("fikrado", Context.MODE_PRIVATE)

    /** The font files, copied out of the APK once so FFmpeg can read them. */
    fun fonts(): AndroidFfmpegProductionJobFactory.BrandFontFiles? = try {
        fontDir.mkdirs()
        FONT_FILES.forEach { name ->
            val target = File(fontDir, name)
            if (!target.isFile || target.length() == 0L) {
                appContext.assets.open("fonts/fikrado/$name").use { input -> target.outputStream().use { input.copyTo(it) } }
            }
        }
        AndroidFfmpegProductionJobFactory.BrandFontFiles(
            display = File(fontDir, DISPLAY).absolutePath,
            bold = File(fontDir, BOLD).absolutePath,
            medium = File(fontDir, MEDIUM).absolutePath,
        )
    } catch (e: Exception) {
        null
    }

    private fun typeface(name: String): Typeface =
        runCatching { Typeface.createFromAsset(appContext.assets, "fonts/fikrado/$name") }.getOrDefault(Typeface.DEFAULT_BOLD)

    // --- Logo ---------------------------------------------------------------------------

    val logoFile: File get() = File(root, "logo.png")
    val hasLogo: Boolean get() = logoFile.isFile && logoFile.length() > 0L

    /** Keeps a copy of the official logo picked by the user (PNG as it is). */
    fun importLogo(uri: Uri) {
        val temp = File(root, "logo.tmp")
        appContext.contentResolver.openInputStream(uri)?.use { input -> temp.outputStream().use { input.copyTo(it) } }
            ?: throw IllegalArgumentException("Logo-ga lama furi karo.")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(temp.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            temp.delete()
            throw IllegalArgumentException("Faylka logo-gu sawir ma aha.")
        }
        if (!temp.renameTo(logoFile)) {
            temp.copyTo(logoFile, overwrite = true)
            temp.delete()
        }
    }

    fun removeLogo() { logoFile.delete() }

    // --- Claude key ---------------------------------------------------------------------

    var claudeKey: String
        get() = prefs.getString(KEY_CLAUDE, "").orEmpty()
        set(value) { prefs.edit().putString(KEY_CLAUDE, value.trim()).apply() }

    var onlineAssistant: Boolean
        get() = prefs.getBoolean(KEY_ONLINE, false) && claudeKey.isNotBlank()
        set(value) { prefs.edit().putBoolean(KEY_ONLINE, value).apply() }

    var userName: String
        get() = prefs.getString(KEY_NAME, "Mahad").orEmpty()
        set(value) { prefs.edit().putString(KEY_NAME, value.trim()).apply() }

    // --- Cards --------------------------------------------------------------------------

    /** Draws [card] as a [width] × [height] PNG in the project's folder and returns the file. */
    fun drawCard(card: CardSpec, width: Int, height: Int, target: File): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(argbInt(FikradoBrand.INK))
        val scale = minOf(width / 1080f, height / 1920f)
        val margin = 90f * scale
        val textWidth = width - 2 * margin
        when (card.kind) {
            StepKind.OPENING_CARD, StepKind.CLOSING_CARD -> drawQuestion(canvas, card, width, height, scale, margin, textWidth)
            StepKind.STAT_CARD -> drawStat(canvas, card, width, height, scale, margin, textWidth)
            StepKind.END_CARD -> drawEnd(canvas, card, width, height, scale, margin, textWidth)
            StepKind.BEAT -> Unit
        }
        target.parentFile?.mkdirs()
        target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return target
    }

    private fun paint(face: Typeface, size: Float, argb: Long) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = face
        textSize = size
        color = argbInt(argb)
    }

    private fun drawKicker(canvas: Canvas, text: String, x: Float, baseline: Float, scale: Float) {
        if (text.isBlank()) return
        val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = argbInt(FikradoBrand.EMBER) }
        canvas.drawRoundRect(RectF(x, baseline - 92f * scale, x + 84f * scale, baseline - 82f * scale), 5f * scale, 5f * scale, bar)
        val kicker = paint(typeface(SEMIBOLD), 34f * scale, FikradoBrand.SAND).apply { letterSpacing = 0.12f }
        canvas.drawText(text.uppercase(), x, baseline, kicker)
    }

    private fun drawQuestion(canvas: Canvas, card: CardSpec, width: Int, height: Int, scale: Float, margin: Float, textWidth: Float) {
        var size = 112f * scale
        var lines: List<String>
        var title: Paint
        // The largest size at which the question fits in five lines.
        while (true) {
            title = paint(typeface(DISPLAY), size, FikradoBrand.CREAM)
            lines = wrap(card.text.trim(), title, textWidth)
            if (lines.size <= 5 || size <= 60f * scale) break
            size -= 6f * scale
        }
        val lineHeight = size * 1.08f
        val block = lines.size * lineHeight
        var baseline = (height - block) / 2f + size
        drawKicker(canvas, card.kicker, margin, baseline - size - 40f * scale, scale)
        val ember = paint(typeface(DISPLAY), size, FikradoBrand.EMBER)
        lines.forEachIndexed { index, line ->
            // The question mark is the one ember element of the card.
            if (index == lines.lastIndex && line.endsWith("?")) {
                val body = line.dropLast(1)
                canvas.drawText(body, margin, baseline, title)
                canvas.drawText("?", margin + title.measureText(body), baseline, ember)
            } else {
                canvas.drawText(line, margin, baseline, title)
            }
            baseline += lineHeight
        }
    }

    private fun drawStat(canvas: Canvas, card: CardSpec, width: Int, height: Int, scale: Float, margin: Float, textWidth: Float) {
        var size = 280f * scale
        val value = paint(typeface(DISPLAY), size, FikradoBrand.EMBER)
        while (value.measureText(card.value) > textWidth && size > 80f * scale) {
            size -= 10f * scale
            value.textSize = size
        }
        val center = height * 0.46f
        drawKicker(canvas, card.kicker, margin, center - size - 30f * scale, scale)
        canvas.drawText(card.value, margin, center, value)
        val label = paint(typeface(BOLD), 58f * scale, FikradoBrand.CREAM)
        var baseline = center + 100f * scale
        wrap(card.label, label, textWidth).take(3).forEach { line ->
            canvas.drawText(line, margin, baseline, label)
            baseline += 70f * scale
        }
    }

    private fun drawEnd(canvas: Canvas, card: CardSpec, width: Int, height: Int, scale: Float, margin: Float, textWidth: Float) {
        var bottom = height * 0.5f
        val logo = if (hasLogo) BitmapFactory.decodeFile(logoFile.absolutePath) else null
        if (logo != null) {
            // The official logo, whole and unchanged, with room around it.
            val maxWidth = width * 0.8f
            val maxHeight = height * 0.42f
            val fit = minOf(maxWidth / logo.width, maxHeight / logo.height)
            val w = logo.width * fit
            val h = logo.height * fit
            val top = height * 0.42f - h / 2f
            canvas.drawBitmap(logo, null, RectF((width - w) / 2f, top, (width + w) / 2f, top + h), Paint(Paint.FILTER_BITMAP_FLAG))
            logo.recycle()
            bottom = top + h
        }
        val tagline = paint(typeface(ITALIC), 46f * scale, FikradoBrand.SAND).apply { textAlign = Paint.Align.CENTER }
        var baseline = bottom + 110f * scale
        wrap(card.text, tagline, textWidth).forEach { line ->
            canvas.drawText(line, width / 2f, baseline, tagline)
            baseline += 60f * scale
        }
        // The ember FOLLOW button.
        val label = paint(typeface(BOLD), 40f * scale, FikradoBrand.INK).apply { textAlign = Paint.Align.CENTER; letterSpacing = 0.1f }
        val pillWidth = label.measureText("FOLLOW") + 120f * scale
        val pillTop = baseline + 30f * scale
        val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = argbInt(FikradoBrand.EMBER) }
        canvas.drawRoundRect(RectF((width - pillWidth) / 2f, pillTop, (width + pillWidth) / 2f, pillTop + 96f * scale), 48f * scale, 48f * scale, pill)
        canvas.drawText("FOLLOW", width / 2f, pillTop + 62f * scale, label)
    }

    companion object {
        const val DISPLAY = "Fraunces-Black.ttf"
        const val ITALIC = "Fraunces-SemiBoldItalic.ttf"
        const val BOLD = "Inter-Bold.ttf"
        const val SEMIBOLD = "Inter-SemiBold.ttf"
        const val MEDIUM = "Inter-Medium.ttf"
        private val FONT_FILES = listOf(DISPLAY, ITALIC, BOLD, SEMIBOLD, MEDIUM)
        private const val KEY_CLAUDE = "claudeKey"
        private const val KEY_ONLINE = "onlineAssistant"
        private const val KEY_NAME = "userName"

        fun argbInt(argb: Long): Int = argb.toInt()

        /** Breaks [text] into lines no wider than [maxWidth] in [paint]. */
        fun wrap(text: String, paint: Paint, maxWidth: Float): List<String> {
            val lines = mutableListOf<String>()
            text.lines().forEach { paragraph ->
                var line = ""
                paragraph.split(' ').filter { it.isNotEmpty() }.forEach { word ->
                    val candidate = if (line.isEmpty()) word else "$line $word"
                    if (paint.measureText(candidate) <= maxWidth || line.isEmpty()) line = candidate
                    else { lines += line; line = word }
                }
                if (line.isNotEmpty()) lines += line
            }
            return lines
        }
    }
}
