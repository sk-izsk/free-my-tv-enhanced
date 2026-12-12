# Improvement plan: Free My TV Enhanced

Written 11 December 2026 against `dev` at `51ab17e9` (1.3.2, code 116). It builds on
[CODEX_ASSESSMENT.md](CODEX_ASSESSMENT.md): each Codex finding is checked against the source below, then come the
findings Codex didn't list, the cache question, UI and feature ideas from the reference projects, and the order to do it
all in. Nothing here is implemented yet. Every item still goes through the usual rule: a before/after
`./perf-check.sh` on both TVs, and a pause if the numbers get worse.

## 1. Short answer

- **The code is in good shape for TV hardware.** It's plain Java, draws everything on one Canvas, uses cached layers,
  backs off to one frame a second when idle, has a lighter path for old GPUs, and blurs from a 96×54 copy. Don't rewrite
  it, and don't add Compose, Kotlin, Gradle or libraries. CleanYourTV (15.7k lines, about 600 KB) and CleanMyTV (Kotlin
  and Compose) don't do better on low-end TVs; they're different trade-offs.
- **It isn't "top quality" everywhere yet.** The weak spots are lifecycle (one worker that never stops), threads that
  compete with drawing, caches without a size limit, a few allocations while drawing, TV Status (English only,
  results that can be wrong), and a performance gate that can pass a broken run. All of them can be fixed in small
  steps.
- **Cache clearing:** CleanMyTV, Tellyscope and your TV Status all run the **same Android command**
  (`pm trim-caches <huge size>`). There's no stronger method to copy. What they do better is check whether the command
  worked and report the result honestly. Section 4 has the plan, plus two things none of them have: per-app cache
  clearing, and a "what's using my storage" view.
- **Scalability:** the risk is how fast `HomeView.java` (7,261 lines) and `SettingsActivity.java` (3,706) grow, not
  speed. Pull out small pieces as you touch them. Section 7.

## 2. Codex's findings, checked

I read the code at each place Codex cites. **Agree** means confirmed in the source.

| # | Finding | Verdict | Notes |
|---|---|---|---|
| F01 | Settings sync copies every pref, TMDB and Watchmode keys included | **Agree, P1** | `SyncSettings` dumps the whole prefs file. Moving it onto `BackupRules` fixes the key leak and the missing checks together. |
| F02 | `perf-check.sh compare` passes empty or missing values, and has no p99 | **Agree, P1, do first** | Every later item depends on this gate. If it can say "ok" on a broken run, none of the measurements can be trusted. |
| F03 | `GenreRows` has a private executor that never shuts down | **Agree, P1** | `GenreRows.java:44`, made again for each `HomeView` (`HomeView.java:841`). Simplest fix: make the executor `static` (one for the process, like `WatchArt`) and add a generation check before results are published. That's smaller than adding a lifecycle. |
| F04 | Clear caches and Free memory report success after a failure | **Agree, P1** | `TvStatusActivity.java:279-286` ignores the command's output. See section 4. |
| F05 | `onTrimMemory` only reacts to `COMPLETE` | **Agree, P1** | Same in upstream (`HomeActivity.java:236` there). CleanYourTV's `MemoryTrimPolicy` is a good 10-line model: release images only when Home isn't on screen, at `BACKGROUND` or higher, or at `RUNNING_LOW`/`CRITICAL`. |
| F06 | `ServiceIcons`, `WatchInfo` and the genre images have no size limit | **Agree, P2** | Only a problem in long sessions. Still worth a byte budget. |
| F07 | Genre rows preload up to 42 images; partial files can stay behind | **Agree, P2** | Write to `.part` and rename when done. Load only the visible row and the next one. |
| F08 | `TextUtils.ellipsize` runs while drawing | **Partly** | Most calls (`HomeView.java:2113`, `2635`, `3037`, `5690`) run when content changes, not every frame. Codex's lines 6063, 6099 and 7015 are the ones to check. `4054`/`4107`/`4244` make a `new TextPaint` each time a menu opens: cheap, but easy to cache. Measure before changing anything. |
| F09 | TV Status does work on the main thread and opens a new ADB connection every 3 s | **Agree, P2** | Keep one connection open while the panel is up, and close it when the panel closes. |
| F10 | TV Status text isn't translated | **Agree, and it breaks a project rule** | `CLAUDE.md` says every Enhanced feature has "strings in every language". TV Status uses raw `"Freed " + n + " MB"`, `" days"` and so on. Fix it with `Ui.trf` and `Ui.plural`. |
| F11 | Frame callbacks keep running at 60 fps while All Apps or the drawer is open and still | **Agree, P2** | `HomeView.java:1386`: `sheetOpen` and `drawerOpen` count as busy. Upstream has the same line, so the fix is `[custom]` (or a PR to upstream). Probably the biggest **idle CPU** saving in the list. Measure with All Apps left open for 10 s. |
| F12 | Performance mode only changes the look; it doesn't save resources | **Agree, P2** | Make it Auto / Full / Light (section 5). |
| F13 | Classes are too large | **Agree, P2, do it gradually** | See section 7. |
| F14 | Image download limits differ from place to place | **Agree, P2** | One helper `Images.decodeBounded(file, maxW, maxH, maxBytes)` that every loader uses. |

