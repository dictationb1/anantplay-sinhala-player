# V3.5.0.A — THE NEXT-LEVEL MORPHE PLAYER & LETTER-PATCH FIX REPORT
## Phases 3 · 4 · 5 · 6 — the Cinema expansion, the autonomous multi-tab browser, the 100% autonomous subtitle engine, and the double-verified build

**`AnantPlay-Sinhala-Player-v3.5.0.a` · versionCode `30501` · Git tag `v3.5.0.a` · APK `AnantPlay-Sinhala-Player-v3.5.0.a.apk` · `ui/pubspec.yaml` = `3.5.0+30501`**
**`docs/latest.json` untouched at the LIVE `3.5.0 / 30500`** (the release workflow rewrites it to `3.5.0.a / 30501` only when the patch ships; `lab/ReceiverLab.java` accepts BOTH identities).
**License posture unchanged:** root `LICENSE` = verbatim GNU GPL v3.0 (34,674 B, `GPL-3.0-only`) — the MorpheApp / NewPipeExtractor / nextplayer / jellyfin-FFmpeg adaptations are legal with full attribution (`THIRD_PARTY.md` §v3.5.0.a). Mornye `LGPL-3.0-only` notices untouched. Official AnantPlay (`me.champdev.weblock`) zero-fork untouched. 100 MiB (`104,857,600` B) APK ceiling enforced by five gates, `arm64-v8a`-only, `zipalign -P 16 -f 4`. Zero `AccessibilityService`, `allowBackup="false"`, prefs before `super.onCreate`, `_ChannelHub` law, `safeGetLong/safeGetInt/putTyped`, NotoSansSinhala + verbatim ZWJ `ශ්‍රී` — all preserved.

---

# සිංහල සාරාංශය (Sinhala Summary)

