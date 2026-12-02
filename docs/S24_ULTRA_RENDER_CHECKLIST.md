# Phase F — render reliability checklist (Samsung Galaxy S24 Ultra)

For the debug APK of the Phase F CI run (artifact `fikrado-studio-debug-apk`). Write down the
One UI / Android version (Settings › About phone › Software information) with your results.

## Before you start

1. Install: open `app-debug.apk` on the phone (allow installs from your file manager), or
   `adb install -r app-debug.apk`. It installs over the previous debug build and keeps its projects.
2. When the app asks for notifications, allow them (render progress and Cancel live there).
3. Samsung battery settings decide a lot. Test once with the default
   (Settings › Apps › FIKRADO Studio › Battery: **Optimised**), and repeat test 3 with **Unrestricted**.
4. Have a long video ready (5–15 min, 1080p or 4K).

## Tests

| # | What | Steps | Expected | Result |
|---|---|---|---|---|
| 1 | Long render, app open | Projects › ＋ Cusub › add the long video › Render › Render · keydi MP4 › choose a file | Notification "Exporting …" with % and time left; the Studio queue shows the same % | |
| 2 | Move around while rendering | During 1: open Library, Templates, the editor, Settings | Render keeps going; the % keeps rising | |
| 3 | Screen lock | During a long render: press the side key (screen off) for 5+ minutes; unlock | Render went on (higher % or done); notification still there | |
| 4 | Home / background | During a long render: Home, use other apps 5+ minutes | Render went on; "Export finished" notification when done if the app was not on screen | |
| 5 | Swipe away | During a render: Recents › swipe FIKRADO away | **Production render continues** (notification stays) and finishes | |
| 6 | Cancel from notification | During a render: pull down the shade › Cancel | Render stops at once; queue shows "adiga ayaa joojiyay"; no "finished" notification | |
| 7 | Cancel in the app | Studio › queue › Jooji | Same as 6 | |
| 8 | Several jobs | Start a render, then 2 more (different file names), then an editor export | One runs at a time; notification says "· N more in the queue"; all finish in order | |
| 9 | Duplicate | Start the same editor export twice | Second refused: "already in the export queue" | |
| 10 | Retry | Cancel a render (6), then Studio › queue › Isku day | Runs again as "isku day 2" from 0% and finishes | |
| 11 | Process killed | During a render: Settings › Apps › FIKRADO Studio › **Force stop**; open the app | Queue shows the render "go'ay (app-ka ayaa istaagay)" — never "diyaar"; Isku day renders it again from 0% and the file plays | |
| 12 | Killed editor export | Same as 11 during an editor export | Shown "go'ay"; export it again from the editor | |
| 13 | Output file | Play every finished file (Gallery / Files) | Plays to the end, right length, sound in sync, 1080×1920 for productions | |
| 14 | No half file | After 11, before retrying: look in Files at the chosen file | It may be incomplete (it is shown as interrupted, not done); after Isku day it is complete | |
| 15 | Heat and battery | A 10+ min 4K render, phone on the table | Note time, battery % used, whether the phone warns about heat | |
| 16 | 6-hour limit (optional) | Only if you have a very long project | After Android's limit the job is "go'ay", not "diyaar" | |
| 17 | Editing still works | After all the above: edit a project, export from the editor | Same results and quality as before Phase F | |

## When something fails

Note the test number, what you saw, and the time. A screen recording helps. With a computer:
`adb logcat -d > fikrado-log.txt` right after the problem, and `adb logcat -d -b crash` for a crash.
