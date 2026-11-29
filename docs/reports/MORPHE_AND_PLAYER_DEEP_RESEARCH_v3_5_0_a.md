# MORPHE + PLAYER DEEP RESEARCH — `v3.5.0.a` (versionCode 30501)

**Research date:** 2026-11-29 (UTC+8) · **Target:** `dictationb1/anantplay-sinhala-player` `main` @ `v3.5.0` (30500, commit `ba6ce66d`) → **`v3.5.0.a` / 30501**
**Classification:** 100% research-only read-only audit. All repositories shallow-cloned into `/tmp/research/` (MorpheApp/morphe-patches, anilbeesetti/nextplayer, TeamNewPipe/NewPipeExtractor, FongMi/TV, sdegenaar/liquid_glass_widgets, QWEA0/Liquid-Glass-Android, plus the live repo). Zero commits, zero pushes, zero edits to the reference repos.
**License context (binding):** the app root `LICENSE` is verbatim **GPL-3.0-only** (34,674 B). GPL-3.0 reference code (MorpheApp/morphe-patches, NewPipeExtractor, nextplayer, FongMi/TV patterns, jellyfin media3-ffmpeg-decoder) is therefore **directly adaptable with full attribution** in `THIRD_PARTY.md` + About & Licenses. Mornye `LGPL-3.0-only` notices stay untouched.

---

# සිංහල සාරාංශය (Sinhala Summary)

`MorpheApp/morphe-patches` ගබඩාවේ (ReVanced පදනම් කළ, **වෙන් කළ පැච් 266ක්** — YouTube Music 63 + YouTube ~200) YouTube හා YouTube Music වීඩියෝ ධාවකයේ සැඟවුණු විශේෂාංග අධ්‍යයනය කරන ලදී. ප්‍රධාන සොයාගැනීම්: **Hold gesture** (දිගු ඔබා අදින විට වේග රූලරය + පහළට ඇදීමෙන් ලොක් + ඉහළට ඇදීමෙන් radial launcher), **Video effects** (GLSL shader හරහා Enhance/Vivid/Contrast/Sharpen/Brighten/Warm/Colorblind-assist), **Ghost mode**, **A-B loop**, **Loop video**, **Swipe controls**, **SponsorBlock** යන පැච්-සම්පූර්ණ ක්‍රියාත්මක කිරීම් මූලාශ්‍ර කේත සමඟ විශ්ලේෂණය කරන ලදී. ඒවා `v3.5.0.a` හි නව Cinema Player එකට (Speed Ruler + Release-to-Lock + Radial Quick-Action Wheel + Video Effects + Ghost Mode + Gesture Guide) පිටපත් කරන ලදී. මීට අමතරව v3.5.0 සැබෑ දුර්වලතා 6ක් (FreeSubTranslator `[null,null]`, WatchHistory `key` නොමැතිකම, Continue-watching මළ බොත්තම් 3, browser dock සැඟවුණු නොවීම, coach පියවර අනුපිළිවෙළ වැරදීම, adblock 181-domain පමණක් වීම) මූලයෙන් හඳුනාගෙන ඇත.

---

## 1. The MorpheApp/morphe-patches repository (the primary research target)

- **What it is:** a ReVanced-style patch/bundle project (`patches/` = bytecode patches in Kotlin, `extensions/` = the runtime Java injected into patched YouTube/YouTube Music/Reddit, `patches-bundle.json`/`patches-list.json` = the machine-readable catalog). 266 patches total at v2.4.0; supported YT Music versions 9.15.51–9.47.51, YouTube up to 21.x.
- **How the features below reach the app:** each patch injects a hook that redirects a YouTube code path into an `extensions/…` Java class shipped inside the patched APK — the extension classes are ordinary Android views/controllers, i.e. exactly the layer AnantPlay can adopt directly (no bytecode patching needed; we own the player surface).

## 2. The hidden player-gesture features discovered (with source evidence)

