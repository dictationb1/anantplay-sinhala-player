// AnantPlay Sinhala Player v3.4.6.i — THE MORNYE LIQUID-GLASS BROWSER TAB.
//
// Hosts the hardened native WebBrowserView (a real Android PlatformView:
// MIXED_CONTENT_NEVER_ALLOW, BridgeGuard 5 MB pre-decode cap + Blob subtitle
// capture, StreamSniffer HLS/DASH/MP4 detection, ad-block counter, reader
// dark) inside the Flutter shell — with a floating Mornye Liquid-Glass
// capture dock that hands sniffed streams straight to the Mornye Cinema
// Player (never the old Java PlayActivity — real-phone complaint #1/#3).
//
// v3.4.6.i — THE VIDEO-4 FIXES:
//   · THE BROWSER BAR (top): Home + the Built-In Sources & Speed Dial Hub in
//     ONE tap — the tab never sits as a blank dark panel again (the native
//     side also boots the WebView straight to HOME_URL now).
//   · THE INTEGRATED SOURCES HUB: ALL THREE exact user index feeds preloaded
//     (Sri Lanka IPTV & Live Sites · Sinhala Subtitle Bridge · Official
//     AnantPlay Index) + an editable/addable custom list, parsed IN-APP from
//     the real index.json (fetchUrl → dart:convert), with 1-tap Copy and the
//     guided paste-into-AnantPlay setup — mirroring the user's screenshots,
//     with our Ad block / Address bar / DoH DNS bypass chips beside them.
import 'dart:async';
import 'dart:convert' show jsonDecode;
import 'dart:io' show Platform;
import 'dart:math' as math;
import 'dart:ui' show ImageFilter;

import 'package:flutter/services.dart'
    show Clipboard, ClipboardData, StandardMessageCodec;
import 'package:material_ui/material_ui.dart' hide Icons;
import 'package:material_ui/material_ui.dart' as mi show Icons;

import 'bridge.dart';
import 'app_state.dart';
import 'settings_mirror.dart';
import 'package:anantplay_ui/main.dart';

/// The PlatformView type id MainActivity registers the factory under.
const String _viewType = 'anantplay/webview';

/// v3.4.6.i — THE THREE BUILT-IN INDEX PRESETS (the user's exact screenshots:
/// every feed pre-wired, editable/extendable — never just 1 single box).
class IndexPreset {
  const IndexPreset(this.name, this.url, this.blurb);
  final String name;
  final String url;
  final String blurb;
}

const List<IndexPreset> kBuiltInIndexPresets = [
  IndexPreset(
    'Sri Lanka IPTV & Live Sites',
    'https://raw.githubusercontent.com/dictationb1/srilanka-anantplay/main/index.json',
    'Curated direct streams, broadcaster sites & live coverage',
  ),
  IndexPreset(
    'Sinhala Subtitle Bridge',
    'https://anantplay-si-subs-bridge.techworldlk.workers.dev/index.json',
    'Search / machine-translate / upload Sinhala subs for any stream',
  ),
  IndexPreset(
    'Official AnantPlay Index',
    'https://raw.githubusercontent.com/AnantPlay/index/main/index.json',
    'The official index: streaming sites, free TV channels, title links',
  ),
];

/// The prefs key holding the hub's custom additions ("name|url\n…" lines).
const String _kHubCustomKey = 'sourcesHubCustom';

class BrowserScreen extends StatefulWidget {
  const BrowserScreen({super.key, this.initialUrl, this.onFullscreenChanged});

  final String? initialUrl;

  /// v3.5.0.a FIX (TRAP #1c) — THE SHELL FULL-SCREEN HOOK: ShellRootState folds
  /// its floating bottom navigation (and the page's bottom padding) while the
  /// Browser tab is in true full-screen, so the page really owns the viewport.
  final ValueChanged<bool>? onFullscreenChanged;

  @override
  State<BrowserScreen> createState() => _BrowserScreenState();
}

class _BrowserScreenState extends State<BrowserScreen> {
  /// The latest sniffed stream hits (newest last), pushed by the native side.
  List<Map<dynamic, dynamic>> _hits = const [];
  StreamSubscription<Map<dynamic, dynamic>>? _hitSub;
  /// v3.5.0 — THE DOCK DEFAULT (K_SHOW_BROWSER_DOCK, default OFF): the
  /// sniffed-streams/translator bottom dock stays hidden until the user
  /// turns "Show stream & translator dock" on in Settings → Browser & Privacy.
  /// Seeded false (the pref's default) and reconciled from the live mirror
  /// on the first dependencies pass.
  bool _dockOpen = false;
  bool _dockSeeded = false;
  Brightness? _appliedTheme;

  /// v3.4.6.k — THE ZERO-AD YOUTUBE LANE: the last verified ad-free payload
  /// (url + captions + SponsorBlock segments) pushed by YouTubeExtractor —
  /// the dock lights up `▶ Play Ad-Free in Cinema` for it.
  Map<dynamic, dynamic>? _yt;

  /// v3.4.6.m — THE FLOATING VIDEO ▶ BUTTON's payload (the decoded
  /// 'video-detected' frame): the video element's rect in logical dp inside
  /// the platform view + the playable url/title/kind/adFree flag. The native
  /// side clears it on navigation ('video-clear') and on sniff clears.
  Map<dynamic, dynamic>? _videoPlay;

  // ══ v3.5.0.a FIX (TRAP #1) — THE VISIBLE BROWSER CHROME ═══════════════════
  // ROOT CAUSE (shipped defect): WebBrowserView runs headless inside this
  // screen, and its own [N] tab pill / tab sheet / full-screen pill were all
  // built inside `if (!headless)` blocks — i.e. never. Every Phase-4 control
  // existed natively and was UNREACHABLE. Those controls now live HERE, on the
  // Flutter surface the user actually sees, driven through anantplay/browser.
  BrowserTabState _tabs = const BrowserTabState.empty();
  /// The K_BROWSER_FULLSCREEN mirror. `null` = not seeded yet (the live native
  /// tab-state push is the authority; didChangeDependencies seeds the pref).
  bool? _fsPref;

  @override
  void initState() {
    super.initState();
    // StreamSniffer hits arrive on the shell route channel with t='sniff'.
    // v3.4.6.k — t='sniff-clear' folds the stale banner on every navigation
    // (Part_04 05:35: a previous page's stream NEVER lingers again), and
    // t='yt' carries the verified ad-free YouTube payload.
    _hitSub = AnantPlay.instance.shellRoutes().listen((m) {
      if (!mounted) return;
      if (m['t'] == 'sniff') {
        setState(() => _hits = [..._hits, m]);
      } else if (m['t'] == 'sniff-clear') {
        setState(() {
          _hits = const [];
          _yt = null;
          // v3.4.6.m — every navigation also folds the floating video ▶
          // button (a previous page's video element never lingers).
          _videoPlay = null;
        });
      } else if (m['t'] == 'yt') {
        try {
          final inner = m['url'] is String && (m['url'] as String).isNotEmpty
              ? jsonDecode(m['url'] as String)
              : null;
          if (inner is Map && (inner['url'] as String?)?.isNotEmpty == true) {
            setState(() => _yt = inner);
          }
        } on FormatException {
          debugPrint('yt payload parse failed');
        }
      } else if (m['t'] == 'video-detected') {
        // v3.4.6.m — THE FLOATING VIDEO ▶ BUTTON (native contract): m['url']
        // is a JSON-encoded STRING payload {url, title, kind, left, top,
        // width, height, adFree} — the rect is in logical dp INSIDE the
        // AndroidView's coordinate space (decoded exactly like the 'yt'
        // lane, guarded the same way).
        try {
          final inner = m['url'] is String && (m['url'] as String).isNotEmpty
              ? jsonDecode(m['url'] as String)
              : null;
          if (inner is Map) {
            setState(() => _videoPlay = inner);
          }
        } on FormatException {
          debugPrint('video-detected payload parse failed');
        }
      } else if (m['t'] == 'browserTabs') {
        // v3.5.0.a FIX (TRAP #1) — the native view's live tab model (the [N]
        // count, the ghost lane and the full-screen state are ALWAYS truthful).
        final st = BrowserTabState.decode(m['url'] as String?);
        setState(() {
          _tabs = st;
          _fsPref = st.fullscreen;
        });
        widget.onFullscreenChanged?.call(st.fullscreen);
      } else if (m['t'] == 'video-clear') {
        // v3.4.6.m — the page navigated away from the video element.
        setState(() => _videoPlay = null);
      }
    });
    // v3.5.0.a FIX (TRAP #1) — reconcile the tab model once the PlatformView
    // exists (the native push covers every later change).
    WidgetsBinding.instance.addPostFrameCallback((_) => _reconcileTabs());
    if (widget.initialUrl != null && widget.initialUrl!.isNotEmpty) {
      // Hand the URL to the native view once it is attached.
      WidgetsBinding.instance.addPostFrameCallback((_) {
        AnantPlay.instance.openNativeWeb(widget.initialUrl!);
      });
    }
  }

