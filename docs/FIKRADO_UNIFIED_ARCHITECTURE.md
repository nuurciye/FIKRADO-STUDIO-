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
| E | Verification and release readiness: workspace verification tests, on-device smoke test in CI (Android 14 emulator: migration, navigation, seven workspaces, rotation, background, one export queue with real FFmpeg, process death), performance measurements, two defects fixed (render destination permission across restarts, test fixture fidelity), manual real-device checklist | **Done, with the limits in §11** — real-phone testing still open |
| F | Production render reliability: the one export queue keeps the app in the foreground (media processing service) with one notification for editor exports and production renders, Cancel from the notification, INTERRUPTED status (never resumed, never shown as done, retry restarts from the beginning), half-written outputs removed at restart, staging of concurrent jobs no longer wiped, swiping the app away no longer stops renders | **Done** — see §12; real-device run on the S24 Ultra still to be reported |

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
installs. Phase E decision: they stay (see §11).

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

---

## 11. Phase E — verification and release readiness

No new architecture. What was added is verification, plus two defects fixed on evidence.

### Final architecture status

| Concern | One of it | Where |
|---|---|---|
| Project model | `ProductionProject` (with `legacySource` for editor projects and drawings) | `core.production.model` |
| Document owner | `ProjectDocuments` (one lock, one repository) | `core.production.migration` |
| Migration | `LegacyProjectMigrator` v1 (journal, verify, retry, rollback) | same |
| Open project | `WorkspaceSession` (+ `WorkspaceAutosave`) | `core.fikrado.workspace` |
| Project list | `ProjectCatalog` | `core.fikrado.projects` |
| Engine | `FikradoEngine` / `DefaultFikradoEngine` (FFmpeg backend) | `core.fikrado.engine` |
| Export queue | `RenderQueue` (renders + editor exports) | `core.production.render` |
| Navigation | `FikradoShell` (six tabs), Studio workspaces (seven) | `app/fikrado` |

The older readers of `project.json` / `drawing.svg` remain, by design, for projects that are not canonical
(failed or rolled back migrations). They are no front door: nothing new is written through them except saves of
such a project.

### Evidence

**JVM (CI job "Core JVM tests and Android app compile"):** all core tests (`:core:test`), including
`LegacyProjectMigrationTest` (14), `UnifiedRenderQueueTest` (11), `StudioWorkspacesVerificationTest` (3, new: an
edit through each of the seven workspaces with the exact operation its screen performs, seen by the others,
autosaved through `ProjectDocuments`, identical after close and reopen; safe switching with unsaved work and with a
failing save; the Render workspace renders exactly what the others made), app compile, factory tests, `assembleDebug`.

**Device (CI job "Android emulator smoke test", `scripts/device-smoke.sh`, Android 14 x86_64 emulator, 4 cores,
4 GB):** the debug APK is installed; legacy fixtures in their real on-disk format are seeded before the first start;
the app is then driven over adb (UI taps from accessibility dumps) and through a debug-only harness
(`app/src/debug/.../smoke/DeviceSmokeReceiver.kt`, not in release builds) that calls the real app objects.
48 checks, all passing in the final run, among them:

- migration on the device: 4 verified, 2 broken originals reported as FAILED; the 7 original files byte-for-byte
  unchanged (SHA-256 before/after); canonical documents unchanged by 3 restarts and a second run; migrated editor
  projects open through `ProjectStore` with their sources, sound and `lastExport`; the drawing opens with its name;
- UI: onboarding, the six tabs, the Projects list (migrated projects, the "could not be migrated" panel), a migrated
  editor project opened in the editor, a new production through all seven workspaces, rotation keeps the workspace
  and the process (no restart), 10 s in the background and back to the same workspace;
- one export queue with real FFmpeg (60 s 1920×1080 H.264 test video): editor export with progress, duplicate
  refused, three renders queued, duplicate output refused, a queued render cancelled then retried (attempt 2), a
  running render cancelled;
- process killed (`kill -9`) during a render: after restart the editor export is shown FAILED/interrupted and the
  production render is re-queued and completes;
- no FATAL EXCEPTION, no ANR.

### What resumes after the app is stopped (tested)

| Job | Backgrounded (app still alive) | Process killed |
|---|---|---|
| Editor export | Continues; `ExportService` keeps the app in the foreground with a notification | Not resumed: shown FAILED "interrupted"; export again from the editor |
| Production render | Continues while Android keeps the process; **no foreground service**, so Android may stop it | Re-queued at the next start and **rendered again from the beginning** (tested); a destination chosen in the file picker stays writable (persisted permission, fixed in this phase; picker path not in the automated test) |

Nothing resumes mid-file.

### Performance (emulator, not a phone; software GPU)

