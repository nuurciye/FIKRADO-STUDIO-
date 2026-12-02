# Product Identity Migration

FIKRADO Studio is the only product a user sees. FFmpeg GUI (Marco Morosi, EUPL-1.2) is the open-source
base it is built on, and FFmpeg is a third-party library inside it: both stay credited exactly where the
law and honesty require it (licences, About, model provenance), and nowhere else.

## Rules

1. **Product name** in every user-facing place: *FIKRADO Studio* (short: *FIKRADO*).
2. **Engine name** in normal workflows: *FIKRADO Engine* (e.g. "Starting FIKRADO Engine…"). Filter names
   in hints are described by what they do, not by the backend ("FFmpeg's unsharp" → "edges stand out").
3. **Kept as is (legal/provenance):** the EUPL/GPL texts and notices, `assets/licenses/**`, About › Licences,
   "FFmpeg n6.1 / FFmpegKitNext" in About, and statements that a model was converted or a file is hosted by the
   FFmpeg GUI project (they are facts about who made those files).
4. **Command Studio** is an FFmpeg-syntax tool by nature: it keeps saying "FFmpeg command" where the
   commands are FFmpeg's, under the FIKRADO name "Command Studio (advanced)".
5. **Logos and icons** are only the official FIKRADO Studio artwork (`drawable-nodpi/fikrado_logo_full.webp`, lossless),
   scaled but never redrawn; the launcher symbol is cut out of it by colour, its pixels unchanged.
6. **Internal identifiers** (`com.cuscus.ffmpeggui` package and applicationId, class names such as
   `FFmpegGUITheme`) are not user-facing and stay until the planned rename (see architecture §7).

## Changes (Phase A)

| Place | Before | After | Status |
|---|---|---|---|
| Launcher name (`app_name`) | FFmpeg GUI | FIKRADO Studio | done |
| Home wordmark (`home_title_*`) | "FFmpeg" "GUI" | "FIKRADO" "Studio" (plain type, not the logo) | done |
| Start screen | inherited Home | FIKRADO Studio home; the inherited tools open from it ("Qalabka") | done |
| Theme | teal / wallpaper colours on by default | FIKRADO colours; wallpaper colours optional, off by default | done |
| Splash background | `#18181B` | Ink `#0E1116` | done |
| Launcher icon | upstream artwork | adaptive icon: the official symbol (film-strip F + play) lifted from the official artwork on Ink Navy, monochrome layer for themed icons, legacy PNGs mdpi–xxxhdpi | done |
| Splash | upstream animated icon | system splash: the symbol on Ink Navy; then the full official logo for 1 s on a cold start (tap skips) | done |
| About, studio home | upstream shape logo | the full official logo | done |
| Palette | Ink #0E1116 / Cream #F3EADB / Ember #E8622A | Ink Navy #10172B / Cream #F5EBDD / Ember Orange #FF7A18 (Dec 2026) | done |
| Export status | "Starting FFmpeg…" | "Starting FIKRADO Engine…" | done |
| Welcome, About motto, privacy notes | "FFmpeg GUI …", "no internet permission at all" | "FIKRADO Studio …", accurate statement about the opt-in assistant | done |
| Background-work notifications | "Open FFmpeg GUI…" | "Open FIKRADO Studio…" | done |
| Hints naming FFmpeg filters | "(FFmpeg's unsharp)" etc. | described without the backend | done |
| Public copies folder | Movies/FFmpegGUI, Pictures/FFmpegGUI | Movies/FIKRADO, Pictures/FIKRADO | done (new files only; old files stay where they are) |
| Source-code link (Settings) | github.com/marcomorosi06/FFmpegGUI | github.com/nuurciye/FIKRADO-STUDIO- ; upstream credited in About | done |
| About › app licence | "FFmpeg GUI" | "FIKRADO Studio — built on FFmpeg GUI by Marco Morosi (EUPL-1.2)" | done |
| Model provenance ("converted to ONNX by …") | "by FFmpeg GUI" | "by the FFmpeg GUI project" (fact kept) | done |
| `docs/FEATURES.md`, `README.md` | FFmpeg GUI | FIKRADO Studio, with a "Built on" section | done |
| Translations | only `values/` exists | — | n/a |

Internal markers kept for compatibility: the inherited project files' `"kind": "FFmpeg GUI project"`
(checked on read; changing it would make saved projects unreadable) and the private output folder name.

## Open items

- applicationId/package rename (data migration needed; planned for the first public release).