  /// The effective full-screen state: the live native push wins, else the
  /// persisted K_BROWSER_FULLSCREEN mirror, else off.
  bool get _fullscreen => _fsPref ?? false;

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    // v3.5.0.a FIX (TRAP #1c) — seed the full-screen mirror from the REAL pref
    // (Settings → Browser & Privacy → Full-screen browser) so a toggle made in
    // Settings is honoured before the first native push lands.
    _fsPref ??= AppState.of(context).settings.browserFullscreen;
    if (!_dockSeeded) {
      _dockSeeded = true;
      // v3.5.0 — the K_SHOW_BROWSER_DOCK seed (default OFF).
      _dockOpen = AppState.of(context).settings.showBrowserDock;
    }
  }

  @override
  void didUpdateWidget(BrowserScreen old) {
    super.didUpdateWidget(old);
    if (widget.initialUrl != old.initialUrl &&
        widget.initialUrl != null &&
        widget.initialUrl!.isNotEmpty) {
      AnantPlay.instance.openNativeWeb(widget.initialUrl!);
    }
  }

  @override
  void dispose() {
    _hitSub?.cancel();
    super.dispose();
  }

  void _openHub() {
    showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      backgroundColor: Theme.of(context).colorScheme.surfaceContainerHigh,
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(28)),
      ),
      builder: (_) => const _SourcesHubSheet(),
    );
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    // v3.4.6.i — keep the long-lived native WebView's background, user-agent
    // and page color-scheme in sync with the live theme whenever it flips.
    final brightness = Theme.of(context).brightness;
    if (_appliedTheme != brightness) {
      _appliedTheme = brightness;
      WidgetsBinding.instance.addPostFrameCallback((_) {
        AnantPlay.instance.applyBrowserTheme();
      });
    }
    return Scaffold(
      backgroundColor: scheme.surface,
      body: SafeArea(
        // v3.5.0.a FIX (TRAP #1c) — TRUE FULL-SCREEN: while K_BROWSER_FULLSCREEN
        // is on, the browser bar AND the Flutter bottom navigation are folded
        // so the page owns the whole viewport; the crisp translucent exit pill
        // (rendered inside the Stack below) is the only chrome left.
        bottom: _fullscreen,
        top: !_fullscreen,
        child: Column(
          children: [
            // ── v3.4.6.i — THE BROWSER BAR (1-tap Sources Hub + Home) ──────
            if (!_fullscreen) ...[
            _BrowserBar(
              onHome: _home,
              onHub: _openHub,
              tabCount: _tabs.count,
              ghost: _tabs.ghost,
              fullscreen: _fullscreen,
              onTabs: _showTabs,
              onNewGhost: _newGhostTab,
              onToggleFullscreen: () => _setFullscreen(!_fullscreen),
            ),
            ],
            // ── THE NATIVE WEBVIEW (the hardened WebBrowserView) ───────────
            // dart:io Platform (the HOST, not the framework target): the real
            // Android app embeds the platform view; the widget-test host renders
            // the dock + a placeholder instead (an unmocked platform_views
            // channel would buffer forever and hang the suite).
            Expanded(
              child: LayoutBuilder(
                builder: (context, constraints) {
                  // v3.4.6.m — the viewport box the video rect is clamped
                  // against (the FAB can never leave the platform view).
                  final double viewWidth = constraints.maxWidth;
                  final double viewHeight = constraints.maxHeight;
                  final video = _videoPlay;
                  // the decoded video element rect (logical dp, native side)
                  final double rectLeft =
                      ((video?['left'] as num?) ?? 0).toDouble();
                  final double rectWidth =
                      ((video?['width'] as num?) ?? 0).toDouble();
                  final double rectTop =
                      ((video?['top'] as num?) ?? 0).toDouble();
                  final double maxFabLeft = math.max(0.0, viewWidth - 52);
                  final double maxFabTop = math.max(0.0, viewHeight - 52);
                  return Stack(
                    children: [
                      Positioned.fill(
                        child: Padding(
                          // v3.4.6.m — THE ZERO DEAD BLACK BAND (field video):
                          // the shell already reserves the floating nav bar
                          // zone below the tab body, so the old 78 dp reserve
                          // stacked a band of bare scaffold between the
                          // webview's edge and the bar. The page now runs to
                          // the viewport's bottom edge; the floating capture
                          // dock overlays it as glass over content.
                          padding: const EdgeInsets.only(bottom: 12),
                          child: Platform.isAndroid
                              ? AndroidView(
                                  viewType: _viewType,
                                  creationParams: <String, Object?>{
                                    if (widget.initialUrl != null)
                                      'url': widget.initialUrl,
                                  },
                                  creationParamsCodec:
                                      const StandardMessageCodec(),
                                )
                              : const ColoredBox(color: Color(0xFF0B1020)),
                        ),
                      ),
                      // ── THE FLOATING LIQUID-GLASS CAPTURE DOCK ──────────
                      // v3.5.0.a — THE "STILL VISIBLE" KILL (video_3 04:40/07:06):
                      // the dock used to mount UNCONDITIONALLY (the setting only
                      // chose collapsed-vs-expanded, so the collapsed teaser bar
                      // "⚡ Open a cinema site — sniffed streams…" stayed on
                      // screen with K_SHOW_BROWSER_DOCK=false). It is now out of
                      // the tree entirely until the user turns "Show stream &
                      // translator dock" on in Settings → Browser & Privacy.
                      if (AppState.of(context).settings.showBrowserDock)
                        Positioned(
                          left: 16,
                          right: 16,
                          bottom: MediaQuery.paddingOf(context).bottom + 10,
                          child: _CaptureDock(
                            hits: _hits,
                            open: _dockOpen,
                            yt: _yt,
                            onToggle: () =>
                                setState(() => _dockOpen = !_dockOpen),
                            onPlay: _playSniffed,
                            onPlayAdFree: _playAdFree,
                            onTranslate: () {
                              // v3.4.6.g — the NewZone Translator Automation lane: the
                              // dock opens tools.newzone.top in the same native view —
                              // grab or translate subtitles in 1–2 taps.
                              AnantPlay.instance
                                  .openNativeWeb('https://tools.newzone.top');
                            },
                          ),
                        ),
                      // ── v3.5.0.a FIX (TRAP #1c) — THE FULL-SCREEN EXIT PILL ─
                      // The headless native view never builds its Java pill,
                      // so the ONLY reachable exit is this crisp translucent
                      // capsule: one tap restores the chrome + the bottom bar.
                      if (_fullscreen)
                        Positioned(
                          top: MediaQuery.paddingOf(context).top + 10,
                          right: 10,
                          child: _FullscreenExitPill(
                            onTap: () => _setFullscreen(false),
                          ),
                        ),
                      // ── v3.4.6.m — THE FLOATING CIRCULAR VIDEO ▶ BUTTON ──
                      // The LAST child of the Stack (above the dock): a 52 dp
                      // Liquid-Glass play FAB anchored at the detected video
                      // element's top-right corner — left = rect.right - 52
                      // - 12, top = rect.top + 12, clamped to the viewport.
                      if (video != null && Platform.isAndroid)
                        Positioned(
                          left:
                              (rectLeft + rectWidth - 52 - 12).clamp(0.0, maxFabLeft),
                          top: (rectTop + 12).clamp(0.0, maxFabTop),
                          child: _VideoPlayFab(onTap: _onVideoPlayTap),
                        ),
                    ],
                  );
                },
              ),
            ),
          ],
        ),
      ),
    );
  }

  // ── v3.5.0.a FIX (TRAP #1) — the browser-control actions ─────────────────

  /// Pull the truth on mount when the native push has not landed yet.
  Future<void> _reconcileTabs() async {
    try {
      final st = await AnantPlay.instance.browserTabsState();
      if (!mounted) return;
      setState(() {
        _tabs = st;
        _fsPref = st.fullscreen;
      });
      widget.onFullscreenChanged?.call(st.fullscreen);
    } catch (_) {
      // a chrome pull must never kill the tab (the push keeps it alive)
    }
  }

  void _newGhostTab() => AnantPlay.instance.browserNewGhostTab();
  void _newTab() => AnantPlay.instance.browserNewTab();

  Future<void> _setFullscreen(bool on) async {
    setState(() => _fsPref = on);       // instant: the shell folds at once
    widget.onFullscreenChanged?.call(on);
    try {
      await AnantPlay.instance.setBrowserFullscreen(on);
    } catch (_) {
      // the native flag is best-effort; the Flutter state is authoritative UI
    }
  }

  /// THE TAB SWITCHER (+ New Tab · + New Ghost Tab · switch · close · close all)
  /// — the same contract as the dead native sheet, now on the visible surface.
  void _showTabs() {
    showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      backgroundColor: Theme.of(context).colorScheme.surfaceContainerHigh,
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(28)),
      ),
      builder: (_) => _TabSwitcherSheet(
        state: _tabs,
        onNewTab: () {
          Navigator.of(context).pop();
          _newTab();
        },
        onNewGhost: () {
          Navigator.of(context).pop();
          _newGhostTab();
        },
        onSwitch: (i) {
          Navigator.of(context).pop();
          AnantPlay.instance.browserSwitchTab(i);
        },
        onClose: (i) => AnantPlay.instance.browserCloseTab(i),
        onCloseAll: () {
          Navigator.of(context).pop();
          AnantPlay.instance.browserCloseAllTabs();
        },
      ),
    );
  }

  void _home() {
    // v3.4.6.i — the bar's Home button: HOME_URL through the native lane.
    AnantPlay.instance.openBrowserHome();
  }

  // ── v3.4.6.m — THE SHARED PLAY LANES (the capture dock's own handlers,
  // reused verbatim by the floating video ▶ FAB — never a new channel
  // method) ────────────────────────────────────────────────────────────────

  /// v3.4.6.c — a sniffed stream opens the MORNYE CINEMA PLAYER in the
  /// shell (was: the raw Java PlayActivity). The dock's `Play in Cinema`
  /// pill and the floating ▶ FAB route through this one lane.
  void _playSniffed(String url, String title, String headers) {
    ShellRootState.of(context).pushPlayer(
        PlayRequest(url: url, title: title, headers: headers));
  }

  /// v3.4.6.k — the ZERO-AD YouTube lane: the ad-free muxed stream + YouTube
  /// captions (auto-translated to Sinhala in-player) + SponsorBlock
  /// auto-skip, straight into the native hardware cinema player. The dock's
  /// `Play Ad-Free in Cinema` pill and the floating ▶ FAB route through this
  /// one lane.
  void _playAdFree(String url, String title, String? captionUrl,
      List<Map<dynamic, dynamic>>? segments) {
    AnantPlay.instance.playAdFreeCinema(url,
        title: title, captionUrl: captionUrl, segments: segments);
  }

  /// v3.4.6.m — THE FLOATING ▶ FAB's tap routing (the native side clears the
  /// button itself when the player opens — the FAB stays visible here):
  ///   · ad-free YouTube payload live (_yt non-null AND the payload's
  ///     adFree flag) → the dock's ad-free lane with _yt's url/title/
  ///     captionUrl/segments;
  ///   · else a non-empty http(s) payload url → the dock's sniffed lane with
  ///     (url, title, '');
  ///   · blob / no URL → nothing (a blob element has no playable URL yet).
  void _onVideoPlayTap() {
    final video = _videoPlay;
    if (video == null) return;
    final yt = _yt;
    if (yt != null && video['adFree'] == true) {
      _playAdFree(
        (yt['url'] as String?) ?? '',
        (yt['title'] as String?) ?? '',
        (yt['captionUrl'] as String?) ?? '',
        (yt['segments'] as List?)
            ?.cast<Map<dynamic, dynamic>>()
            .toList(),
      );
      return;
    }
    final url = (video['url'] as String?) ?? '';
    if (url.startsWith('http://') || url.startsWith('https://')) {
      _playSniffed(url, (video['title'] as String?) ?? '', '');
    }
    // blob / empty URL: guard — nothing to hand the player yet.
  }
}

