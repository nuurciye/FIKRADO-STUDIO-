# FIKRADO Studio — how a video is made

The studio's home asks *"Maxaan maanta tafatirnaa?"*. You describe the video, add
pictures and clips, the narration and music, paste the script, and pick a template.
The app returns a timed **edit plan**; once you approve it, the video is assembled
in the FIKRADO look and exported as an MP4 (1080×1920, 30 fps, H.264/AAC).

## Pipeline

| Step | Where | What |
|---|---|---|
| Pauses of the narration | phone, FFmpeg `silencedetect` | `ScriptAligner.parseSilences` |
| Word timing | phone | `ScriptAligner.align`: script words spread over the speech, pauses skipped (no Somali speech model is needed) |
| Advice (optional) | Claude API (`FikradoAdvice`) | opening/closing questions, series label, sources, number cards, picture order. Only text is sent; media never leaves the phone |
| Plan | phone | `FikradoPlanner`: opening card → beats every 1.7–4.5 s (pictures move: zoom/pan) → number cards → closing card → logo end card |
| Cards | phone, Android canvas | `FikradoBrandKit.drawCard`: Ink, Cream, one Ember accent, Fraunces Black + Inter |
| Assembly | phone | `FikradoAssembler`: a normal production (editable in the editor) |
| Export | phone, FFmpeg | word-by-word captions (Inter Bold, current word in Ember), sources line, narration over muted clips, music ducked to 14 % |

## Templates

- **Taariikhda Ma Ogtahay?** — documentary: question card, moving pictures, captions, sources, end card.
- **Sharaxaad Xog** — the same with number cards (`1971 | Dahabka laga gooyay doollarka`).
- **Hook Degdeg ah** — fast cuts and large uppercase captions, closing question.

## Brand Kit

- **Logo:** pick the official PNG once (e.g. `fikrado_logo_wide.png`). It is used unchanged on the end card; it is never redrawn. Without it, the end card shows the tagline and the FOLLOW button only.
- **Claude key:** stored on the phone only; the online assistant is off until a key is entered.
- **Fonts:** Fraunces and Inter are bundled (SIL OFL, `assets/licenses/fikrado-fonts`).

## Not (yet) included

Learning an edit style from a TikTok/Instagram link, AI background replacement and
generated B-roll are not part of this version.
