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
| D | One canonical project document for every project (`ProductionProject.legacySource`, `ProjectDocuments`), safe journalled migration of editor projects and drawings (`LegacyProjectMigrator`, real-format fixtures), one export queue for production renders and editor exports (`RenderQueue` + `QueueTask`, `FikradoEngine.convert/retry`), duplicate-job refusal, retry, interrupted-export recovery | **Done** — see §10 |
| E | Render regression, "no legacy front door" check, release build | Planned |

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

### Closed in Phase D

The editor project's document and its export progress were the two open points; §10 covers both.

---

## 10. Phase D — one project model, one export queue

### One canonical document

`ProductionProject` is the canonical document of **every** project. A new optional field,
`legacySource: LegacyProjectSource`, holds the content of an editor project (`project.json`) or a drawing
(`drawing.svg` + its name) **verbatim, as text** — every field, including ones this version does not know, survives.
What the shared workspaces can use directly is projected onto the canonical fields: name, created/modified
times and the media it uses (`assets`: sources, sounds, picture overlays, with kind and length). The editor's
timeline is *not* re-interpreted into scenes: that mapping would be lossy, so the verbatim document stays
authoritative for the editor.

- Project ids are kept: an editor project and a drawing keep their folder's id; catalog keys (`editor:<id>`,
  `drawing:<id>`) are unchanged, so nothing is listed twice and nothing disappears.
- Old production files (no `legacySource`) read unchanged; the field is written only when present.

`core.production.migration.ProjectDocuments` is the **one owner** of project documents (one lock, one repository:
`files/production-projects/`):

| Who | Reads / writes through |
|---|---|
| Editor (`ProjectStore`) | `document(EDITOR, id)` / `saveDocument(EDITOR, …)` — the editor still speaks `SavedProject` JSON, but it lives inside the canonical project |
| Drawing editor (`SvgDrawingStore`) | `project(id)` / `saveDocument(DRAWING, …)` |
| Studio workspaces (`WorkspaceAutosave`, `ProductionStudioRoute`) | `saveProduction(project)` — keeps the document and media the editor saved meanwhile (field-level merge, tested) |
| Project list (`ProjectCatalog`) | `all()` — canonical projects of every kind; entries of the older readers only for projects that are not canonical (failed / rolled back) |
| Open project (`WorkspaceSession`) | `openEditorProject(…, canonical =)` — every workspace sees the same canonical data; productions are edited in the Studio workspaces, editor projects and drawings in their own editors |

`saveDocument` checks the text before writing (an editor document that does not parse never replaces a good one)
and never overwrites a production or a project of another kind with the same id.

### Safe migration (`LegacyProjectMigrator`, version 1)

Runs at every start (`AppContainer`, IO), idempotent: only what is not migrated yet is touched.

1. **Originals are read-only.** `FileLegacyOriginals` only lists and reads `projects/<id>/project.json` and
   `drawings/<id>/drawing.svg`. Media, thumbnails and folders stay where they are. Nothing is moved or deleted.
2. **Journal first** (`files/fikrado-migration/journal.json`, atomic): `PENDING` → canonical written → `WRITTEN` →
   read back and checked → `VERIFIED`.
3. **Verification:** same id, kind, checksum (SHA-256 of the original), verbatim content, and the original
   unchanged since it was read. Only then does the canonical document own the project.
4. **Failure:** the canonical copy this run wrote is removed (only if it is exactly that copy); `FAILED` with the
   reason and an attempt count; the project keeps opening and saving **through its original, the old way**.
   Retried automatically up to 3 times, again whenever the original changes, and on demand (Projects › Isku day).
5. **Interrupted run:** `PENDING` without a canonical file → redone; canonical file without `VERIFIED` → verified
   and finished. Deterministic output: the same original always gives byte-identical canonical JSON.
6. **Conflicts** (id used by a production or another kind; original changed after it was migrated *and* edited
   here; unreadable canonical file) → `CONFLICT`, neither file changed, shown in Projects.
7. **Rollback** (Projects › Asal, with confirmation): the canonical document is moved to
   `files/fikrado-migration/recovery/` (kept, with every edit since migration), journal `ROLLED_BACK`, the original
   opens again. It is not migrated again until asked.