/// v3.4.6.i — the compact glass browser bar: Home on the left, the Sources &
/// Speed Dial Hub pill in ONE tap, and the ad-block chip on the right.
class _BrowserBar extends StatelessWidget {
  const _BrowserBar({
    required this.onHome,
    required this.onHub,
    required this.tabCount,
    required this.ghost,
    required this.fullscreen,
    required this.onTabs,
    required this.onNewGhost,
    required this.onToggleFullscreen,
  });

  final VoidCallback onHome;
  final VoidCallback onHub;

  // ── v3.5.0.a FIX (TRAP #1) — THE ALWAYS-VISIBLE BROWSER CONTROLS ─────────
  // The [N] pill, the 1-tap ghost tab and the 1-tap full-screen toggle are
  // FIRST-CLASS members of the bar the user sees on every browser session.
  final int tabCount;
  final bool ghost;
  final bool fullscreen;
  final VoidCallback onTabs;
  final VoidCallback onNewGhost;
  final VoidCallback onToggleFullscreen;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final s = AppState.of(context).settings;
    return Padding(
      padding: const EdgeInsets.fromLTRB(12, 6, 12, 6),
      child: Material(
        color: scheme.surfaceContainerHigh.withValues(alpha: 0.85),
        borderRadius: BorderRadius.circular(22),
        clipBehavior: Clip.antiAlias,
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 4),
          child: Row(
            children: [
              IconButton(
                tooltip: 'Home (Google)',
                icon: Icon(mi.Icons.home_rounded,
                    size: 22, color: scheme.onSurface),
                onPressed: onHome,
              ),
              // ── ONE-TAP SOURCES HUB PILL ─────────────────────────────────
              Expanded(
                child: InkWell(
                  borderRadius: BorderRadius.circular(18),
                  onTap: onHub,
                  child: Padding(
                    padding: const EdgeInsets.symmetric(
                        horizontal: 10, vertical: 8),
                    child: Row(
                      children: [
                        Icon(mi.Icons.apps_rounded,
                            size: 19, color: scheme.primary),
                        const SizedBox(width: 8),
                        Expanded(
                          child: Text(
                            'Sources & Speed Dial',
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: TextStyle(
                              fontSize: 12.5,
                              fontWeight: FontWeight.w600,
                              color: scheme.onSurface,
                            ),
                          ),
                        ),
                        Icon(mi.Icons.chevron_right_rounded,
                            size: 18, color: scheme.onSurfaceVariant),
                      ],
                    ),
                  ),
                ),
              ),
              // ── v3.5.0.a — THE [N] TAB PILL (opens the tab switcher) ──────
              _BarChip(
                key: const ValueKey('browser-tab-pill'),
                tooltip: 'Tabs ($tabCount)',
                icon: mi.Icons.apps_rounded,
                // the count is ALWAYS on screen: "N" plus a GHOST marker while
                // the ephemeral lane owns the browser
                label: '[$tabCount]${ghost ? ' · GHOST' : ''}',
                accent: ghost,
                onTap: onTabs,
              ),
              const SizedBox(width: 6),
              // ── v3.5.0.a — 1-TAP NEW GHOST TAB ──────────────────────────
              _BarChip(
                key: const ValueKey('browser-new-ghost'),
                tooltip: 'New Ghost Tab (never keeps history)',
                icon: mi.Icons.lock_outline_rounded,
                label: '',
                accent: false,
                onTap: onNewGhost,
              ),
              const SizedBox(width: 6),
              // ── v3.5.0.a — 1-TAP FULL-SCREEN (K_BROWSER_FULLSCREEN) ──────
              _BarChip(
                key: const ValueKey('browser-fullscreen-toggle'),
                tooltip: fullscreen
                    ? 'Exit full-screen'
                    : 'Full-screen (page fills the display)',
                icon: fullscreen
                    ? mi.Icons.fullscreen_exit_rounded
                    : mi.Icons.fullscreen_rounded,
                label: '',
                accent: fullscreen,
                onTap: onToggleFullscreen,
              ),
              const SizedBox(width: 6),
              // v3.4.6.i — the live shield chip: the user's exact screenshots
              // carry `Ad block: On` beside the index feeds; ours reflects the
              // REAL mirror value (toggling in Settings flips it live).
              Container(
                padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
                decoration: BoxDecoration(
                  color: scheme.primaryContainer.withValues(alpha: 0.5),
                  borderRadius: BorderRadius.circular(14),
                ),
                child: Text(
                  'Ad block: ${s.b(SettingsMirror.kAdBlock, true) ? 'On' : 'Off'}',
                  style: TextStyle(
                    fontSize: 11,
                    fontWeight: FontWeight.w700,
                    color: scheme.onSurface,
                  ),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

/// v3.4.6.i — THE BUILT-IN SOURCES & SPEED DIAL HUB. All three user indexes
/// preloaded + custom additions, parsed in-app from the real index.json, with
/// 1-tap Copy and the guided paste-into-AnantPlay setup.
class _SourcesHubSheet extends StatefulWidget {
  const _SourcesHubSheet();

  @override
  State<_SourcesHubSheet> createState() => _SourcesHubSheetState();
}

class _SourcesHubSheetState extends State<_SourcesHubSheet> {
  /// URL → parsed feed (name + sources list). One fetch per URL, cached.
  final Map<String, Map<String, dynamic>?> _feeds = {};
  final Map<String, String> _errors = {};

  /// v3.4.6.j — the URLs the jsDelivr mirror lane delivered (badged).
  final Set<String> _mirrors = {};
  bool _hideOffline = true;

  List<IndexPreset> get _presets => kBuiltInIndexPresets;

  List<IndexPreset> _customEntries(String raw) {
    final out = <IndexPreset>[];
    for (final line in raw.split('\n')) {
      final t = line.trim();
      if (t.isEmpty) continue;
      final i = t.indexOf('|');
      if (i <= 0) continue;
      out.add(IndexPreset(
          t.substring(0, i).trim(), t.substring(i + 1).trim(), 'Custom index'));
    }
    return out;
  }

  Future<void> _loadFeed(String url) async {
    if (_feeds.containsKey(url)) return;
    setState(() => _feeds[url] = null); // loading sentinel
    // v3.4.6.j — THE EXACT-REASON FETCH (video_4 03:30–04:05): the native
    // lane follows redirects, decodes gzip, honors a 10 s deadline / 1 MiB
    // cap and falls back to the jsDelivr mirror — the hub shows the REAL
    // error ('HTTP 404' · 'UnknownHostException: …' · 'deadline 10 s') and a
    // mirror badge, never the vague 'unreachable (offline ok)'.
    final result = await AnantPlay.instance.fetchUrl(url);
    if (!mounted) return;
    if (result.body.isEmpty) {
      setState(() => _errors[url] =
          result.error.isEmpty ? 'unreachable' : result.error);
      return;
    }
    try {
      final parsed = jsonDecode(result.body);
      if (parsed is Map<String, dynamic> &&
          parsed['sources'] is List &&
          (parsed['name'] is String || parsed['sources'].isNotEmpty)) {
        setState(() => _feeds[url] = parsed);
        if (result.viaMirror) {
          setState(() => _mirrors.add(url));
        }
      } else {
        setState(() => _errors[url] = 'not an index feed');
      }
    } on FormatException catch (e) {
      setState(() => _errors[url] = 'invalid JSON (${e.message})');
    }
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final state = AppState.of(context);
    final s = state.settings;
    final customRaw = s.s(_kHubCustomKey, '');
    final customs = _customEntries(customRaw);
    final height = MediaQuery.sizeOf(context).height;
    return SizedBox(
      height: height * 0.82,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          // ── the hub header + status chips ─────────────────────────────────
          Padding(
            padding: const EdgeInsets.fromLTRB(20, 16, 20, 6),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text('Sources & Speed Dial',
                    style: TextStyle(
                        fontSize: 18,
                        fontWeight: FontWeight.w800,
                        color: scheme.onSurface)),
                const SizedBox(height: 4),
                Text(
                  'Every built-in index feed loads & parses right here — '
                  'then paste any of them into official AnantPlay in 1 tap.',
                  style: TextStyle(
                      fontSize: 12, color: scheme.onSurfaceVariant),
                ),
                const SizedBox(height: 10),
                // v3.4.6.i — the user's exact status chips: Address bar / Ad
                // block / DoH DNS bypass / Hide offline channels (our own
                // live mirror values; the hide-offline toggle filters the
                // hub's own source rows below).
                Wrap(
                  spacing: 6,
                  runSpacing: 6,
                  children: [
                    _chip('Address bar: On', scheme),
                    _chip(
                        'Ad block: ${s.b(SettingsMirror.kAdBlock, true) ? 'On' : 'Off'}',
                        scheme),
                    _chip(
                        'DoH DNS bypass: ${s.b(SettingsMirror.kDohDiag, true) ? 'On' : 'Off'}',
                        scheme),
                    _choiceChip(
                      'Hide offline channels: ${_hideOffline ? 'On' : 'Off'}',
                      scheme,
                      _hideOffline,
                      () => setState(() => _hideOffline = !_hideOffline),
                    ),
                  ],
                ),
              ],
            ),
          ),
          // ── the feeds ─────────────────────────────────────────────────────
          Expanded(
            child: ListView(
              padding: const EdgeInsets.fromLTRB(16, 4, 16, 20),
              children: [
                for (final p in _presets)
                  _PresetCard(
                    preset: p,
                    builtIn: true,
                    feed: _feeds[p.url],
                    error: _errors[p.url],
                    hideOffline: _hideOffline,
                    onLoad: () => _loadFeed(p.url),
                    onCopy: () => _copy(context, p.url),
                  ),
                if (customs.isNotEmpty) ...[
                  Padding(
                    padding: const EdgeInsets.fromLTRB(4, 12, 4, 6),
                    child: Text('Custom indexes',
                        style: TextStyle(
                            fontSize: 13,
                            fontWeight: FontWeight.w700,
                            color: scheme.onSurface)),
                  ),
                  for (final c in customs)
                    _PresetCard(
                      preset: c,
                      builtIn: false,
                      feed: _feeds[c.url],
                      error: _errors[c.url],
                      hideOffline: _hideOffline,
                      onLoad: () => _loadFeed(c.url),
                      onCopy: () => _copy(context, c.url),
                      onRemove: () => state.scope.putString(
                          _kHubCustomKey, _removeCustom(customRaw, c.url)),
                    ),
                ],
                _AddIndexCard(
                  onAdd: (name, url) => state.scope.putString(_kHubCustomKey,
                      _addCustom(customRaw, name, url)),
                ),
                const SizedBox(height: 14),
                // ── the guided setup for pasting into official AnantPlay ──
                Container(
                  padding: const EdgeInsets.all(14),
                  decoration: BoxDecoration(
                    color: scheme.primaryContainer.withValues(alpha: 0.4),
                    borderRadius: BorderRadius.circular(16),
                    border: Border.all(
                        color: scheme.primary.withValues(alpha: 0.5)),
                  ),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text('Guided setup — official AnantPlay',
                          style: TextStyle(
                              fontSize: 13,
                              fontWeight: FontWeight.w700,
                              color: scheme.onSurface)),
                      const SizedBox(height: 6),
                      Text(
                        '1. Tap Copy on any feed above\n'
                        '2. Open AnantPlay → Settings → Sources\n'
                        '3. Paste the index URL and confirm',
                        style: TextStyle(
                            fontSize: 11.5,
                            height: 1.5,
                            color: scheme.onSurfaceVariant),
                      ),
                      const SizedBox(height: 8),
                      FilledButton.tonalIcon(
                        icon: const Icon(mi.Icons.open_in_new_rounded, size: 16),
                        label: const Text('Open official AnantPlay'),
                        onPressed: () => AnantPlay.instance.openOfficialApp(),
                      ),
                    ],
                  ),
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }

  String _addCustom(String raw, String name, String url) {
    final line = '${name.trim()}|${url.trim()}';
    final lines = raw
        .split('\n')
        .map((l) => l.trim())
        .where((l) => l.isNotEmpty)
        .toList()
      ..add(line);
    return lines.join('\n');
  }

  String _removeCustom(String raw, String url) {
    return raw
        .split('\n')
        .map((l) => l.trim())
        .where((l) => l.isNotEmpty)
        .where((l) => !l.endsWith('|${url.trim()}'))
        .join('\n');
  }

  void _copy(BuildContext context, String url) {
    Clipboard.setData(ClipboardData(text: url));
    AnantPlay.instance.copyToClipboard(url);
  }

  Widget _chip(String label, ColorScheme scheme) => Container(
        padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
        decoration: BoxDecoration(
          color: scheme.surfaceContainerHighest.withValues(alpha: 0.6),
          borderRadius: BorderRadius.circular(12),
        ),
        child: Text(label,
            style: TextStyle(
                fontSize: 11, fontWeight: FontWeight.w600, color: scheme.onSurface)),
      );

  Widget _choiceChip(String label, ColorScheme scheme, bool selected,
          VoidCallback onTap) =>
      InkWell(
        borderRadius: BorderRadius.circular(12),
        onTap: onTap,
        child: Container(
          padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
          decoration: BoxDecoration(
            color: (selected
                    ? scheme.primaryContainer
                    : scheme.surfaceContainerHighest)
                .withValues(alpha: selected ? 0.8 : 0.6),
            borderRadius: BorderRadius.circular(12),
          ),
          child: Text(label,
              style: TextStyle(
                  fontSize: 11,
                  fontWeight: FontWeight.w700,
                  color: scheme.onSurface)),
        ),
      );
}

/// One preset feed card: name + blurb + url + [Load/Loaded N] + [Copy]
/// (+ [Remove] for custom entries), expanding into its parsed source rows.
class _PresetCard extends StatelessWidget {
  const _PresetCard({
    required this.preset,
    required this.builtIn,
    required this.feed,
    required this.error,
    required this.hideOffline,
    required this.onLoad,
    required this.onCopy,
    this.onRemove,
  });

  final IndexPreset preset;
  final bool builtIn;
  final Map<String, dynamic>? feed;
  final String? error;

  /// v3.4.6.i — `Hide offline channels: On` filters out sources the feed
  /// itself marks dead (AnantPlay-style indexes carry state/online hints;
  /// a source with `"state":"offline"` or a dead URL is hidden).
  final bool hideOffline;
  final VoidCallback onLoad;
  final VoidCallback onCopy;
  final VoidCallback? onRemove;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final sources = feed?['sources'];
    final sourceList = sources is List ? sources : const <dynamic>[];
    // v3.4.6.i — the Hide-offline filter (the user's exact chip): feeds carry
    // state hints ("state":"offline" / "dead":true / an empty URL is dead);
    // with the chip On those rows are filtered out of the parsed list.
    final feedName = (feed?['name'] as String?) ?? preset.name;
    final visibleSources = hideOffline
        ? sourceList
            .where((src) => src is Map<String, dynamic> && _isAlive(src))
            .toList()
        : sourceList;
    return Padding(
      padding: const EdgeInsets.only(bottom: 10),
      child: DecoratedBox(
        decoration: BoxDecoration(
          color: scheme.surfaceContainer.withValues(alpha: 0.5),
          borderRadius: BorderRadius.circular(18),
          border:
              Border.all(color: scheme.outlineVariant.withValues(alpha: 0.4)),
        ),
        child: Padding(
          padding: const EdgeInsets.fromLTRB(14, 12, 8, 12),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Icon(builtIn
                      ? mi.Icons.public_rounded
                      : mi.Icons.bookmark_rounded,
                      size: 20, color: scheme.primary),
                  const SizedBox(width: 8),
                  Expanded(
                    child: Text(feedName,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: TextStyle(
                            fontSize: 13.5,
                            fontWeight: FontWeight.w700,
                            color: scheme.onSurface)),
                  ),
                  // ── 1-TAP COPY (always available, even unloaded) ──────
                  TextButton.icon(
                    onPressed: onCopy,
                    icon: const Icon(mi.Icons.copy_rounded, size: 15),
                    label: const Text('Copy'),
                    style: TextButton.styleFrom(
                      minimumSize: const Size(64, 36),
                      tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                      textStyle:
                          const TextStyle(fontSize: 12, fontWeight: FontWeight.w700),
                    ),
                  ),
                  if (!builtIn && onRemove != null)
                    IconButton(
                      tooltip: 'Remove',
                      icon: Icon(mi.Icons.close_rounded,
                          size: 18, color: scheme.onSurfaceVariant),
                      onPressed: onRemove,
                    ),
                ],
              ),
              const SizedBox(height: 2),
              Text(preset.blurb,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(
                      fontSize: 11.5, color: scheme.onSurfaceVariant)),
              const SizedBox(height: 6),
              Text(
                preset.url,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: TextStyle(
                    fontSize: 10.5,
                    color: scheme.onSurfaceVariant.withValues(alpha: 0.8)),
              ),
              const SizedBox(height: 8),
              // ── LOAD: fetch + parse the real index.json IN-APP ───────────
              if (feed == null && error == null)
                FilledButton.tonalIcon(
                  onPressed: onLoad,
                  icon: const Icon(mi.Icons.download_rounded, size: 16),
                  label: const Text('Load & parse'),
                )
              else if (error != null)
                Text('Feed: $error',
                    style: TextStyle(
                        fontSize: 11.5, color: scheme.error))
              else ...[
                Text(
                    '${visibleSources.length} sources · parsed live in-app'
                    '${hideOffline && visibleSources.length != sourceList.length ? ' (${sourceList.length - visibleSources.length} offline hidden)' : ''}',
                    style: TextStyle(
                        fontSize: 11.5,
                        fontWeight: FontWeight.w600,
                        color: scheme.primary)),
                const SizedBox(height: 6),
                for (final src in visibleSources.take(6))
                  if (src is Map<String, dynamic>) _SourceRow(source: src),
                if (visibleSources.length > 6)
                  Padding(
                    padding: const EdgeInsets.only(left: 4, top: 4),
                    child: Text('+ ${visibleSources.length - 6} more in the feed',
                        style: TextStyle(
                            fontSize: 11, color: scheme.onSurfaceVariant)),
                  ),
              ],
            ],
          ),
        ),
      ),
    );
  }

  /// v3.4.6.i — a feed source is "alive" unless the feed itself marks it
  /// dead: `state: offline/down/dead`, `dead: true`, or a missing url.
  static bool _isAlive(Map<String, dynamic> src) {
    final url = (src['url'] as String?) ?? '';
    if (url.isEmpty) return false;
    if (src['dead'] == true) return false;
    final state = ((src['state'] as String?) ?? '').toLowerCase();
    return !(state == 'offline' || state == 'down' || state == 'dead');
  }
}

/// One parsed source row from a real index.json feed.
class _SourceRow extends StatelessWidget {
  const _SourceRow({required this.source});

  final Map<String, dynamic> source;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final name = (source['name'] as String?) ?? 'Source';
    final type = (source['type'] as String?) ?? '';
    final url = (source['url'] as String?) ?? '';
    final description = (source['description'] as String?) ?? '';
    return InkWell(
      borderRadius: BorderRadius.circular(10),
      // v3.4.6.k — THE M3U INTERCEPT: an IPTV playlist link (`.m3u`/`.m3u8`,
      // e.g. the Sri Lanka IPTV Playlist) opens the searchable IN-APP IPTV
      // CHANNEL SHEET — never a raw `#EXTM3U` text dump in the WebView
      // (Part_04 04:45). Every other URL opens in the browser tab as before.
      onTap: url.isNotEmpty
          ? () {
              if (isM3uUrl(url)) {
                showModalBottomSheet<void>(
                  context: context,
                  isScrollControlled: true,
                  backgroundColor:
                      Theme.of(context).colorScheme.surfaceContainerHigh,
                  shape: const RoundedRectangleBorder(
                    borderRadius:
                        BorderRadius.vertical(top: Radius.circular(28)),
                  ),
                  builder: (_) => _IptvSheet(playlistUrl: url),
                );
              } else {
                AnantPlay.instance.openNativeWeb(url);
              }
            }
          : null,
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 4, vertical: 7),
        child: Row(
          children: [
            if (type.isNotEmpty)
              Container(
                margin: const EdgeInsets.only(right: 8),
                padding:
                    const EdgeInsets.symmetric(horizontal: 7, vertical: 3),
                decoration: BoxDecoration(
                  color: scheme.primaryContainer.withValues(alpha: 0.5),
                  borderRadius: BorderRadius.circular(8),
                ),
                child: Text(type,
                    style: TextStyle(
                        fontSize: 10,
                        fontWeight: FontWeight.w700,
                        color: scheme.onSurface)),
              ),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(name,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(
                          fontSize: 12.5,
                          fontWeight: FontWeight.w600,
                          color: scheme.onSurface)),
                  if (description.isNotEmpty)
                    Text(description,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: TextStyle(
                            fontSize: 10.5,
                            color: scheme.onSurfaceVariant)),
                ],
              ),
            ),
            Icon(mi.Icons.open_in_new_rounded,
                size: 14, color: scheme.onSurfaceVariant),
          ],
        ),
      ),
    );
  }
}

