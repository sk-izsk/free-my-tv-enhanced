# Handoff (for Codex or another session)

Repo: this folder, branch `release/1.7.0` (version 1.7.0, versionCode 121). Base branch for PRs: `dev`.
Commits carry no AI credit lines. Read CLAUDE.md and ENHANCED.md first.

## TVs (owner's, both Hisense, Android 11)
- Living room: `192.168.2.40` (~1.9 GB RAM, swaps)
- Bedroom: `192.168.2.58` (~1.7 GB RAM)

## Build and install
```bash
export JAVA_HOME="/Volumes/Mac Mini 1tb Ext/Projects/Dev-Tools/jdk17" ANDROID_HOME="/Volumes/Mac Mini 1tb Ext/Projects/Dev-Tools/android-sdk"
./build.sh                                   # must end with "Built FreeMyTV.apk"
adb connect 192.168.2.40:5555
tools/install-tv.sh 192.168.2.40 FreeMyTV.apk # never plain adb install -r (it kills the home screen)
```
Never send keys to the TVs with adb (no WAKEUP/Home/OK: it wakes the PS5 over HDMI-CEC). Never commit
config.properties, *.keystore or keys. Before pushing: `PATH="$JAVA_HOME/bin:$PATH" bash tools/check.sh`.

## Performance check (required for every feature)
Wait 1 min after install, then on both TVs at once: `./perf-check.sh 192.168.2.40 <label> & ./perf-check.sh 192.168.2.58 <label>`.
Compare janky %, p90/p99 and PSS with the previous build; never ship a slower one.

## Open items at handoff
- 1.7.0 vs 1.6.0: frames equal on both TVs (perf/ab170*, perf/ab170r*), but home-screen PSS read ~15-25 MB higher
  for 1.7.0 in most runs. Not yet explained (nothing new runs while the home screen draws; GPU memory swings).
  Confirm with `adb shell dumpsys meminfo io.freemytv:home` on both versions before calling it a regression.
- Folder move has no sliding animation yet (the shelf's reorder spring could be reused); All Apps move neither.
- Tags: the local repo holds the ORIGINAL project's tags v1.4.0, v1.5.0, v2.0.0 (fetched from upstream). Do not push
  those. This fork's releases go 1.3.2 -> 1.7.0: tag `v1.7.0` on the merge commit in dev after the PR is merged, then
  `gh release create v1.7.0 --repo sk-izsk/free-my-tv-enhanced --title "Free My TV Enhanced 1.7.0: ..." --notes-file <notes>`
  (no APK: everyone builds their own). Bump `Updates.BASED_ON` only after merging upstream.
