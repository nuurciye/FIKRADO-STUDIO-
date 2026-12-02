package com.cuscus.ffmpeggui.core.production.fikrado

import com.cuscus.ffmpeggui.core.production.model.AssetId
import com.cuscus.ffmpeggui.core.production.model.AssetKind
import com.cuscus.ffmpeggui.core.production.model.LayerKind
import com.cuscus.ffmpeggui.core.production.model.ProductionAsset
import com.cuscus.ffmpeggui.core.production.model.ProductionProfile
import com.cuscus.ffmpeggui.core.production.model.ProductionProject
import com.cuscus.ffmpeggui.core.production.model.ProductionSettings
import com.cuscus.ffmpeggui.core.production.model.ProjectId
import com.cuscus.ffmpeggui.core.production.timeline.ProductionStoryTrack
import com.cuscus.ffmpeggui.core.production.validation.ProjectValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FikradoPlannerTest {
    private val script = "Ma ogtahay sida lacagta loo bilaabay? Kahor lacagta, dadku waxay isku beddelan jireen alaab. " +
        "Kadib waxaa yimid biro iyo dahab. Sanadkii 1971 ayaa dahabka laga gooyay doollarka. " +
        "Maxaa lacagta maanta qiimo u siiya?"
    private val photo1 = PlannerMedia(AssetId("p1"), PlannerMediaKind.IMAGE, "suuq.jpg")
    private val photo2 = PlannerMedia(AssetId("p2"), PlannerMediaKind.IMAGE, "dahab.jpg")
    private val clip = PlannerMedia(AssetId("c1"), PlannerMediaKind.VIDEO, "lacag.mp4", durationMs = 6_000)
    private val voice = PlannerSound(AssetId("v"), "cod.m4a", 20_000)
    private val music = PlannerSound(AssetId("m"), "muusig.mp3", 60_000)

    @Test fun alignerSpreadsWordsOverTheRecordingAndSkipsPauses() {
        val words = ScriptAligner.align("Hal laba. Saddex afar", 4_000, silences = listOf(1_800L..2_400L))
        assertEquals(listOf("Hal", "laba.", "Saddex", "afar"), words.map { it.text })
        assertTrue(words.zipWithNext().all { (a, b) -> a.startMs <= b.startMs })
        // No word starts inside the pause.
        assertTrue(words.none { it.startMs in 1_801L until 2_400L })
        assertTrue(words.last().endMs <= 4_000L)
        assertEquals(0L, words.first().startMs)
    }

    @Test fun planCoversTheNarrationWithCardsBeatsCaptionsAndEndCard() {
        val plan = FikradoPlanner.plan(
            EditBrief(template = FikradoTemplate.TAARIIKH, script = script, sources = listOf("Ferguson, The Ascent of Money")),
            media = listOf(photo1, clip, photo2), voice = voice, music = music,
        )
        val kinds = plan.steps.map { it.kind }
        assertEquals(StepKind.OPENING_CARD, kinds.first())
        assertEquals(StepKind.END_CARD, kinds.last())
        assertEquals(StepKind.CLOSING_CARD, kinds[kinds.size - 2])
        assertEquals("Ma ogtahay sida lacagta loo bilaabay?", plan.brief.openingQuestion)
        assertEquals("Maxaa lacagta maanta qiimo u siiya?", plan.brief.closingQuestion)
        // The story track is continuous from 0 and ends after the narration with the logo.
        plan.steps.zipWithNext().forEach { (a, b) -> assertEquals(a.endMs, b.startMs) }
        assertEquals(0L, plan.steps.first().startMs)
        assertTrue(plan.totalMs >= 20_000L + FikradoBrand.END_CARD_MS)
        // Something changes every few seconds.
        assertTrue(plan.steps.filter { it.kind == StepKind.BEAT }.all { it.durationMs <= FikradoTemplate.TAARIIKH.videoBeatMs })
        // Captions exist but never under the question cards.
        assertTrue(plan.captions.isNotEmpty())
        val opening = plan.steps.first()
        assertTrue(plan.captions.none { it.startMs in opening.startMs until opening.endMs })
        assertEquals("sources", plan.texts.single().id)
        assertEquals(listOf(FikradoPlanner.ROLE_VOICE, FikradoPlanner.ROLE_MUSIC), plan.sounds.map { it.role })
    }

    @Test fun videoBeatsAdvanceThroughTheClip() {
        val plan = FikradoPlanner.plan(EditBrief(template = FikradoTemplate.HOOK, script = script), listOf(clip), voice = voice)
        val beats = plan.steps.filter { it.kind == StepKind.BEAT }
        assertTrue(beats.size > 2)
        assertEquals(0L, beats[0].sourceStartMs)
        assertEquals(beats[0].durationMs, beats[1].sourceStartMs)
        assertTrue(beats.all { it.sourceStartMs + it.durationMs <= clip.durationMs })
        assertTrue(plan.captions.all { it.text == it.text.uppercase() })
    }

    @Test fun withoutVoiceEachPictureIsShownOnceAndNotesSaySo() {
        val plan = FikradoPlanner.plan(EditBrief(prompt = "Taariikhda dahabka?"), listOf(photo1, photo2))
        assertEquals(2, plan.steps.count { it.kind == StepKind.BEAT })
        assertTrue(plan.captions.isEmpty())
        assertFalse(plan.notes.isEmpty())
        assertEquals("Taariikhda dahabka?", plan.brief.openingQuestion)
    }

    @Test fun explainerPlacesNumberCardsInsideTheStory() {
        val plan = FikradoPlanner.plan(
            EditBrief(template = FikradoTemplate.EXPLAINER, script = script, stats = listOf(StatCard("1971", "dahabka laga gooyay"))),
            listOf(photo1, photo2), voice = voice,
        )
        val stat = plan.steps.single { it.kind == StepKind.STAT_CARD }
        assertEquals("1971", stat.card?.value)
        plan.steps.zipWithNext().forEach { (a, b) -> assertEquals(a.endMs, b.startMs) }
    }

    @Test fun adviceFillsTheBriefAndOrdersTheMedia() {
        val text = """Here you go:
            ```json
            {"openingQuestion":"Lacagtu xaggee bay ka timid?","closingQuestion":"Yaa leh lacagta?","kicker":"TAARIIKHDA MA OGTAHAY?",
             "sources":["Niall Ferguson — The Ascent of Money"],"stats":[{"value":"1971","label":"Nixon shock"},{"value":"","label":"x"}],
             "mediaOrder":[2,0,9,0],"summary":"Waxaan ka bilaabay dahabka."}
            ```"""
        val advice = FikradoAdvice.parse(text, mediaCount = 3)
        assertEquals("Lacagtu xaggee bay ka timid?", advice.openingQuestion)
        assertEquals(listOf(2, 0), advice.mediaOrder)
        assertEquals(1, advice.stats.size)
        val plan = FikradoPlanner.plan(EditBrief(script = "Hal laba saddex."), listOf(photo1, clip, photo2), voice = voice, advice = advice)
        assertTrue(plan.assisted)
        assertEquals("Lacagtu xaggee bay ka timid?", plan.brief.openingQuestion)
        assertEquals(photo2, plan.steps.first { it.kind == StepKind.BEAT }.media)
        assertTrue(FikradoAdvice.requestBody(EditBrief(script = "x"), listOf(photo1), 1000).contains("\"model\""))
    }

    @Test fun responseTextReadsTheAssistantBlocks() {
        val body = """{"content":[{"type":"text","text":"{\"openingQuestion\":\"A?\"}"}],"stop_reason":"end_turn"}"""
        assertEquals("{\"openingQuestion\":\"A?\"}", FikradoAdvice.responseText(body))
    }

    @Test fun assembledProjectIsValidAndKeepsTheStoryOrder() {
        val assets = listOf(
            ProductionAsset(photo1.assetId, AssetKind.IMAGE, "content://p1", "suuq.jpg"),
            ProductionAsset(photo2.assetId, AssetKind.IMAGE, "content://p2", "dahab.jpg"),
            ProductionAsset(clip.assetId, AssetKind.VIDEO, "content://c1", "lacag.mp4", durationMs = 6_000),
            ProductionAsset(voice.assetId, AssetKind.AUDIO, "content://v", "cod.m4a", durationMs = 20_000),
            ProductionAsset(music.assetId, AssetKind.AUDIO, "content://m", "muusig.mp3", durationMs = 60_000),
        )
        val project = ProductionProject(
            id = ProjectId("p"), name = "Lacagta", profile = ProductionProfile.DOCUMENTARY,
            settings = ProductionSettings(1080, 1920, 30), scenes = emptyList(), assets = assets,
        )
        val plan = FikradoPlanner.plan(
            EditBrief(script = script, sources = listOf("BBC")), listOf(photo1, clip, photo2), voice = voice, music = music,
        )
        val cards = plan.steps.filter { it.card != null }.associate { step ->
            step.id to ProductionAsset(AssetId("card-" + step.id), AssetKind.IMAGE, "file:///cards/${step.id}.png", "${step.id}.png")
        }
        var counter = 0
        val built = FikradoAssembler.assemble(project, plan, cards) { "id-${counter++}" }
        assertTrue(ProjectValidator().validate(built).issues.toString(), ProjectValidator().validate(built).issues.isEmpty())
        val scene = built.scenes.single()
        val main = ProductionStoryTrack.mainTrack(scene)
        assertEquals(plan.steps.size, main.size)
        assertEquals(plan.steps.map { it.startMs }, main.map { it.startMs })
        assertEquals(plan.totalMs, ProductionStoryTrack.videoLengthMs(scene))
        val captions = scene.layers.single { it.properties[FikradoAssembler.ROLE] == FikradoAssembler.ROLE_CAPTIONS }
        assertEquals(plan.captions, FikradoAssembler.decodeWords(captions.properties[FikradoAssembler.WORDS]))
        assertEquals(2, scene.layers.count { it.kind == LayerKind.AUDIO })
        assertTrue(scene.layers.filter { it.kind == LayerKind.VIDEO }.all { it.properties["muted"] == "true" })
        assertEquals(cards.size + assets.size, built.assets.size)
    }

    @Test fun parsesSilenceDetectLog() {
        val log = "[silencedetect @ 0x1] silence_start: 3.19982\n[silencedetect @ 0x1] silence_end: 3.90023 | silence_duration: 0.7\n" +
            "[silencedetect @ 0x1] silence_start: 16.5"
        assertEquals(listOf(3_199L..3_900L, 16_500L..16_800L), ScriptAligner.parseSilences(log, 16_800))
    }
}