/// The add-a-custom-index card (the editable/addable half of the hub).
class _AddIndexCard extends StatefulWidget {
  const _AddIndexCard({required this.onAdd});

  final void Function(String name, String url) onAdd;

  @override
  State<_AddIndexCard> createState() => _AddIndexCardState();
}

class _AddIndexCardState extends State<_AddIndexCard> {
  final TextEditingController _name = TextEditingController();
  final TextEditingController _url = TextEditingController();

  @override
  void dispose() {
    _name.dispose();
    _url.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final valid = _url.text.trim().startsWith('https://') &&
        _name.text.trim().isNotEmpty;
    return Padding(
      padding: const EdgeInsets.only(bottom: 10),
      child: DecoratedBox(
        decoration: BoxDecoration(
          borderRadius: BorderRadius.circular(18),
          border: Border.all(
              color: scheme.outlineVariant.withValues(alpha: 0.5)),
        ),
        child: Padding(
          padding: const EdgeInsets.all(12),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text('Add a custom index',
                  style: TextStyle(
                      fontSize: 12.5,
                      fontWeight: FontWeight.w700,
                      color: scheme.onSurface)),
              const SizedBox(height: 8),
              TextField(
                controller: _name,
                decoration: const InputDecoration(
                    isDense: true,
                    labelText: 'Name',
                    border: OutlineInputBorder()),
              ),
              const SizedBox(height: 8),
              TextField(
                controller: _url,
                keyboardType: TextInputType.url,
                decoration: const InputDecoration(
                    isDense: true,
                    labelText: 'Index URL (https://…index.json)',
                    border: OutlineInputBorder()),
              ),
              const SizedBox(height: 8),
              FilledButton.tonalIcon(
                onPressed: valid
                    ? () {
                        widget.onAdd(_name.text, _url.text);
                        _name.clear();
                        _url.clear();
                      }
                    : null,
                icon: const Icon(mi.Icons.add_rounded, size: 16),
                label: const Text('Add index'),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

/// One parsed #EXTINF channel of an IPTV playlist.
class IptvChannel {
  const IptvChannel(this.name, this.url, {this.offline = false});
  final String name;
  final String url;
  final bool offline;
}

/// v3.4.6.k — THE M3U PLAYLIST PARSER (Part_04 04:45): `#EXTM3U` bodies parse
/// into clean channel rows (name from `#EXTINF:-1 tvg-id="…" …,NAME`,
/// url = the next non-comment line). A `tvg-status="off"` / `offline` /
/// `down` attr marks the channel offline (the sheet's Hide offline filter).
List<IptvChannel> parseM3u(String body) {
  final out = <IptvChannel>[];
  var pendingName = '';
  var pendingOffline = false;
  for (var line in body.split('\n')) {
    line = line.trim();
    if (line.isEmpty) continue;
    if (line.startsWith('#EXTINF')) {
      final comma = line.lastIndexOf(',');
      pendingName = comma >= 0 && comma + 1 < line.length
          ? line.substring(comma + 1).trim()
          : '';
      final lower = line.toLowerCase();
      pendingOffline = lower.contains('tvg-status="off"') ||
          lower.contains('offline') && !line.toLowerCase().contains('online');
    } else if (line.startsWith('#')) {
      continue; // #EXTM3U / #EXTVLCOPT / #EXTGRP …
    } else if (pendingName.isNotEmpty || out.isEmpty) {
      out.add(IptvChannel(
          pendingName.isEmpty ? 'Channel ${out.length + 1}' : pendingName,
          line,
          offline: pendingOffline));
      pendingName = '';
      pendingOffline = false;
    }
  }
  return out;
}

/// v3.4.6.k — TRUE when a URL is an IPTV playlist link (parsed in-app, never
/// dumped raw into the WebView).
bool isM3uUrl(String url) {
  final u = url.toLowerCase();
  return u.endsWith('.m3u') || u.endsWith('.m3u8') ||
      (u.contains('.m3u?') || u.contains('.m3u8?'));
}

/// v3.4.6.k — THE IN-APP IPTV CHANNEL SHEET: a searchable, filterable list of
/// the playlist's channels — tapping one opens it straight in the native
/// AnantPlay Cinema Player (never a raw #EXTM3U text dump in the WebView).
class _IptvSheet extends StatefulWidget {
  const _IptvSheet({required this.playlistUrl});

  final String playlistUrl;

  @override
  State<_IptvSheet> createState() => _IptvSheetState();
}

class _IptvSheetState extends State<_IptvSheet> {
  List<IptvChannel> _channels = const [];
  String _error = '';
  String _query = '';
  bool _hideOffline = true;
  bool _loading = true;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    final result = await AnantPlay.instance.fetchUrl(widget.playlistUrl);
    if (!mounted) return;
    if (result.body.isEmpty) {
      setState(() {
        _loading = false;
        _error = result.error.isEmpty ? 'unreachable' : result.error;
      });
      return;
    }
    final channels = parseM3u(result.body);
    setState(() {
      _loading = false;
      _channels = channels;
      _error =
          channels.isEmpty ? 'no #EXTINF entries in this playlist' : '';
    });
  }

  void _play(IptvChannel ch) {
    ShellRootState.of(context)
        .pushPlayer(PlayRequest(url: ch.url, title: ch.name));
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final filtered = _channels
        .where((c) =>
            (!_hideOffline || !c.offline) &&
            (_query.isEmpty ||
                c.name.toLowerCase().contains(_query.toLowerCase())))
        .toList();
    return SizedBox(
      height: MediaQuery.sizeOf(context).height * 0.82,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(20, 16, 20, 6),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text('IPTV Channels',
                    style: TextStyle(
                        fontSize: 18,
                        fontWeight: FontWeight.w800,
                        color: scheme.onSurface)),
                const SizedBox(height: 4),
                Text(
                  '${_channels.isEmpty ? "" : "${filtered.length} of ${_channels.length} · "}'
                  'Sri Lanka IPTV Playlist — tap a channel to watch',
                  style:
                      TextStyle(fontSize: 12, color: scheme.onSurfaceVariant),
                ),
                const SizedBox(height: 10),
                Row(
                  children: [
                    Expanded(
                      child: TextField(
                        onChanged: (q) => setState(() => _query = q),
                        decoration: InputDecoration(
                          hintText: 'Search channels · නාලිකා සොයන්න',
                          prefixIcon: const Icon(mi.Icons.search_rounded,
                              size: 20),
                          isDense: true,
                          contentPadding: const EdgeInsets.symmetric(
                              horizontal: 12, vertical: 10),
                          border: OutlineInputBorder(
                            borderRadius: BorderRadius.circular(14),
                            borderSide: BorderSide.none,
                          ),
                          filled: true,
                          fillColor:
                              scheme.surfaceContainerHighest.withValues(
                                  alpha: 0.6),
                        ),
                      ),
                    ),
                    const SizedBox(width: 8),
                    FilterChip(
                      label: Text(
                          'Hide offline: ${_hideOffline ? 'On' : 'Off'}',
                          style: const TextStyle(fontSize: 11)),
                      selected: _hideOffline,
                      onSelected: (v) => setState(() => _hideOffline = v),
                    ),
                  ],
                ),
              ],
            ),
          ),
          Expanded(
            child: _loading
                ? const Center(child: CircularProgressIndicator())
                : _error.isNotEmpty
                    ? Center(
                        child: Padding(
                          padding: const EdgeInsets.all(24),
                          child: Text(_error,
                              textAlign: TextAlign.center,
                              style: TextStyle(
                                  color: scheme.onSurfaceVariant,
                                  fontSize: 13)),
                        ),
                      )
                    : ListView.builder(
                        padding: const EdgeInsets.fromLTRB(16, 4, 16, 20),
                        itemCount: filtered.length,
                        itemBuilder: (_, i) {
                          final ch = filtered[i];
                          return ListTile(
                            dense: true,
                            leading: Icon(
                                ch.offline
                                    ? mi.Icons.videocam_off_rounded
                                    : mi.Icons.live_tv_rounded,
                                size: 22,
                                color: ch.offline
                                    ? scheme.onSurfaceVariant
                                    : scheme.primary),
                            title: Text(ch.name,
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: const TextStyle(
                                    fontSize: 13.5,
                                    fontWeight: FontWeight.w600)),
                            trailing: Icon(mi.Icons.play_arrow_rounded,
                                size: 20, color: scheme.primary),
                            onTap: () {
                              Navigator.of(context).pop();
                              _play(ch);
                            },
                          );
                        },
                      ),
          ),
        ],
      ),
    );
  }
}

