# FIKRADO Studio — Android test checklist (real device)

The automated part runs on every CI build: `scripts/device-smoke.sh` on an Android 14
x86_64 emulator (job "Android emulator smoke test", evidence in the `fikrado-device-smoke`
artifact). An emulator is not a phone. This list covers what only a real device shows.
Record the phone model, Android version and app version (Settings › About) with each result.

## Install

1. Download the `fikrado-studio-debug-apk` artifact from the CI run (GitHub › Actions ›
   FIKRADO Core Verification › the run › Artifacts) and unzip it: `app-debug.apk`.
2. On the phone: allow installing apps from the browser or file manager you use, open the
   APK, Install. Or from a computer: `adb install -r app-debug.apk`.
3. The debug build installs next to any release build (package `com.cuscus.ffmpeggui.debug`).
   It is signed with a debug key: not for distribution.

## Checklist

| # | Area | Steps | Expected |
|---|---|---|---|
| 1 | Launcher icon | Home screen and app drawer, light and dark theme; also themed icons (Android 13+) | FIKRADO symbol, not cut, not blurry; label "FIKRADO Studio" (debug) |
| 2 | Splash | Cold start (swipe the app away first) | Ink background, symbol centred, then the full logo for ~1 s |
| 3 | First start | Fresh install | Welcome tour; Skip leads to Home with six tabs |
| 4 | Navigation | Home · Projects · Studio · Library · Templates · Settings; Back from each | No crash, Back never leaves a blank screen |
| 5 | Older projects | Install over an older FFmpeg GUI / FIKRADO build that has recent projects and drawings, then open the app | All projects listed once; each opens; media still found; Projects shows any that could not be migrated, with Isku day |
| 6 | Rollback | Projects › Asal on a migrated project › confirm | It opens again from its original; Isku day migrates it again |
| 7 | Workspaces | Projects › ＋ Cusub › add 2 clips, a sound and a picture › Scene, Video, Effects, Motion, Audio, Typography, Render | Every change shows in the other workspaces |
| 8 | Rotation | Rotate in each workspace and in the editor | Same screen, same state, no reload |
| 9 | Autosave | Edit, then swipe the app away; reopen | Last edit there |
| 10 | Editor export | Open a video › edit › export MP4 | Notification with progress; file in Movies/FIKRADO; plays |
| 11 | Production render | Render workspace › Render · keydi MP4 › choose a file | Queue shows it; progress; file plays, 1080×1920 |
| 12 | One queue | Start a render, then an editor export | Studio › queue lists both; the export waits, then runs |
| 13 | Duplicates | Start the same editor export twice | Second refused ("already in the export queue") |
| 14 | Cancel / retry | Cancel in the queue; Isku day | Cancelled; retry runs as attempt 2 |
| 15 | Background | Start an editor export, press Home for 5 min | Continues (foreground notification) |
| 16 | Background render | Start a production render, press Home for 5 min | May be stopped by Android (no foreground service for renders, see limitations); if so it is re-queued at the next start |
| 17 | Process death | During an editor export: Settings › Apps › Force stop; reopen | Queue shows it "interrupted"; export again from the editor |
| 18 | Large file | Export a 10+ min 4K or 1080p video | Completes; phone warm but no thermal shutdown; note time |
| 19 | Storage | Fill storage until < 500 MB free, export | Clear "storage full" message, no corrupt file left |
| 20 | Permissions | Settings › Apps › FIKRADO › Permissions | Only what the features use (camera/mic on use, notifications); network only for the opt-in assistant |

Report: phone, Android version, # failed, screenshots, and for crashes `adb logcat -d -b crash`.
