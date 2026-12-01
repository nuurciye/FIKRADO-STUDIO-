# FIKRADO Studio — Unified Architecture

**Goal:** one app, one identity, one engine, one production workspace.
**Base:** this repository at `fikrado/complete-video-export` (the inherited editor plus the
FIKRADO production layer, the story planner and the branded export).
**Companion documents:** `FEATURE_MIGRATION_MAP.md` (every feature and where it goes),
`PRODUCT_IDENTITY_MIGRATION.md` (every user-facing name and what it becomes).

FIKRADO Studio is built on **FFmpeg GUI** by Marco Morosi (EUPL-1.2; the APK as a whole
GPL-3.0). That origin is a legal fact and stays in the licences, notices and About page.
It is not a second product: users see only FIKRADO Studio.

---

## 1. Where we start (verified in the code)

| Area | Today | Problem for "one app" |
|---|---|---|
| Identity | `app_name` = "FFmpeg GUI", home wordmark "FFmpeg GUI", teal theme, upstream splash and icons | Wrong product name everywhere a user looks |
| Navigation | `MainActivity` NavHost: Home → FormatPicker → Config (editor) → Processing; Settings, About, Welcome, Compress, AiCheck, SvgEditor, CustomCommand, Transcript, FramePicker; plus `ProductionStudio` (FIKRADO) as one more route | Two front doors: the legacy Home and the FIKRADO studio |
| Projects | **Two stores.** `projects/ProjectStore` (legacy `SavedProject` = `ConversionSettings` + copied media) and `JsonFileProductionProjectRepository` (`ProductionProject`) | Two project lists, two formats |
| Rendering | **Two front ends, one backend.** Legacy: `ConversionViewModel` → `ExportService` → `ConversionEngine`. FIKRADO: `ProductionExportController` → `RenderQueue` → `FfmpegProductionAdapter` → `ConversionEngine` | Two progress/cancel/error paths |
| Engine | `core.engine.ConversionEngine` + `core.command.CommandBuilder` (FFmpeg command generation) + `media.FfmpegKitExecutor` | Already behind ports (`FfmpegExecutor`, `MediaProbe`, `StillMaker`…); good base |

The backend is sound and well tested (`:core:test`, ~200 suites). The work is to put one
front end, one project model and one render path over it — not to rewrite it.

---

## 2. Target structure

```
FIKRADO STUDIO (one Android app, one launcher entry)
│
├── Home ............ "Maxaan maanta tafatirnaa?" — brief → plan → video; recent work
├── Projects ........ one list: productions + editor projects (one catalogue)
├── Studio .......... one project open, workspaces share its state:
│   ├── Video Editor ........ the inherited timeline editor (clips, overlays, keyframes…)
│   ├── Scene Studio ........ scenes and the story track (FIKRADO planner/assembler)
│   ├── Effects Studio ...... effects lane, transitions, looks, chroma key, details
│   ├── Motion Graphics ..... cards (question, number, end), animated texts/overlays
│   ├── Audio Studio ........ waveform editor, EQ/dynamics, stems, denoise, narration, music
│   ├── Typography .......... captions (word-synced), subtitles, text looks, brand fonts
│   └── Render Studio ....... one export sheet, one queue, progress, cancel, history
├── Library ......... media, stickers, SVG drawings, fonts, logo (Brand Kit)
├── Templates ....... FIKRADO templates (Taariikhda Ma Ogtahay?, Sharaxaad Xog, Hook) + presets
├── Settings ........ one settings system (inherited categories + Brand Kit + assistant)
│
└── FIKRADO ENGINE (internal; never shown by backend name in normal workflows)
    ├── Media Engine ........... probe, staging, stills         (MediaProbe, StillMaker, CacheSourceStager)
    ├── Timeline Engine ........ clips, story track, scenes     (core.timeline, production.timeline)
    ├── Video Processing ....... filters, HDR, stabilise        (core.command.VideoFilters, core.hdr)
    ├── Audio Processing ....... mix, EQ, loudness, stems       (core.command.AudioFilters, core.audio, core.stems)
    ├── Compositing ............ overlays, blend, keys          (CommandBuilder overlay graph, core.look)
    ├── Effects ................ effect library, looks          (effects/, core.look)
    ├── Transitions ............ 101 transitions                (core.transition)
    ├── Subtitles .............. ASS, word captions, alignment  (core.subtitles, fikrado.ScriptAligner)
    ├── Animation .............. keyframes, motion on stills    (core.model.Keyframes, StillMotion)
    ├── Encoding ............... x264/x265/HW encoders          (EncoderArguments, HardwareCalibration)
    └── Render ................. plan → queue → run → publish   (production.render.*, ConversionEngine)
            │
            └── Media Backend Adapter: FFmpeg (FFmpegKitNext 6.1, LGPL/GPL) — third-party, credited
```

### Engine layering

```
Studio UI (Compose)
   │  uses only
   ▼
FikradoEngine API (core)              ← NEW facade: submit / observe / cancel / probe / preview helpers
   │
   ▼
Processing services (core)            ← existing: ConversionEngine, CommandBuilder, planners, timelines
   │
   ▼
Media backend adapter (media)         ← existing: FfmpegKitExecutor, FFmpeg* helpers
   │
   ▼
FFmpeg libraries (third party)
```