/// The floating dock: shows the newest sniffed stream with a 1-tap Play, the
/// NewZone Auto-Translate helper pill, and the shield badge (blocked
/// ad/tracker count) — Mornye glass over the page.
class _CaptureDock extends StatelessWidget {
  const _CaptureDock({
    required this.hits,
    required this.open,
    required this.onToggle,
    required this.onPlay,
    required this.onPlayAdFree,
    required this.onTranslate,
    this.yt,
  });

  final List<Map<dynamic, dynamic>> hits;
  final bool open;
  final Map<dynamic, dynamic>? yt;
  final VoidCallback onToggle;
  final void Function(String url, String title, String headers) onPlay;

  /// v3.4.6.k — the ZERO-AD YouTube lane: (streamUrl, title, captionUrl,
  /// sponsorSegments) — `▶ Play Ad-Free in Cinema`.
  final void Function(String url, String title, String? captionUrl,
      List<Map<dynamic, dynamic>>? segments) onPlayAdFree;
  final VoidCallback onTranslate;

  /// The `kind · host` label (v3.4.6.k: NEVER the full URL — the Part_04
  /// `strea…` truncation came from dumping the whole stream URL here).
  static String hostOf(String url) {
    if (url.isEmpty) return '';
    try {
      final u = Uri.parse(url);
      return u.host.isEmpty ? url : u.host;
    } on FormatException {
      return url.length > 26 ? url.substring(0, 26) : url;
    }
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final newest = hits.isEmpty ? null : hits.last;
    // v3.4.6.k — the ad-free YouTube payload replaces the sniffed row while
    // it is live (the ad-free lane IS the thing to play on a YouTube page).
    final yt = this.yt;
    final ytUrl = (yt?['url'] as String?) ?? '';
    final hasYt = ytUrl.isNotEmpty;
    return Material(
      color: scheme.surfaceContainerHigh.withValues(alpha: 0.9),
      borderRadius: BorderRadius.circular(22),
      clipBehavior: Clip.antiAlias,
      child: InkWell(
        onTap: onToggle,
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
          child: Row(
            children: [
              Icon(mi.Icons.bolt_rounded,
                  size: 20, color: scheme.primary),
              const SizedBox(width: 10),
              Expanded(
                child: hasYt
                    // v3.4.6.k — `▶ Play Ad-Free in Cinema`: the verified
                    // ad-free YouTube payload (stream + captions + segments).
                    ? GestureDetector(
                        onTap: () => onPlayAdFree(
                          ytUrl,
                          (yt?['title'] as String?) ?? '',
                          (yt?['captionUrl'] as String?) ?? '',
                          (yt?['segments'] as List?)
                                  ?.cast<Map<dynamic, dynamic>>().toList(),
                        ),
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              'Ad-free YouTube · ${yt?['quality'] ?? 'stream'}',
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                              style: TextStyle(
                                  color: scheme.onSurface,
                                  fontSize: 12.5,
                                  fontWeight: FontWeight.w600),
                            ),
                            const SizedBox(height: 2),
                            Text(
                              'Auto Sinhala subtitles · sponsor segments auto-skipped',
                              style: TextStyle(
                                  color: scheme.onSurfaceVariant,
                                  fontSize: 10.5),
                            ),
                          ],
                        ),
                      )
                    : newest == null
                        ? Text(
                            'Open a cinema site — sniffed streams appear here',
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: TextStyle(
                                color: scheme.onSurfaceVariant,
                                fontSize: 12.5),
                          )
                        : GestureDetector(
                            onTap: () => onPlay(
                              (newest['url'] ?? '') as String,
                              (newest['title'] ?? '') as String,
                              (newest['headers'] ?? '') as String,
                            ),
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Text(
                                  '${newest['kind'] ?? 'stream'} · ${hostOf((newest['url'] ?? '') as String)}',
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: TextStyle(
                                      color: scheme.onSurface,
                                      fontSize: 12.5,
                                      fontWeight: FontWeight.w600),
                                ),
                                const SizedBox(height: 2),
                                Text(
                                  'Tap to play in the AnantPlay Cinema Player',
                                  style: TextStyle(
                                      color: scheme.onSurfaceVariant,
                                      fontSize: 10.5),
                                ),
                              ],
                            ),
                          ),
              ),
              if (hasYt)
                // v3.4.6.k — THE GLOWING `▶ Play Ad-Free in Cinema` PILL.
                Container(
                  decoration: BoxDecoration(
                    borderRadius: BorderRadius.circular(22),
                    boxShadow: [
                      BoxShadow(
                        color: scheme.primary.withValues(alpha: 0.45),
                        blurRadius: 18,
                        spreadRadius: 1,
                      ),
                    ],
                  ),
                  child: FilledButton.tonalIcon(
                    icon:
                        const Icon(mi.Icons.play_arrow_rounded, size: 18),
                    label: const Text('Play Ad-Free in Cinema'),
                    onPressed: () => onPlayAdFree(
                      ytUrl,
                      (yt?['title'] as String?) ?? '',
                      (yt?['captionUrl'] as String?) ?? '',
                      (yt?['segments'] as List?)
                              ?.cast<Map<dynamic, dynamic>>().toList(),
                    ),
                  ),
                )
              else if (newest != null)
                // v3.4.6.g — THE GLOWING 1-TAP PILL: `Play in Cinema` with a
                // live accent glow (the exact stream, Referer + Cookie + UA
                // captured by StreamSniffer, opens the AnantPlay Cinema Player).
                Container(
                  decoration: BoxDecoration(
                    borderRadius: BorderRadius.circular(22),
                    boxShadow: [
                      BoxShadow(
                        color: scheme.primary.withValues(alpha: 0.45),
                        blurRadius: 18,
                        spreadRadius: 1,
                      ),
                    ],
                  ),
                  child: FilledButton.tonalIcon(
                    icon: const Icon(mi.Icons.play_arrow_rounded, size: 18),
                    label: const Text('Play in Cinema'),
                    onPressed: () => onPlay(
                      (newest['url'] ?? '') as String,
                      (newest['title'] ?? '') as String,
                      (newest['headers'] ?? '') as String,
                    ),
                  ),
                ),
              // v3.4.6.g — the NewZone Auto-Translate helper: grab or translate
              // Sinhala subtitles in 1–2 taps without leaving the page.
              IconButton(
                tooltip: 'Auto-Translate / grab Sinhala subs (NewZone)',
                icon: Icon(mi.Icons.translate_rounded,
                    size: 20, color: scheme.primary),
                onPressed: onTranslate,
              ),
              const SizedBox(width: 6),
              Icon(
                open
                    ? mi.Icons.keyboard_arrow_down_rounded
                    : mi.Icons.keyboard_arrow_up_rounded,
                color: scheme.onSurfaceVariant,
              ),
            ],
          ),
        ),
      ),
    );
  }
}

