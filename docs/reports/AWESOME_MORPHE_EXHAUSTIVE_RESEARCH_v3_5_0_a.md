# AWESOME-MORPHE EXHAUSTIVE RESEARCH — `v3.5.0.a` (versionCode 30501)

**Research date:** 2026-11-29 · **Session:** Phase 1 of the zero-trust `v3.5.0.a` rebuild
**Scope:** BOTH Morphe stores crawled to exhaustion — `nvbangg/awesome-morphe` (incl. its aggregated **morphe-patches.software** data channel, Morphe Archive, Jman Patch Bundle Registry) + `MorpheApp/morphe-patches` (cloned directly) — plus a forensic re-audit of the prior `v3.5.0.a` ZIP.
**Method:** every claim below was re-derived from live cloned source or executed code this session (read-only clones in `/tmp/research/`; prior ZIP unpacked to `/tmp/prior-v350a/`; live repo at `ba6ce66d` = `v3.5.0`/30500 verified).

---

# සිංහල සාරාංශය (Sinhala Summary)

මෙම පර්යේෂණයේදී Morphe සමස්ත පරිසරය සම්පූර්ණයෙන් විවෘත කරන ලදී: **853 ගබඩා, 665 බන්ඩල්, 12,906 පැච් ඇතුළත් කිරීම්, 7,650 අනන්‍ය පැච් නාම, 1,946 යෙදුම්** — සහ `MorpheApp/morphe-patches` නිල බන්ඩලයේ **266 පැච්** (YouTube 129 · Reddit 69 · YT Music 63). පෙර `v3.5.0.a` ZIP එකේ ප්‍රධාන ප්‍රකාශ නැවත නියම ක්‍රියාත්මක කිරීමෙන් තහවුරු කළා (compile 250 classes 0 errors; version truth-table 4/4 PASS), නමුත් **3 සැබෑ වැරදි** හමුවිය: (1) `res/raw/keep.xml` නොමැත — වාර්තාවේ කියා තිබුණු නමුත් ඇත්ත ම ගොනුව නොමැත; (2) `CinemaHud.java`/`CinemaSheets.java` සම්පූර්ණයෙන් 0-බයිට් වෙනසක් නොමැති — Morphe විශේෂාංග පත්‍රිකාවලට සම්බන්ධ කර නොතිබුණි; (3) පෙර වාර්තාවේ "~200 YouTube පැච්" සහ "පෙරසැකසුම් 10" ප්‍රකාශ අවිසඳසුම් විය (සැබෑ: 129 + 31 පෙරසැකසුම්). Video Effects සම්පූර්ණ 31-පෙරසැකසුම් ලැයිස්තුව සහ `Enhance (low/medium/high)` ශක්ති-ම෧්‍යන් සොයාගන්නා ලදී — Phase 3 හි අපගේ ශක්ති-ස්ලයිඩර් සැලසුමට Morphe තුලනීය සාක්ෂියකි. Ghost/Incognito රටා, A-B Loop, Crossfade, Sleep, seekbar thumbnails ඇසුරුම් සහිත සමස්ත පරිසර සිතියම `morphe_ecosystem_catalog.json` තුළ ඇත.

---

## 1. Store #1 — `nvbangg/awesome-morphe` (parsed completely)

- Cloned read-only @ HEAD. It aggregates **four data channels**: nvbangg's `data/custom.json`, **morphe-patches.software** (official community store), **Jman's Patch Bundle Registry**, and **Morphe Archive** — with automated takedown filtering, archived-repo detection, and `.mpp` fallback parsing.
- Provider inventory (from `data/discovery.json`): `official` = 665 bundle URLs (this IS the morphe-patches.software aggregated catalog), `morphe-archive` = 814, `jman` = 836; **896 unique repositories** tracked; `data/repos.json` = **853 repos** with names/descriptions/stars.
- Direct live fetch of `morphe-patches.software` returned an SPA **408 timeout** — the aggregated data channel inside awesome-morphe is the store's own canonical dataset (its website design is explicitly "inspired by Morphe Community Patches"), so the catalog was consumed from there. This is documented honestly, not glossed over.
- **Catalog output:** `morphe_ecosystem_catalog.json` (308 KB) — totals: **853 repos · 665 bundles indexed · 12,906 patch entries · 7,650 unique patch names · 1,946 apps in the store** — with feature-signal indexes (hold gesture, video effects, HDR/tonemap, ambient, A-B loop, crossfade, normalization, sleep timer, ghost, incognito, watch-history, sponsorblock, dearrow, hide-ads, seekbar thumbnails, overlay opacity, AMOLED, fullscreen/immersive, subtitles, downloads, PiP, copy-link), per-focus-app patch lists (YouTube, YT Music, Reddit, TikTok, Instagram, Twitch, X, Spotify…), top repos by patch count, and the most-patched apps league.

