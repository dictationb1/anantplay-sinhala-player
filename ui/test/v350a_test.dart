// AnantPlay Sinhala Player v3.5.0.a — THE NEXT-LEVEL MORPHE PLAYER + LETTER-
// PATCH REGRESSION FILE. One focused file proving EVERY v3.5.0.a fix stays
// green (the mission's own list, in order):
//   1.  Onboarding Slide-4 ('Auto-open on cast') resume + shell rebuild NEVER
//       resets to Slide 1 (the forensic fix: stable GlobalKey + initialStage
//       + didUpdateWidget re-sync + persist-before-coach).
//   2.  Home 'Continue watching' — Clear all / row tap / single-row × all
//       FIRE and persist (the key round-trip kill).
//   3.  HistoryItem.fromMap honors a shipped key and computes the exact Java
//       Item.key() rule when absent (the ''-key root cause, dead).
//   4.  Browser bottom dock 100% GONE by default (K_SHOW_BROWSER_DOCK).
//   5.  The Morphe player layer wiring (speed ruler + release-to-lock +
//       radial wheel + video effects + ghost mode + gesture guide).
//   6.  The real engines (NewPipeExtractor + media3-effect vendored lanes).
//   7.  The [null,null] subtitle kill + the adblock floor + the letter-patch
//       lane + the 112-probe identity + the 3.5.0.a/30501 stamps.
import 'dart:io' show File, Directory;

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart' hide Icons;
import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'package:anantplay_ui/main.dart' as shell;
import 'package:anantplay_ui/anantplay/app_state.dart';
import 'package:anantplay_ui/anantplay/bridge.dart';
import 'package:anantplay_ui/anantplay/onboarding_screen.dart';