/// v3.4.6.m — THE FLOATING CIRCULAR VIDEO ▶ BUTTON: a 52 dp Liquid-Glass
/// play FAB anchored at the detected video element's top-right corner — a
/// frosted backdrop-blur circle (sigma 14) with a translucent white fill,
/// a thin light rim, a glowing accent play triangle
/// (Icons.play_arrow_rounded, scheme.primary, 26 dp), and a slow ~1.2 s
/// scale pulse (1.0 → 1.06) with a breathing accent glow, so it reads as
/// the one obvious "play this video" affordance over the page. The tap
/// routes through the SAME play lanes the capture dock owns
/// (_playSniffed / _playAdFree in the host state — never a new channel
/// method); the native side clears the button when the player opens.
class _VideoPlayFab extends StatefulWidget {
  const _VideoPlayFab({required this.onTap});

  final VoidCallback onTap;

  @override
  State<_VideoPlayFab> createState() => _VideoPlayFabState();
}

class _VideoPlayFabState extends State<_VideoPlayFab>
    with SingleTickerProviderStateMixin {
  /// The slow pulse (repeats forward+reverse for the whole FAB lifetime).
  late final AnimationController _pulse = AnimationController(
    vsync: this,
    duration: const Duration(milliseconds: 1200),
  )..repeat(reverse: true);

  @override
  void dispose() {
    _pulse.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final bool dark = Theme.of(context).brightness == Brightness.dark;
    return GestureDetector(
      onTap: widget.onTap,
      child: AnimatedBuilder(
        animation: _pulse,
        builder: (context, child) {
          final t = Curves.easeInOut.transform(_pulse.value);
          return Transform.scale(
            scale: 1.0 + 0.06 * t,
            child: Container(
              width: 52,
              height: 52,
              // the breathing accent glow (the dock's glowing pills idiom)
              decoration: BoxDecoration(
                shape: BoxShape.circle,
                boxShadow: [
                  BoxShadow(
                    color: scheme.primary
                        .withValues(alpha: 0.25 + 0.30 * t),
                    blurRadius: 18 + 6 * t,
                    spreadRadius: 1,
                  ),
                ],
              ),
              child: child,
            ),
          );
        },
        child: ClipOval(
          // the frosted Liquid-Glass circle (the app's glass idiom: a
          // backdrop blur clipped to the shape over a translucent fill)
          child: BackdropFilter(
            filter: ImageFilter.blur(sigmaX: 14, sigmaY: 14),
            child: Container(
              width: 52,
              height: 52,
              alignment: Alignment.center,
              decoration: BoxDecoration(
                shape: BoxShape.circle,
                color: dark
                    ? Colors.white.withValues(alpha: 0.16)
                    : Colors.white.withValues(alpha: 0.55),
                // the thin light rim
                border: Border.all(
                    color: Colors.white.withValues(alpha: 0.5), width: 0.8),
              ),
              child: Icon(mi.Icons.play_arrow_rounded,
                  size: 26, color: scheme.primary),
            ),
          ),
        ),
      ),
    );
  }
}

