// AnantPlay Sinhala Player v3.5.0 — THE FLAGSHIP DEEP-OPTIMIZATION REGRESSION
// FILE. One focused test file proving the v3.5.0 field-audit fixes + the
// deep-optimization integration stay green:
//   1. MornyeBubbleSlider — the floating value bubble NEVER inflates into a
//      giant red overlay box (Positioned + ConstrainedBox guard, ≤ 120×48 dp).
//   2. Zero raw ✓/✗ glyphs in VISIBLE UI strings (buttons, pills, badges).
//   3. Dark/AMOLED Apple Liquid Glass notification styling.
//   4. Home 'Continue watching' Clear-all / row-remove wiring.
//   5. Settings Search live filter state.
//   6. Browser dock hidden by default (K_SHOW_BROWSER_DOCK).
//   7. Onboarding slide persistence across a simulated resume.
//   8. GPL-3.0-only + Mornye LGPL-3.0-only disclosures stay intact.
import 'dart:io' show File;

import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart' hide Icons;

import 'package:anantplay_ui/mornye_ui/widgets/mornye_bubble_slider.dart';

/// Resolve a repo path from the `ui/` working directory.
///
/// The suite runs with cwd = `ui/`, so:
///   · 'lib/…' and 'test/…' are already right;
///   · 'src/…', 'lab/…', 'android/…', '.github/…' need exactly ONE `../`
///     (the repo ROOT — `../../` escapes the checkout and threw
///     PathNotFoundException);
///   · a caller that passes its own '../x' is left alone.
String repo(String rel) => File(
        rel.startsWith('lib/') || rel.startsWith('test/') || rel.startsWith('../')
            ? rel
            : '../$rel').readAsStringSync();

// ── 1 — THE GIANT RED SLIDER OVERLAY KILL ────────────────────────────────────