One correction to Codex: CleanMyTV ships a **desktop app plus a TV launcher**, not a phone app. Tellyscope is the phone
app. Section 8 covers both.

## 3. Findings Codex didn't list

### A1. Background threads compete with drawing (P1, cheap, likely visible)

Only `HomeView.LOADER` runs at `THREAD_PRIORITY_BACKGROUND`. Every other worker runs at normal priority, the same as
the UI thread: `Recs`, `HomeData`, `WatchArt` (×2), `WatchInfo`, `ServiceIcons` (×2), `GenreRows`, `Plex`, `Trakt`,
`HomeAssistant`, `Photos`, `RecentApps`, the `HomeApps` threads, and others. On a 4-core Cortex-A53 TV, a poster decode or
a JSON parse at normal priority takes time slices away from the UI thread, and that's where janky frames come from.
The comment above `LOADER` already says so ("competed with drawing on slow TVs (jitter)"), but the fix was only made
in one place.

**Change:** one small `Workers.java` with `static ExecutorService single(String name)`. It returns a single-thread
executor whose threads are named and run at `THREAD_PRIORITY_BACKGROUND`. Use it for every `newSingleThreadExecutor`
and bare `new Thread` in `:home`. Named threads also make `perf-check` and `dumpsys` readable. That's about 30 lines
plus a one-line change at each site. **Measure:** jank % and p99 while the picks load, right after Home opens.

### A2. Full-size backdrops are ARGB_8888 (P3, test before changing)

`Backdrop` scales the picks' photos to the UI size in `ARGB_8888`: about 8 MB for each 1920×1080 image, 3.7 MB at 720p.
They're opaque, so `RGB_565` would halve that. The catch is banding on skies and dark gradients. **Try it only in
Light mode first**, and judge it by eye on the bedroom TV. Don't change Full mode's look.

### A3. "Free memory" (`am kill-all`) is mostly cosmetic

`am kill-all` stops only cached background processes. Android would reclaim those anyway, and they make the next
launch of those apps slower. The MB figure goes up and the TV doesn't get faster. **Change:** keep the row, but rename it
*Close background apps*, and after it runs show the real result (*12 apps closed, 340 MB available now*). Add one
line in ENHANCED.md explaining that it doesn't speed up the TV. Don't run it automatically.

### A4. Firmware updates bringing apps back: already handled

CleanMyTV's `CameBack` warns when a system update turns removed apps back on. Our boot check already turns them off
again (`HomeMode.verifyNow`, the `wanted` set). **Nothing to build.** At most, log one line when it does that.

### A5. Package changes: already coalesced

CleanYourTV's `TileRefresh` groups install events. `HomeView.appsChanged` already waits 1.5 s and reloads once, and
skips the reload while hidden. **Nothing to build.**

## 4. Clear cache: how it should work

### What the other apps really do

| App | Command | Checks the result? | Reports |
|---|---|---|---|
| Free My TV Enhanced (now) | `pm trim-caches 1024G` | No | `Cleared N MB` (0 MB even on failure) |
| Tellyscope (`Tweaks.clearCaches`) | `pm trim-caches 999G 2>&1` | Exit code, plus `Error`/`Exception` in the output | MB freed (`df -k /data` before and after), or an error |
| CleanMyTV (`system.clearCaches`) | `pm trim-caches 4096G` | No | MB freed and MB free now, with a note that apps rebuild some of it |