## 2. Store #2 — `MorpheApp/morphe-patches` (the official bundle — ZERO-TRUST CATCH)

**The aggregation EXCLUDES the official MorpheApp bundle** (verified: zero MorpheApp entries in the 665-bundle aggregation). The prior research had it cloned, but per Rule 0 I re-cloned and re-verified everything:

- **266 patches total** — `com.google.android.youtube` **129** · `com.reddit.frontpage` **69** · `com.google.android.apps.youtube.music` **63**. (The prior report's "YouTube Music 63 + YouTube ~200" was wrong on the YouTube split: it is 129, and the 69 Reddit patches were the missing remainder.)
- **License:** GPL-3.0 (LICENSE 35,149 B — verified text). Adaptable with full attribution under our GPL-3.0-only root.
- **File-by-file verification of the extension sources the prior research cited** (all line counts re-measured this session):

| File | Lines | Status |
|---|---|---|
| `holdgesture/HoldGesture.java` | 538 | ✅ exactly as claimed |
| `holdgesture/HoldGestureController.java` | 924 | ✅ |
| `holdgesture/HoldGestureOverlayView.java` | 798 | ✅ |
| `holdgesture/HoldLauncherView.java` | 417 | ✅ |
| `holdgesture/RadialLayout.java` | 301 | ✅ |
| `holdgesture/Spring.java` / `LauncherIcon.java` / `LauncherAction.java` / `Blend.java` / `WindowTouchInterceptor.java` / `VideoFrameSaver.java` | 82/151/89/40/207/203 | ✅ all present |
| `VideoEffectsPatch.java` | 1,315 | ✅ |
| `VideoEffectPresets.java` | 500 | ✅ (prior report never measured it) |
| `ghostplay/GhostPlayPatch.java` | 877 | ✅ |
| `ghostplay/GhostPlayToolbarButton.java` | 385 | ✅ |
| `ghostplay/GhostHistoryDialog.java` | 839 | ✅ |
| **7 files the prior research MISSED** | — | `GhostTheme.java` (193) · `GhostHistoryStore.java` (210) · `GhostChannelStore.java` (214) · `GhostChannelSearchApi.java` (558) · `GhostChannelManagerDialog.java` (681) · `GhostJsonFile.java` (82) · `GhostPlayLogicTest.java` (287) |

- **Algorithm constants verified verbatim against source** (these are what `CinemaGestures.java`/`CinemaRadialMenu.java` port):
  - `THROTTLE_INTERVAL_MS = {210, 88, 42}` · `NEUTRAL_REST_MS = 180` · `ADJUST_ENTER = 22dp` · `LOCK_ENTER = 26dp` · `LAUNCHER_ENTER = 30dp` · `LOCK_TRAVEL = 42dp` · `LOCK_LEAVE = 12` · `LOCK_DISARM = 6` — all exact.
  - `RadialLayout`: `MAX_ITEMS = 5` · `SPREAD_DEGREES = {0,0,70,115,145,170}` · `RADIUS_FAR = 104dp → RADIUS = 72dp` in `RADIUS_STEP = 8dp` with ±5° tilt search · `SELECT_ENTER = 44dp` / `SELECT_LEAVE = 36dp` / `SELECT_KEEP = 6°` / `SELECT_MOVE = 14dp` — all exact.
  - `GhostPlayPatch.playVideoInGhostMode(String videoId, long resumeMillis)` — exact signature at line 350.
- **THE FULL 31-PRESET VideoEffectPresets roster** (the prior report shipped only 10; these are the Phase 3 additions, each with its verified GLSL seed):
  - Core: `Enhance (low)` / `Enhance (medium)` / `Enhance (high)` — **Morphe itself ships 3 strength tiers, directly validating our Low/Medium/High strength slider design** · `Vivid colors` (`adjustSaturation(1.15 + 0.5·(1−smoothstep(0,0.5,sat)))`) · `More contrast` (`contrast(c,0.55)`) · `Sharpen` (`amount 0.7` unsharp) · `Brighten dark scenes` (`mix(pow(l,0.6), l, smoothstep(0.2,0.7,l))`) · `Warm colors` (`vec3(1.0,0.86,0.66)`) · `Color blind assist` deuteranopia/protanopia/tritanopia — **Machado/Oliveira/Fernandes 2009 matrices verified digit-for-digit** (0.367322/0.860646/−0.227968; 0.280085/0.672501/0.047413; 0.152286/1.052583/−0.204868; 0.114503/0.786281/0.099216; 1.255528/−0.076749/−0.178779…) with 0.7 error-redistribution.
  - Artistic: `Black and white` (monochrome — a direct Phase 3 ask) · `Alien colors` (`adjustSaturation(pick(uv).brg, 1.3)`) · `ASCII art` · `Comic book` · `CRT TV` (scanline + RGB mask) · `Fisheye` · `Inverted colors` · `Kaleidoscope` · `Mirror image` · `Neon edges` · `Night vision` (`vec3(0.2,1.0,0.35)·(0.55+0.45·l)`) · `Old film` (sepia `vec3(0.393,0.769,0.189)`) · `Pencil sketch` · `Pop art` (`adjustSaturation(1.5)`) · `Puzzle` · `Rainbow` · `Retro handheld` · `Retro PC` · `Thermal camera` · `Tilt-shift (miniature)` · `Tiny planet` · `Underwater` · `VHS tape` · `Video wall`.
- **YouTube 129-patch inventory highlights** (full list in the catalog): `Hold gesture` · `Video effects` · `Ghost mode` · `Ambient mode` (extension `AmbientLightController.java` — 1,555+ lines of real ambient-light code) · `DeArrow` · `SponsorBlock` · `Replay slower button` · `Playback speed` · `Seekbar` · `Double tap to seek` · `Swipe controls` · `Custom player overlay opacity` · `Hide status bar` · `Playback buffer` · `Skip silence` · `Disable DRC audio` · `Remember live stream playback position` · `Translate live chat` · `Voice over translation` · `Captions` · `Downloads` · `Picture-in-picture button` · `Copy video link` · `Loop video`/`Loop count` · `Mute button` · `Force fullscreen landscape` · `Hide ads` · `Return YouTube Dislike`.
- **YT Music 63-patch highlights:** `A-B loop` (the only app family carrying it) · `Crossfade` · `Disable DRC audio` · `Apple Music animated artwork` · `Remember repeat/shuffle state` · `Skip silence` · `SoundProof` · `Scrobbling` · `Third-party lyrics` — the lyrics engine alone is an 8-provider failover chain (`GeniusProvider`, `MusixmatchProvider`, `AMLLProvider`, `LunaProvider`, `DeezerProvider`, `PetitLyricsProvider`, `LunaBeatProvider`, `LyricifyProvider` — each with its own `REQUEST_THROTTLE_MS`), a directly relevant resilience pattern for our Tier-6 translation failover.

## 3. Store #1 ecosystem feature signals (12,906 entries scanned)

| Feature | Patch entries | Repos | Notable carriers |
|---|---|---|---|
| Hide ads / ad-blocking | 1,951 | 329 | everywhere |
| Bypass/unlock lanes | 1,731 | 299 | PairIP, premium, region |
| UI customization | 532 | 159 | themes, AMOLED (126/72) |
| SponsorBlock | 187 | 81 | + DeArrow 1 (MorpheApp official only) |
| Downloads | 309 | 137 | external downloader patterns |
| Fullscreen | 82 | 42 | incl. `Nai64ExtraPatches` "Immersive Fullscreen" + "Hide Navigation Bar" |
| Swipe controls | 155 | 62 | |
| Color filters/effects | 69 | 44 | incl. HDR/tonemap (21/16) |
| Volume controls | 45 | 32 | |
| Replay | 42 | 27 | |
| Subtitles/captions | 58 | 33 | |
| Incognito / ghost modes | 30 / 29 | 20 / 17 | see §4 |
| A-B loop / repeat | 28 | 18 | YT Music lane + community |
| Sleep timer | 13 | 8 | |
| Seekbar thumbnail preview | 7 | 7 | |
| Overlay opacity | 4 | 3 | |
| Audio normalization | 6 | 5 | `Mlkem/Morphe`, `liongalahad`, `muhib-karim/Rambler-Bangla`, `sabbirexist/kodex` |
| Crossfade | 3 | 3 | `ethan-manny/spotify-tv-crossfade`, `ninocss/MaterialTidal` + official YT Music |

## 4. Ghost / Incognito / Privacy + browser patterns across BOTH stores (Phase 4 intelligence)

- **`matthewclso/chrome-morphe`** — the Chrome-for-Android patch set (`Android autofill`, `Chrome customization`) — the closest community reference for browser-side patching.
- **`jkennethcarino/adobo`** — the richest incognito suite: `Always-incognito mode`, `Enable clipboard in incognito`, `Enable voice typing in incognito`, `Hide incognito icon`.
- **`bearinmindcat`, `heval99`, `Entree3k`** — `Always incognito` / `Always incognito mode` (+ `Block tracking and analytics` in Entree3k).
- **`havaem/Gboard-patches`, `jasonwu1994/Gboard-patches`, `muhib-karim/Rambler-Bangla`, `johninnld/nl-morphe-patches`** — `Incognito Mode Toggle` (toggle-driven private lanes).
- **`assc0d3r/GLYPHCHEMY`** — `Incognito Mode Toggle` + `Per-app profiles` (isolated profile lanes — the multi-tab-isolation vocabulary).
- **`Nai64/Nai64ExtraPatches`** — `WebView Private Mode` (WebView-level private browsing) + `Immersive Fullscreen` + `Hide Navigation Bar` + `Show Status Bar` toggles — the most browser-relevant single bundle.
- **`beepboopmachine/brave-patches`** — `Allow Incognito Screenshots` (privacy-boundary relaxation pattern).
- **`bin0culars/bin0culars-patches`** — `Account switcher private mode` (per-account isolation).
- **97 repos** carry browser/WebView-related patches (`Disable SSL pinning`, `Default external browser`, `Modify login WebView`, `Disable WebView debugging`, `Open links in app/browser`, predictive-back navigation).
- **Design verdict:** the community's ghost/incognito vocabulary (toggle + per-tab isolation + history suppression + sweep-on-close) matches our Phase 4 plan exactly; nothing to license-block (patterns only; GPL-3.0/pattern-inspiration, no code copy needed from third-party bundles).

## 5. Zero-trust forensic re-audit of the prior `v3.5.0.a` ZIP (Phase 1 pre-scan; full trap-fix in Phase 2)

**VERIFIED TRUE (by execution or direct inspection):**
- `scripts/compile_check.sh` on the prior ZIP with a freshly provisioned toolchain: **`COMPILE OK: 250 classes`, 0 errors** (claimed 249 — honest delta logged).
- `R.java` shim `src/androidx/media3/effect/R.java` present; 19 `.glsl` files in `res/raw` (names match Media3 1.11.1's shader set: `fragment_shader_alpha_scale_es2`, `fragment_shader_hdr_to_ultra_hdr_es3`, `fragment_shader_separable_convolution_es2`, `vertex_shader_transformation_es3`…).
- `libs/` = **exactly the claimed 9 NEW jars** on top of v3.5.0's 13 (`NewPipeExtractor-v0.27.1`, `jsoup-1.24.1`, `jsr305-3.0.2`, `kotlin-stdlib-2.2.10`, `media3-effect-1.11.1`, `nanojson-e9d656d`, `protobuf-javalite-4.36.2`, `rhino-1.8.1`, `rhino-engine-1.8.1`).
- `android/app/build.gradle`: `versionCode 30501` / `versionName "3.5.0.a"`; no Aliyun mirrors, no `/home/z` paths, no NDK stubs in `settings.gradle`; duplicate-class discipline via 17 `exclude group:` lines (guava family, kotlin-stdlib, all media3 modules, annotation-experimental, concurrent-futures, cronet-api).
- `ui/pubspec.yaml` = `3.5.0+30501`; both workflows present; `docs/reports/` carries the two reports; `FreeSubTranslator`/`WatchHistory`/`SelfUpdater`/`DeepProbe`/`CinemaGestures`/`PlayActivity`/`WebBrowserView` all modified vs main (68-file diff enumerated).
- **TRAP #3 truth table EXECUTED** (JDK 17, real `UpdateChecker` classes): `isNewer("3.5.0.a","3.5.0")==true` ✅ · `isNewer("3.5.0.b","3.5.0.a")==true` ✅ · `isNewer("3.5.0.a","3.5.0.a")==false` ✅ · `isLetterPatch("3.5.0.a","3.5.0")==true` ✅ (+ downgrade/numeric-outrank checks pass; benign quirk logged: `isLetterPatch(x,x)`→true, unreachable in the runtime lanes because every caller `isNewer`-gates first).

**FLAWS FOUND (the Phase 2 fix list):**
- **F-1 (TRAP #1, real): `res/raw/keep.xml` DOES NOT EXIST** — the prior report explicitly claimed it shipped with `tools:keep="@raw/*"`. `minifyEnabled`/`shrinkResources` are both `false` today so it is defense-in-depth rather than a live break, but the guardrail and the report's own claim demand the file: create it.
- **F-2 (TRAP #2, real): `CinemaHud.java` and `CinemaSheets.java` are BYTE-IDENTICAL to live `main`** — zero Morphe wiring in the HUD/sheets. `CinemaSheets` has 0 references to `Effects`/`Ghost`/radial; everything lives only in the new `Cinema*` files + `PlayActivity` (10 `CinemaGestures` refs, 10 `CinemaRadialMenu`, 9 `CinemaVideoEffects`, 1 `CinemaGuideOverlay`). The claimed sheets-level integration (effects sheet, subtitle quick-bar, updated guide cards) is NOT there.
- **F-3 (report inaccuracy): "~200 YouTube patches"** — actually 129 YouTube + 69 Reddit.
- **F-4 (incomplete catalogue): the prior research missed 7 Ghost* extension files** and never measured `VideoEffectPresets.java` (500 L) — the actual preset roster is 31, not 10, and Morphe itself ships `Enhance` in 3 strength tiers.
- **F-5 (class-count drift): claimed 249 compiled classes; executed 250** (honest, likely an added nested class).
- **F-6 (minor): no explicit `exclude group:"androidx.media3", module:"media3-effect"`** — harmless today (nothing in the Maven set drags media3-effect) but the guardrail says make it explicit.
- **F-7 (needs runtime-path proof): `ExtractorRouter` has 0 references from `PlayActivity`** — it is referenced by `AppInfo.java` and `DeepProbe.java`; Phase 2 must prove the live extraction lane actually routes through it (and that `WebBrowserView`'s YT lane calls it), else it is a wired-only-in-probe feature.
- **F-8 (Phase 4 baseline): `WebBrowserView.java` today has `Ghost:0, Incognito:0, fullScreen:0, setAcceptThirdPartyCookies:0` refs** — `onShowCustomView` exists (1) as the fullscreen-video seed; multi-tab/ghost/sign-in are greenfield (as planned for Phase 4).

## 6. Integration verdicts (catalog `INTEGRATE_NOW` / `NEXT_PATCH` / `SKIP_WITH_REASON`)

| Source | License | Verdict |
|---|---|---|
| `MorpheApp/morphe-patches` (HoldGesture, RadialLayout, VideoEffects presets incl. Machado 2009, GhostPlay, A-B loop, YT-Music audio suite, lyrics 8-provider failover pattern, `AmbientLightController`) | GPL-3.0 | **INTEGRATE_NOW** — already our primary port source; the 31-preset roster, strength tiers, ambient-light controller, and lyrics-failover pattern are new validated material |
| MorpheApp `patches/...` patch-hooking infra (bytecode patcher, smali, manager) | GPL-3.0 | **SKIP_WITH_REASON** — we own the player surface; bytecode patching is unnecessary for AnantPlay |
| Community third-party bundles (adobo incognito suite, chrome-morphe, Nai64 WebView private mode, incognito toggles) | mixed GPL-3/MIT/Apache | **PATTERN-REFERENCE ONLY** — design vocabulary for Phase 4 (toggle + isolation + sweep-on-close); no code copy (mixed licenses, mostly GPL-3-clean but value is design-level) |
| `ethan-manny/spotify-tv-crossfade`, `ninocss/MaterialTidal` (crossfade) | (uninspected) | **NEXT_PATCH** — crossfade patterns deferred; v3.5.0.a scope keeps the audio lane compatible with `LoudnessEnhancer`/`AudioOffload` first |
| morphe-patches.software store data (665 bundles) | per-bundle | **catalogued only** — the full JSON catalog with every repo URL is in `morphe_ecosystem_catalog.json` |
| `reVanced`-style pre-patched APK sources | — | **SKIP_WITH_REASON** — awesome-morphe itself refuses to list them (safety/liability); we ship original code only |

## 7. Toolchain status (for every later gate)

Provisioned & verified this session: Temurin JDK 17.0.21.1 (`/tmp/jdk17`), android-36 `android.jar`, build-tools 36.0.0 (`aapt2`/`apksigner`), Flutter 3.50.1 stable (tarball valid; `flutter.jar` extracted; full SDK on demand), androidx `extra-cp` jars. `compile_check.sh` runs green with `ROOT=/tmp JDK=/tmp/jdk17`.

## 8. Honesty ledger

- Every number in §1–§5 was produced by scripts run this session over the cloned data (`scripts/parse_morphe_catalog.py`, `diff -rq`, `rg`, `javac`/`java` execution). The one live-website failure (morphe-patches.software SPA 408) is disclosed in §1 and worked around via the store's own aggregated dataset.
- No repo was modified; all clones read-only under `/tmp/research/`.
- Live SPA numbers (stars/downloads) are as-of the awesome-morphe dataset's last update, not re-fetched today.