Rules:
1. `:core` stays Android-free. The facade lives in `core.engine.fikrado` (interfaces + plain types).
2. UI code may not import `ConversionEngine`, `FfmpegExecutor` or FFmpeg* classes directly; it talks to the facade
   (enforced later by a lint/grep check in CI).
3. The **Command Studio** is the one place where FFmpeg syntax is the product (an expert tool). It stays, labelled
   "Command Studio (advanced)"; its docs view may name FFmpeg because the commands are FFmpeg's.

---

## 3. One project format

`ProductionProject` (core, versioned JSON, already validated and tested) becomes **the** project:

```
ProductionProject
├── settings (size, fps)          ├── assets (media, cards, fonts, logo refs)
├── scenes[]                      │
│   ├── layers[] (VIDEO, IMAGE, AUDIO, TEXT, SHAPE, COMPOSITION…)
│   └── properties (story track, captions, roles…)
├── exportPresets[]               (new, schema v2)
└── legacy payload (optional)     (new, schema v2): the inherited editor's ConversionSettings JSON, untouched
```

Migration of inherited projects (`projects/ProjectStore`, `SavedProject`):
- **Never rewritten in place.** A `LegacyProjectImporter` (planned in V1.1) wraps each `SavedProject` as a
  `ProductionProject` with one scene of kind `editor` and the original JSON as `legacyPayload`. The Video Editor
  opens that payload exactly as today; nothing is lost, nothing is re-interpreted.
- Where the mapping is lossless (sequential clips, sounds, captions), the importer also fills real layers, so
  Scene Studio and Render Studio can use them. Where it is not, the payload stays authoritative.
- One `ProjectCatalog` lists both stores until every project is migrated; then the legacy store becomes read-only.

---

## 4. One render system

All exports — a single clip, the whole timeline, a scene, a documentary, an audio file, a picture —
go through `RenderQueue` (durable jobs, progress, cancel, history):

| Today | Target |
|---|---|
| Legacy export: `ConversionViewModel.export` → `ExportService` (foreground service + notification) → `ConversionEngine` | `FikradoEngine.submit(job)` → `RenderQueue` → adapter → `ConversionEngine`, run **inside** `ExportService` |
| Production export: `ProductionExportController` (in-process scope) | same queue; gains the foreground service, notification and Live Update the legacy path has |

The queue is the one source of truth for job state; the notification, the editor's export sheet and Render
Studio all observe it. The legacy `ConversionJob` remains the adapter's input (already the case for productions).

---

## 5. Design system

One theme: FIKRADO (Ink Navy `#10172B`, Cream `#F5EBDD`, Ember Orange `#FF7A18` single accent, Sand `#C9B18A`,
Teal `#1F4E5F`), Fraunces Black for display, Inter for UI text. Material 3 components stay (they are accessible
and tested); their colour scheme and type scale become FIKRADO's. The wallpaper-colour option stays available
but is off by default. The official logo/icon files are used as delivered, never redrawn.

---

## 6. Phases (status is kept current here)

| Phase | Content | Status |
|---|---|---|
| 0 | Production layer, story track, FIKRADO planner, branded export | **Done** (PR #1, CI green) |
| A | Identity: name, strings, theme, splash, launcher icon, logo, start screen, public folder, notices kept | **Done** |
| B | `FikradoEngine` facade (`core.fikrado.engine`, used by the studio); one Projects list (productions + editor projects + SVG drawings); one navigation shell (Home · Projects · Studio · Library · Templates · Settings) | **Done** for the studio; the inherited editor's own export still uses `ExportService` directly until D. The inherited tools page stays reachable from Studio › "Qalab kale" (camera, blank canvas, command studio) until C |
| C | Studio workspaces as views of one open project; legacy editor embedded as "Video Editor" | Planned |
| D | `LegacyProjectImporter`, schema v2, export presets, all exports through `RenderQueue` + `ExportService` | Planned |
| E | Migration tests with real legacy fixtures, render regression, "no legacy front door" check, release build | Planned |

Each phase lands as its own reviewed change with CI green; nothing is marked done until it builds and its tests pass.

---

## 7. Risks

| Risk | Mitigation |
|---|---|
| Losing inherited project data | Import wraps, never rewrites; legacy JSON kept verbatim; fixture tests before switching the default |
| Licence violation while renaming | Identity changes only product naming; EUPL/GPL texts, FFmpeg and model credits and the upstream author stay in About and `assets/licenses` |
| `applicationId` change | Kept as `com.cuscus.ffmpeggui` for now: changing it makes a separate install and strands existing data. Planned for the first public FIKRADO release, with an export/import path |
| Big-bang UI rewrite breaking tested editors | The inherited editor is embedded, not rewritten; workspaces are added around it |
| One queue for very different jobs (GIF, picture, audio, stems) | Adapter capabilities already gate jobs; legacy kinds go through the same `ConversionJob` |
| No device testing from CI | CI compiles, unit-tests and builds the APK; each phase ends with a manual checklist on a phone |
