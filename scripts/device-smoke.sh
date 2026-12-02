#!/usr/bin/env bash
# FIKRADO Studio — Android device smoke test (Phase E).
#
# Runs against one connected device or emulator (adb), with the DEBUG APK:
#   scripts/device-smoke.sh <app-debug.apk> <out-dir>
#
# What it checks, with evidence written to <out-dir>:
#   install, launcher entry, cold start time (3x), legacy-project migration on the device
#   (real-format fixtures seeded before the first start; originals unchanged; idempotent
#   on restart), projects opened through the app's own stores, navigation of the six tabs,
#   the Projects list, a blank production through all seven workspaces, rotation,
#   backgrounding, the one export queue with real FFmpeg (editor export + production renders,
#   progress, duplicates, several queued, cancel, retry), process death during a render and
#   what the queue restores, memory/CPU, and that no crash or ANR was logged.
#
# Needs: adb, python3, ffmpeg (to make the test video). Exits non-zero when a check fails.

set -u
APK=${1:?apk}
OUT=${2:?out dir}
PKG=com.cuscus.ffmpeggui.debug
ACTIVITY=com.cuscus.ffmpeggui.MainActivity
RECEIVER=com.cuscus.ffmpeggui.smoke.DeviceSmokeReceiver
HERE=$(cd "$(dirname "$0")/.." && pwd)
mkdir -p "$OUT/screens"
SUMMARY="$OUT/summary.md"
: > "$SUMMARY"
FAILED=0

note() { echo "$*" | tee -a "$SUMMARY"; }
pass() { note "- PASS: $*"; }
fail() { note "- FAIL: $*"; FAILED=$((FAILED + 1)); }
check() { if eval "$2"; then pass "$1"; else fail "$1"; fi; }
shot() { adb exec-out screencap -p > "$OUT/screens/$1.png" 2>/dev/null || true; }
runas() { adb shell run-as "$PKG" "$@" < /dev/null; }
pid() { adb shell pidof "$PKG" 2>/dev/null | tr -d '\r'; }
# Copies local file $1 into the app's private storage at $2 (relative to its data folder).
push_app() {
  runas mkdir -p "$(dirname "$2")"
  adb exec-in run-as "$PKG" sh -c "cat > '$2'" < "$1"
  # exec-in can return before the device has written the last bytes: wait until the size matches.
  local want; want=$(stat -c %s "$1"); local i=0
  while [ "$(runas stat -c %s "$2" 2>/dev/null | tr -d '\r')" != "$want" ] && [ $i -lt 60 ]; do sleep 1; i=$((i + 1)); done
}