/// v3.5.0.a FIX (TRAP #1) — A COMPACT GLASS ACTION CHIP for the browser bar
/// (icon + optional 11 dp label). One shape for the [N] pill, the ghost-tab
/// switch and the full-screen toggle, so the bar never re-flows between them.
class _BarChip extends StatelessWidget {
  const _BarChip({
    super.key,
    required this.tooltip,
    required this.icon,
    required this.label,
    required this.accent,
    required this.onTap,
  });

  final String tooltip;
  final IconData icon;
  final String label;
  final bool accent;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final fg = accent ? scheme.onPrimaryContainer : scheme.onSurface;
    return Tooltip(
      message: tooltip,
      child: InkWell(
        borderRadius: BorderRadius.circular(14),
        onTap: onTap,
        child: Container(
          padding: EdgeInsets.symmetric(
              horizontal: label.isEmpty ? 8 : 9, vertical: 7),
          decoration: BoxDecoration(
            color: accent
                ? scheme.primaryContainer
                : scheme.primaryContainer.withValues(alpha: 0.45),
            borderRadius: BorderRadius.circular(14),
          ),
          child: Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              Icon(icon, size: 17, color: fg),
              if (label.isNotEmpty) ...[
                const SizedBox(width: 4),
                Text(
                  label,
                  maxLines: 1,
                  style: TextStyle(
                    fontSize: 11,
                    fontWeight: FontWeight.w800,
                    color: fg,
                    letterSpacing: 0.2,
                  ),
                ),
              ],
            ],
          ),
        ),
      ),
    );
  }
}