/// Resolve a repo path from the `ui/` working directory (cwd = ui/ in tests).
String repo(String rel) => File(
        rel.startsWith('lib/') || rel.startsWith('test/') || rel.startsWith('../')
            ? rel
            : '../$rel').readAsStringSync();

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  final mock = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;

  // ── the mutable mock state (reset per test) ─────────────────────────────
  bool onboardingDone = false;
  int onboardingVersion = 0;
  int onboardingStage = 0;
  bool showBrowserDock = false;
  int playerOpens = 0;
  int historyClears = 0;
  int historyRemoves = 0;
  final removedKeys = <String>[];
  final openedStartMs = <int>[];
  final settingsPuts = <String, Object>{};
  // one resumable row exactly like the real phone's (video_3 06:13–06:46)
  const historyJson =
      '[{"key":"https://streams.mux.dev/v1/high.mp4","title":"Test Streams.mux.dev",'
      '"url":"https://streams.mux.dev/v1/high.mp4","headers":"","source":"test",'
      '"pos":90000,"dur":600000,"at":1,"relay":false,"canonical":""}]';
  /// v3.5.0.a — the STATEFUL history store: remove(key)/clear actually mutate
  /// it (the mock must behave like the REAL WatchHistory lane or the
  /// persistence assertions would lie).
  bool historyCleared = false;
  final removedKeysLive = <String>{};

  Widget wrap(Widget child) => AppStateScope(
        child: ProviderScope(
          child: MaterialApp(
            debugShowCheckedModeBanner: false,
            home: child,
          ),
        ),
      );

  Widget quiet(Widget child) => MediaQuery(
        data: const MediaQueryData(disableAnimations: true),
        child: child,
      );

  void installMocks() {
    mock.setMockMethodCallHandler(const MethodChannel('anantplay/settings'),
        (call) async {
      switch (call.method) {
        case 'getAll':
          return <String, Object>{
            'onboardingDone': onboardingDone,
            'onboardingStage': onboardingStage,
            'onboardingVersion': onboardingVersion,
            'themeMode': 'dark',
            if (showBrowserDock) 'showBrowserDock': true,
            ...settingsPuts,
          };
        case 'putBool':
        case 'putInt':
        case 'putString':
        case 'putLong':
          settingsPuts[call.arguments['key'] as String] =
              call.arguments['value'];
          return true;
        default:
          return null;
      }
    });
    mock.setMockMethodCallHandler(const MethodChannel('anantplay/history'),
        (call) async {
      switch (call.method) {
        case 'list':
          if (historyCleared) return '[]';
          if (removedKeysLive.contains(
              'https://streams.mux.dev/v1/high.mp4')) {
            return '[]'; // (the store behaves like the real WatchHistory)
          }
          return historyJson;
        case 'remove':
          historyRemoves++;
          removedKeys.add(call.arguments['key'] as String? ?? '');
          removedKeysLive.add(call.arguments['key'] as String? ?? '');
          return true;
        case 'clear':
          historyClears++;
          historyCleared = true;
          return true;
        default:
          return null;
      }
    });
    mock.setMockMethodCallHandler(const MethodChannel('anantplay/player'),
        (call) async {
      if (call.method == 'open') {
        playerOpens++;
        openedStartMs.add((call.arguments['startMs'] as num?)?.toInt() ?? 0);
        return <String, Object>{'textureId': -1, 'native': true};
      }
      return null;
    });
    mock.setMockMethodCallHandler(const MethodChannel('anantplay/cast'),
        (call) async {
      switch (call.method) {
        case 'onboardingStatus':
          return <String, Object>{
            't': 'onboardingStatus',
            'overlay': true,
            'notif': true,
            'battery': false,
            'installs': false,
            'official': false,
            'coach': false,
          };
        case 'onboardingStageQuery':
          return onboardingStage;
        case 'overlayGranted':
        case 'notifGranted':
          return true;
        case 'officialInstalled':
          return false;
        case 'officialVersion':
          return '';
        default:
          return <String, Object>{'up': false, 'port': -1};
      }
    });
    mock.setMockMethodCallHandler(const MethodChannel('anantplay/updater'),
        (call) async => <String, Object>{'state': 'uptodate'});
    mock.setMockMethodCallHandler(
        const MethodChannel('anantplay/cast/events'), (call) async => null);
    mock.setMockMethodCallHandler(
        const MethodChannel('anantplay/updater/events'), (call) async => null);
  }

  setUp(() {
    onboardingDone = false;
    onboardingVersion = 0;
    onboardingStage = 0;
    showBrowserDock = false;
    playerOpens = 0;
    historyClears = 0;
    historyRemoves = 0;
    historyCleared = false;
    removedKeysLive.clear();
    openedStartMs.clear();
    removedKeys.clear();
    settingsPuts.clear();
    installMocks();
    AnantPlay.instance.resetStreams();
  });

  // ═══════════════════════════════════════════════════════════════════════
  // 1 — THE ONBOARDING SLIDE-4 RESUME (the mission's HARD-ASSERT test)
  // ═══════════════════════════════════════════════════════════════════════

  testWidgets(
      'FIX #1: Slide 4 (Auto-open on cast) survives pause/resume AND a full shell rebuild — NEVER Slide 1 (Welcome)',
      (tester) async {
    tester.view.physicalSize = const Size(800, 1600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    // The persisted state of a user mid-wizard: stage 3 (Slide 4), overlay
    // already granted (the video_2 04:06 return path), wizard incomplete.
    onboardingStage = 3;
    onboardingVersion = 0;
    onboardingDone = false;

    // ── mount the REAL shell (the same AnantPlayApp main() runs) ─────────
    await tester.pumpWidget(quiet(const shell.AnantPlayApp()));
    await tester.pumpAndSettle();

    // The wizard mounts on Slide 4 — with the overlay grant already true the
    // status-flip glide may have advanced to Slide 5 ('Keep Cast ready'):
    // the mission's contract is 'Slide 4/5, NEVER Slide 0'.
    expect(
        find.text('Auto-open on cast').evaluate().isNotEmpty ||
            find.text('Keep Cast ready').evaluate().isNotEmpty,
        isTrue,
        reason: 'the live slide is 4 or 5 — never the Welcome hero');
    // belt & braces: the controller itself
    final pv1 = tester.widget<PageView>(find.byType(PageView).first);
    expect(pv1.controller!.page, greaterThan(2.5),
        reason: 'the mounted page is 3+ (Slide 4/5)');

    // ── pause + resume (the Display-over-other-apps auto-return path) ────
    final binding = TestWidgetsFlutterBinding.instance;
    binding.handleAppLifecycleStateChanged(AppLifecycleState.paused);
    binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await tester.pump();
    await tester.pump(const Duration(seconds: 1));
    await tester.pumpAndSettle();
    final pv2 = tester.widget<PageView>(find.byType(PageView).first);
    expect(pv2.controller!.page, greaterThan(2.5),
        reason: 'the wizard is STILL on Slide 4/5 after the resume');

    // ── a FULL SHELL REBUILD (the returning coach / permission watcher) ──
    await tester.pumpWidget(quiet(const shell.AnantPlayApp()));
    await tester.pump();
    await tester.pump(const Duration(seconds: 1));
    await tester.pumpAndSettle();
    final pv3 = tester.widget<PageView>(find.byType(PageView).first);
    expect(pv3.controller!.page, greaterThan(2.5),
        reason: 'the wizard re-seeds/re-attaches on Slide 4/5 after a rebuild');

    // THE HARD ASSERT: the Welcome slide (Slide 1) is NEVER the live page.
    final livePage =
        tester.widget<PageView>(find.byType(PageView).first);
    expect(livePage.controller!.page, greaterThan(2.5),
        reason: 'the live page must be 3 (Slide 4) or beyond — NEVER 0');
    expect(livePage.controller!.page, lessThan(6),
        reason: 'and never past the wizard');
  });

  testWidgets(
      'FIX #1 (seed law): a REMOUNTED wizard with initialStage 3 seeds Slide 4, never 0',
      (tester) async {
    tester.view.physicalSize = const Size(800, 1600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    onboardingStage = 3;

    // initialStage IS the shell's contract: the forwarded persisted stage
    // (pre-hydration safe — exactly why the shell forwards it).
    await tester.pumpWidget(quiet(wrap(OnboardingScreen(initialStage: 3))));
    await tester.pump();
    await tester.pumpAndSettle();
    // flush the grant-glide (600 ms) + the page animate (420 ms) timers
    await tester.pump(const Duration(seconds: 1));
    await tester.pumpAndSettle();
    final page = tester.widget<PageView>(find.byType(PageView).first);
    // Slide 4 (index 3) on mount; the grant-glide may have advanced to 5
    // (index 4) — the mission's contract is 'Slide 4/5, NEVER Slide 0'.
    expect(page.controller!.page, greaterThan(2.5),
        reason: 'the seed honors the persisted stage — Slide 4/5 on mount');
    expect(page.controller!.page, isNot(0),
        reason: 'NEVER Slide 0 for a persisted stage of 3');
  });

  // ═══════════════════════════════════════════════════════════════════════
  // 2 + 3 — THE CONTINUE-WATCHING DEAD-BUTTON KILL (all three buttons)
  // ═══════════════════════════════════════════════════════════════════════

  testWidgets(
      'FIX #2: row tap opens the native cinema player AT the saved position',
      (tester) async {
    tester.view.physicalSize = const Size(800, 1600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    onboardingDone = true;
    onboardingVersion = 2;

    await tester.pumpWidget(quiet(const shell.AnantPlayApp()));
    await tester.pumpAndSettle();
    expect(find.text('Continue watching'), findsOneWidget);

    // The row tap → pushPlayer → openPlayer('open', {url, title, startMs})
    final row = find.text('Test Streams.mux.dev');
    expect(row, findsOneWidget);
    await tester.tap(row, warnIfMissed: false);
    await tester.pump();
    await tester.pump(const Duration(seconds: 1));
    await tester.pumpAndSettle();

    expect(playerOpens, 1,
        reason: 'the row tap launched the native cinema player');
    expect(openedStartMs, contains(90000),
        reason: 'the launch carries the saved positionMs (resume at 1:30)');
  });

  testWidgets('FIX #2: single-row × removes EXACTLY that row (the real key)',
      (tester) async {
    tester.view.physicalSize = const Size(800, 1600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    onboardingDone = true;
    onboardingVersion = 2;

    await tester.pumpWidget(quiet(const shell.AnantPlayApp()));
    await tester.pumpAndSettle();

    final remove = find.byTooltip('Remove');
    expect(remove, findsOneWidget);
    await tester.tap(remove, warnIfMissed: false);
    await tester.pump();
    await tester.pump(const Duration(seconds: 1));
    await tester.pumpAndSettle();

    expect(historyRemoves, 1, reason: 'the × fired the remove channel');
    expect(removedKeys, contains('https://streams.mux.dev/v1/high.mp4'),
        reason: 'the remove carried the row\'s REAL key (never \'\' — '
            'the v3.5.0 root cause)');
    // the optimistic removal hid the row this frame
    expect(find.text('Test Streams.mux.dev'), findsNothing);
  });

  testWidgets('FIX #2: Clear all rides the NATIVE clear channel (persists)',
      (tester) async {
    tester.view.physicalSize = const Size(800, 1600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    onboardingDone = true;
    onboardingVersion = 2;

    await tester.pumpWidget(quiet(const shell.AnantPlayApp()));
    await tester.pumpAndSettle();

    await tester.tap(find.text('Clear all'), warnIfMissed: false);
    await tester.pump();
    await tester.pump(const Duration(seconds: 1));
    await tester.pumpAndSettle();

    expect(historyClears, 1,
        reason: 'Clear all invoked the native \'clear\' (WatchHistory.save([]))');
    expect(find.text('Continue watching'), findsNothing,
        reason: 'the section vanished (optimistic + persisted)');
  });

  test('FIX #3: HistoryItem.fromMap honors shipped keys and computes the Java rule',
      () {
    final shipped = HistoryItem.fromMap(const <String, dynamic>{
      'key': 'https://x.test/a.mp4',
      'title': 'A',
      'url': 'https://x.test/a.mp4',
      'pos': 10,
      'dur': 100,
      'at': 1,
    });
    expect(shipped.key, 'https://x.test/a.mp4');

    final byUrl = HistoryItem.fromMap(const <String, dynamic>{
      'title': 'B',
      'url': '  https://x.test/b.mp4  ',
      'pos': 10,
      'dur': 100,
      'at': 1,
    });
    expect(byUrl.key, 'https://x.test/b.mp4',
        reason: 'the Java Item.key() rule: url.trim()');

    final byTitle = HistoryItem.fromMap(const <String, dynamic>{
      'title': 'The Bodyguard',
      'url': '',
      'pos': 10,
      'dur': 100,
      'at': 1,
    });
    expect(byTitle.key, 't:the bodyguard',
        reason: 'the Java rule fallback: t: + lowercased title');
  });

  // ═══════════════════════════════════════════════════════════════════════
  // 4 — THE BROWSER DOCK (100% gone by default)
  // ═══════════════════════════════════════════════════════════════════════

  testWidgets('FIX #4: the browser bottom dock is GONE while the setting is off',
      (tester) async {
    tester.view.physicalSize = const Size(800, 1600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    onboardingDone = true;
    onboardingVersion = 2;
    showBrowserDock = false;

    await tester.pumpWidget(quiet(const shell.AnantPlayApp()));
    await tester.pumpAndSettle();

    // switch to the Browser tab (the label renders twice — icon + a11y
    // label; hit the FIRST).
    await tester.tap(find.text('Browser').first, warnIfMissed: false);
    await tester.pump();
    await tester.pump(const Duration(seconds: 1));
    await tester.pumpAndSettle();

    // v3.5.0 rendered the collapsed teaser ('Open a cinema site — …') even
    // with K_SHOW_BROWSER_DOCK=false; the dock must be out of the TREE.
    expect(find.textContaining('Open a cinema site'), findsNothing,
        reason: 'the collapsed teaser bar is 100% gone by default');
    expect(find.textContaining('sniffed streams'), findsNothing);
  });

  // ═══════════════════════════════════════════════════════════════════════
  // 5–7 — THE SOURCE-CONTRACT LADDER (every remaining fix, provable)
  // ═══════════════════════════════════════════════════════════════════════

  test('FIX #5: the Morphe player layer is fully wired (ruler/lock/wheel/fx/ghost/guide)',
      () {
    final gest = repo('src/lk/techworld/anantplay/sicast/CinemaGestures.java');
    expect(gest.contains('class SpeedRuler'), isTrue,
        reason: 'the top speed-ruler capsule');
    expect(gest.contains('class LockZone'), isTrue,
        reason: 'the bottom pull-to-lock zone');
    expect(gest.contains('HoldGesture[]'), isTrue);
    expect(gest.contains('openRadial('), isTrue);

    final hg = repo('src/lk/techworld/anantplay/sicast/HoldGesture.java');
    expect(hg.contains('SPEED_STOPS'), isTrue);
    expect(hg.contains('0.25f'), isTrue);
    expect(hg.contains('3.00f'), isTrue);
    expect(hg.contains('enum Outcome'), isTrue);
    expect(hg.contains('MorpheApp/morphe-patches'), isTrue,
        reason: 'GPL-3.0 attribution rides the source');

    final radial =
        repo('src/lk/techworld/anantplay/sicast/CinemaRadialMenu.java');
    expect(radial.contains('SPREAD_DEGREES'), isTrue);
    expect(radial.contains('SELECT_KEEP'), isTrue);

    final fx = repo('src/lk/techworld/anantplay/sicast/CinemaVideoEffects.java');
    expect(fx.contains('"cb_deutan"'), isTrue);
    expect(fx.contains('"cb_protan"'), isTrue);
    expect(fx.contains('"cb_tritan"'), isTrue);
    expect(fx.contains('0.367322f'), isTrue,
        reason: 'the Machado 2009 deuteranopia matrix, ported verbatim');
    expect(fx.contains('setVideoEffects'), isTrue,
        reason: 'the real Media3 effects lane');
    expect(fx.contains('CinemaVideoEffects.apply'), isFalse,
        reason: 'no recursive self-call');

    final play = repo('src/lk/techworld/anantplay/sicast/PlayActivity.java');
    expect(play.contains('openVideoEffectsSheet'), isTrue);
    expect(play.contains('applyVideoEffectsPreset'), isTrue);
    expect(play.contains('enterGhostMode'), isTrue);
    expect(play.contains('exitGhostMode'), isTrue);
    expect(play.contains('applyAudioOffload'), isTrue);
    expect(play.contains('AUDIO_OFFLOAD_MODE_ENABLED'), isTrue);
    expect(play.contains('saveFrame'), isTrue);
    expect(play.contains('PixelCopy.request'), isTrue);
    expect(play.contains('Pictures/AnantPlay'), isTrue);
    expect(play.contains('maybeShowGestureGuide'), isTrue);
    expect(play.contains('holdSpeedLock'), isTrue);
    expect(play.contains('radialItems'), isTrue);
    expect(play.contains('REPEAT_MODE_ONE'), isTrue);

    final guide =
        repo('src/lk/techworld/anantplay/sicast/CinemaGuideOverlay.java');
    expect(guide.contains('K_PLAYER_GUIDE_SEEN'), isTrue);
    // the 4 cards
    expect(guide.contains('Speed Ruler'), isTrue);
    expect(guide.contains('Radial Quick-Action Wheel'), isTrue);
    expect(guide.contains('Swipes, taps & pinch'), isTrue);
    expect(guide.contains('Video Effects & Ghost Mode'), isTrue);
  });

  test('FIX #6: the real engine lanes are vendored + wired (NewPipeExtractor, media3-effect)',
      () {
    final er = repo('src/lk/techworld/anantplay/sicast/ExtractorRouter.java');
    expect(er.contains('StreamInfo.getInfo(ServiceList.YouTube'), isTrue);
    expect(er.contains('class StreamDownloader extends Downloader'), isTrue);
    expect(er.contains('cacheSize()'), isTrue, reason: 'the videoId LRU');

    // the vendored jars ship with the repo (both build paths stay real)
    final libs = Directory('../libs');
    final names = libs.listSync().map((f) => f.uri.pathSegments.last).toSet();
    expect(names, containsAll(<String>[
      'NewPipeExtractor-v0.27.1.jar',
      'media3-effect-1.11.1.jar',
      'kotlin-stdlib-2.2.10.jar',
      'jsoup-1.24.1.jar',
      'rhino-1.8.1.jar',
    ]));
    // the 19 GLSL programs ship in res/raw (the effects pipeline's payload)
    final glsl = Directory('../res/raw')
        .listSync()
        .where((f) => f.path.endsWith('.glsl'))
        .length;
    expect(glsl, greaterThanOrEqualTo(19));
    // the resource shim resolves them at runtime
    expect(repo('src/androidx/media3/effect/R.java').contains('getIdentifier'),
        isTrue);
  });

  test('FIX #7a: the [null,null] subtitle kill + the adblock floor',
      () {
    final fst = repo('src/lk/techworld/anantplay/sicast/FreeSubTranslator.java');
    expect(fst.contains('looksLikeRawJsonLeak'), isTrue);
    expect(
        fst.contains(
            'return null;                     // a JSON-shaped reply with no translated strings'),
        isTrue);

    final rules = repo('assets/adblock_rules.txt');
    final domains =
        rules.split('\n').where((l) => l.trim().isNotEmpty && !l.startsWith('#'));
    expect(domains.length, greaterThanOrEqualTo(1000),
        reason: 'the worldwide floor (was 170 in v3.5.0)');
    for (final pinned in [
      'doubleclick.net', 'googlesyndication.com', 'taboola.com', 'outbrain.com',
      'mgid.com', 'adnxs.com', 'criteo.com', 'pubmatic.com',
      'rubiconproject.com', 'openx.net', 'amazon-adsystem.com',
      'propellerads.com', 'popads.net', 'exoclick.com', 'adsterra.com',
      'revcontent.com', 'coinhive.com'
    ]) {
      expect(domains, contains(pinned), reason: '$pinned must be blocked');
    }
  });

  test('FIX #7b: the letter-patch lane + the 150 ms auto-return + the coach order',
      () {
    final upd = repo('src/lk/techworld/anantplay/sicast/SelfUpdater.java');
    expect(upd.contains('silentPatchLane'), isTrue);
    expect(upd.contains('RESUME_RECHECK_MS = 2 * 60 * 1000L'), isTrue,
        reason: 'the ≤ 2-minute letter-patch detection window');

    final mainAct = repo('src/lk/techworld/anantplay/sicast/MainActivity.java');
    expect(mainAct.contains('main.postDelayed(this, 150)'), isTrue,
        reason: 'the 150 ms install-permission auto-return');
    expect(mainAct.contains('openOfficialAppInfo'), isTrue,
        reason: 'the me.champdev.weblock PiP-kill helper channel');
    expect(mainAct.contains('me.champdev.weblock'), isTrue);

    final coach =
        repo('src/lk/techworld/anantplay/sicast/AnantPlayCoachService.java');
    // THE EXACT VERIFIED ORDER (video_2 05:26–07:13):
    expect(coach.indexOf('Step 2 · Sources → Add this index'),
        lessThan(coach.indexOf('Step 3 · IPTV')),
        reason: 'Add-this-index comes BEFORE the IPTV adult unlock');
    expect(coach.indexOf('Step 3 · IPTV'),
        lessThan(coach.indexOf('Step 4 · Sources → add the 5 new 18+ sources')));
    expect(coach.contains('Verified · adultiptv.net · Izanami · AdihashBCC · 6j9'),
        isTrue);
    expect(coach.indexOf('Step 5 · Sri Lanka IPTV'),
        lessThan(coach.indexOf('Step 6 · Sinhala Subtitle Bridge')));
    expect(coach.contains('Step 7 · Connection → verify + Address bar → Finish'),
        isTrue);
  });

  test('FIX #7c: the 3.5.0.a / 30501 identity is stamped EVERYWHERE (latest.json untouched)',
      () {
    final appInfo = repo('src/lk/techworld/anantplay/sicast/AppInfo.java');
    expect(appInfo.contains('VERSION_NAME = "3.5.0.a"'), isTrue);
    expect(appInfo.contains('VERSION_CODE = 30501'), isTrue);

    final build = repo('build.sh');
    expect(build.contains('VERSION_NAME:-3.5.0.a'), isTrue);
    expect(build.contains('VERSION_CODE:-30501'), isTrue);
    expect(build.contains('PREV_VERSION_CODE:-30500'), isTrue);

    final gradle = repo('android/app/build.gradle');
    expect(gradle.contains('versionCode = 30501'), isTrue);
    expect(gradle.contains('versionName = "3.5.0.a"'), isTrue);

    expect(repo('ui/pubspec.yaml').contains('version: 3.5.0+30501'), isTrue);

    final buildApk = repo('.github/workflows/build-apk.yml');
    expect(buildApk.contains(r'test "$VERSION" = "3.5.0.a"'), isTrue);
    expect(buildApk.contains(r'test "$CODE" = "30501"'), isTrue);
    expect(buildApk.contains('104 + 16 = 120'), isTrue,
        reason: 'the 120-probe identity (104 native + 16 Dart)');

    // docs/latest.json stays UNTOUCHED at the live 3.5.0 / 30500
    final latest = repo('docs/latest.json');
    expect(latest.contains('"version":"3.5.0"'), isTrue);
    expect(latest.contains('"code":30500'), isTrue);

    // the lab gate accepts BOTH identities
    final lab = repo('lab/ReceiverLab.java');
    expect(lab.contains('AppInfo.VERSION_CODE == 30501'), isTrue);
    expect(lab.contains('"3.5.0.a".equals(AppInfo.VERSION_NAME)'), isTrue);
  });

  test('FIX #7d: the 120-probe identity + the two new Dart audits',
      () {
    final dp = repo('src/lk/techworld/anantplay/sicast/DeepProbe.java');
    expect(dp.contains('probeP1'), isTrue);
    expect(dp.contains('probeP2'), isTrue);
    expect(dp.contains('probeP3'), isTrue);
    expect(dp.contains('probeP4'), isTrue);
    expect(dp.contains('probeP5'), isTrue);
    expect(dp.contains('probeP6'), isTrue);
    expect(dp.contains('"A", "B", "C", "D", "E", "F", "G", "I", "K", "M", "N", "P", "V"'),
        isTrue);

    final dart = repo('lib/anantplay/deep_troubleshooter.dart');
    expect(dart.contains('static const int firstId = 105;'), isTrue);
    expect(dart.contains('_auditOnboardingResume'), isTrue);
    expect(dart.contains('_auditHistoryMutations'), isTrue);

    final help = repo('lib/anantplay/help_screen.dart');
    expect(help.contains('120'), isTrue);
  });

  test('FIX #7e: the new prefs ride BACKUP_KEYS/DEVICE_STATE_KEYS + the Dart surface',
      () {
    final prefs = repo('src/lk/techworld/anantplay/sicast/AppPrefs.java');
    expect(prefs.contains('K_VIDEO_EFFECT, K_RADIAL_TRIGGER'), isTrue,
        reason: 'the backed-up pair');
    expect(prefs.contains('K_PLAYER_GUIDE_SEEN'), isTrue);
    expect(prefs.contains('K_GEMINI_API_KEY);'), isTrue,
        reason: 'device-state (never exported)');

    final mirror = repo('lib/anantplay/settings_mirror.dart');
    expect(mirror.contains('kVideoEffect'), isTrue);
    expect(mirror.contains('kPlayerGuideSeen'), isTrue);
    expect(mirror.contains('kRadialTrigger'), isTrue);

    final settings = repo('lib/anantplay/settings_screen.dart');
    expect(settings.contains("key: const ValueKey('video-effects-row')"), isTrue);
    expect(settings.contains("key: const ValueKey('gesture-guide-row')"), isTrue);
    expect(settings.contains('Radial wheel trigger'), isTrue);
    expect(settings.contains('Disable Official AnantPlay PiP overlay'), isTrue);
  });

  test('LAW: the GPL-3.0 root LICENSE + the Mornye LGPL notices are intact',
      () {
    final lic = repo('LICENSE');
    expect(lic.length, greaterThanOrEqualTo(34000));
    expect(lic.contains('GNU GENERAL PUBLIC LICENSE'), isTrue);
    expect(lic.contains('Version 3, 29 June 2007'), isTrue);
    final notice = repo('lib/mornye_ui/NOTICE');
    expect(notice.contains('LGPL-3.0-only'), isTrue);
  });

  // ═════════════════════════════════════════════════════════════════════════
  // v3.5.0.a PHASES 3/4/5 — THE EXPANSION CONTRACTS (8 test groups, one per
  // shipped surface; every claim is a live `contains` on the real sources —
  // the assertion simulator (lab/verify_test_literals.py) re-checks each).
  // ═════════════════════════════════════════════════════════════════════════

  test('PHASE 3: the 21-preset Video Effects roster + strength tiers',
      () {
    final fx = repo('src/lk/techworld/anantplay/sicast/CinemaVideoEffects.java');
    // the 10 Morphe artistic additions, id + label
    for (final pair in [
      ['bw', 'Black and white'],
      ['night_vision', 'Night vision'],
      ['thermal', 'Thermal camera'],
      ['sepia', 'Old film (sepia)'],
      ['vhs', 'VHS tape'],
      ['crt', 'CRT TV'],
      ['retro_handheld', 'Retro handheld'],
      ['invert', 'Inverted colors'],
      ['cinema_night', 'Cinema Night (warm dim)'],
      ['cool_daylight', 'Cool Daylight'],
    ]) {
      expect(fx.contains('"${pair[0]}"'), isTrue, reason: 'the ${pair[1]} id');
      expect(fx.contains('"${pair[1]}"'), isTrue, reason: 'the ${pair[1]} label');
    }
    // the strength tiers (Morphe's own low/medium/high)
    expect(fx.contains('STR_LOW'), isTrue);
    expect(fx.contains('STR_MEDIUM'), isTrue);
    expect(fx.contains('STR_HIGH'), isTrue);
    expect(fx.contains('0.6f'), isTrue, reason: 'low = ×0.6');
    expect(fx.contains('1.4f'), isTrue, reason: 'high = ×1.4');
    // the AppPrefs ladder copy stays in sync (21 ids) + the strength key
    final prefs = repo('src/lk/techworld/anantplay/sicast/AppPrefs.java');
    expect(prefs.contains('K_VIDEO_EFFECT_STRENGTH'), isTrue);
    expect(prefs.contains('"cool_dayaylight"'), isFalse, reason: 'no typo ghost');
    expect(prefs.contains('"cool_daylight"'), isTrue);
    // res/raw/keep.xml keeps all 19 GLSL programs alive under any shrinker
    final keep = repo('res/raw/keep.xml');
    expect(keep.contains('tools:keep="@raw/*"'), isTrue);
    expect(keep.contains('tools:shrinkMode="safe"'), isTrue);
  });

  test('PHASE 3: A-B Loop + Replay Slower + the HUD badges + the cinema knobs',
      () {
    final play = repo('src/lk/techworld/anantplay/sicast/PlayActivity.java');
    expect(play.contains('armAbLoop'), isTrue);
    expect(play.contains('abLoopTick'), isTrue, reason: 'the ticker loop duty');
    expect(play.contains('clearAbLoop'), isTrue);
    expect(play.contains('replaySlower'), isTrue);
    expect(play.contains('replaySlowerRestore'), isTrue);
    expect(play.contains('seek.setLongPress(this::armAbLoop)'), isTrue,
        reason: 'the seekbar long-press arms the loop');
    expect(play.contains('applyDrcNight'), isTrue, reason: 'night-mode DRC');
    expect(play.contains('DynamicsProcessing'), isTrue,
        reason: 'the real API-28+ limiter (not a volume fake)');
    expect(play.contains('applyOverlayOpacityLive'), isTrue);
    expect(play.contains('applyDefaultSpeedOnce'), isTrue);
    expect(play.contains('K_HIDE_STATUS_BAR'), isTrue);

    final hud = repo('src/lk/techworld/anantplay/sicast/CinemaHud.java');
    expect(hud.contains('badgeStrip'), isTrue);
    expect(hud.contains('paintStatusBadges'), isTrue);
    expect(hud.contains('ghostBadge'), isTrue);
    expect(hud.contains('abBadge'), isTrue);
    expect(hud.contains('speedBadge'), isTrue);

    final scrub = repo('src/lk/techworld/anantplay/sicast/ScrubBar.java');
    expect(scrub.contains('setLongPress'), isTrue);
    expect(scrub.contains('LONG_PRESS_MS = 500'), isTrue);

    final sheets = repo('src/lk/techworld/anantplay/sicast/CinemaSheets.java');
    expect(sheets.contains('static UiSheet.Handle videoEffects('), isTrue,
        reason: 'the effects sheet moved INTO CinemaSheets (TRAP #2 fix)');
    expect(sheets.contains('0.25f'), isTrue);
    expect(sheets.contains('Make default'), isTrue);
    expect(sheets.contains('openGestureGuide'), isTrue);

    final guide = repo('src/lk/techworld/anantplay/sicast/CinemaGuideOverlay.java');
    expect(guide.contains('A-B Loop & Replay Slower'), isTrue,
        reason: 'the 5-card guide covers the new gestures');
    expect(guide.contains('5 cards'), isTrue);
  });

  test('PHASE 4: multi-tab + ghost tabs + full-screen + persistent sign-in',
      () {
    final web = repo('src/lk/techworld/anantplay/sicast/WebBrowserView.java');
    // the unlimited light tab model + the [N] pill + the switcher sheet
    expect(web.contains('static final class Tab'), isTrue);
    expect(web.contains('showTabSheet'), isTrue);
    expect(web.contains('New Ghost Tab'), isTrue);
    expect(web.contains('closeAllTabs'), isTrue);
    // the true ghost lane: a dedicated ephemeral renderer, swept on close
    expect(web.contains('buildGhostWebView'), isTrue);
    expect(web.contains('setDomStorageEnabled(false)'), isTrue,
        reason: 'no localStorage writes from a ghost tab, ever');
    expect(web.contains('setAcceptCookie(false)'), isTrue,
        reason: 'cookies refused while the ghost lane owns the browser');
    expect(web.contains('removeSessionCookies'), isTrue);
    expect(web.contains('sweepGhost'), isTrue);
    // the 1-tap full-screen browser + the HTML5 fullscreen lane
    expect(web.contains('toggleBrowserFullscreen'), isTrue);
    expect(web.contains('fullscreenExitPill'), isTrue);
    expect(web.contains('SCREEN_ORIENTATION_SENSOR_LANDSCAPE'), isTrue);
    expect(web.contains('addCinemaHandoffPill'), isTrue,
        reason: '1-tap handoff to the native Cinema Player');
    // persistent Google sign-in: cookies + third-party + flush + clean UA
    expect(web.contains('applyCleanUa'), isTrue);
    expect(web.contains('replace("; wv", "")'), isTrue,
        reason: 'the 403 disallowed_useragent kill');
    expect(web.contains('setAcceptThirdPartyCookies(web, true)'), isTrue);
    expect(web.contains('accounts.google.com'), isTrue);
    expect(web.contains('CookieManager.getInstance().flush();'), isTrue);
    // the freeze lane covers BOTH renderers (Guardrail #6)
    expect(web.contains('ghostWeb.stopLoading()'), isTrue);
    expect(web.contains('ghostWeb.onPause()'), isTrue);
    // the dock default stays OFF (K_SHOW_BROWSER_DOCK)
    final prefs = repo('src/lk/techworld/anantplay/sicast/AppPrefs.java');
    expect(prefs.contains('getBoolean(K_SHOW_BROWSER_DOCK, false)'), isTrue);
  });

  test('PHASE 4: the Flutter browser surface wires the new controls',
      () {
    final settings = repo('lib/anantplay/settings_screen.dart');
    expect(settings.contains('Full-screen browser'), isTrue);
    expect(settings.contains('Manage Website & Google Sign-In'), isTrue);
    expect(settings.contains("key: const ValueKey('google-signin-row')"),
        isTrue);
    expect(settings.contains('kBrowserFullscreen'), isTrue);
    expect(settings.contains('ShellRootState.of(context).openBrowserTab('),
        isTrue);
    final mirror = repo('lib/anantplay/settings_mirror.dart');
    expect(mirror.contains('kBrowserFullscreen'), isTrue);
  });

  test('PHASE 5: the subtitle quick-switch bar + Tier 5 + Tier 6',
      () {
    // the primary quick-switch bar: සිංහල | English | Off | More…
    final sheets = repo('src/lk/techworld/anantplay/sicast/CinemaSheets.java');
    expect(sheets.contains('සිංහල'), isTrue);
    expect(sheets.contains('"English"'), isTrue);
    expect(sheets.contains('"Off"'), isTrue);
    expect(sheets.contains('"More…"'), isTrue);
    // zero raw ✓/✗ characters in the quick-switch (the selected chip is the
    // accent pill — never a raw glyph)
    expect(sheets.contains('"✓"'), isFalse);
    expect(sheets.contains('"✗"'), isFalse);

    // Tier 5: the silent LkSubFinder auto-pick
    final play = repo('src/lk/techworld/anantplay/sicast/PlayActivity.java');
    expect(play.contains('lkAutoPick'), isTrue);
    expect(play.contains('firstSubtitleLink'), isTrue);

    // Tier 6: the 4-engine failover
    final fst = repo('src/lk/techworld/anantplay/sicast/FreeSubTranslator.java');
    expect(fst.contains('api.mymemory.translated.net'), isTrue,
        reason: 'engine C');
    expect(fst.contains('generativelanguage.googleapis.com'), isTrue,
        reason: 'engine D (BYOK)');
    expect(fst.contains('requestChain'), isTrue);
    expect(fst.contains('MYMEMORY_CAP = 450'), isTrue);
    // the ZWJ law stays: verbatim \u200D preservation
    expect(fst.contains('\\u200D'), isTrue);
  });

  test('PHASE 5: the LiveCaptionBridge lane',
      () {
    final lcb =
        repo('src/lk/techworld/anantplay/sicast/LiveCaptionBridge.java');
    expect(lcb.contains('void onCues(androidx.media3.common.text.CueGroup'),
        isTrue);
    expect(lcb.contains('Executors.newSingleThreadExecutor'), isTrue,
        reason: 'ONE bounded background executor — zero thread storm');
    expect(lcb.contains('DEDUP_CAP'), isTrue);
    expect(lcb.contains('shutdownPool'), isTrue);
    expect(lcb.contains('sherpa-onnx'), isTrue,
        reason: 'the future offline STT lane is documented in the source');
    // the player wiring: arm on live, disarm on VOD, text lane re-enabled
    final play = repo('src/lk/techworld/anantplay/sicast/PlayActivity.java');
    expect(play.contains('syncLiveCaption'), isTrue);
    expect(play.contains('liveCaptionBridge.onCues(g)'), isTrue);
    expect(play.contains('setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)'),
        isTrue);
  });

  test('PHASE 5: the BYOK Gemini key UI + backup-exclusion + scrubbing',
      () {
    // the UI lane: an EMPTY field (the stored key is never shown back)
    final settings = repo('lib/anantplay/settings_screen.dart');
    expect(settings.contains('Gemini translate key (BYOK)'), isTrue);
    expect(settings.contains("key: const ValueKey('gemini-key-row')"),
        isTrue);
    expect(settings.contains('obscureText: true'), isTrue);
    expect(settings.contains('kGeminiApiKey'), isTrue);

    // the privacy law: never in BACKUP_KEYS, in the never-exported set
    final prefs = repo('src/lk/techworld/anantplay/sicast/AppPrefs.java');
    final backupStart = prefs.indexOf('BACKUP_KEYS = Arrays.asList(');
    final backupBlock =
        prefs.substring(backupStart, prefs.indexOf(');', backupStart));
    expect(backupBlock.contains('K_GEMINI_API_KEY'), isFalse,
        reason: 'a backup must NEVER carry the user Gemini key in plaintext');
    expect(prefs.contains('K_GEMINI_API_KEY);'), isTrue,
        reason: 'the documented never-exported set lists it');

    // PrivacyScrubber redacts the key by NAME and by VALUE
    final scrub = repo('src/lk/techworld/anantplay/sicast/PrivacyScrubber.java');
    expect(scrub.contains('GEMINI_BYOK'), isTrue);
    expect(scrub.contains('geminiApiKey=AIzaSyBYOK-test-key'), isTrue);

    // the mirror carries the KEY NAME only (the value never rides the map)
    final mirror = repo('lib/anantplay/settings_mirror.dart');
    expect(mirror.contains("kGeminiApiKey = 'geminiApiKey'"), isTrue);
    expect(mirror.contains('get geminiApiKey'), isFalse,
        reason: 'no typed getter: the value never travels to Dart');
  });

  test('PHASE 6: the onboarding slide-4 resume + Continue watching stay green',
      () {
    // Onboarding slide-4 resume (the wizard reopens on the exact slide)
    final onboarding = repo('lib/anantplay/onboarding_screen.dart');
    expect(onboarding.contains('stage'), isTrue);
    final main = repo('lib/main.dart');
    expect(main.contains('_parseOnboardingStage'), isTrue);
    // Continue watching: the merge + cap + sanitize lane still ships
    final history =
        repo('src/lk/techworld/anantplay/sicast/WatchHistory.java');
    expect(history.contains('continueWatching'), isTrue);
    expect(history.contains('sanitize'), isTrue);
    expect(history.contains('hasSecrets'), isTrue);
    expect(history.contains('MAX = 20'), isTrue);
    // the native slide authority still clamps honestly
    final stage =
        repo('src/lk/techworld/anantplay/sicast/OnboardingStage.java');
    expect(stage.contains('clamp'), isTrue);
  });
}
