package com.cuscus.ffmpeggui.core.production.fikrado

import com.cuscus.ffmpeggui.core.project.Json
import com.cuscus.ffmpeggui.core.project.JsonText

/**
 * What the online assistant (Claude) adds to a brief: the questions, the series
 * label, the sources, the numbers worth a card, and the order of the pictures.
 * Everything it says is checked and bounded before it is used; the plan itself is
 * still made by [FikradoPlanner], so the result is the same kind of edit offline
 * and online.
 */
data class FikradoAdvice(
    val openingQuestion: String = "",
    val closingQuestion: String = "",
    val kicker: String = "",
    val sources: List<String> = emptyList(),
    val stats: List<StatCard> = emptyList(),
    /** Indices into the media list, in the order to show them. */
    val mediaOrder: List<Int> = emptyList(),
    /** A short note shown to the user (what was decided and why). */
    val summary: String = "",
) {
    /** The brief with the advice filled in where the user left things empty. */
    fun applyTo(brief: EditBrief): EditBrief = brief.copy(
        openingQuestion = brief.openingQuestion.ifBlank { openingQuestion },
        closingQuestion = brief.closingQuestion.ifBlank { closingQuestion },
        kicker = brief.kicker.ifBlank { kicker },
        sources = brief.sources.ifEmpty { sources },
        stats = brief.stats.ifEmpty { stats },
    )

    /** [media] in the advised order; pictures the advice forgot keep their place at the end. */
    fun order(media: List<PlannerMedia>): List<PlannerMedia> {
        val picked = mediaOrder.filter { it in media.indices }.distinct().map { media[it] }
        return picked + media.filterNot { it in picked }
    }

    companion object {
        const val MODEL = "claude-sonnet-5-5"
        private const val MAX_TEXT = 140
        private const val MAX_ITEMS = 6

        val SYSTEM_PROMPT = """
            You are the editor of FIKRADO, a faceless Somali TikTok/YouTube channel about verified
            history and little-known facts ("Taariikhda Ma Ogtahay?"). Tagline: "${FikradoBrand.TAGLINE}"
            Rules: write in Somali; open on a question and close on a question that teases the next idea;
            only state facts you are confident are true and give real sources (book, institution or
            article names, no URLs you are unsure of); no party politics, no medical claims, no conspiracy.
            Answer with ONE JSON object and nothing else, with these keys:
            {"openingQuestion": string (max 12 words, ends with "?"),
             "closingQuestion": string (max 12 words, ends with "?"),
             "kicker": string (short series label, uppercase),
             "sources": [string] (max 4),
             "stats": [{"value": string (e.g. "1971" or "+46%"), "label": string (max 5 words)}] (max 3, only real numbers from the script),
             "mediaOrder": [int] (indices of the media list in the best story order),
             "summary": string (one Somali sentence for the user: what you decided)}
        """.trimIndent()

        /** The user message: the brief and what the assistant may arrange. */
        fun userMessage(brief: EditBrief, media: List<PlannerMedia>, voiceMs: Long?): String = buildString {
            appendLine("Template: ${brief.template.title} — ${brief.template.description}")
            if (brief.prompt.isNotBlank()) appendLine("Request: ${brief.prompt.trim()}")
            appendLine("Narration length: ${voiceMs?.let { "${it / 1000} s" } ?: "no narration"}")
            appendLine("Script:")
            appendLine(brief.script.trim().ifEmpty { "(none)" })
            appendLine("Media (index: kind, file name, seconds):")
            media.forEachIndexed { index, item ->
                val seconds = if (item.kind == PlannerMediaKind.VIDEO) " ${item.durationMs / 1000} s" else ""
                appendLine("$index: ${item.kind.name.lowercase()}, ${item.name}$seconds")
            }
        }

        /** The Messages API request body for [userMessage]. */
        fun requestBody(brief: EditBrief, media: List<PlannerMedia>, voiceMs: Long?, model: String = MODEL): String =
            JsonText.write(Json.Obj(linkedMapOf(
                "model" to Json.Str(model),
                "max_tokens" to Json.Num("1200"),
                "system" to Json.Str(SYSTEM_PROMPT),
                "messages" to Json.Arr(listOf(Json.Obj(linkedMapOf(
                    "role" to Json.Str("user"),
                    "content" to Json.Str(userMessage(brief, media, voiceMs)),
                )))),
            )), indent = "")

        /** The assistant's text out of a Messages API response body. */
        fun responseText(body: String): String {
            val root = JsonText.parse(body) as? Json.Obj ?: throw IllegalArgumentException("Jawaab aan la garanayn.")
            (root["error"] as? Json.Obj)?.let { error ->
                throw IllegalStateException(error.stringOrNull("message") ?: "Khalad ka yimid Claude.")
            }
            val content = (root["content"] as? Json.Arr)?.items.orEmpty()
            return content.mapNotNull { (it as? Json.Obj)?.takeIf { block -> block.stringOrNull("type") == "text" }?.stringOrNull("text") }
                .joinToString("\n")
                .ifBlank { throw IllegalArgumentException("Claude wax qoraal ah kama soo celin.") }
        }

        /** Reads the JSON object the assistant wrote (even if it wrapped it in prose or a code fence). */
        fun parse(text: String, mediaCount: Int): FikradoAdvice {
            val start = text.indexOf('{')
            val end = text.lastIndexOf('}')
            require(start >= 0 && end > start) { "Claude ma soo celin JSON." }
            val root = JsonText.parse(text.substring(start, end + 1)) as? Json.Obj
                ?: throw IllegalArgumentException("Claude ma soo celin JSON object.")
            fun clean(value: String?): String = value.orEmpty().replace(Regex("\\s+"), " ").trim().take(MAX_TEXT)
            fun strings(key: String): List<String> = ((root[key] as? Json.Arr)?.items.orEmpty())
                .mapNotNull { (it as? Json.Str)?.value }.map(::clean).filter { it.isNotEmpty() }.take(MAX_ITEMS)
            val stats = ((root["stats"] as? Json.Arr)?.items.orEmpty()).mapNotNull { item ->
                val obj = item as? Json.Obj ?: return@mapNotNull null
                val value = clean(obj.stringOrNull("value")).take(12)
                val label = clean(obj.stringOrNull("label")).take(40)
                if (value.isEmpty()) null else StatCard(value, label)
            }.take(3)
            val order = ((root["mediaOrder"] as? Json.Arr)?.items.orEmpty())
                .mapNotNull { (it as? Json.Num)?.text?.toDoubleOrNull()?.toInt() }
                .filter { it in 0 until mediaCount }
                .distinct()
            return FikradoAdvice(
                openingQuestion = clean(root.stringOrNull("openingQuestion")),
                closingQuestion = clean(root.stringOrNull("closingQuestion")),
                kicker = clean(root.stringOrNull("kicker")).take(40),
                sources = strings("sources").take(4),
                stats = stats,
                mediaOrder = order,
                summary = clean(root.stringOrNull("summary")),
            )
        }
    }
}