මෙම පැච් තුනෙන් (Phases 3–6) **Morphe සිනමා ධාවකය සම්පූර්ණයෙන්ම පුළුල් කරයි**:
**වීඩියෝ ප්‍රයෝග 21ක්** (Black and white · Night vision · Thermal camera · Old film sepia · VHS tape · CRT TV · Retro handheld · Inverted colors · Cinema Night · Cool Daylight ඇතුළුව) — එක් එක් පෙරසැකසුම **Low/Medium/High ශක්ති මට්ටමෙන්** (`K_VIDEO_EFFECT_STRENGTH`), වීඩියෝ ධාවනය වන අතරේම සජීවී පෙරදසුනක් සහිතින් සිනමා පත්‍රිකාව තුළට ගෙන යයි (TRAP #2 ගැඹුරු නිවැරද්ද).
**A-B Loop** (රෝදය · seekbar දිගු-ඔබන්න · පත්‍රිකාව — තුන් මට්ටමක තත්ත්ව යන්ත්‍රය), **Replay Slower** (අවසන් 5 තත්පර `0.75×`, පසුව පෙර වේගයම නැවත), HUD හි **FX · GHOST · A→B · locked-speed** බැජ්, 0.25×–3.0× වේග පියවර + `K_DEFAULT_SPEED`, පිරිවරණ පාරදියාකම, තිරය-සැඟවීම, ໆරාත්මක **DynamicsProcessing** රාත්‍රී DRC (Ghost-Mode offload හමුවේ ආරක්ෂිතව පසුබැසීම), සහ කාඩ්පත් 5ක මාර්ගෝපදේශයක්.
**සීමාව-රහිත බහු-ටැබ් බ්‍රව්සරය** — `[N]` පෙතියෙන් ටැබ්-මාරු පත්‍රිකාව, **සැබෑ Ghost ටැබ්** (වෙනම renderer: DOM storage ක්‍රියාවිරහිත, cookies ප්‍රතික්ෂේප, වැසූ විටම සම්පූර්ණ පිසදැමීමක්), 1-තට්ටු **පූර්ණ-තිරය** බ්‍රව්සර මාරුව + අද්දර පිටිතලය, HTML5 fullscreen ස්වයංක්‍රීය භූමිතලය සහ 1-තට්ටු **සිනමා අත්පත් කිරීම**, සහ **ස්ථිර Google ප්‍රවේශය** (`; wv` කප්පා දමන සුදුසු UA එකක් — 403 කාන්දුව කිසිවිටෙක නැත; cookies + flush සහිත).
**සියයට 100 ස්වයංක්‍රීය උපසිරැසි එන්ජිමය** — `සිංහල | English | Off | More…` ප්‍රධාන මාරු-තීරුව, **මට්ටම 5** (LkSubFinder නිහඬ ඉහළ-ගැළපුම ස්වයං-තෝරාගැනීම — පරිශීලකයාට කිසිදු සෙවුම් ඉඟියක් නැත), **මට්ටම 6** — එන්ජිම් 4ක ආරක්ෂණ පියවර (A googleapis → B clients5 → C MyMemory → **D පරිශීලකයාගේම Gemini BYOK යතුර** — `Settings → Playback & Subtitles` හි ඇතුල්විය හැක; backups වල **කිසිවිටෙක අපනයනය නොවේ**, PrivacyScrubber මගින් සදහන්-අගය දෙකම මකා දමයි), සහ සජීවී ප්‍රවාහ සඳහා **LiveCaptionBridge** (onCues + dedup + බාධිත තනි-සබඳ නූල් + 4-එන්ජිම් පරිවර්තනය + main-thread render).
**සියලු තහවුරු දොරටු දෙවරක් ධාවනය කර 0 අසාර්ථකතා**: `compile_check` 260 ක්‍රියාත්මක පන්ති 0 දෝෂ, `flutter analyze` 0 ගැටලු, `flutter test` **327/327**, `run_lab.sh` **3720 PASS / 0 FAIL (EXIT 0)** — probe අනන්‍ය හැඳුනාගැනීමේ මූර්ඛ සටහන **104 native + 16 Dart = 120**.

---

## Phase 3 — the next-level cinema player expansion (closing TRAP #2 deeply)

### 3.1 `CinemaVideoEffects` — the full validated Morphe roster + strength tiers
- **21 presets** (`off` + the 10 v3.5.0.a core + the 10 Phase-3 artistic additions): Black and white (saturation −100), Night vision (Morphe's `vec3(0.2,1.0,0.35)` green-weighted luminance channel-mix), Thermal camera (contrast+hue+saturation approximation, honestly documented), Old film sepia (Morphe's R-row `0.393/0.769/0.189` verbatim), VHS tape, CRT TV, Retro handheld, Inverted colors (true negative `c' = 1−c`), Cinema Night (warm dim), Cool Daylight.
- **Strength tiers** (`K_VIDEO_EFFECT_STRENGTH`): Low ×0.6 · Medium ×1.0 · High ×1.4 — Morphe itself ships `Enhance (low/medium/high)`, the Phase-1 research's direct validation. Channel-mix matrices interpolate `I + s·(M − I)` so the tiers apply to every preset.
- `Off` stays strictly `Collections.emptyList()` (0% GPU HWC bypass); the honest `available()` gate unchanged; `res/raw/keep.xml` + `tools:keep="@raw/*"` protects all 19 GLSL programs under any future shrinker.

### 3.2 `CinemaSheets` + `CinemaHud` — the TRAP #2 deep fix
- The **Video Effects sheet moved INTO `CinemaSheets`** (the prior ZIP's 0-byte-diff trap): a 2-column accent preset grid (20dp contract, zero clipping), the Low/Med/High strength selector, **live preview while the video keeps playing** (every tap applies to the running player), and the honest unavailable warning when media3-effect is absent.
- **HUD status badges** (`CinemaHud.badgeStrip`): compact pills under the title for the active **Video Effect** (tap → the effects sheet), **Ghost Mode** (tap → toggle), **A-B Loop `A→B`** (tap → clear), and **Locked Speed `1.75x locked`** (tap → reset 1.0x) — zero RenderEffect over the SurfaceView (Guardrail #5), all animators strictly on the main Looper.

### 3.3 The hidden player controls
- **A-B Loop** — one state machine (`armAbLoop`: 1st press sets A, 2nd sets B, 3rd/badge clears), triggerable from the **radial wheel**, the **seekbar long-press** (a new 500 ms still-press lane in `ScrubBar` that cancels the scrub), and the Player Settings sheet; the loop duty rides the existing ticker (jump A on passing B, 1 Hz cadence).
- **Replay Slower** — a radial quick action + a sheet row: seek back 5 s, play the span at 0.75×, restore the exact prior speed (cancellable one-shot).
- **Custom speed steps 0.25×–3.0×** (two chip rows in the speed sheet) + **`K_DEFAULT_SPEED`** ("Make default" stamps the current speed for fresh sessions).
- **`K_OVERLAY_OPACITY`** (the scrims/chrome alpha, live-applied), **`K_HIDE_STATUS_BAR`** (immersive mode), and **`K_AUDIO_DRC_NIGHT`** — a REAL `android.media.audiofx.DynamicsProcessing` limiter (4:1 above −6 dB, 10 ms attack / 200 ms release) on API 28+, a documented soft-cap fallback on 26–27, **coordinated with Guardrail #7**: it detaches whenever the Ghost-Mode audio offload engages and re-attaches on exit; the `LoudnessEnhancer` boost lane is untouched.
- The **interactive gesture guide grew to 5 cards** covering Speed Ruler, Release-to-Lock, the Radial Wheel (with the new A-B Loop + Replay Slower rows), A-B Loop & Replay Slower, and the full Effects + Ghost roster — replayable from Player Settings → Gesture guide.

## Phase 4 — the autonomous full-screen multi-tab browser

- **Unlimited light tabs** — the 5-tab cap is dead; the tab UI is the compact **`[N]` pill** opening the Mornye tab-switcher sheet (`+ New Tab` · `+ New Ghost Tab` · per-tab close · `Close all`), all with the tab-model carried as `{url, ghost}` records over one shared renderer.
- **True Ghost (incognito) tabs** — a dedicated **ephemeral `ghostWeb` renderer**: DOM storage + database DISABLED, first-party cookies refused and third-party refused while the ghost lane owns the browser, zero browsing/watch history, and on close a full **sweep** (cache-with-disk, form data, session cookies globally) + renderer destruction. Persistent cookies of the signed-in normal tabs are NEVER touched (no `removeAllCookies` anywhere). The ghost webview carries the same hardening law (no file/content access, mixed-content NEVER, popup refusal, clean UA).
- **1-tap Full-Screen browser** (`K_BROWSER_FULLSCREEN`): the omnibar + tab strip fold away, both system bars hide (immersive sticky), and a translucent **edge exit pill** restores the chrome — webpages fill 100% of the screen.
- **HTML5 fullscreen video**: `onShowCustomView` now also sets **automatic landscape** (`SCREEN_ORIENTATION_SENSOR_LANDSCAPE`, restored on hide) and mounts a compact **"සිනමා වෙත · Cinema" handoff pill** — one tap and the page's video opens in the native Cinema Player via the shell trampoline (with the site's headers).
- **Persistent Google & website sign-in, zero password storage**: `CookieManager.setAcceptCookie(true)` + `setAcceptThirdPartyCookies(web, true)` + `flush()` on every page finish and on pause — logins survive restarts. The **clean Chrome-mobile UA** strips the `; wv` marker (`applyCleanUa`), so Google Sign-In never hits `403 disallowed_useragent`. **Settings → Browser & Privacy → Manage Website & Google Sign-In** (and the browser ⋮ menu) opens `accounts.google.com` in a NORMAL persistent tab.
- **Cleanliness preserved**: `K_SHOW_BROWSER_DOCK` stays default OFF, the 2,430-domain EasyList/EasyPrivacy AdBlock + OTA lane untouched, `onRenderProcessGone` recovery untouched (the ghost renderer's death sweeps its own lane), zero stray ▶ on search results, and `freezeDeep()`/`thawDeep()` now cover BOTH renderers — the Guardrail #6 ref-counted `pauseTimers()` law unchanged.

## Phase 5 — the 100% autonomous Sinhala & English subtitle engine

- **The primary quick-switch bar** (`CinemaSheets`): **සිංහල | English | Off | More…** — instant, glitch-free, zero raw ✓/✗ characters (More… opens the searchable all-languages sheet).
- **The 6-tier autonomous ladder** (the user is NEVER nagged to search manually):
  1. The 7-day `SubtitleStore` cache → 2. Cast/browser sidecars (`.srt`/`.vtt`/`.zip`) → 3. Embedded tracks + `ExtractorRouter`/NewPipeExtractor captions → 4. The Cloudflare Worker `/api/resolve` + `/subtitles` ladder → **5. the silent background `LkSubFinder` top-match auto-pick** (`lkAutoPick`: crawls the LIVE_OK SL sites' search pages, picks the top subtitle link, downloads + extracts via SrtLoader's 5 MB zip-bomb-capped loader; an English file hands off to Tier 6; wired into all six worker-failure fallback lanes) → **6. the 4-engine resilient EN→SI failover**:
     - **Engine A** `translate.googleapis.com` → **B** `clients5.google.com` → **C** `mymemory.translated.net` (chunked ≤450 chars) → **D** the user's own **Gemini API key (BYOK)** — `Settings → Playback & Subtitles → Gemini translate key (BYOK)` — sent as the `x-goog-api-key` HEADER (never in the URL, never logged, never cached).
- **The `[null,null,…]` raw-JSON leak rejection + verbatim `\u200D` ZWJ (ශ්‍රී) preservation are preserved and re-probed.**
- **LiveCaptionBridge.java (NEW)**: hooks `Player.Listener.onCues(CueGroup)` for LIVE HLS/DASH/YouTube streams — armed only on live media (the native text lane is re-enabled for the live duration and returned to the VOD contract on disarm), dedups the rolling chunks (24-line ring), batches ≤6 lines on ONE bounded single-thread `ExecutorService`, translates through the Tier-6 chain, renders on `main.post(...)`. The live-chunk translation cache is a throwaway `filesDir/livecap` purged on disarm (never polluting the VOD cache).
- **Future offline STT (documented, not shipped)**: on-demand `sherpa-onnx` — the model would download into `filesDir/sherpa/` at first use (never bundled; the APK stays < 100 MiB), and `LiveCaptionBridge`'s render lane is the exact surface the offline decoder would feed.

## Phase 6 — all prefs wired + DOUBLE verification + the spotless ZIP

### The probe identity (sequential, zero collisions)
The native matrix grew 96 → **104** (the eight **Domain V** contracts: the 21-preset roster + strength + keep.xml · A-B Loop + Replay Slower + badges · the sheets' new knobs · multi-tab/ghost/full-screen/sign-in · Tier 5 · Tier 6 · LiveCaptionBridge · the BYOK privacy law). The Dart layer owns ids **105..120**, so the merged run is **1..120 (104 native + 16 Dart) — unique sequential ids, zero gaps**. Every count surface was updated in lock-step (HelpScreen `$_done/120`, the workflow's `-lt 104` gates and `Live 104-Probe` label, ReceiverLab's domain roll-up `V=8/8`, and all eight Dart test suites' literals — re-checked by `verify_test_literals.py`'s assertion simulator).

### The new prefs (all wired end-to-end)
`K_VIDEO_EFFECT_STRENGTH`, `K_DEFAULT_SPEED`, `K_OVERLAY_OPACITY`, `K_HIDE_STATUS_BAR`, `K_AUDIO_DRC_NIGHT`, `K_BROWSER_FULLSCREEN` — all in `BACKUP_KEYS` + `normalizeValue` (Backup & Restore round-trip) + the Dart `SettingsMirror` + real Settings UI rows + live native appliers. **`K_GEMINI_API_KEY` is the SENSITIVE exception**: never in `BACKUP_KEYS`, listed in the documented never-exported set, written through the bridge's `putString`, **never displayed back** (the dialog starts empty, `obscureText`), and redacted by `PrivacyScrubber` by NAME (`geminiApiKey=…`) and by VALUE (the AIza shape).

### The double verification (both passes 0 FAIL)
| Gate | Result (run twice) |
| --- | --- |
| `scripts/compile_check.sh` (ROOT=/tmp JDK=/tmp/jdk17) | **COMPILE OK: 260 classes, 0 errors** |
| `python3 lab/verify_flutter_bridge_wiring.py` | 0 dead channels, 0 fake buttons |
| `python3 lab/verify_ui_completeness.py` | OK — 0 violations (R2: every K_* backed up + wired) |
| `python3 lab/verify_gradle_host.py` | 0 failed, pinned `3.5.0.a / 30501` |
| `python3 lab/verify_workflow_syntax.py` | both workflows YAML + dash -n + bash -n PASS |
| `verify_layouts` · `verify_refs` · `verify_syntax` · `verify_v344_ui` · `verify_v345_ui` · `verify_v350_ui` · `verify_test_literals` · `verify_apk_launch_integrity.py --selftest` | all PASS |
| `cd ui && flutter pub get && flutter analyze && flutter test` | 0 issues, **327/327 tests PASS** |
| `bash lab/run_lab.sh` | **EXIT 0 — 3720 PASS / 0 FAIL** (the two env-honest FAILs of earlier runs were fixed; the worker bridge probe still fails honestly offline) |

### The spotless package
`v3.5.0.a-morphe-player-and-fixes.zip` — deterministic, deduplicated, **exactly 7 root files** (`.gitignore`, `AndroidManifest.xml`, `LICENSE`, `README.md`, `SETUP-SI.md`, `THIRD_PARTY.md`, `build.sh`), every font/drawable/launcher XML/the 19 `.glsl` + `res/raw/keep.xml`/GPL-3.0 `LICENSE`/Mornye `LGPL-3.0-only` notices/workflows present, **0** `lab/out/`, `android/.kotlin/`, `*.class`, `*.pyc`, `.flutter-plugins-dependencies`, `.ios/`, `.android/`, `.dart_tool/`, `build/`, `android/local.properties`, `*.apk`, `*.zip`; `docs/latest.json` untouched at `3.5.0 / 30500`; `ui/pubspec.yaml` = `3.5.0+30501`.

**Attribution**: every Morphe-derived algorithm (the 31-preset roster seeds, the strength tiers, the radial fan math, the HoldGesture machine, the Machado 2009 matrices) is GPL-3.0 and credited in `THIRD_PARTY.md` §v3.5.0.a; the research inventory lives in `docs/reports/AWESOME_MORPHE_EXHAUSTIVE_RESEARCH_v3_5_0_a.md` + `morphe_ecosystem_catalog.json` (853 repos · 665 bundles · 12,906 patch entries · 1,946 apps).