# Taps the element whose text or content description is $1 (exact), from a UI dump.
dump_ui() {
  adb shell uiautomator dump /sdcard/ui.xml > "$OUT/dump.log" 2>&1 < /dev/null
  adb shell cat /sdcard/ui.xml > "$OUT/ui.xml" 2>/dev/null < /dev/null
}
# Centre of the element whose text or content description is exactly $1, from the last dump.
find_xy() {
  python3 - "$1" "$OUT/ui.xml" <<'PY'
import re, sys
label, path = sys.argv[1], sys.argv[2]
try:
    xml = open(path, encoding="utf-8", errors="ignore").read()
except OSError:
    sys.exit(0)
for node in re.finditer(r'<node [^>]*>', xml):
    n = node.group(0)
    t = re.search(r' text="([^"]*)"', n); d = re.search(r' content-desc="([^"]*)"', n)
    if (t and t.group(1) == label) or (d and d.group(1) == label):
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
        if b:
            x1, y1, x2, y2 = map(int, b.groups()); print((x1 + x2) // 2, (y1 + y2) // 2); break
PY
}
# The emulator's own apps (launcher, System UI) sometimes stop responding on a slow CI host:
# their dialog is closed so that it does not cover the app under test.
clear_system_dialogs() {
  local i
  for i in 1 2 3; do
    dump_ui
    grep -q "isn&apos;t responding\|isn't responding" "$OUT/ui.xml" 2>/dev/null || return 0
    local xy; xy=$(find_xy "Close app"); [ -z "$xy" ] && xy=$(find_xy "Wait")
    [ -n "$xy" ] && adb shell input tap $xy
    note "   (closed a system 'not responding' dialog)"
    sleep 2
  done
}
# Taps the element whose text or content description is $1 (exact).
tap() {
  local xy="" attempt
  # A dump taken during a screen transition can be empty ("null root node"): try again a few times.
  for attempt in 1 2 3 4; do
    clear_system_dialogs
    xy=$(find_xy "$1")
    [ -n "$xy" ] && break
    sleep 1.5
  done
  if [ -n "$xy" ]; then adb shell input tap $xy; sleep 1.5; return 0; fi
  echo "   (tap '$1': not found; dump: $(tr -d '\r\n' < "$OUT/dump.log" | cut -c1-120); $(grep -o 'text="[^"]\+"' "$OUT/ui.xml" 2>/dev/null | head -12 | tr '\n' ' '))"
  return 1
}
screen_has() { clear_system_dialogs; grep -q "$1" "$OUT/ui.xml"; }

# Waits for files/smoke/$1.json (the receiver's result), up to $2 seconds.
await_smoke() {
  local i=0
  while [ $i -lt "$2" ]; do
    if runas cat "files/smoke/$1.json" > "$OUT/smoke-$1.json" 2>/dev/null && [ -s "$OUT/smoke-$1.json" ]; then return 0; fi
    sleep 2; i=$((i + 2))
  done
  return 1
}
smoke() { runas rm -f "files/smoke/$1.json" >/dev/null 2>&1; adb shell am broadcast -n "$PKG/$RECEIVER" --es action "$1" >/dev/null; }
json() { python3 -c "import json,sys; d=json.load(open('$OUT/smoke-$1.json')); print(eval(sys.argv[1]))" "$2" 2>/dev/null; }

note "# FIKRADO Studio device smoke test"
note ""
note "Device: $(adb shell getprop ro.product.model | tr -d '\r'), Android $(adb shell getprop ro.build.version.release | tr -d '\r') (API $(adb shell getprop ro.build.version.sdk | tr -d '\r')), ABI $(adb shell getprop ro.product.cpu.abi | tr -d '\r')"
note "APK: $(basename "$APK"), $(stat -c %s "$APK") bytes, sha256 $(sha256sum "$APK" | cut -c1-16)…"
note ""
note "## Install and launcher"
adb logcat -c
adb install -r -g "$APK" > "$OUT/install.txt" 2>&1
check "APK installs" "grep -q Success '$OUT/install.txt'"
adb shell cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER > "$OUT/launchers.txt" 2>&1
check "launcher entry present" "grep -q '$PKG/' '$OUT/launchers.txt'"
adb shell dumpsys package "$PKG" | grep -E "versionName|targetSdk|minSdk|permission\." > "$OUT/package.txt"

note ""
note "## Legacy projects seeded before the first start"
( cd "$HERE/core/src/test/resources/legacy-fixtures" && find projects drawings -type f ) | while read -r f; do
  push_app "$HERE/core/src/test/resources/legacy-fixtures/$f" "files/$f"
done
# One string for adb shell, so the device's shell hands the whole script to run-as' sh.
hash_originals() { adb shell "run-as $PKG sh -c 'cd files && for f in \$(find projects drawings -type f | sort); do sha256sum \"\$f\"; done'" < /dev/null | tr -d '\r'; }
hash_canonical() { adb shell "run-as $PKG sh -c 'cd files/production-projects && for f in \$(ls | sort); do sha256sum \"\$f\"; done'" < /dev/null | tr -d '\r'; }
hash_originals > "$OUT/originals-before.txt"
note "Seeded $(grep -c . "$OUT/originals-before.txt") original files: 5 editor projects (2 broken) and 1 drawing (svg + name)."

note ""
note "## Cold start (am start -W, process killed before each)"
for i in 1 2 3; do
  adb shell am force-stop "$PKG"; sleep 2
  adb shell am start -W -n "$PKG/$ACTIVITY" > "$OUT/start-$i.txt" 2>&1
  note "- start $i: TotalTime $(grep TotalTime "$OUT/start-$i.txt" | awk '{print $2}') ms, WaitTime $(grep WaitTime "$OUT/start-$i.txt" | awk '{print $2}') ms"
  sleep 5
  [ "$i" = 1 ] && shot "01-first-start"
done

note ""
note "## Migration on the device"
runas cat files/fikrado-migration/journal.json > "$OUT/journal.json" 2>/dev/null
VERIFIED=$(grep -c '"VERIFIED"' "$OUT/journal.json" 2>/dev/null || echo 0)
FAILEDM=$(grep -c '"FAILED"' "$OUT/journal.json" 2>/dev/null || echo 0)
check "4 projects migrated and verified (3 editor, 1 drawing), journal says VERIFIED" "[ '$VERIFIED' = 4 ]"
check "2 broken fixtures recorded as FAILED, not hidden" "[ '$FAILEDM' = 2 ]"
hash_originals > "$OUT/originals-after.txt"
check "original files byte-for-byte unchanged after migration (7 files hashed)" "[ \$(grep -c . '$OUT/originals-before.txt') = 7 ] && cmp -s '$OUT/originals-before.txt' '$OUT/originals-after.txt'"
hash_canonical > "$OUT/canonical-1.txt"
check "4 canonical documents written" "[ \$(grep -c . '$OUT/canonical-1.txt') = 4 ]"

smoke PROJECTS
if await_smoke PROJECTS 60; then
  check "migration run again: nothing changed (idempotent)" "[ \"\$(json PROJECTS 'sum(1 for m in d[\"migration\"] if m[\"changed\"])')\" = 0 ]"
  check "3 editor projects open through ProjectStore (canonical)" "[ \"\$(json PROJECTS 'sum(1 for e in d[\"editorOpened\"] if e[\"opened\"])')\" = 3 ]"
  check "migrated editor project keeps its media references (2 sources, 1 sound)" "[ \"\$(json PROJECTS '[(e[\"sources\"], e[\"sounds\"]) for e in d[\"editorOpened\"] if e.get(\"name\")==\"beach-day.mp4\"][0]')\" = '(2, 1)' ]"
  check "migrated editor project keeps lastExport" "json PROJECTS '[e[\"lastExport\"] for e in d[\"editorOpened\"] if e.get(\"name\")==\"beach-day.mp4\"][0]' | grep -q beach-day_edit.mp4"
  check "the SVG drawing opens with its name" "[ \"\$(json PROJECTS '[e[\"name\"] for e in d[\"drawingOpened\"]][0]')\" = 'Bandhig – Ember dot' ]"
else
  fail "PROJECTS smoke did not finish"
fi
hash_canonical > "$OUT/canonical-2.txt"
check "canonical documents unchanged by restarts and a second migration run" "[ -s '$OUT/canonical-1.txt' ] && cmp -s '$OUT/canonical-1.txt' '$OUT/canonical-2.txt'"

note ""
note "## Navigation, Projects list, workspaces, rotation"
tap "Skip" && note "- onboarding skipped"
tap "Start creating" && note "- onboarding finished"
sleep 2; shot "02-shell"
for tab in Projects Studio Library Templates Home; do
  if tap "$tab"; then pass "tab $tab opens"; shot "03-tab-$tab"; else fail "tab $tab not found"; fi
done
tap "Projects"
check "Projects list shows the migrated editor project" "screen_has 'beach-day.mp4'"
check "Projects list shows the migrated drawing" "screen_has 'Bandhig'"
check "Projects list shows the 2 projects that could not be migrated" "screen_has 'weli kama furmaan'"
shot "04-projects"
P0=$(pid)
if tap "beach-day.mp4"; then
  sleep 4; shot "05-open-editor-project"
  check "the migrated editor project opens in the editor (its file name shown)" "screen_has 'beach-day.mp4'"
fi
check "opening a migrated editor project did not crash" "[ -n \"\$(pid)\" ]"
# Back out of the editor to the Studio shell.
for i in 1 2 3 4 5; do
  dump_ui; [ -n "$(find_xy Templates)" ] && break
  adb shell input keyevent BACK; sleep 1.5
done
tap "Projects"; tap "＋ Cusub"; sleep 3; shot "06-blank-production"
check "a new production opens in the Studio workspaces" "screen_has '‹ Projects'"
# The workspace tabs are one scrolling row: swipe it left when a tab is off screen.
tap_in_row() {
  tap "$1" && return 0
  local xy; xy=$(find_xy "$2"); [ -z "$xy" ] && return 1
  set -- "$1" "$2" $xy
  adb shell input swipe "$3" "$4" 20 "$4" 400; sleep 1.5
  tap "$1" && return 0
  adb shell input swipe "$3" "$4" 20 "$4" 400; sleep 1.5
  tap "$1"
}
for ws in Scene Video Effects Motion Audio Typography Render; do
  if tap_in_row "$ws" Audio; then pass "workspace $ws opens"; shot "07-ws-$ws"; else fail "workspace $ws not found"; fi
done
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1; sleep 3; shot "08-rotated"
check "rotation: still in the Render workspace (state kept)" "screen_has 'Render · keydi MP4'"
adb shell settings put system user_rotation 0; sleep 2
P1=$(pid)
check "rotation did not restart or crash the process" "[ -n '$P1' ] && [ '$P0' = '$P1' ]"
adb shell input keyevent HOME; sleep 10
check "backgrounded 10 s: process still alive" "[ -n \"\$(pid)\" ]"
adb shell am start -n "$PKG/$ACTIVITY" > /dev/null; sleep 3; shot "09-back-from-background"
check "returned from background into the same workspace" "screen_has 'Render · keydi MP4'"

note ""
note "## One export queue with real FFmpeg"
ffmpeg -loglevel error -y -f lavfi -i testsrc2=size=1920x1080:rate=30 -f lavfi -i sine=frequency=440:sample_rate=48000 \
  -t 60 -c:v libx264 -preset veryfast -pix_fmt yuv420p -c:a aac -b:a 128k "$OUT/input.mp4"
push_app "$OUT/input.mp4" cache/smoke/input.mp4
note "Test input: 60 s, 1920×1080, 30 fps, H.264 + AAC, $(stat -c %s "$OUT/input.mp4") bytes"
( while true; do adb shell top -b -n 1 -o PID,%CPU,RES,ARGS 2>/dev/null | grep "$PKG" | head -1; sleep 5; done ) > "$OUT/cpu-during-exports.txt" &
TOP=$!
smoke QUEUE
if await_smoke QUEUE 1500; then
  check "editor export through the queue succeeded" "json QUEUE 'd[\"editor\"][\"outcome\"]' | grep -q Success"
  check "editor export reported progress" "[ \"\$(json QUEUE 'd[\"editor\"][\"progressEvents\"] > 0')\" = True ]"
  check "the same editor export queued twice is refused" "[ \"\$(json QUEUE 'd[\"editor\"][\"duplicateRefused\"]')\" = True ]"
  check "3 production renders accepted into the same queue" "[ \"\$(json QUEUE 'd[\"renderAccepted\"]')\" = '[True, True, True]' ]"
  check "a render to an output already queued is refused" "[ \"\$(json QUEUE 'd[\"renderDuplicateRefused\"]')\" = True ]"
  check "queued render cancelled before it ran" "[ \"\$(json QUEUE 'd[\"cancelQueued\"]')\" = True ]"
  check "2 renders finished with non-empty files" "[ \"\$(json QUEUE 'all(r[\"status\"]==\"SUCCEEDED\" and r[\"bytes\"]>0 for r in d[\"renders\"])')\" = True ]"
  check "cancelled render retried as attempt 2 and succeeded" "[ \"\$(json QUEUE '(d[\"retry\"][\"attempt\"], d[\"retry\"][\"status\"])')\" = \"(2, 'SUCCEEDED')\" ]"
  check "running render cancelled" "[ \"\$(json QUEUE 'd[\"cancelRunningState\"][\"status\"]')\" = CANCELLED ]"
  note "- editor export of 60 s 1080p: $(json QUEUE 'd["editor"]["ms"]') ms, $(json QUEUE 'd["editor"]["bytes"]') bytes"
  note "- two 10 s 1080×1920 renders: $(json QUEUE 'd["rendersMs"]') ms, sizes $(json QUEUE '[r["bytes"] for r in d["renders"]]')"
else
  fail "QUEUE smoke did not finish in 25 min"
fi
kill $TOP 2>/dev/null
adb shell dumpsys meminfo "$PKG" > "$OUT/meminfo-after-exports.txt"
note "- memory after exports: $(grep -E 'TOTAL PSS|TOTAL:' "$OUT/meminfo-after-exports.txt" | head -1 | tr -s ' ')"
note "- peak CPU sample during exports: $(sort -k2 -n -r "$OUT/cpu-during-exports.txt" 2>/dev/null | head -1 | awk '{print $2"% RES "$3}')"
adb shell dumpsys thermalservice 2>/dev/null | grep -iE "status|Temperature\{" | head -5 > "$OUT/thermal.txt"

note ""
note "## Background rendering with the export queue's foreground service (Phase F)"
fgs_line() { adb shell dumpsys activity services "$PKG/com.cuscus.ffmpeggui.export.ExportService" < /dev/null 2>/dev/null | tr -d '\r'; }
status_json() { smoke STATUS; await_smoke STATUS 30; }
smoke START_BG
if await_smoke START_BG 300; then
  BG_JOB=$(json START_BG 'd["job"]'); BG_PID=$(json START_BG 'd["pid"]')
  sleep 2
  fgs_line > "$OUT/fgs-running.txt"
  check "a production render holds a foreground service" "grep -q 'isForeground=true' '$OUT/fgs-running.txt'"
  # Android 15+: media processing (0x2000); before: data sync (0x1).
  if [ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" -ge 35 ]; then
    check "the foreground service type is media processing" "grep -qiE 'mediaProcessing|=0x0*2000' '$OUT/fgs-running.txt'"
  else
    check "the foreground service type is data sync (before Android 15)" "grep -qiE 'dataSync|=0x0*1\b' '$OUT/fgs-running.txt'"
  fi
  note "   $(grep -oE 'foregroundServiceType=[^ ]*|isForeground=[a-z]*' "$OUT/fgs-running.txt" | sort -u | tr '\n' ' ')"
  adb shell dumpsys notification --noredact < /dev/null > "$OUT/notifications-running.txt" 2>/dev/null
  check "an ongoing export notification is shown" "grep -A30 'pkg=$PKG' '$OUT/notifications-running.txt' | grep -q 'export_progress'"
  check "the notification names the render and carries a Cancel action" "grep -q 'Exporting Smoke smoke-background' '$OUT/notifications-running.txt' && grep -B30 'Exporting Smoke smoke-background' '$OUT/notifications-running.txt' | grep -q '\"Cancel\" -> PendingIntent'"
  # Move through the app while it renders.
  adb shell am start -n "$PKG/$ACTIVITY" > /dev/null; sleep 2
  for t in Library Projects Studio; do tap "$t" > /dev/null || true; done
  status_json
  check "navigating the app does not disturb the render (still running)" "[ \"\$(json STATUS '[j[\"status\"] for j in d[\"jobs\"] if j[\"id\"]==\"$BG_JOB\"][0]')\" = RUNNING ]"
  # Home, then the screen off (locked), until the render ends.
  adb shell input keyevent HOME; sleep 1
  adb shell input keyevent KEYCODE_SLEEP
  sleep 5
  status_json
  check "still rendering after Home and screen off" "[ \"\$(json STATUS '[j[\"status\"] for j in d[\"jobs\"] if j[\"id\"]==\"$BG_JOB\"][0]')\" = RUNNING ]"
  note "   progress with the screen off: $(json STATUS '[round(j["progress"]*100) for j in d["jobs"] if j["id"]=="'"$BG_JOB"'"][0]')%"
  BG_END=""
  for i in $(seq 1 60); do
    sleep 10
    status_json || continue
    st=$(json STATUS '[j["status"] for j in d["jobs"] if j["id"]=="'"$BG_JOB"'"][0]')
    [ "$st" != RUNNING ] && [ "$st" != QUEUED ] && { BG_END=$st; break; }
  done
  BG_PID2=$(json STATUS 'd["pid"]')
  adb shell input keyevent KEYCODE_WAKEUP; sleep 1; adb shell wm dismiss-keyguard < /dev/null > /dev/null 2>&1; adb shell input keyevent 82
  check "the render finished in the background with the screen off" "[ '$BG_END' = SUCCEEDED ]"
  check "the same process all along (not killed and restarted)" "[ -n '$BG_PID2' ] && [ '$BG_PID' = '$BG_PID2' ]"
  sleep 4
  fgs_line > "$OUT/fgs-idle.txt"
  check "the foreground service is let go once the queue is empty" "! grep -q 'isForeground=true' '$OUT/fgs-idle.txt'"
else
  fail "START_BG did not start"
fi

note ""
note "## A job that begins while the app is in the background"
adb shell input keyevent HOME; sleep 2
smoke START_LATE
if await_smoke START_LATE 300; then
  LJ=$(json START_LATE 'd["job"]')
  sleep 2
  fgs_line > "$OUT/fgs-late-bg.txt"
  if grep -q 'isForeground=true' "$OUT/fgs-late-bg.txt"; then note "   (Android allowed the foreground service from the background here)"; else note "   Android refused the foreground service while the app was in the background (expected on Android 12+): plain notification, job running"; fi
  adb shell am start -n "$PKG/$ACTIVITY" > /dev/null; sleep 4
  fgs_line > "$OUT/fgs-late-fg.txt"
  check "back on screen, the running job gets its foreground service" "grep -q 'isForeground=true' '$OUT/fgs-late-fg.txt'"
  adb shell input keyevent HOME; sleep 2
  smoke NOTIFY_CANCEL; await_smoke NOTIFY_CANCEL 40
  check "cancelled from the notification's Cancel action" "[ \"\$(json NOTIFY_CANCEL '[j[\"status\"] for j in d[\"jobs\"] if j[\"id\"]==\"$LJ\"][0]')\" = CANCELLED ]"
else
  fail "START_LATE did not start"
fi

note ""
note "## Cancel from the notification"
# Started from the app on screen, as a user does (a job begun in the background gets no foreground
# service until the app is back on screen: Android's rule, seen on this emulator).
adb shell am start -n "$PKG/$ACTIVITY" > /dev/null; sleep 2
smoke START_NOTIFY
if await_smoke START_NOTIFY 300; then
  sleep 2
  fgs_line > "$OUT/fgs-notify.txt"
  check "the render started from the app holds the foreground service" "grep -q 'isForeground=true' '$OUT/fgs-notify.txt'"
  adb shell input keyevent HOME; sleep 2
  NJ=$(json START_NOTIFY 'd["job"]')
  adb shell cmd statusbar expand-notifications < /dev/null; sleep 2
  if ! tap "Cancel"; then
    # Collapsed: expand the export's notification, then cancel.
    dump_ui; xy=$(python3 - "$OUT/ui.xml" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="ignore").read()
for n in re.finditer(r'<node [^>]*>', xml):
    t = re.search(r' text="([^"]*)"', n.group(0))
    if t and t.group(1).startswith("Exporting"):
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n.group(0)); x1,y1,x2,y2 = map(int, b.groups()); print((x1+x2)//2, (y1+y2)//2); break
PY
)
    [ -n "$xy" ] && set -- $xy && adb shell input swipe "$1" "$2" "$1" $(( $2 + 400 )) 300 && sleep 1
    tap "Cancel"
  fi
  shot "10-notification"
  adb shell cmd statusbar collapse < /dev/null
  sleep 3
  status_json
  if [ "$(json STATUS '[j["status"] for j in d["jobs"] if j["id"]=="'"$NJ"'"][0]')" = CANCELLED ]; then
    pass "the render was cancelled by tapping Cancel in its notification"
  else
    # The emulator's shade often cannot be read while the progress bar animates ("could not get idle
    # state"): the Cancel action is then sent as the button sends it, its own PendingIntent.
    note "   (Cancel button not reachable in the shade on this emulator: sending the notification's Cancel action)"
    smoke NOTIFY_CANCEL; await_smoke NOTIFY_CANCEL 30
    check "the render was cancelled by the notification's Cancel action, with the app in the background" "[ \"\$(json NOTIFY_CANCEL 'd[\"viaPendingIntent\"]')\" = True ] && [ \"\$(json NOTIFY_CANCEL '[j[\"status\"] for j in d[\"jobs\"] if j[\"id\"]==\"$NJ\"][0]')\" = CANCELLED ]"
    note "   via the PendingIntent: $(json NOTIFY_CANCEL 'd.get("viaPendingIntent")') in $(json NOTIFY_CANCEL 'd.get("cancelTookMs")') ms; via the notifier directly: $(json NOTIFY_CANCEL 'd.get("viaNotifier")')"
    adb logcat -d < /dev/null | grep -iE "ExportService|ExportNotifier|BackgroundServiceStart|startService.*ffmpeggui|Background start not allowed" | tail -8 | sed 's/^/   /' | tee -a "$SUMMARY"
  fi
  sleep 3
  fgs_line > "$OUT/fgs-after-cancel.txt"
  check "after the cancel the foreground service is let go" "! grep -q 'isForeground=true' '$OUT/fgs-after-cancel.txt'"
else
  fail "START_NOTIFY did not start"
fi

note ""
note "## Process killed during a render, then restarted"
smoke LONG
if await_smoke LONG 300; then
  HALF=$(json LONG '"|".join(d["inFlight"])')
  note "- being written when killed: ${HALF:-none}"
  KPID=$(pid)
  runas kill -9 "$KPID"; sleep 3
  check "process killed while the render ran" "[ -z \"\$(pid)\" ] || [ \"\$(pid)\" != '$KPID' ]"
  adb logcat -c
  adb shell am start -W -n "$PKG/$ACTIVITY" > "$OUT/start-after-kill.txt" 2>&1
  sleep 3
  runas rm -f files/smoke/AFTER.json > /dev/null 2>&1
  adb shell am broadcast -n "$PKG/$RECEIVER" --es action AFTER --es inFlight "$HALF" > /dev/null
  if await_smoke AFTER 900; then
    check "the interrupted render is INTERRUPTED (not resumed, not shown as done)" "[ \"\$(json AFTER 'd[\"longStatusAfterRestart\"]')\" = INTERRUPTED ]"
    check "the interrupted editor export is INTERRUPTED" "[ \"\$(json AFTER 'd[\"editorAfterRestart\"][\"status\"]')\" = INTERRUPTED ]"
    check "the half-written output was removed at restart" "[ -n '$HALF' ] && [ \"\$(json AFTER 'len(d[\"halfWrittenStillThere\"])')\" = 0 ]"
    check "retry rendered it again from the beginning and it succeeded" "[ \"\$(json AFTER '(d[\"retried\"][\"status\"], d[\"retried\"][\"bytes\"] > 0, d[\"retried\"][\"attempt\"])')\" = \"('SUCCEEDED', True, 2)\" ]"
    check "an interrupted editor export is not retried from the queue (its work died with the process)" "[ \"\$(json AFTER 'd[\"editorRetry\"]')\" = None ]"
    note "- 60 s render, retried after restart: $(json AFTER 'd["retried"]["ms"]') ms, $(json AFTER 'd["retried"]["bytes"]') bytes"
    adb logcat -d < /dev/null | grep "FikradoQueue" | head -3 >> "$SUMMARY"
  else
    fail "AFTER smoke did not finish"
  fi
else
  fail "LONG smoke did not start"
fi

note ""
note "## APK contents (size investigation)"
python3 - "$APK" <<'PY' | tee -a "$SUMMARY"
import sys, zipfile, collections
z = zipfile.ZipFile(sys.argv[1]); groups = collections.Counter(); total = 0
for i in z.infolist():
    n = i.filename
    key = ("lib/" + n.split("/")[1]) if n.startswith("lib/") else ("assets/" + n.split("/")[1] if n.startswith("assets/") and n.count("/") > 1 else (n.split("/")[0] if "/" in n else ("dex" if n.endswith(".dex") else "other")))
    groups[key] += i.compress_size; total += i.compress_size
for k, v in groups.most_common(12):
    print(f"- {k}: {v/1e6:.1f} MB ({100*v/total:.0f}%)")
libs = collections.Counter()
for i in z.infolist():
    if i.filename.startswith("lib/"):
        libs[i.filename.split("/")[-1]] += i.compress_size
print("- largest native libraries (both ABIs): " + ", ".join(f"{k} {v/1e6:.1f} MB" for k, v in libs.most_common(6)))
PY

note ""
note "## Crashes and ANRs"
adb logcat -d > "$OUT/logcat.txt"
adb logcat -d -b crash > "$OUT/logcat-crash.txt" 2>/dev/null
check "no FATAL EXCEPTION in the app" "! grep -q 'FATAL EXCEPTION' '$OUT/logcat-crash.txt'"
check "no ANR for the app" "! grep -q 'ANR in $PKG' '$OUT/logcat.txt'"
grep -E "FikradoSmoke|FikradoMigration|FikradoWorkspace" "$OUT/logcat.txt" > "$OUT/logcat-fikrado.txt" || true

note ""
note "## Evidence (smoke results)"
for f in PROJECTS QUEUE LONG AFTER; do echo "--- smoke-$f.json"; head -c 6000 "$OUT/smoke-$f.json" 2>/dev/null; echo; done
echo "--- originals"; cat "$OUT/originals-before.txt"; echo "--- canonical"; cat "$OUT/canonical-1.txt"
echo "--- fikrado log"; tail -60 "$OUT/logcat-fikrado.txt" 2>/dev/null
echo "--- export notification while rendering"; grep -B2 -A45 "id=4101" "$OUT/notifications-running.txt" 2>/dev/null | head -70
for f in START_NOTIFY NOTIFY_CANCEL; do echo "--- smoke-$f.json"; head -c 3000 "$OUT/smoke-$f.json" 2>/dev/null; echo; done
note "Failed checks: $FAILED"
exit $([ "$FAILED" = 0 ] && echo 0 || echo 1)