| Measure | Result |
|---|---|
| Cold start (`am start -W`, 3 runs, first includes migration) | 3.8–5.6 s (swiftshader GPU; measure on a phone) |
| Migration on the device (6 originals) | part of the first start; a second run plus reopening every project: 0.16–0.34 s, nothing written |
| Migration, JVM, 500 editor projects | first run 2.8 s, idempotent re-run 0.45 s, list all 35 ms, one document read 0.2–0.6 ms |
| Queue overhead | 0.3–0.4 ms per job (500 jobs) |
| Editor export, 60 s 1080p → MP4 (x264 "fast" setting, CRF 18) | 15.6–24.4 s, 54 MB |
| Production render, 10 s 1080×1920 with caption | 5–8 s each, 4.9 MB |
| Production render, 60 s 1080×1920 | 23–37 s, 30 MB |
| CPU during exports | up to ~3.2 of 4 cores (x264 threads) |
| Memory after exports | PSS ~200 MB, RSS ~327 MB |
| Native heap after GC, per export step (7 exports) | flat at 25–28 MB: no per-export leak (a reading of ~540 MB without a GC was memory awaiting finalisation, not in use) |

Export quality was not changed. Thermal behaviour cannot be measured on an emulator.

### Defects found and fixed in Phase E

1. **Re-queued production renders could not write their file after a restart.** The destination chosen with the
   system file picker was only granted for the process that chose it. Fixed in `ProductionStudioRoute`: write
   access is persisted when the render is queued, and given back (write only) when its job has ended. The device
   test writes to MediaStore entries the app owns, so this picker path is covered by the manual checklist (#11, #16),
   not by the automated run.
2. **Test fixture fidelity.** The full editor fixture's sound used a span the editor's reader rejects; the on-device
   check (editor reads 0 sounds) caught it. Fixed the fixture to the real format; the device check now proves the
   sound is read.

### Known limitations (not fixed in Phase E)

- Not tested on a physical phone: no device was available. The emulator does not cover real hardware encoders,
  thermals, OEM background limits or real storage. See `docs/ANDROID_TEST_CHECKLIST.md`.
- Production renders have no foreground service (above). A long render left in the background can be stopped by
  Android; it restarts from the beginning at the next app start.
- A re-queued render starts as soon as the app starts, before the user opens the Studio.
- The editor timeline is not converted into scenes (that would lose data); editor projects open in their editor.
- With very many projects, the project list waits for the start-up migration check (0.45 s per 500 projects on a
  desktop JVM; slower on a phone).
- Nested-edit renders into the cache and analysis passes do not use the export queue (they are not exports).
- The debug APK is 256 MB (two ABIs, FFmpeg, on-device models). Not a release build.
- The emulator's own launcher sometimes stops responding on the CI host; the smoke script closes that system
  dialog and notes it in its report.
- Pre-existing compiler deprecation warnings in inherited code are unchanged; none comes from Phase D/E code.

---

## 12. Phase F — production render reliability

Still one queue (`RenderQueue`), one engine (`FikradoEngine`), one FFmpeg backend. What changed is how the
queue survives the Android lifecycle.

### Foreground service

| Before | Phase F |
|---|---|
| Only editor exports had a foreground service (`ExportService`, started by the editor's view model) | `AndroidExportNotifier.attachQueue` follows `FikradoEngine.jobs`: while **any** job is queued or running, `ExportService` holds the foreground, for editor exports and production renders alike |
| Production renders ran without one: Android could stop them in the background | Same service and notification for renders |
| Swiping the app away cancelled the export | The queue goes on; Cancel is in the notification. (An export the editor was still preparing ends with the editor screen, as before.) |
| Android 15's 6-hour limit cancelled the export | The running job becomes INTERRUPTED (retryable), not "cancelled by the user" |

- Type: `mediaProcessing` on Android 15+ (target SDK 37), `dataSync` before; both declared with their permissions
  (`FOREGROUND_SERVICE_MEDIA_PROCESSING`, `FOREGROUND_SERVICE_DATA_SYNC`); `POST_NOTIFICATIONS` is asked before a
  production render too (`rememberNotificationsFirst`, the editor's flow). Without the permission the render still
  runs; only the notification is missing.
- The notification shows the running job: its name, stage (the queue record now carries the stage), percentage,
  time left, "· N more in the queue", and **Cancel** (cancels that job in the queue). The editor's own preparing
  steps and transcripts (not queue jobs) keep their notification through the same notifier.
- The service is let go only when neither the queue nor the editor has work.
- Android 12+ refuses a foreground service to an app that is in the background (seen on the emulator:
  "startForegroundService() not allowed"). A job that begins then (for example a queued render restored at a start
  that was not the user's) runs with a plain notification, and takes the foreground as soon as the app is back on
  screen (`AndroidExportNotifier.appVisible`, called from `FfmpegGuiApp`). Jobs the user starts from the app always
  get it at once.
- Cancel in the notification is a **broadcast** (`ExportCancelReceiver`), not a service start: the emulator showed
  "Background start not allowed" for the old service-start Cancel when the app had no foreground service. A
  broadcast is always delivered.

### Interruption and recovery

- New status **INTERRUPTED** (terminal, never a success): a job that was RUNNING when the process died, or that
  reached Android's time limit.
- At restart: production renders that were RUNNING → INTERRUPTED with a reason; those still QUEUED (never started)
  run. Editor exports that were queued or running → INTERRUPTED (their work lived in the dead process; export again
  from the editor). Nothing is resumed mid-file: FFmpeg cannot continue a half-written MP4.
- **Retry** (`retry`) works for FAILED, CANCELLED and INTERRUPTED: a new attempt (`~retry<n>`), from the beginning,
  the first record kept as history.
- **Half-written outputs:** `ConversionEngine` notes the file FFmpeg is writing (`InFlightOutputs`,
  `files/fikrado-queue/in-flight.txt`) and forgets it when it is complete or removed. At the next start, anything
  still noted is deleted (only inside the app's own folders) before any export runs.
- **Staging:** `CacheSourceStager` used to delete every other staging folder whenever one was opened (it assumed one
  conversion at a time). With renders running in the background while the user edits, a part rendered for the
  editor could wipe the staged sources of the running export. Now only folders of sessions not open in this process
  (left by a dead process) are removed.
- A render's destination picked in the system file picker keeps its write permission across a restart (Phase E);
  after an interruption the file there may be incomplete until the job is retried; it is never reported as done.

### What resumes after what (tested on the emulator, §12 evidence)

| Event | Editor export | Production render |
|---|---|---|
| Home / other apps / screen off | continues (foreground service) | continues (foreground service) |
| App swiped away from Recents | stops (its editor screen ends) | continues |
| Cancel in the notification or the queue | cancelled | cancelled |
| Process killed (low memory, Force stop) | INTERRUPTED, export again from the editor | INTERRUPTED, **Retry** renders it again from 0 |
| Android's 6-hour limit (Android 15+) | INTERRUPTED | INTERRUPTED, retryable |

### Evidence (CI emulator, Android 15 x86_64, `scripts/device-smoke.sh`)

Everything from Phase E, plus: a 4-minute production render holds a foreground service of type media processing
with the ongoing export notification; the app is navigated while it renders; Home and screen off — still rendering,
same process, finished; the service is let go when the queue is empty; a render cancelled from the notification's
Cancel button; a render killed with `kill -9`: INTERRUPTED (with the editor export queued behind it), its half-written
output removed at restart, Retry renders it again from the beginning (attempt 2, complete file).

JVM: `RenderQueueTest` (restart → INTERRUPTED, queued renders run, retry), `UnifiedRenderQueueTest` (time-limit
interrupt, retry), `ConversionEngineTest` (output noted only while written; failed/cancelled forgotten; half-written
outputs removed at the next start, never outside the app's folders).

### Performance

Export settings and quality are unchanged (same encoders, CRF, resolution, frame rate). One FFmpeg at a time for
exports (the queue's single worker). Emulator figures are in the Phase F report; memory after exports ~195 MB PSS.

### APK size (investigation, nothing removed)

Debug APK 256 MB. Compressed share: dex 101 MB (39 %, the debug build is not shrunk; release already runs R8 with
resource shrinking), `lib/x86_64` 75 MB (29 %, only emulators and Chromebooks need it), `lib/arm64-v8a` 60 MB (23 %),
`assets/effects` 15 MB. Largest native libraries (both ABIs): ONNX Runtime 63 MB, libavcodec 36 MB, libavfilter
12 MB, sherpa-onnx 10 MB. Safe options, none applied yet: (1) publish an Android App Bundle or ABI-split APKs, so a
phone downloads only arm64 (about −75 MB); (2) measure the release APK, where R8 already shrinks the dex; (3) ONNX
Runtime as an on-demand feature module for the AI tools; (4) check `assets/effects` for unused entries.

### Defects found on the emulator during Phase F (fixed)

1. The notification's Cancel was a service start and was refused while the app was in the background without its
   foreground service → now a broadcast receiver.
2. A job that began while the app was in the background never got its foreground service → it is requested again
   when the app comes back on screen.
3. `CacheSourceStager` removed the staging of every other running conversion (found in review; see above).

### Known limitations

- An interrupted render restarts from 0 (no mid-file resume).
- A job that begins while the app is in the background runs without the foreground guarantee until the app is opened
  (Android's rule).
- Editor exports are not retryable after a process death (their job is built by the editor; export again).
- Editor exports still end when the app is swiped away from Recents (they belong to the editor screen).
- OEM battery managers (Samsung "Optimised"/"Deep sleeping apps") can still stop a foreground service; to be checked
  on the S24 Ultra (`docs/S24_ULTRA_RENDER_CHECKLIST.md`).
- Packed outputs (videos split into parts) are cleaned by the engine on failure but not by the restart check.