/// v3.5.0.a FIX (TRAP #1c) — THE TRANSLUCENT FULL-SCREEN EXIT PILL. The
/// headless native view never builds its Java pill, so this capsule is the one
/// reachable exit back to the chrome + the bottom navigation.
class _FullscreenExitPill extends StatelessWidget {
  const _FullscreenExitPill({required this.onTap});

  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    return Material(
      color: Colors.black.withValues(alpha: 0.42),
      borderRadius: BorderRadius.circular(18),
      child: InkWell(
        borderRadius: BorderRadius.circular(18),
        onTap: onTap,
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 7),
          child: Row(
            mainAxisSize: MainAxisSize.min,
            children: const [
              Icon(mi.Icons.fullscreen_exit_rounded,
                  size: 16, color: Color(0xCCFFFFFF)),
              SizedBox(width: 5),
              Text(
                'Exit',
                style: TextStyle(
                  fontSize: 12,
                  fontWeight: FontWeight.w700,
                  color: Color(0xCCFFFFFF),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

/// v3.5.0.a FIX (TRAP #1) — THE TAB SWITCHER SHEET. Mirrors the native
/// showTabSheet contract exactly (+ New Tab · + New Ghost Tab · per-tab
/// switch/close · close all) on the surface the user can actually see.
class _TabSwitcherSheet extends StatelessWidget {
  const _TabSwitcherSheet({
    required this.state,
    required this.onNewTab,
    required this.onNewGhost,
    required this.onSwitch,
    required this.onClose,
    required this.onCloseAll,
  });

  final BrowserTabState state;
  final VoidCallback onNewTab;
  final VoidCallback onNewGhost;
  final ValueChanged<int> onSwitch;
  final ValueChanged<int> onClose;
  final VoidCallback onCloseAll;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return SafeArea(
      top: false,
      child: Padding(
        padding: const EdgeInsets.fromLTRB(16, 10, 16, 10),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Text(
              'Tabs · unlimited · ghost isolation',
              style: TextStyle(
                fontSize: 13,
                fontWeight: FontWeight.w700,
                color: scheme.onSurfaceVariant,
              ),
            ),
            const SizedBox(height: 8),
            Row(
              children: [
                Expanded(
                  child: TextButton.icon(
                    key: const ValueKey('tab-sheet-new'),
                    onPressed: onNewTab,
                    icon: Icon(mi.Icons.add_rounded,
                        size: 18, color: scheme.primary),
                    label: const Text('+ New Tab',
                        style: TextStyle(fontSize: 13)),
                  ),
                ),
                Expanded(
                  child: TextButton.icon(
                    key: const ValueKey('tab-sheet-new-ghost'),
                    onPressed: onNewGhost,
                    icon: Icon(mi.Icons.lock_outline_rounded,
                        size: 18, color: scheme.primary),
                    label: const Text('+ New Ghost Tab',
                        style: TextStyle(fontSize: 13)),
                  ),
                ),
              ],
            ),
            const Divider(height: 10),
            if (state.tabs.isEmpty)
              Padding(
                padding: const EdgeInsets.symmetric(vertical: 18),
                child: Text(
                  'No tabs yet — open one above.',
                  textAlign: TextAlign.center,
                  style: TextStyle(
                      fontSize: 12.5, color: scheme.onSurfaceVariant),
                ),
              ),
            Flexible(
              child: ListView.builder(
                shrinkWrap: true,
                itemCount: state.tabs.length,
                itemBuilder: (context, i) {
                  final t = state.tabs[i];
                  final active = i == state.active;
                  return Container(
                    margin: const EdgeInsets.only(bottom: 6),
                    decoration: BoxDecoration(
                      color: active
                          ? scheme.primaryContainer.withValues(alpha: 0.6)
                          : scheme.surfaceContainerHighest,
                      borderRadius: BorderRadius.circular(12),
                    ),
                    child: InkWell(
                      borderRadius: BorderRadius.circular(12),
                      onTap: () => onSwitch(i),
                      child: Padding(
                        padding: const EdgeInsets.fromLTRB(10, 4, 4, 4),
                        child: Row(
                          children: [
                            Icon(
                              t.ghost
                                  ? mi.Icons.lock_outline_rounded
                                  : mi.Icons.public_rounded,
                              size: 17,
                              color: active
                                  ? scheme.primary
                                  : scheme.onSurfaceVariant,
                            ),
                            const SizedBox(width: 8),
                            Expanded(
                              child: Text(
                                '${t.ghost ? 'Ghost · ' : ''}${t.label}',
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: TextStyle(
                                  fontSize: 13,
                                  fontWeight:
                                      active ? FontWeight.w700 : FontWeight.w500,
                                  color: scheme.onSurface,
                                ),
                              ),
                            ),
                            IconButton(
                              tooltip: 'Close tab',
                              icon: Icon(mi.Icons.close_rounded,
                                  size: 17, color: scheme.onSurfaceVariant),
                              onPressed: () => onClose(i),
                            ),
                          ],
                        ),
                      ),
                    ),
                  );
                },
              ),
            ),
            TextButton.icon(
              key: const ValueKey('tab-sheet-close-all'),
              onPressed: onCloseAll,
              icon: Icon(mi.Icons.delete_sweep_rounded,
                  size: 18, color: scheme.error),
              label: Text(
                'Close all tabs',
                style: TextStyle(fontSize: 13, color: scheme.error),
              ),
            ),
          ],
        ),
      ),
    );
  }
}