8. **Deletion by the user** is journalled (`DELETED`), so a leftover original never resurrects a deleted project.

The older readers (`ProjectStore.read` of `project.json`, `SvgDrawingStore` of `drawing.svg`) are **kept**: they
serve every project that is not canonical. They are removed only after compatibility is demonstrated on real
installs (Phase E decides).

### One export queue

`RenderQueue` now runs two kinds of work in one line, on one worker:

- `RenderPlan` — production renders (durable; re-queued if the process died while running);
- `QueueTask` — editor exports (`FikradoEngine.convert` queues the `ConversionJob` and waits; events still reach
  the editor, `ExportService` still keeps the process in the foreground and shows the notification).

One record for both (`RenderJobSnapshot`: `kind`, `label`, `attempt`, `retryOf`, `dedupeKey`, status, progress,
issues), observed by the Render workspace and Studio (`ExportQueueList`, with Jooji / Isku day).

- **Duplicates:** a job whose key is already queued or running is refused — same output URI for renders
  (`duplicate_job` issue), `editor:<project>:<format>` for editor exports (`FailureReason.ALREADY_EXPORTING`).
- **Cancel:** from the queue, or by cancelling the waiting editor (its Cancel button) — the queue job stops too.
- **Retry:** `retry(jobId)` runs a failed or cancelled job again as a new job (`<id>~retry<n>`), keeping the
  first record.
- **Lifecycle:** an editor export cannot outlive its process (its sources are content URIs held by the editor);
  one that was queued or running when the app died is restored as `FAILED` / `interrupted`, never as running,
  and is exported again from the editor.
- A late progress report never reopens an ended job; a job cancelled while its backend finishes stays cancelled.
- Not exports and therefore not queued: internal intermediate renders of nested edits into the cache
  (`FfmpegNestedRenderer`) and analysis passes (silences, waveforms, thumbnails).

### Files

core: `production/model/ProductionProject.kt`, `ProductionProjectJson.kt` (legacySource);
`production/migration/` (`LegacyDocuments.kt`, `LegacyProjectMigrator.kt`, `MigrationJournal.kt`,
`ProjectDocuments.kt`, `FileLegacyOriginals.kt`); `production/persistence/ProductionProjectRepository.kt`
(`loadReadable`); `production/render/RenderQueue.kt`, `RenderJobStore.kt`, `ProductionRenderSubmission.kt`;
`fikrado/engine/FikradoEngine.kt`; `fikrado/projects/ProjectCatalog.kt`; `fikrado/workspace/WorkspaceSession.kt`;
`engine/ConversionJob.kt` (two failure reasons).
app: `di/AppContainer.kt`, `projects/ProjectStore.kt`, `svgedit/SvgDrawingStore.kt`, `ProductionStudioRoute.kt`,
`fikrado/FikradoShell.kt`, `fikrado/StudioWorkspaces.kt`, `MainActivity.kt`, `conversion/ConversionViewModel.kt`,
`conversion/ConversionMessages.kt`, `res/values/strings.xml`.

### Tests

`LegacyProjectMigrationTest` (14) with real-format fixtures (`core/src/test/resources/legacy-fixtures/`: a full
editor project with an unknown future field, a minimal older one with a blank name, one with a nested edit and an
editor left open above, a half-written file, one whose id does not match its folder, an SVG drawing with its
name): every type migrated with id and verbatim content; originals byte-for-byte unchanged; deterministic and
idempotent; interrupted after writing and before writing; original changing during migration; failed projects
readable and saved the old way, retry; rollback keeps the edits; id conflicts; editor and Studio saves merged;
born-canonical documents and refused bad saves; deletion not resurrected; catalog lists each project once;
pre-Phase D production files read.
`UnifiedRenderQueueTest` (11): renders and editor exports in one FIFO queue; progress; cancel queued and running;
duplicate refusal (output and editor key) and reuse after the end; retry as new attempts; interrupted editor export
restored as failed; older stored jobs read with defaults; through `DefaultFikradoEngine`: editor export waits
behind a render, duplicate refused, caller cancellation cancels the job, failures recorded.
Existing `RenderQueueTest`, `RenderJobStoreTest`, `FikradoEngineTest`, `WorkspaceSessionTest`, `ProjectCatalogTest`
unchanged and passing.