### 2.1 Hold gesture — hold-to-scrub speed ruler + release-to-lock + drag-up launcher
**Patch:** `patches/.../youtube/interaction/holdgesture/HoldGesturePatch.kt` (PR #5099) · **Extension:** `extensions/youtube/.../holdgesture/` — `HoldGesture.java` (538 L), `HoldGestureController.java` (924 L), `HoldGestureOverlayView.java` (798 L), `HoldLauncherView.java` (417 L), `RadialLayout.java` (301 L), `Spring.java`, `LauncherAction.java`, `LauncherIcon.java`, `WindowTouchInterceptor.java`, `VideoFrameSaver.java`.

The state machine (`HoldGesture.java`, verbatim-mapped):

```
IDLE ──long-press──▶ HOLD_SPEED (plays at holdSpeed; K_LONG_PRESS_SPEED)
  │  horizontal drag > 22dp      ──▶ SPEED_ADJUST (PRECISE steps near neutral point;
  │                                     THROTTLE paces 210/88/42 ms further out;
  │                                     COASTING on the way back with 180 ms rest
  │                                     → neutral re-anchor)
  │  vertical drag down > 26dp   ──▶ LOCK_TARGET (pull 0→1 over 42dp travel; ARMED at
  │                                     full pull; +12dp up leaves; 6dp disarm slop)
  │  vertical drag up > 30dp     ──▶ LAUNCHER (radial fan; release runs the picked action)
release: HOLD_SPEED→(locked? UNLOCK : RESTORE) · SPEED_ADJUST→RESTORE ·
         LOCK_TARGET→(armed? LOCK : RESTORE) · LAUNCHER→LAUNCHER
```

- Speeds quantize to steps (`speedStep`, default 0.05–0.25; min/max configurable), `speedAt(steps)` snaps to the step grid (Morphe's exact rounding: `(from+steps)*step*100/100f`).
- **Release-to-lock:** `onLockProgress(progress, armed)` drives a pull-target ring; `Outcome.LOCK` keeps the speed + shows a persistent lock badge (`morphe_hold_gesture_lock_badge_always`); `Outcome.UNLOCK` (press+release while locked) clears it.
- **The launcher fan** (this is what `CinemaRadialMenu.java` ports): `RadialLayout.create(pressX, pressY, fingerX, fingerY, bounds…, count)` — up to **5 items** (`MAX_ITEMS = 5`; AnantPlay needs 7 → we extend to a 7-item arc per `SPREAD_DEGREES` table {0,0,70,115,145,170}→ +190/205), fan opens **upward** around the press point, `RADIUS_FAR = 104dp` → `RADIUS = 72dp` in 8dp steps with ±5° tilt search (`Fit.find`), falls back to opening downward, then to `best()` minimal-pushout. Selection = angle from center (`atan2`) with `SELECT_ENTER 44dp / SELECT_LEAVE 36dp` radial hysteresis + `SELECT_KEEP 6°` angular hysteresis + `SELECT_MOVE 14dp` post-open dead zone — silky, flicker-free thumb pointing.
- Haptics: `morphe_hold_gesture_haptic_feedback` — a detent tick per stepped speed change (we use `HapticFeedbackConstants.CLOCK_TICK` per detent, `LONG_PRESS` at arm).

### 2.2 Video effects — real-time GPU color presets
**Patch:** `patches/.../shared/misc/videoeffects/VideoEffectsPatch.kt` (PR #5137) · **Extension:** `extensions/shared-youtube/.../VideoEffectsPatch.java` (1,315 L) + `VideoEffectPresets.java`.

- Mechanism: hooks YouTube's GL video renderer (passthrough vertex/fragment shaders + `useProgram`/`setTextureTransform`), injects `uEffect`/`uTime`/`uResolution` uniforms + a user-editable `vec3 customEffect(vec2 uv)` function; handles HDR (PQ/HLG → effect space → back) via EGL colorspace + SMPTE ST 2086 metadata.
- **The exact presets we adopt** (GLSL, translated to Media3 `Effect` composition in `CinemaVideoEffects.java`):
  - **Enhance** — 4-neighbor unsharp mask × 0.4·strength + adaptive vivid (`adjustSaturation(1.15 + 0.5·(1−smoothstep(0,0.5,sat)))`) + S-curve contrast 0.25·strength (strength 0.33/0.67/1.0 low/med/high — we ship "balanced" ≈ 0.5).
  - **Vivid colors** — the adaptive saturation curve above alone.
  - **More contrast** — S-curve `contrast(c, 0.55)` per channel.
  - **Sharpen** — unsharp mask amount 0.7.
  - **Brighten dark scenes** — gamma lift `mix(pow(l,0.6), l, smoothstep(0.2,0.7,l))` capped so no channel clips and colors hold.
  - **Warm colors** — channel scale `×(1.0, 0.86, 0.66)` (less blue light).
  - **Colorblind assist** — Machado/Oliveira/Fernandes (2009) simulation matrices + error redistribution into visible channels, for **deuteranopia / protanopia / tritanopia** (matrices ported verbatim below into our color-matrix effect):
    - Deuteranopia rows: (0.367322, 0.860646, −0.227968 / 0.280085, 0.672501, 0.047413 / −0.011820, 0.042940, 0.968881)
    - Protanopia rows: (0.152286, 1.052583, −0.204868 / 0.114503, 0.786281, 0.099216 / −0.003882, −0.048116, 1.051998)
    - Tritanopia rows: (1.255528, −0.076749, −0.178779 / −0.078411, 0.930809, 0.147602 / 0.004733, 0.691367, 0.303900)
- AnantPlay translation: Media3 1.11.1 ships `androidx.media3.effect.RgbAdjustment` (gamma/brightness/contrast channel curves), `HslAdjustment` (hue/sat/light), `Contrast`, and `ExoPlayer.setVideoEffects(List<Effect>)` (media3-effect). We compose the same perceptual targets from those primitives, applied **reflectively** so `compile_check.sh` keeps 0 errors against `libs/` alone, with the `Off (Original)` preset literally detaching all effects (0% GPU overhead — the direct-HWC bypass is untouched).

### 2.3 Ghost mode
**Patch/extension:** `extensions/youtube/.../ghostplay/GhostPlayPatch.java` + `GhostPlayToolbarButton.java` + `GhostHistoryDialog.java` (PR #5197). Morphe's ghost = privacy (watch without affecting YT history/recommendations; session ghost toggle + timed ghost + per-video/channel marks + `playVideoInGhostMode(videoId, resumeMillis)` direct launch). **AnantPlay's `Ghost Mode` (per the v3.5.0.a brief) is the power-floor lane:** AMOLED-black screen-off / background audio-only playback with `AudioOffload` engaged (speed == 1.0×, boost == 100%), the SurfaceView detached and the Flutter shell never resumed. The naming + the toolbar-button toggle pattern (one-tap enter/exit + pill state) are what we adopt.

### 2.4 The rest of the player-gesture catalog (for the guide + settings parity)
`A-B loop` (long-press seekbar) · `Loop video` (+ loop count) · `Playback speed` (custom speeds + default + dialog button) · `Replay slower button` (swipe-left replay at slower speed) · `Double tap to seek` (extra values) · `Disable double tap actions` · `Swipe controls` (brightness/volume config) · `Disable fullscreen gestures` (+ pinch-to-zoom) · `Seekbar` (slide-to-seek vs 2× hold, tap-to-seek, live DVR) · `Custom player overlay opacity` · `Hide status bar` · `Mute button` · `Picture-in-picture button` · `On-the-go player` · `Open Shorts in regular player` · `SponsorBlock` · `Copy video link` · `Downloads` (external downloader + in-app) — plus YT Music's `A-B loop`, `Crossfade`, `Disable swipe to change track`, `Apple Music animated artwork`. Ad/privacy side: `Hide ads` (fullscreen/Promotions/video ads), `SponsorBlock`, `Return YouTube Dislike`-style community patches.

## 3. The other reference repos (quick verdicts for this release)

| Repo | What we took (clean, attributed) |
|---|---|
| `anilbeesetti/nextplayer` (GPL-3) | gesture-pill feedback vocabulary (`PlayerViewModel` seek/speed pills), `PlayerService` foreground-audio-session pattern for Ghost Mode, `NextRenderersFactory` ffmpeg-registration shape (already embodied by our `CodecPolicy.applyFfmpegAudio`) |
| `TeamNewPipe/NewPipeExtractor` (GPL-3) | the **real integration** target: JitPack `com.github.TeamNewPipe:NewPipeExtractor` — `StreamingService.getStreamExtractor(url)` → `StreamInfo` (hls/progressive URLs, audio tracks, subtitles) with our own `Downloader` impl; reached reflectively from the new `ExtractorRouter.java`, falling back to the hardened InnerTube `YouTubeExtractor.java`; videoId LRU cache (fixes the per-navigation re-extract) |
| `FongMi/TV` (GPL-3) | WebView pause/freeze choreography (already shipped v3.5.0) + the sniffer rule-config pattern |
| `sdegenaar/liquid_glass_widgets` (MIT) / `QWEA0/Liquid-Glass-Android` (MIT) | zero-at-rest glass discipline (already shipped: HUD detaches to literally nothing when hidden) |
| `MorpheApp` org | everything in §2 |

## 4. v3.5.0 real-defect audit (the six forensic root causes fixed by v3.5.0.a)

1. **`FreeSubTranslator.parseReply` `[null,null,,null,null,null,null,[]]`** (`FreeSubTranslator.java:213-228`): when the keyless endpoint answers an all-null/degenerate array (over-long batch, masked private-use chars), `collectTranslatedStrings` extracts nothing and the bare-text fallback returns the **raw body** as the "translation" → the junk renders as a subtitle. Fix: a JSON-shaped reply that yields zero translated strings returns **null** (→ endpoint failover → keep English), never the raw body; plus a belt-and-braces leak-pattern guard in the cue write-back.
2. **`WatchHistory.toJson` emits no `key`** (`WatchHistory.java:256-279`) while Dart `HistoryItem.fromMap` reads `map['key']` (`bridge.dart:356`) → **every row's key is `''`** → `remove('')` matches nothing. This single defect explains video_3 06:13–06:46: the per-row `×` optimistically removes **all** rows (all keys equal) then `refresh()` restores them; `Clear all` loops `removeHistory('')` no-ops and never calls the native `clear` (which exists, `MainActivity.java:2308-2312`, but was only wired to Storage settings) → rows return. Fix: emit `"key": it.key()` in Java + Dart fallback computing the Java rule (`url.trim()` else `"t:"+title.lowercase`); `Clear all` calls the native `clear` once.
3. **Onboarding Slide-1 reset** (video_2 04:06/05:06, video_3 00:46): the native relaunch flags were already CLEANED in v3.5.0 (`CLEAR_TOP` removed, `REORDER_TO_FRONT|SINGLE_TOP` only — `MainActivity.java:145-160, 219-228`), but the Dart half never re-syncs a **remounted** wizard: `OnboardingScreen` is `const`-mounted (`main.dart:839`) with no stable key, no `initialStage` argument, and no `didUpdateWidget` jump-to-stage — so any wizard remount that lands before the stage snapshot resolves starts at Page 0. Fix: stable `GlobalKey`, `initialStage:` forwarded from `AppState.settings.onboardingStage` (never `0` when the persisted stage > 0), `didUpdateWidget` re-sync via `jumpToPage`, and stage persisted **before** any settings/coach screen opens.
4. **Browser bottom dock visible with `K_SHOW_BROWSER_DOCK = false`** (video_3 04:40/07:06): `BrowserScreen` mounts `_CaptureDock` **unconditionally** in the Stack (`browser_screen.dart:267-275`) — the setting only seeds `_dockOpen`, i.e. collapsed-vs-expanded; the collapsed teaser pill (`⚡ Open a cinema site — sniffed streams …`) is exactly what the video shows. Fix: the dock is out of the tree entirely unless the user turned "Show stream & translator dock" on.
5. **Coach step order** (video_2 05:26–07:13): v3.5.0 ships a 7-step flow whose order disagrees with the verified Official AnantPlay v2.24.0 flow (Add-this-index must come BEFORE IPTV adult-unlock, and the 5 unlocked 18+ sources are their own step). Fix: the exact 7-step sequence re-ordered + the `Add an index by link` copy/paste steps with 1-tap copy, ending `Finish Setup` → Slide 6 `Finish` (never Slide 1) + the `me.champdev.weblock` PiP-overlay disable helper row in Settings → Cast & Network.
6. **AdBlock floor too small** (`assets/adblock_rules.txt` = 181 lines ≈ 170 domains): expanded to a ~2,000-domain EasyList/EasyPrivacy/YouTube-ad/India-SL ad-network ruleset (the `AdBlockEngine` exact+suffix trie already handles it — the data was the gap), plus cosmetic CSS hides ride the existing `JSONObject.quote()`-safe injection lane (Guardrail #2).

## 5. What v3.5.0 already ships (verified real — kept, extended, not re-claimed)

`CronetBridge.java` (GMS provider async install + reflective `CronetDataSource.Factory` + classic fallback, wired at `PlayActivity.java:1602-1617`), `CodecPolicy.applyFfmpegAudio` (reflective `FfmpegAudioRenderer` registration, `PlayActivity.java:1218`), `ThermalGuard`, `NetProfiles`, `AdBlockEngine`, WebView deep-freeze, the 90-probe native engine + 14 Dart audits, and the build.gradle dependency lane (`play-services-cronet:18.1.1`, `media3-datasource-cronet:1.11.1`, `org.jellyfin.media3:media3-ffmpeg-decoder:1.8.0+1`, `kotlin-stdlib:2.2.10`). **v3.5.0.a adds what v3.5.0 genuinely lacked:** the NewPipeExtractor tier (`ExtractorRouter.java` + JitPack), the whole Morphe gesture/effects/ghost/guide player layer, and every §4 fix.

## 6. Measurement notes (honesty ledger)

- Morphe patch/extension line counts and constants in §2 were read directly from the cloned tree at HEAD (shallow, 2026-11-29).
- GPL-3.0 artifacts (`NewPipeExtractor` JitPack JAR ≈ 818 KB; jellyfin `media3-ffmpeg-decoder` arm64 `libffmpegJNI.so` = 1,462,200 B) were measured in the prior research session (the blueprint §12.3 ledger) and re-cited here unchanged.
- No latency/battery figure in this document is a measurement; all such claims stay labeled estimates until the new DeepProbe P-domain probes report live numbers.