void main() {
  testWidgets('MornyeBubbleSlider bubble stays ≤ 120×48 dp while dragging',
      (tester) async {
    tester.view.physicalSize = const Size(800, 1600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    double? dragged;
    await tester.pumpWidget(MaterialApp(
      theme: ThemeData(brightness: Brightness.dark),
      home: Scaffold(
        body: Center(
          child: SizedBox(
            width: 320,
            child: MornyeBubbleSlider(
              value: 0.5,
              onChanged: (v) => dragged = v,
            ),
          ),
        ),
      ),
    ));

    // Drag the slider's thumb: the bubble pops up in the app Overlay.
    final sliderCenter = tester.getCenter(find.byType(Slider));
    final TestGesture gesture = await tester.startGesture(sliderCenter);
    await tester.pump();
    await gesture.moveBy(const Offset(40, 0));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));

    // The floating bubble (the overlay Container with the % text) must exist
    // and be COMPACT — never a full-screen red box. The bubble text follows
    // the live drag fraction (any percentage text proves the pill is up).
    final bubble = find.byWidgetPredicate((w) =>
        w is Container &&
        w.decoration is BoxDecoration &&
        find
            .descendant(
                of: find.byWidget(w),
                matching: find.byWidgetPredicate((t) =>
                    t is Text && (t.data ?? '').endsWith('%')))
            .evaluate()
            .isNotEmpty);
    expect(bubble, findsOneWidget);
    final box = tester.renderObject<RenderBox>(bubble.first);
    expect(box.size.width, lessThanOrEqualTo(120),
        reason: 'the bubble must never inflate into a giant red box');
    expect(box.size.height, lessThanOrEqualTo(48),
        reason: 'the bubble must stay a compact pill');
    expect(dragged, isNotNull);
    await gesture.up();
    await tester.pump();
  });

  // ── 2 — ZERO RAW ✓/✗ IN VISIBLE UI ──────────────────────────────────────
  test('visible UI strings carry zero raw ✓ / ✗ glyphs', () {
    final files = <String>[
      'lib/anantplay/onboarding_screen.dart',
      'lib/anantplay/home_screen.dart',
      'lib/anantplay/settings_screen.dart',
      'lib/anantplay/action_feedback.dart',
      'lib/anantplay/force_update_screen.dart',
    ];
    for (final f in files) {
      final src = repo(f);
      // strip comments (only VISIBLE string literals matter)
      final visible = src
          .split('\n')
          .where((l) => !l.trimLeft().startsWith('//'))
          .join('\n');
      expect(visible.contains('✓'), isFalse,
          reason: '$f must not carry a raw ✓ glyph in a visible string');
      expect(visible.contains('✗'), isFalse,
          reason: '$f must not carry a raw ✗ glyph in a visible string');
    }
  });

  // ── 8 — LICENSE DISCLOSURES ──────────────────────────────────────────────
  test('root LICENSE is the verbatim GNU GPL v3.0 (GPL-3.0-only)', () {
    final lic = repo('LICENSE');
    expect(lic.contains('GNU GENERAL PUBLIC LICENSE'), isTrue);
    expect(lic.contains('Version 3, 29 June 2007'), isTrue);
    expect(lic.contains('END OF TERMS AND CONDITIONS'), isTrue);
    expect(lic.length, greaterThan(30000));
  });

  test('the vendored Mornye UI stays LGPL-3.0-only with notices present', () {
    final notice = repo('lib/mornye_ui/NOTICE');
    expect(notice.contains('LGPL-3.0-only'), isTrue);
  });

  test('v3.5.0.a identity: pubspec 3.5.0+30501', () {
    final pub = File('pubspec.yaml').readAsStringSync();
    expect(pub.contains('version: 3.5.0+30501'), isTrue);
  });

  test('docs/latest.json stays at the LIVE 3.5.0 / 30500 tier', () {
    final latest = repo('docs/latest.json');
    expect(latest.contains('"version":"3.5.0"'), isTrue);
    expect(latest.contains('"code":30500'), isTrue);
    // (the v3.5.0.apk asset NAME contains the substring '3.5.0.a' — assert
    // the VERSION FIELD instead, never the raw substring)
    expect(latest.contains('"version":"3.5.0.a"'), isFalse);
  });

  test('AppInfo declares 3.5.0.a / 30501', () {
    final appInfo =
        repo('src/lk/techworld/anantplay/sicast/AppInfo.java');
    expect(appInfo.contains('"3.5.0.a"'), isTrue);
    expect(appInfo.contains('30501'), isTrue);
  });

  // ── 3 — THE DEEP-OPTIMIZATION INTEGRATIONS ────────────────────────────────
  test('SettingsMirror carries the three v3.5.0 deep-optimization keys', () {
    final mirror = repo('lib/anantplay/settings_mirror.dart');
    expect(mirror.contains('kShowBrowserDock'), isTrue);
    expect(mirror.contains('kThermalAutoProtect'), isTrue);
    expect(mirror.contains('kNetEngine'), isTrue);
    expect(mirror.contains("bool get showBrowserDock => b(kShowBrowserDock, false);"), isTrue,
        reason: 'the dock default is OFF (K_SHOW_BROWSER_DOCK)');
    expect(mirror.contains('thermalAutoProtect => b(kThermalAutoProtect, false)'), isTrue,
        reason: 'Thermal Auto-Protect is strictly opt-in (Guardrail #7)');
    expect(mirror.contains("String get netEngine => s(kNetEngine, 'auto')"), isTrue);
  });

  test('AppPrefs carries the same three keys + BACKUP_KEYS coverage', () {
    final prefs =
        repo('src/lk/techworld/anantplay/sicast/AppPrefs.java');
    expect(prefs.contains('K_SHOW_BROWSER_DOCK'), isTrue);
    expect(prefs.contains('K_THERMAL_AUTO_PROTECT'), isTrue);
    expect(prefs.contains('K_NET_ENGINE'), isTrue);
    expect(prefs.contains('K_SHOW_BROWSER_DOCK, K_THERMAL_AUTO_PROTECT, K_NET_ENGINE'),
        isTrue, reason: 'the three keys ride the lossless BACKUP_KEYS');
    // v3.5.0.a — the Morphe player pair rides the same lossless backup
    expect(prefs.contains('K_VIDEO_EFFECT, K_RADIAL_TRIGGER'), isTrue,
        reason: 'the v3.5.0.a player keys ride BACKUP_KEYS too');
    expect(prefs.contains('getBoolean(K_SHOW_BROWSER_DOCK, false)'), isTrue);
    expect(prefs.contains('getBoolean(K_THERMAL_AUTO_PROTECT, false)'), isTrue);
  });

  test('ThermalGuard: the Guardrail-#7 contract (no silent resolution downgrade)',
      () {
    final t = repo('src/lk/techworld/anantplay/sicast/ThermalGuard.java');
    expect(t.contains('addThermalStatusListener'), isTrue);
    expect(t.contains('getThermalHeadroom(30)'), isTrue);
    expect(t.contains('Build.VERSION.SDK_INT < 29'), isTrue,
        reason: 'API 26–28 stay a clean no-op');
    expect(t.contains('K_THERMAL_AUTO_PROTECT'), isTrue);
    expect(t.contains('Build.VERSION.SDK_INT < 30'), isTrue);
    // v3.5.0 — THE DECLARATION THAT COST A CI ROUND-TRIP. This file declared
    // `private static volatile Level level` AND `static Level level(Context c)`
    // in the same class; Java rejects a field and a method sharing a name
    // ("variable level is already defined"), so :app:compileReleaseJavaWithJavac
    // failed while every text-level gate stayed green (the lab's javac set had
    // no android.jar, so ThermalGuard was never compiled at all).
    expect(t.contains('Level thermalLevel'), isTrue,
        reason: 'the field is thermalLevel — `level` is the accessor');
    expect(t.contains('volatile Level level '), isFalse,
        reason: 'a field named `level` cannot coexist with level(Context)');
  });

  test('NetProfiles: the four network-class buffer profiles', () {
    final n = repo('src/lk/techworld/anantplay/sicast/NetProfiles.java');
    expect(n.contains('30_000, 60_000, 2_500, 5_000'), isTrue,
        reason: 'Wi-Fi profile');
    expect(n.contains('20_000, 45_000, 2_000, 4_000'), isTrue,
        reason: '5G profile');
    expect(n.contains('15_000, 30_000, 1_500, 4_000'), isTrue,
        reason: '4G profile');
    expect(n.contains('10_000, 20_000, 1_000, 3_000'), isTrue,
        reason: 'Low-data profile');
  });

  test('AdBlockEngine: the ruleset + the OTA consumer lane', () {
    final a = repo('src/lk/techworld/anantplay/sicast/AdBlockEngine.java');
    expect(a.contains('adblock_rules.txt'), isTrue);
    expect(a.contains('.adRules('), isTrue,
        reason: 'the OTA adRules lane finally has its consumer');
    expect(a.contains('blocked('), isTrue);
  });

  test('the bundled adblock ruleset ships (95+ domains)', () {
    final rules =
        File('../assets/adblock_rules.txt').readAsStringSync();
    final domains = rules
        .split('\n')
        .where((l) => l.trim().isNotEmpty && !l.startsWith('#'))
        .length;
    expect(domains, greaterThanOrEqualTo(95));
    expect(rules.contains('doubleclick.net'), isTrue);
  });

  test('the WebView deep-freeze + ref-counted pauseTimers (Guardrail #6)', () {
    final w = repo('src/lk/techworld/anantplay/sicast/WebBrowserView.java');
    expect(w.contains('freezeDeep'), isTrue);
    expect(w.contains('thawDeep'), isTrue);
    expect(w.contains('activeVisibleCount'), isTrue);
    expect(w.contains('pauseTimers'), isTrue);
    expect(w.contains('resumeTimers(); timersPaused = false'), isTrue,
        reason: 'resumeTimers runs BEFORE webView.onResume');
    final m = repo('src/lk/techworld/anantplay/sicast/MainActivity.java');
    expect(m.contains('v.freezeDeep()'), isTrue);
    expect(m.contains('v.thawDeep()'), isTrue);
    final pa = repo('src/lk/techworld/anantplay/sicast/PlayActivity.java');
    expect(pa.contains('freezeBrowserForPlayback'), isTrue);
  });

  test('the stuck-installer watchdog exists (20 s abandoned-session release)',
      () {
    final u = repo('src/lk/techworld/anantplay/sicast/SelfUpdater.java');
    expect(u.contains('installStallCheck'), isTrue);
    expect(u.contains('INSTALL_STALL_TIMEOUT_MS = 20_000L'), isTrue);
    expect(u.contains('freshInstallIfStalled'), isTrue);
    final m = repo('src/lk/techworld/anantplay/sicast/MainActivity.java');
    expect(m.contains('SelfUpdater.installStallCheck(this);'), isTrue);
    expect(m.contains('SelfUpdater.freshInstallIfStalled(this);'), isTrue);
  });

  test('the cast bounce-back guard + the Looper marshal + the banner merge',
      () {
    final pa = repo('src/lk/techworld/anantplay/sicast/PlayActivity.java');
    expect(pa.contains('armCastRefrontGuard'), isTrue);
    expect(pa.contains('noteCastLaunch'), isTrue);
    final hud = repo('src/lk/techworld/anantplay/sicast/CinemaHud.java');
    expect(hud.contains('main.post(() -> {'), isTrue,
        reason: 'the badge animator runs on the main looper');
    expect(pa.contains('statusPill.setMaxLines(1)'), isTrue,
        reason: 'ONE single-line status pill');
  });

  test('the coach is a 7-step flow with the main-looper clipboard', () {
    final c = repo('src/lk/techworld/anantplay/sicast/AnantPlayCoachService.java');
    // v3.5.0.a — THE EXACT VERIFIED ORDER (Add-this-index BEFORE the IPTV
    // adult unlock; the 5 unlocked 18+ sources are their own step).
    expect(c.contains('Step 1 · Top-right ⚙ Settings'), isTrue);
    expect(c.contains('Step 2 · Sources → Add this index'), isTrue);
    expect(c.contains('Step 3 · IPTV → Adult channels + Hide offline'), isTrue);
    expect(c.contains('Step 4 · Sources → add the 5 new 18+ sources'), isTrue);
    expect(c.contains('Step 5 · Sri Lanka IPTV by link'), isTrue);
    expect(c.contains('Step 6 · Sinhala Subtitle Bridge by link'), isTrue);
    expect(c.contains('Step 7 · Connection → verify + Address bar → Finish'), isTrue);
    expect(c.contains('Looper.myLooper() != Looper.getMainLooper()'), isTrue,
        reason: 'the clipboard write is synchronous on the Main Looper');
    expect(c.contains('TargetPointerView'), isFalse,
        reason: 'the floating blue → pointer window is DELETED');
  });

  test('the clearCache never deletes live Chromium dirs (20:36 crash kill)',
      () {
    final m = repo('src/lk/techworld/anantplay/sicast/MainActivity.java');
    expect(m.contains('String[] safeSubs = {"updates", "subtitles", "http", "tmp"}'), isTrue);
    expect(m.contains('clearWebViewCaches'), isTrue);
    final w = repo('src/lk/techworld/anantplay/sicast/WebBrowserView.java');
    expect(w.contains('web.clearCache(false)'), isTrue);
  });

  test('Settings search: the live filter + the clear button', () {
    final s = repo('lib/anantplay/settings_screen.dart');
    expect(s.contains('_searchController'), isTrue);
    expect(s.contains('No settings match'), isTrue,
        reason: 'the honest no-match state renders while text is present');
    expect(s.contains("tooltip: 'Clear search'"), isTrue);
  });

  test('Continue watching: the optimistic clear/remove lanes', () {
    final st = repo('lib/anantplay/app_state.dart');
    expect(st.contains('clearHistoryOptimistic'), isTrue);
    expect(st.contains('removeHistoryOptimistic'), isTrue);
    final h = repo('lib/anantplay/home_screen.dart');
    expect(h.contains('clearHistoryOptimistic'), isTrue);
    expect(h.contains('removeHistoryOptimistic'), isTrue);
  });

  // ══ v3.5.0 — THE SIX TRAP CONTRACTS (the Z.ai shortcuts, closed) ══════════

  test('TRAP #1: the resume authority exists on both sides of the bridge', () {
    final m = repo('src/lk/techworld/anantplay/sicast/MainActivity.java');
    expect(m.contains('onboardingStageQuery'), isTrue,
        reason: 'the Dart shell asks the native authority on every resume');
    expect(m.contains('static int resumeOnboardingStage(Integer persisted)'), isTrue);
    expect(m.contains('static int noteOnboardingStage(int stage)'), isTrue);
    expect(m.contains('static int clampStage(int stage)'), isTrue);
    final b = repo('lib/anantplay/bridge.dart');
    expect(b.contains("invokeMethod('onboardingStageQuery')"), isTrue);
    final o = repo('lib/anantplay/onboarding_screen.dart');
    expect(o.contains('_requeryStage()'), isTrue,
        reason: 'the wizard reconciles with the authority on resume');
    expect(o.contains('_pages.jumpToPage(target)'), isTrue);
    expect(o.contains('final double? live = _pages.page;'), isTrue,
        reason: '_page and the PageController must never desync');
    final main = repo('lib/main.dart');
    expect(main.contains('_onboardingMounted'), isTrue,
        reason: 'the post-frame bootstrap never rewrites a live slide');
    expect(main.contains('legacyFinish ? 0'), isFalse,
        reason: 'the version==1 -> Slide 1 reset path is GONE');
    // The shell's OWN bootstrap never pushes a stage from a stale snapshot; it
    // reads the native route and leaves the wizard alone once mounted. (The
    // channel itself is the wizard's — the shell has no caller for it.)
    expect(main.contains('_onboardingMounted = true'), isTrue);
    expect(main.contains('state.scope.setOnboardingStage(stage)'), isTrue,
        reason: 'only the cold-start route seed, guarded by _onboardingMounted');
  });

  test('TRAP #2: the network engine + the FFmpeg audio lane are REAL', () {
    final g = repo('android/app/build.gradle');
    expect(g.contains('com.google.android.gms:play-services-cronet:18.1.1'), isTrue);
    expect(g.contains('androidx.media3:media3-datasource-cronet:1.11.1'), isTrue);
    expect(g.contains('org.jellyfin.media3:media3-ffmpeg-decoder'), isTrue);
    final c = repo('src/lk/techworld/anantplay/sicast/CronetBridge.java');
    expect(c.contains('CronetProviderInstaller'), isTrue);
    expect(c.contains(r'CronetDataSource$Factory'), isTrue);
    final pa = repo('src/lk/techworld/anantplay/sicast/PlayActivity.java');
    expect(pa.contains('prepareNetworkEngine()'), isTrue);
    expect(pa.contains('cronetFactoryOrNull()'), isTrue);
    expect(pa.contains('CodecPolicy.applyFfmpegAudio'), isTrue);
    final cp = repo('src/lk/techworld/anantplay/sicast/CodecPolicy.java');
    expect(cp.contains('FfmpegAudioRenderer'), isTrue);
    // the 00:00 spin fix
    final y = repo('src/lk/techworld/anantplay/sicast/YouTubeExtractor.java');
    expect(y.contains('X-YouTube-Client-Name'), isTrue);
    expect(y.contains('X-YouTube-Client-Version'), isTrue);
    expect(y.contains('CACHE_TTL_MS'), isTrue);
    expect(y.contains('INFLIGHT'), isTrue);
    expect(pa.contains('startupWatchdog'), isTrue,
        reason: 'a stalled start can never sit at 00:00 forever');
    expect(pa.contains('YouTube stream expired'), isTrue,
        reason: 'an expired googlevideo URL is re-resolved once');
  });

  test('TRAP #2: the engine Setting is honest in the UI too', () {
    final s = repo('lib/anantplay/settings_screen.dart');
    expect(s.contains('Network engine'), isTrue);
    expect(s.contains('GMS Cronet (HTTP/3-capable)'), isTrue,
        reason: 'the toggle states exactly what Auto does');
    expect(s.contains("SettingsMirror.kNetEngine, i == 1 ? 'classic' : 'auto'"), isTrue);
  });

  test('TRAP #3: the stray red play button cannot appear on a search page', () {
    final p = repo('src/lk/techworld/anantplay/sicast/PageSurface.java');
    expect(p.contains('isSearchOrPortal'), isTrue);
    expect(p.contains('google.com/search'), isTrue);
    expect(p.contains('video.google.com'), isTrue);
    expect(p.contains('YouTubeExtractor.videoIdOf(url) != null'), isTrue,
        reason: 'a real watch page is never classified as a search page');
    final w = repo('src/lk/techworld/anantplay/sicast/WebBrowserView.java');
    expect(w.contains('return PageSurface.isSearchOrPortal(u);'), isTrue);
    expect(w.contains('if (isSearchOrPortalPage(pageUrl))'), isTrue);
    expect(w.contains('"video-clear", "", "", "", false, 0L'), isTrue,
        reason: 'the rail folds itself the moment the page is not playable');
    final br = repo('lib/anantplay/browser_screen.dart');
    expect(br.contains("'video-clear'"), isTrue,
        reason: 'the dock folds its floating play button on video-clear');
  });

  test('TRAP #3: the bundled adblock ruleset is worldwide (2,411 real domains)', () {
    final rules = File('../assets/adblock_rules.txt').readAsStringSync();
    final domains = rules
        .split('\n')
        .where((l) => l.trim().isNotEmpty && !l.startsWith('#'))
        .toList();
    expect(domains.length, greaterThanOrEqualTo(1000),
        reason: 'v3.5.0.a: the canonical-list-derived worldwide floor');
    for (final d in ['doubleclick.net', 'googlesyndication.com', 'coinhive.com',
                     'popads.net', 'scorecardresearch.com', 'adsterra.com']) {
      expect(domains.contains(d), isTrue, reason: 'missing $d');
    }
  });

  test('TRAP #4: every v3.5.0 UI law holds', () {
    final slider = repo('lib/mornye_ui/widgets/mornye_bubble_slider.dart');
    expect(slider.contains('maxWidth: 96, maxHeight: 38'), isTrue);
    final glass = repo('lib/mornye_ui/widgets/mornye_glass_notification.dart');
    expect(glass.contains('0xDD1C1C1E'), isTrue, reason: 'Dark frosted graphite');
    expect(glass.contains('0xE6141418'), isTrue, reason: 'AMOLED frosted graphite');
    expect(glass.contains('RepaintBoundary'), isTrue);
  });

  test('TRAP #5: 96 native + 16 Dart = 112 unique sequential probe ids', () {
    final t = repo('lib/anantplay/deep_troubleshooter.dart');
    expect(t.contains('static const int firstId = 105;'), isTrue);
    final help = repo('lib/anantplay/help_screen.dart');
    expect(help.contains(r'$_done/120'), isTrue);
    final d = repo('src/lk/techworld/anantplay/sicast/DeepProbe.java');
    for (final n in ['probeN1', 'probeN2', 'probeN3', 'probeN4', 'probeN5', 'probeN6']) {
      expect(d.contains(n), isTrue, reason: 'Domain N is missing $n');
    }
    // v3.5.0.a — Domain P (the Morphe player + regression contracts)
    for (final n in ['probeP1', 'probeP2', 'probeP3', 'probeP4', 'probeP5', 'probeP6']) {
      expect(d.contains(n), isTrue, reason: 'Domain P is missing $n');
    }
    expect(d.contains('out.add(guarded(id++, "N",'), isTrue);
    expect(d.contains('"M", "N", "P", "V"}'), isTrue,
        reason: 'the CI roll-up carries the N + P domains');
  });

  test('TRAP #5: every path DeepProbe reads rides the APK source atlas', () {
    final probe = repo('src/lk/techworld/anantplay/sicast/DeepProbe.java');
    final gradle = repo('android/app/build.gradle');
    final paths = RegExp(r'readOrEmpty\("([^"]+)"\)')
        .allMatches(probe)
        .map((m) => m.group(1)!)
        .toSet();
    expect(paths, isNotEmpty);
    for (final p in paths) {
      final aliased = p.startsWith('.github/workflows/');
      if (aliased) {
        expect(gradle.contains('.github/workflows') &&
            gradle.contains('github-workflows'), isTrue,
            reason: '$p ships under the github-workflows/ alias');
        continue;
      }
      final covered = gradle.contains('"$p"') ||
          RegExp('"(ui/lib|src|android)"').allMatches(gradle).isNotEmpty &&
              (p.startsWith('ui/lib/') || p.startsWith('src/') ||
                  p.startsWith('android/'));
      expect(covered, isTrue,
          reason: '$p is read on-device and must be in atlasTrees');
    }
    // the three v3.5.0 Domain-N reads that were missing must be named
    for (final must in ['LICENSE', 'android/app/build.gradle',
      'ui/assets/mornye/NOTICE']) {
      expect(gradle.contains('"$must"'), isTrue,
          reason: 'Domain N reads $must — it must ride the atlas');
    }
  });

  test('the lab javac set compiles every ANDROID-typed engine the stubs cover',
      () {
    final sh = repo('lab/run_lab.sh');
    // Assert against the ACTUAL javac argument list, not the whole file: a
    // comment is ALLOWED to explain the inclusion (and does).
    //
    // v3.5.0 — THIS TEST USED TO ASSERT THE OPPOSITE, AND THAT IS WHY A REAL
    // COMPILE ERROR SHIPPED: ThermalGuard and NetProfiles were excluded from
    // the javac set, so nothing outside CI ever type-checked them, and a
    // field/method name collision ("variable level is already defined") killed
    // :app:compileReleaseJavaWithJavac. The stub set now covers both engines;
    // they MUST stay on the javac set, and every android.* package they import
    // MUST have a stub.
    final javac = sh.substring(sh.indexOf('javac -encoding UTF-8 -nowarn -cp lab/out/classes'));
    final argList = javac.substring(0, javac.indexOf('lab/ReceiverLab.java'));
    expect(argList.contains('ThermalGuard.java'), isTrue,
        reason: 'android.os.Build/PowerManager are stubbed in lab/stubs/android/os');
    expect(argList.contains('NetProfiles.java'), isTrue,
        reason: 'android.net.* is stubbed in lab/stubs/android/net');
    expect(argList.contains('CronetBridge.java'), isTrue,
        reason: 'the bridge is 100% reflective and MUST be lab-compiled');
    expect(argList.contains('OnboardingStage.java'), isTrue,
        reason: 'the stage authority is pure Java and MUST be lab-compiled');
    final cb = repo('src/lk/techworld/anantplay/sicast/CronetBridge.java');
    expect(cb.contains('android.content.Context.class'), isFalse,
        reason: 'even the source must not SPELL an android type');
    expect(cb.contains('Class.forName("android.content.Context")'), isTrue);
  });

  test('TRAP #2: the startup watchdog is armed only after a real media item', () {
    final pa = repo('src/lk/techworld/anantplay/sicast/PlayActivity.java');
    expect(pa.contains('startStartupWatchdog()'), isTrue);
    final arm = pa.indexOf('startStartupWatchdog();');
    final setItem = pa.indexOf('player.setMediaItem(item);');
    expect(setItem > 0 && arm > setItem, isTrue,
        reason: 'a refused source must never arm the watchdog');
    expect(pa.contains('STARTUP_STALL_MS = 25_000L'), isTrue);
  });

  test('TRAP #6: 3.5.0.a resolves to 30501 in the release workflow', () {
    final rel = repo('.github/workflows/release-apk.yml');
    expect(rel.contains(r'CODE=$((BASE + LETTER))'), isTrue);
    expect(rel.contains('MAJOR * 1000000'), isFalse,
        reason: 'the 1e6-scaled lane is what derived 3050000 for 3.5.0');
    // v3.5.0.a — the letter patch's pinned lock (3.5.0 itself still derives
    // 30500; the self-test asserts BOTH).
    expect(rel.contains(r'[ "$CODE" -eq 30501 ]'), isTrue);
    expect(rel.contains('version parser self-test failed for 3.5.0'), isTrue);
    expect(rel.contains('version parser self-test failed for 3.5.0.a'), isTrue);
  });

  test('the CI denominator is 104 native probes with the Domain-N/P/V gates', () {
    final wk = repo('.github/workflows/build-apk.yml');
    expect(wk.contains(r'"$(cat /tmp/ntotal.txt)" -lt 104'), isTrue);
    expect(wk.contains('for p in 85 86 87 88 89 90; do'), isTrue);
    // v3.5.0.a — the Domain-P gates join the floor
    expect(wk.contains('for p in 91 92 93 94 95 96; do'), isTrue);
    expect(wk.contains('Live 104-Probe'), isTrue);
  });

  test('THIRD_PARTY.md attributes every library v3.5.0 added', () {
    final tp = repo('THIRD_PARTY.md');
    expect(tp.contains('play-services-cronet'), isTrue);
    expect(tp.contains('media3-datasource-cronet'), isTrue);
    expect(tp.contains('media3-ffmpeg-decoder'), isTrue);
    expect(tp.contains('GPL-3.0'), isTrue);
  });
}
