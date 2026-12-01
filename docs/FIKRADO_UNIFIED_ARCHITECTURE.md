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
| B | One FIKRADO Engine API for every render (`core.fikrado.engine.FikradoEngine` + `DefaultFikradoEngine`: editor exports via `convert`, productions via `render`/queue, one backend); one project list (`core.fikrado.projects.ProjectCatalog` over the three stores, read-only); one navigation (`FikradoShell`: Home · Projects · Studio · Library · Templates · Settings); the inherited tools page folded into Studio › Files & tools and removed as a destination | **Done** — see §8 |
| C | One open project = one shared workspace: `core.fikrado.workspace.WorkspaceSession` (source of truth) + `WorkspaceAutosave`; Studio workspaces Scene · Video · Effects · Motion · Audio · Typography · Render as views of it (`StudioWorkspaceHost`); safe switching/closing; open project restored after the system closes the app; project finishing options in `metadata.properties` (optional, backward compatible) | **Done** — see §9 |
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

---

## 8. Phase B — evidence

| Requirement | Where | Proof |
|---|---|---|
| One FIKRADO Engine API | `core/.../fikrado/engine/FikradoEngine.kt` (`FikradoEngine`, `DefaultFikradoEngine`) | `ConversionViewModel` takes a `FikradoEngine` and exports with `engine.convert(job)`; the studio renders with `engine.render(...)`; `AppContainer.conversionEngine` is now **private** and used only as the engine's backend (`engineBackend`), which the FFmpeg production adapter shares. `ProductionExportController` was removed (no second render system). Test: `FikradoEngineTest` (convert delegates to the backend; a production is planned, queued and finishes) |
| One project list | `core/.../fikrado/projects/ProjectCatalog.kt`, `FikradoShell.ProjectsPage` | Productions (`JsonFileProductionProjectRepository`), editor projects (`ProjectStore`) and SVG drawings (`SvgDrawingStore`) in one list with store-unique keys. Test: `ProjectCatalogTest` (every entry of every store listed, same id in two stores keeps both, newest first, input untouched) |
| No loss of project data | — | The catalog only reads. Neither store's file format, location or write path changed in Phase B; open/duplicate/delete call the same store methods as before. Format markers kept (`ProjectJson.KIND`) |
| One navigation architecture | `FikradoShell` + `MainActivity` NavHost | The start destination is the shell; `Screen.Home` no longer exists; the inherited tools page is the Studio's "Files & tools" workspace inside the shell; flows that used to return "home" return to the shell |
| Editor and tools integrated | Studio › Workspaces / Files & tools | Video, audio, picture editors, SVG, compressor, AI check, recording, blank canvas, command studio and recent files open from Studio; the editors themselves are unchanged |
| Builds and tests | CI `core-verification.yml` | core tests (incl. new ones), app Kotlin compile, factory unit tests, debug APK — see the PR checks |

Still open after B (planned): editor exports report progress through `ExportService` rather than the render queue's job list (D); the two project stores are listed together but not yet one file format (D, `LegacyProjectImporter`); Studio workspaces open the inherited editor screens rather than one shared open project (C).

---

## 9. Phase C — one open project, one shared workspace

### Source of truth

`WorkspaceSession` (core, `AppContainer.workspaceSession`, process-wide) holds **the** open project:

```
ActiveProject(kind, id, name, production?, revision, savedRevision, workspace)
```

- A **production**'s document is held by the session. Every workspace reads `session.state` and writes with
  `session.update { … }`; no workspace keeps a copy. Every change raises `revision`.
- An **editor project / SVG drawing** keeps its document where it always lived (its editor's view model and its
  own store, unchanged format); the session records that it is the open project (`openEditorProject`), so both
  kinds share one notion of "the open project" without a second document model.
- The selected workspace is part of the session: leaving the Studio, opening another screen or rotating the phone
  never resets it.

### Lifecycle

| Event | Behaviour |
|---|---|
| Edit in any workspace | `update` → revision+1 → shown everywhere at once |
| Persistence | `WorkspaceAutosave` writes to the production store 0.6 s after the last change; `markSaved(revision)` clears "unsaved" only for the revision written, so an edit made during a write is never lost |
| Switch project | `saveAndThen(save) { open… }`: pending changes are written first; if the write fails nothing is switched and the user is told |
| Close (‹ Projects) | `saveAndThen(save) { close() }`; close is refused while changes are unsaved |
| Discard | only explicit (`discardUnsaved = true`); no screen uses it today |
| Delete the open project | `forgetIfOpen` releases it before the store deletes it |
| Process death | the open production's id is remembered; `restoreOpenProduction()` reopens it from the store |
| Render | the open production is saved first, then rendered from the saved document (FIKRADO Engine) |

### Workspaces (all over the same project)

| Workspace | Production project | Editor project |
|---|---|---|
| Scene | story editor (all tracks) | — |
| Video | story track: order, length, split, delete, clip sound | the inherited video editor |
| Effects | finishing: fill/fit, fades, clip sound, loudness, quality (kept in the project) | the editor's effect tools |
| Motion | pictures and cards: movement, length | overlays, keyframes, shapes |
| Audio | voice-over and music: volume, fades, position | waveform editor, EQ, stems |
| Typography | titles, captions (word captions: uppercase), sources | captions, subtitles |
| Render | FIKRADO Engine render with the project's options, progress, cancel | the editor's export (FIKRADO Engine `convert`) |

### Backward compatibility

- No migration was run and no file was rewritten. `ProductionProject.metadata.properties` is optional: old files
  read as empty and it is written only when used (test: `projectFilesWithoutPropertiesStillReadAndNewOnesRoundTrip`).
- Editor projects and drawings are untouched (format, store, editor).

### Tests

`WorkspaceSessionTest` (shared state across workspaces, workspace kept, unsaved-change refusal, save-then-switch,
revision-safe saves, autosave failure, explicit discard, editor projects, JSON backward compatibility),
`WorkspaceAutosaveTest` (debounced save, last edit wins), plus Phase B's `ProjectCatalogTest`, `FikradoEngineTest`.

### Still open (Phase D)

The editor project's document is still the inherited format held by its view model (one per open editor
project); folding it into `ProductionProject` (with the original JSON kept as a payload) and moving its export
progress onto the render queue are Phase D.
