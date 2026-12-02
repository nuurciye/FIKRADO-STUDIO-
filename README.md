# FIKRADO Studio

**Siraha qarsoon iyo xaqiiqooyinka aan la aqoon.**

FIKRADO Studio is the Android production studio of FIKRADO, a Somali channel about verified
history and little-known facts. Describe the video, add pictures, clips, narration and music,
approve the edit plan, and get a finished 9:16 video in the FIKRADO look: question cards,
pictures in motion, word-by-word captions, sources and the logo end card. Everything else a
full editor needs is inside too: timeline, transitions, keyframes, overlays, effects, audio
studio, subtitles, SVG and picture editing, and an advanced command studio.

Media is processed on the phone by **FIKRADO Engine**. The only use of the internet is the
optional Claude assistant, which receives text only.

## Documentation

- [How a FIKRADO video is made](docs/FIKRADO_STUDIO.md)
- [Unified architecture](docs/FIKRADO_UNIFIED_ARCHITECTURE.md)
- [Feature migration map](docs/FEATURE_MIGRATION_MAP.md)
- [Product identity migration](docs/PRODUCT_IDENTITY_MIGRATION.md)
- [All features](docs/FEATURES.md) · [Building](docs/BUILDING.md) · [Models](docs/MODELS.md)

## Build

```bash
./scripts/fetch-ffmpeg-kit-next.sh
./scripts/fetch-sherpa-onnx.sh
./gradlew :app:assembleDebug     # APK in app/build/outputs/apk/debug/
./gradlew :core:test
```

CI (`.github/workflows/core-verification.yml`) runs the tests and uploads the debug APK.

## Built on

FIKRADO Studio is built on **[FFmpeg GUI](https://github.com/marcomorosi06/FFmpegGUI)** by Marco Morosi
(source code EUPL-1.2; the APK as a whole GPL-3.0, EUPL Article 5). Its README is kept in
[docs/UPSTREAM_README.md](docs/UPSTREAM_README.md). Media processing uses **FFmpeg** through
FFmpegKitNext (LGPL/GPL). Every third-party licence and notice is in `app/src/main/assets/licenses/`
and in the app under Settings › About › Licences. The brand fonts Fraunces and Inter are under the
SIL Open Font License.

## Licence

EUPL-1.2 for the source code ([LICENSE](LICENSE)); the APK as a whole is distributed under the GNU GPL 3.0.