The size is only a target that can never be reached, so Android empties **every** app's cache (internal `cache/` and
`code_cache/`, and on most firmware also `Android/data/<pkg>/cache`). 999G, 1024G and 4096G all do the same thing, so
**your TV already clears as much as those apps do.** None of them has a stronger trick. The real differences are that
they check whether it worked and report the result better. Our own caches (`cache/recs`, `cache/genre-rows`,
`cache/provider-logos`, `cache/logos`) are in `getCacheDir()`, so the same command clears them too.

### What to build (in this order)

1. **Checked command (P1).** Add `Adb.run(cmd, timeoutMs)` returning `{exitCode, output}`: run
   `<cmd> 2>&1; echo __rc=$?` and parse the marker. No marker means *unknown*, never success. Only TV Status's actions
   use it; `Adb.shell` stays as it is for everything else.
2. **Honest results (P1).** Measure free space on `/data` before and after (keep `StatFs`, wait about 1 s afterwards,
   and read it twice if the first reading barely moved). The possible messages, all translated:
   - *Caches cleared: 412 MB freed, 3.1 GB free now*
   - *Caches were already small: 3.1 GB free*
   - *The TV refused: <first line of error>*
   - *Took too long; the TV may still be clearing*
   - *Unavailable: USB debugging is off* (the `Capabilities` explanation, as Settings does it)

   Suspend CPU sampling while it runs, and ignore a second OK.
3. **Clear one app's cache (P2, new).** All Apps → hold OK → *Clear cache*.
   - Android 14+ (API 34) has `pm clear --cache-only <pkg>`. Before using it, run `adb shell pm help | grep -i cache`
     (read-only) on both TVs to confirm the firmware lists it. If it does, run it through `Adb.run` and show the MB.
   - Older Android: the same menu entry opens the app's own *App info* screen
     (`Settings.ACTION_APPLICATION_DETAILS_SETTINGS`), which has TV Settings' *Clear cache* button. Label it
     *App info*.
   - **Never** fall back to plain `pm clear <pkg>`: that wipes the app's data and logins.
   - This is the useful one in practice. When YouTube or a streaming app misbehaves, clearing everything throws away
     every other app's cache (slower launches everywhere) to fix one app.
4. **"What's using storage" (P2, new, on demand only).** One more TV Status row, *Storage details*, that opens a list:
   the top 10 apps by cache size and by total size, from `dumpsys diskstats`. That's one read with no scanning, and
   Android records it itself. Show *measured N hours ago* (diskstats is periodic, not live). OK on an app clears its
   cache (item 3). CleanMyTV's `storage.ts` and Tellyscope's `Parsers.storage` are the parsing references.
5. **Our own cache limit (P2).** Cap `cache/` at about 40 MB total (genre images, provider logos, recs posters):
   prune oldest-first on the loader thread when Home starts. The app then doesn't need clearing to stay small.

**Not doing:** clearing caches on a schedule (caches rebuild, which costs CPU, network and flash wear, and the next
launch is slower), deleting `/data` paths directly, root, or "boost" claims.

## 5. Low hardware and 60 fps: the resource policy

Turn the *Performance mode* switch into **Auto / Full / Light** (Home Settings and TV Status):

| | Full | Light |
|---|---|---|
| Glass and shadows | as now | flat (as Performance mode now) |
| Backdrop images | ARGB_8888 | RGB_565 (A2), once judged on the bedroom TV |
| Genre row prefetch | visible row + next | visible row only |
| Image cache budgets | as now | half |
| TV Status / Recent Apps blur copy | yes | solid panel |
| Folder animation, overshoot | on | off (the "reduced motion" from CleanYourTV) |

**Auto** picks Light when `ActivityManager.isLowRamDevice()`, a low `memoryClass` (the threshold set from both TVs'
real values, read once with `adb shell getprop dalvik.vm.heapgrowthlimit`), or the UI is 720p on a 1080p panel;
otherwise Full. It never switches back and forth from live CPU readings. The default look stays as it is today.

## 6. UI improvements

Ranked by value for the cost. All of them reuse the existing Canvas renderer, with no new libraries or resident services.

| P | Improvement | Why | Cost |
|---|---|---|---|
| P1 | **TV Status: translated, honest, TalkBack-readable** | It's the one Enhanced screen that's English-only; it breaks the project rule | Reuse `Ui.trf`/`plural` and `Spoken` |
| P1 | TV Status opens on a neutral row, not *Free memory* | An OK pressed by accident shouldn't kill apps | One line |
| P2 | **Settings search** (CleanMyTV's `SettingsSearch`) | Home Settings has many rows in groups now | An index of label + group, built once per language; the keyboard shows only while searching |
| P2 | **Undo toast** after shelf, folder and hide changes (CleanMyTV's `Undo`) | Hold-OK edits are easy to get wrong with a remote | Keep one previous state; the toast system exists |
| P2 | **First-use hint**: "Hold OK on an app for more" (CleanMyTV's `Hints`) | Folders and Select several are hard to find | Shown at most 3 times, never again after a hold-OK |
| P2 | **New-app badge** for 24 h after an install (CleanMyTV's `NewApps`) | Easier to find what you just installed | `firstInstallTime`, read during the app load that already happens |
| P2 | High-contrast option for secondary text | The grey text is weak over bright backdrops | A solid fill costs less than glass |
| P3 | Usual-app focus: start on the app you open most at this hour (CleanMyTV's `Usual`) | Fewer key presses | Needs usage access (granted through ADB, revoked by Original); one query on resume. Opt-in |
| P3 | Hold OK → *App info* for every app (CleanYourTV's tile menu) | Goes with section 4, item 3 | A menu entry |

## 7. Scalability: adding features without slowing the TV

Agree with Codex's section 5, kept small:

1. **`Workers`** (A1) first: one place for thread priority and naming.
2. **`Adb.run` + result type** (section 4): the base for every future ADB action.
3. **A settings row registry**: each Home Settings row described once (id, label, value, group, `need`, action)
   instead of being spread across numbered constants, `full()`/`shownRow()` and switch statements. Do it when the next
   row is added, not as a big-bang refactor.
4. **Small extractions from `HomeView`** when a feature touches them: `GenreRows` loading is already separate, so
   folder navigation and card text preparation come next. Each extraction is its own PR with a perf-check.
5. **A feature checklist**, added to ENHANCED.md's testing section: default state, work at start, work while hidden,
   cache budget, permissions and `Capabilities`, failure behaviour, backup rules, Original/watchdog cleanup,
   translations, TalkBack, and the before/after perf numbers.

Don't do: dependency injection, reflection plugins, Kotlin or Compose, or a rewrite.

## 8. Feature ideas from the reference projects

### Worth bringing to the TV

| Idea | From | Fit | Cost on the TV |
|---|---|---|---|
| Per-app clear cache and a storage view | Tellyscope, CleanMyTV | Section 4 | Only while open |
| **Photos from the phone by QR** (no computer) | CleanMyTV `PhoneUpload` | We already have the one-time QR page (`KeyPage`) and My Photos: extend `KeyPage` to accept a photo (4 MB, image types only, 5 minutes) into `Photos.privateInbox` | Nothing while closed |
| **Guest Wi-Fi QR** in the drawer | CleanMyTV `Guest` | `Qr` exists. The password is typed once through the KeyPage phone page and stored in `Secrets`, never in prefs or backups | None |
| **Bedtime**: the sleep timer on a schedule, with a 1-minute warning | CleanMyTV `Bedtime` | `SleepTimer`/`SleepOverlay` exist; add days + time | One alarm |
| Top apps by memory and CPU in TV Status | Tellyscope `DeviceMonitor` | One on-demand page, `dumpsys meminfo` summary, refreshed by OK only (it's heavy) | Only while open |
| Remote-button learning ("press a button to see its code") | CleanMyTV remote buttons | Would make adding new brands to `RemoteKeys` easier for users; shows `logcat`-style "remote key 193" on screen | Only while open |
| App lock / kids PIN and daily limits | CleanMyTV `Lock`, `Limits` | Possible through `RemoteKeyService`'s window events, but only on brands where the service runs. **Larger; your call** | Key service only |

### Not bringing

- **Private DNS ad-blocking** (Tellyscope, CleanMyTV): changes the TV's network settings, which `CLAUDE.md` rules
  out, and it doesn't block streaming ads anyway.
- **Animation speed tweaks** (`animator_duration_scale`): a system setting outside the launcher. If you want it later,
  it should be an opt-in that Original reverts.
- **Automatic RAM boosting, scheduled cleaning, wholesale debloat lists:** these cost more than they save, or put
  recovery at risk.
- **Multiple layouts, video wallpapers, music visualiser** (CleanMyTV): every extra layout is another renderer to keep
  at 60 fps. Revisit once Light mode exists.
- **On-TV terminal, file server, phone remote:** a phone companion's job (Tellyscope does it well), not the
  launcher's.
- **Copying Tellyscope code:** it's GPL-3.0. Use its behaviour as a reference and write our own (or decide on GPL
  first, as with the Scout engine).

## 9. Order of work

Each line is one PR with its own perf A/B on both TVs (living room .40 and bedroom .58), and a pause if the numbers get
worse.

| Release | Work | Codex # / here |
|---|---|---|
| **1.3.3** (fixes, no visible change) | perf-check: required fields, p50/p90/p95/p99 saved, broken runs fail | F02 |
| | `Workers`: background priority for every worker | A1 |
| | `GenreRows`: one static executor, generation check, `.part` files, visible-row prefetch | F03, F07 |
| | `onTrimMemory` policy: release off-screen images when hidden | F05 |
| | Stop frame callbacks while All Apps or the drawer is open and still | F11 |
| **1.4.0** (TV Status and cache) | `Adb.run` checked results; honest Clear caches / Close background apps; neutral first row | F04, A3 |
| | TV Status translated, TalkBack, one ADB connection while open, `Capabilities` | F09, F10 |
| | Per-app *Clear cache* / *App info* in the hold-OK menu | §4.3 |
| | *Storage details* page | §4.4 |
| | `cache/` byte budget, `ServiceIcons`/`WatchInfo` limits, bounded image decode helper | F06, F14, §4.5 |
| | Settings sync onto `BackupRules` (no keys, checked input) | F01 |
| **1.5.0** (UI) | Auto / Full / Light | F12, A2 |
| | Settings search, Undo toast, first-use hint, new-app badge | §6 |
| **1.6.0** (features) | Photos by QR from the phone; Guest Wi-Fi QR; Bedtime; Apps using memory (TV Status); remote button codes (About) | §8 |
| **1.7.0** | Usual app first (counts only launches from this home screen: no usage access, nothing for Original to take back); App lock on this home screen (PIN); Light skips every screen copy. RGB_565 backdrops dropped: the home screen keeps only 192×108 frost arrays and GPU card copies, so there was nothing to halve | §8 |
| ongoing | Pull pieces out of `HomeView` and Settings when a feature touches them; settings row registry | F13, §7 |

## 10. Reference projects

Listed permanently in [ENHANCED.md](ENHANCED.md#reference-projects). Snapshots read for this plan:

| Project | Commit | Look here for |
|---|---|---|
| [simbasjungles/free-my-tv](https://github.com/simbasjungles/free-my-tv) | `7e07456` | Upstream: rendering fixes, firmware support |
| [Gathin23/cleanyourtv](https://github.com/Gathin23/cleanyourtv) | `e63c720` | `MemoryTrimPolicy`, `TileRefresh`, perf A/B workflow, tile menu, themes without a rebuild, module cards |
| [wingedpanther/cleanmytv](https://github.com/wingedpanther/cleanmytv) | `723d276` | Desktop app + TV launcher: `storage.ts`, `SettingsSearch`, `Undo`, `Hints`, `NewApps`, `PhoneUpload`, `Guest`, `Bedtime`, `Lock`, `Limits` |
| [man15h/tellyscope](https://github.com/man15h/tellyscope) (GPL-3.0) | `3a72cf4` | Phone companion: checked `ShellResult`, `Tweaks.clearCaches`, `DeviceMonitor`, `Parsers.storage`, change history with undo |
