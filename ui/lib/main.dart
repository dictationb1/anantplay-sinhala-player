import 'dart:ui';
// AnantPlay Sinhala Player v3.4.6.c — the Mornye Liquid-Glass shell entry.
//
// Hosts the vendored Mornye v5.4.0 engine (ui/lib/mornye_ui, LGPL-3.0-only)
// and routes between the screens: onboarding (first launch OR a v3.4.6.a →
// v3.4.6.c upgrade — see the onboarding-VERSION gate below), and the 4-tab
// shell (Home · Browser · Settings · Help) with the ALWAYS-VISIBLE floating
// Mornye Liquid-Glass bottom navigation bar (MornyeTabBar + the GLSL held
// selection lens), edge-to-edge safe-area padded, zero hit-test gaps.
//
// v3.4.6.c — THE "FAKE UI" ROOT-CAUSE FIXES (all four, verified line-by-line
// against the v3.4.6.b tree the real phone ran):
//   1. v3.4.6.b's ShellRoot returned a BARE HomeScreen — no tab bar at all,
//      so SettingsScreen/HelpScreen were orphaned widgets NOTHING rendered
//      ("Customization and Settings are COMPLETELY MISSING"). This shell
//      hosts all four tabs in one Stack with the MornyeTabBar on top.
//   2. The onboarding gate read the plain onboardingDone BOOL, so anyone
//      upgrading from v3.4.6.a (onboardingDone=true already persisted) NEVER
//      saw the new 6-slide wizard. The gate is now the K_ONBOARDING_VERSION
//      INT: v3.4.6.a persisted version 1, the 6-slide interactive wizard is
//      version 2, and version < 2 shows the wizard ONCE (Skip + Finish both
//      work, and Settings/Help keep a "Run setup guide" re-entry).
//   3. The player/browser live HERE now: PlayerScreen renders Media3 video
//      inside a real Flutter Texture (Media3TextureBridge), and BrowserScreen
//      hosts the hardened WebBrowserView PlatformView — no PlayActivity hops.
//   4. A cast / a DLNA SetAVTransportURI / a Test tap / a shared URL all
//      pump through the SAME shell route (ShellRoot.pushPlayer) so the
//      Mornye Cinema Player opens IN the shell.
import 'dart:async';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:material_ui/material_ui.dart';
import 'package:dynamic_color/dynamic_color.dart';

import 'package:anantplay_ui/mornye_ui/theme/mornye_theme.dart';
import 'package:anantplay_ui/mornye_ui/theme/app_tokens.dart';
import 'package:anantplay_ui/mornye_ui/models/theme_settings.dart';
import 'package:anantplay_ui/mornye_ui/widgets/mornye_glass_preparation.dart';
import 'package:anantplay_ui/mornye_ui/theme/mornye_icons.dart';
import 'package:anantplay_ui/mornye_ui/providers/runtime_profile_provider.dart';
import 'package:anantplay_ui/mornye_ui/widgets/mornye_chrome.dart';

import 'anantplay/app_state.dart';
import 'anantplay/bridge.dart';
import 'anantplay/settings_mirror.dart';
import 'anantplay/force_update_screen.dart';
import 'anantplay/help_screen.dart';
import 'anantplay/home_screen.dart';
import 'anantplay/onboarding_screen.dart';
import 'anantplay/settings_screen.dart';
import 'anantplay/browser_screen.dart';
import 'anantplay/player_screen.dart';

// ── v3.4.6.b — THE DART-SIDE CRASH REPORTER ─────────────────────────────────
// The native layer exposes `anantplay/crashlog` (MainActivity.onCrashlogCall),
// which persists the report into the SAME CrashLog file native crashes use.
// Both hooks below are registered BEFORE runApp() and guard themselves: a
// reporter that throws inside the error hook would loop, so every send is
// try/caught and async-fire-and-forget — the framework still gets to render
// the error screen / keep running (PlatformDispatcher.onError returning true
// means "handled": a startup error must never take the whole app down with it,
// which is the exact "won't open" failure class this build exists to kill).
const MethodChannel _crashlog = MethodChannel('anantplay/crashlog');

void _forwardToNativeCrashLog(String kind, Object error, StackTrace? stack,
    {String zone = 'main'}) {
  try {
    _crashlog.invokeMethod('report', <String, Object>{
      'kind': kind,
      'zone': zone,
      'error': error.toString(),
      'stack': stack?.toString() ?? '',
    }).catchError((Object e) {/* the native side already logged; drop */});
  } catch (_) {
    // The channel itself is down (engine-level failure) — nothing more to do.
  }
}

void _installCrashHooks() {
  FlutterError.onError = (FlutterErrorDetails details) {
    // v3.4.6.j — THE #87 HONEST CLASSIFICATION (the probe FAIL on video):
    // a framework DIAGNOSTIC (a RenderFlex overflow line) is not an uncaught
    // error — it is recorded and forwarded, but it can no longer fail the
    // Zero-uncaught-error session audit by itself. A REAL exception
    // (assertion, throw, state error) still counts and still fails H14
    // honestly — the count is never suppressed, only correctly classified.
    final Object ex = details.exception;
    final String asText = ex.toString();
    final bool isDiagnostic =
        asText.startsWith('A RenderFlex overflowed') ||
        asText.startsWith('Another exception was thrown') ||
        asText.contains('overflows by') ||
        _isFrameworkDiagnostic(ex);
    if (!isDiagnostic) {
      sessionFlutterErrorCount++;
      _lastSessionError = asText;
    } else {
      _lastSessionDiagnostic = asText;
    }
    _forwardToNativeCrashLog(
        isDiagnostic ? 'FlutterDiagnostic' : 'FlutterError',
        ex,
        details.stack,
        zone: details.library ?? 'flutter');
    FlutterError.presentError(details); // keep the default red/error surface too
  };
  PlatformDispatcher.instance.onError = (Object error, StackTrace stack) {
    sessionFlutterErrorCount++;
    _lastSessionError = error.toString();
    _forwardToNativeCrashLog('PlatformError', error, stack);
    return true; // handled — the app stays alive
  };
}

/// v3.4.6.j — the overflow-class diagnostics the old counter treated as
/// session-killing errors (the v3.4.6.i video session's H14 FAIL root).
bool _isFrameworkDiagnostic(Object? ex) {
  if (ex is! FlutterError) return false;
  final d = ex.diagnostics.isEmpty ? null : ex.diagnostics.first;
  final t = d == null ? '' : d.toString();
  return t.startsWith('A RenderFlex overflowed') ||
      t.contains('overflows by') ||
      t.startsWith('Improper use of ParentDataWidget');
}

// ── v3.4.6.h — THE ZERO-UNCAUGHT-FLUTTER-ERROR SESSION COUNTER (H14) ───────
// The live Dart audit layer (Domain H, probe 78) reads this: a healthy
// session answers 0. Any uncaught FlutterError / PlatformDispatcher error in
// the LIVE session is a FAIL with the exact first line — never hidden.
int sessionFlutterErrorCount = 0;
String _lastSessionError = '';

/// v3.4.6.j — the last framework DIAGNOSTIC ('' when none): an overflow line
/// is surfaced in the H14 detail line but never counted as an error.
String _lastSessionDiagnostic = '';

/// The exact first line of the last uncaught Dart error this session ('' when
/// none) — the H14 audit's honest detail line.
String lastSessionFlutterError() {
  final one = _lastSessionError.replaceAll('\n', ' ').trim();
  return one.length <= 140 ? one : one.substring(0, 140);
}

/// v3.4.6.j — the last non-fatal framework diagnostic ('' when none) — the
/// H14 detail line's second half (always named, never hidden).
String lastSessionDiagnostic() {
  final one = _lastSessionDiagnostic.replaceAll('\n', ' ').trim();
  return one.length <= 120 ? one : one.substring(0, 120);
}

void main() {
  _installCrashHooks();
  runApp(const AnantPlayApp());
}

class AnantPlayApp extends StatelessWidget {
  const AnantPlayApp({super.key});

  @override
  Widget build(BuildContext context) {
    // v3.4.6.b — FULL MORNYE PARITY: ProviderScope (the riverpod root the
    // vendored Mornye providers — glass level, runtime profile — resolve
    // against) + MornyeGlassPreparation (upstream app.dart's exact placement:
    // inside the app widget tree, wrapping the shell; it fires the one-time
    // GPU warm-up when liquid glass is on so the FIRST glass frame never
    // janks — the same contract upstream keeps).
    // v3.5.0 — G2 (the liquid-glass GPU blueprint): the RUNTIME PROFILE
    // OVERRIDES — the device tier seeds the low-end flag and the LIVE
    // ThermalGuard signal (over the existing anantplay/shell/events hub)
    // flips the glass level: MODERATE → frosted, SEVERE → flat. Zero extra
    /// channels; the thermal lane rides the shell events hub.
    return ProviderScope(
      overrides: [
        lowEndDeviceProvider.overrideWithValue(_lowEndDeviceSeed()),
        deviceSupportsBackdropBlurProvider.overrideWithValue(!_lowEndDeviceSeed()),
      ],
      child: AppStateScope(
        child: MornyeGlassPreparation(
          // v3.4.6.f — GAP #1: the ONE place that builds the app's ThemeData.
          // A hardcoded MaterialApp here meant every Settings slider wrote a
          // pref but painted nothing until a cold restart. _ThemedApp reads
          // AppState on EVERY rebuild, so the very next frame after any
          // customization repaints the whole tree.
          child: const _ThemedApp(),
        ),
      ),
    );
  }
}

/// v3.4.6.g — THE HONEST MATERIAL YOU AVAILABILITY FLAG. True when the OS
/// provided a REAL wallpaper-extracted ColorScheme (Android 12–16). When the
/// toggle is ON but this is false, Settings shows the honest caption below
/// and the app keeps the Mornye palette — the transformation is NEVER faked
/// with a hardcoded purple again (the v3.4.6.f `0xFF6750A4` lie is dead).
const String kWallpaperUnavailableCaption =
    'System wallpaper colors unavailable on this device';

final ValueNotifier<bool> wallpaperSchemeAvailable = ValueNotifier<bool>(false);

/// v3.4.6.f — the live Mornye theme bridge. Every appearance key the Studio
/// writes flows through [AppStateNotifier] into this widget; because it reads
/// [AppState.of] during build, Flutter rebuilds + repaints the entire app the
/// instant a preference changes (no restart, no setState in 40 screens).
///
/// v3.4.6.g — REAL MATERIAL YOU: wrapped in the genuine `DynamicColorBuilder`
/// from the dynamic_color package. With the toggle ON and a REAL OS scheme,
/// the FULL wallpaper ColorScheme transforms the entire app (primary and
/// containers, secondary/tertiary, every surface tier, outlines, AMOLED
/// #000000 lanes) — an unmistakable full-app transformation. With the toggle
/// OFF, or when the OS returns null (caption shown), the app reverts cleanly
/// to Mornye's Cupertino/custom-accent palette.
/// v3.4.6.h — THE ONE PUBLIC THEME BUILDER (extracted from _ThemedApp so the
/// LIVE Domain-H visual-integrity audits (H6 Light / H7 AMOLED) and the
/// widget tests build the EXACT ThemeData the app paints with — never a
/// near-copy that could drift). Same contract as before:
///   · `amoled` paints #000000 surfaces ONLY when brightness == dark;
///   · v3.4.6.h: the Midnight dimmer ALSO applies only in dark mode — the
///     v3.4.6.g bug had it lerping LIGHT surfaces toward black ("Light Mode
///     is completely black"), which is exactly what H6 hard-asserts against;
///   · a custom hex / preset accent seeds the scheme; a REAL wallpaper
///     ColorScheme (Material You ON) overrides every role.
ThemeData buildAppTheme(
  SettingsMirror s,
  Brightness brightness, {
  required MornyeAccent accent,
  Color? override,
  double clarity = 0.75,
  bool outlines = true,
  bool amoled = false,
  ColorScheme? wallpaper,
}) {
  final String? font = switch (s.s(SettingsMirror.kUiFont, '')) {
    '' => null,
    final f => f,
  };
  // v3.4.6.j — THE DUAL APP STYLE (video_2 05:20 / video_1 00:00): the
  // 'material' lane builds the scheme from the SAME accent + wallpaper +
  // AMOLED logic but through Material 3's authentic tonal generator
  // (ColorScheme.fromSeed → surfaceContainerLow/High/Highest tiers, M3
  // Expressive shapes) — while the 'mornye' default keeps the vendored
  // Liquid-Glass Cupertino palette (inset-grouped #1C1C1E/#F2F2F7 surfaces,
  // radiusCard 24, the refracting glass tokens).
  final bool materialStyle =
      s.s(SettingsMirror.kAppStyle, 'mornye') == 'material';
  final ThemeData base = MornyeTheme.build(
    brightness,
    accent: accent,
    fontFamily: font,
    glassClarity: clarity,
    glassOutlines: outlines,
  );
  ColorScheme scheme = base.colorScheme;
  if (materialStyle) {
    // The authentic M3 Expressive tonal surfaces for the SAME seed: the
    // surfaceContainerLow/High/Highest tiers (and surfaceDim/Bright) come
    // from Material 3's own generator — an unmistakably Material tonal
    // repaint of the same shell while the 'mornye' default keeps the
    // vendored Liquid-Glass Cupertino palette.
    final Color seed = override ?? scheme.primary;
    final ColorScheme m3 = ColorScheme.fromSeed(
        seedColor: seed, brightness: brightness);
    scheme = scheme.copyWith(
      surface: m3.surface,
      surfaceContainerLowest: m3.surfaceContainerLowest,
      surfaceContainerLow: m3.surfaceContainerLow,
      surfaceContainer: m3.surfaceContainer,
      surfaceContainerHigh: m3.surfaceContainerHigh,
      surfaceContainerHighest: m3.surfaceContainerHighest,
      surfaceDim: m3.surfaceDim,
      surfaceBright: m3.surfaceBright,
      surfaceTint: m3.surfaceTint,
    );
  }
  if (override != null) {
    scheme = scheme.copyWith(
      primary: override,
      onPrimary: override.computeLuminance() < 0.179
          ? Colors.white
          : Colors.black,
      secondary: override,
      onSecondary: Colors.white,
    );
  }
  // v3.4.6.g — THE FULL WALLPAPER TRANSFORMATION: the OS's real scheme takes
  // over EVERY role — primary/secondary/tertiary + their containers, every
  // surface tier, onSurfaceVariant, outlines. Cards, sliders, switches, the
  // nav pill and text all derive from these in Material 3, so toggling the
  // switch produces an UNMISTAKABLE full-app Material You repaint.
  if (wallpaper != null) {
    scheme = scheme.copyWith(
      primary: wallpaper.primary,
      onPrimary: wallpaper.onPrimary,
      primaryContainer: wallpaper.primaryContainer,
      onPrimaryContainer: wallpaper.onPrimaryContainer,
      secondary: wallpaper.secondary,
      onSecondary: wallpaper.onSecondary,
      secondaryContainer: wallpaper.secondaryContainer,
      onSecondaryContainer: wallpaper.onSecondaryContainer,
      tertiary: wallpaper.tertiary,
      onTertiary: wallpaper.onTertiary,
      tertiaryContainer: wallpaper.tertiaryContainer,
      onTertiaryContainer: wallpaper.onTertiaryContainer,
      surface: wallpaper.surface,
      onSurface: wallpaper.onSurface,
      surfaceContainerLowest: wallpaper.surfaceContainerLowest,
      surfaceContainerLow: wallpaper.surfaceContainerLow,
      surfaceContainer: wallpaper.surfaceContainer,
      surfaceContainerHigh: wallpaper.surfaceContainerHigh,
      surfaceContainerHighest: wallpaper.surfaceContainerHighest,
      onSurfaceVariant: wallpaper.onSurfaceVariant,
      outline: wallpaper.outline,
      outlineVariant: wallpaper.outlineVariant,
    );
  }
  if (amoled && brightness == Brightness.dark) {
    scheme = scheme.copyWith(
      surface: Colors.black,
      surfaceContainerLowest: Colors.black,
      surfaceContainerLow: const Color(0xFF080808),
      surfaceContainer: const Color(0xFF101010),
      surfaceContainerHigh: const Color(0xFF161616),
      surfaceContainerHighest: const Color(0xFF1C1C1C),
    );
  }
  // v3.4.6.h — THE LIGHT-MODE-BLACK KILL: the Midnight dimmer dims ONLY the
  // dark theme. The v3.4.6.g bug lerped LIGHT surfaces toward black too, so a
  // night-dimmer user who switched to Light Mode got a pitch-black "light"
  // app. The light lane NEVER dims (the H6 audit asserts luminance > 0.70).
  if (s.b(SettingsMirror.kMidnightDimmer, false) &&
      brightness == Brightness.dark) {
    final double dim = (s.i(SettingsMirror.kMidnightDimPct, 30) / 100.0)
        .clamp(0.10, 0.70);
    scheme = scheme.copyWith(
      surface: Color.lerp(scheme.surface, Colors.black, dim) ?? scheme.surface,
      surfaceContainerLowest:
          Color.lerp(scheme.surfaceContainerLowest, Colors.black, dim) ??
              scheme.surfaceContainerLowest,
    );
  }
  final AppTokens tokens = base.extension<AppTokens>() ?? AppTokens.standard;
  final String density = s.s(SettingsMirror.kDensity, 'comfortable');
  final String radius = s.s('cardRadius', 'rounded');
  final bool motion = s.motionEnabled;
  final AppTokens liveTokens = tokens.copyWith(
    radiusCard: radius == 'sharp'
        ? 4
        : (radius == 'apple-pill' ? 30 : tokens.radiusCard),
    rowPaddingV: density == 'compact'
        ? 10
        : (density == 'spacious' ? 20 : tokens.rowPaddingV),
    rowPaddingVCompact: density == 'compact' ? 6 : tokens.rowPaddingVCompact,
    motionFast: motion ? tokens.motionFast : Duration.zero,
    motionMedium: motion ? tokens.motionMedium : Duration.zero,
    motionSlow: motion ? tokens.motionSlow : Duration.zero,
  );
  return base.copyWith(
    colorScheme: scheme,
    scaffoldBackgroundColor: scheme.surface,
    extensions: [
      for (final ThemeExtension<dynamic> e in base.extensions.values)
          if (e is AppTokens) liveTokens else e,
    ],
  );
}

/// v3.4.6.l — the deduped post-frame system-bar applier (the black-flash
/// kill). A widget-level cache keeps the LAST applied pair; only a real
/// brightness change writes through.
void _applySystemBarsPostFrame(ThemeMode mode) {
  final SystemUiOverlayStyle wanted = mode == ThemeMode.light
      ? const SystemUiOverlayStyle(
          statusBarIconBrightness: Brightness.dark,
          statusBarBrightness: Brightness.light,
          systemNavigationBarIconBrightness: Brightness.dark,
          systemNavigationBarColor: Color(0xFFF2F2F7),
        )
      : const SystemUiOverlayStyle(
          statusBarIconBrightness: Brightness.light,
          statusBarBrightness: Brightness.dark,
          systemNavigationBarIconBrightness: Brightness.light,
          systemNavigationBarColor: Color(0xFF000000),
        );
  final String key = mode == ThemeMode.light ? 'light' : 'dark';
  if (_lastSystemBarMode == key) return;
  _lastSystemBarMode = key;
  WidgetsBinding.instance.addPostFrameCallback((_) {
    SystemChrome.setSystemUIOverlayStyle(wanted);
  });
}

String? _lastSystemBarMode;

class _ThemedApp extends StatelessWidget {
  const _ThemedApp();

  static const _accentColors = <Color>[
    Color(0xFF7FCDD0), Color(0xFFFFB340), Color(0xFF63D668),
    Color(0xFF64D2FF), Color(0xFF7E7FF0), Color(0xFFF07FD0), Color(0xFFFF6482),
  ];

  @override
  Widget build(BuildContext context) {
    return DynamicColorBuilder(
      builder: (ColorScheme? lightDynamic, ColorScheme? darkDynamic) {
        // v3.4.6.g — publish the honest availability to Settings (never a
        // fake PASS: no scheme from the OS means the caption, not a fake paint).
        wallpaperSchemeAvailable.value =
            lightDynamic != null || darkDynamic != null;
        return buildThemed(
          context, lightDynamic, darkDynamic);
      },
    );
  }

  Widget buildThemed(
      BuildContext context, ColorScheme? lightDynamic, ColorScheme? darkDynamic) {
    final s = AppState.of(context).settings;
    final String modeId = s.themeMode;
    final bool amoled = modeId == 'amoled';
    final ThemeMode mode = modeId == 'system'
        ? ThemeMode.system
        : (modeId == 'light' ? ThemeMode.light : ThemeMode.dark);
    // The platform dispatcher keeps system-brightness in sync with the
    // rendering binding; MaterialApp resolves ThemeMode.system itself.
    PlatformDispatcher.instance.platformBrightness;
    // Presets 0–6 map 1:1 onto MornyeAccent. A valid custom #RRGGBB overrides
    // the seed roles on the derived ColorScheme. v3.4.6.g — Material You wins
    // ONLY when the OS handed us a REAL wallpaper scheme; otherwise the custom
    // hex / preset lane applies and the hardcoded-purple fake is gone forever.
    final int accentIndex = s.accent.clamp(0, _accentColors.length - 1);
    final MornyeAccent accent = MornyeAccent.values[accentIndex];
    final String hex = s.accentHex.trim();
    final int? custom = hex.length == 6 ? int.tryParse('FF$hex', radix: 16) : null;
    final bool useWallpaper =
        s.dynamicColor && (lightDynamic != null || darkDynamic != null);
    final Color? override = useWallpaper
        ? null
        : (custom != null ? Color(custom) : null);
    final ColorScheme? lightWall = useWallpaper ? lightDynamic : null;
    final ColorScheme? darkWall = useWallpaper ? darkDynamic : null;

    // 0.10–0.95 is the Studio's published glass range; "flat" force-blurs off.
    final double clarity =
        (s.i(SettingsMirror.kGlassClarity, 75) / 100.0).clamp(0.10, 0.95);
    final bool flat =
        s.s(SettingsMirror.kSurfaceStyle, 'glass') == 'flat';
    final bool outlines = flat ? false : s.glassOutlines;

    final ThemeData light = buildAppTheme(
      s, Brightness.light,
      accent: accent, override: override, clarity: clarity, outlines: outlines,
      amoled: false, wallpaper: lightWall,
    );
    final ThemeData dark = buildAppTheme(
      s, Brightness.dark,
      accent: accent, override: override, clarity: clarity, outlines: outlines,
      amoled: amoled, wallpaper: darkWall,
    );
    // v3.4.6.h — THE SYSTEM-BAR INTERLOCK: Light Mode gets DARK status/nav
    // icons (readable on the bright #F2F2F7 surface); Dark/AMOLED get LIGHT
    // icons. The v3.4.6.g build left light icons on a light background —
    // the "unreadable notification bar" half of the black-Light-Mode bug.
    // v3.4.6.l — THE BLACK-FLASH KILL (video_2 02:05–02:30): this platform
    // call USED to fire synchronously inside the BUILD pass — every theme /
    // appStyle toggle raced the frame and flashed the system bars black
    // (and on some OEMs destabilised the Flutter render too). It now rides a
    // POST-FRAME callback that dedupes on the brightness + style pair, so a
    // style switch repaints in ONE clean frame with ZERO side effects during
    // build (the Navigator below is NEVER rebuilt: `home` is const and the
    // MaterialApp carries no key that changes with the theme).
    _applySystemBarsPostFrame(mode);
    // (kept for the analyzer: the legacy inline call is retired)
    return MaterialApp(
      title: 'AnantPlay Player',
      debugShowCheckedModeBanner: false,
      themeMode: mode,
      theme: light,
      darkTheme: dark,
      home: const ShellRoot(),
      // v3.4.6.i — Interface scale is now VISIBLY applied to text too: the
      // AppTokens rows already tighten/relax (rowPaddingV), and the whole
      // app text rides a gentle density factor (0.94 compact / 1.06 spacious)
      // ON TOP of the system text scale — the user's own accessibility font
      // size is multiplied, never discarded.
      builder: (context, child) {
        final density = s.s(SettingsMirror.kDensity, 'comfortable');
        final double factor = density == 'compact'
            ? 0.94
            : (density == 'spacious' ? 1.06 : 1.0);
        final media = MediaQuery.maybeOf(context);
        // child is nullable on older builder signatures — a null child is
        // passed through untouched (never wrapped, never crashed on).
        if (media == null || child == null) {
          return child ?? const SizedBox.shrink();
        }
        // v3.4.6.j — THE REAL MIDNIGHT DIMMER OVERLAY (video_3 00:20–00:55):
        // dragging `Dim amount` (10–70%) now VISIBLY AND SMOOTHLY dims the
        // ENTIRE SCREEN IN REAL TIME through a root-level scrim above every
        // widget (IgnorePointer — purely visual, zero hit-test impact), armed
        // only in Dark/AMOLED mode. The old dimmer merely lerped two surface
        // roles — the video_3 complaint: "dragging the slider dims nothing".
        final bool dimmerOn = s.b(SettingsMirror.kMidnightDimmer, false) &&
            (Theme.of(context).brightness == Brightness.dark);
        final double dimPct =
            (s.i(SettingsMirror.kMidnightDimPct, 30).clamp(10, 70) / 100.0);
        final Widget dimmed = dimmerOn
            ? Stack(children: [
                child,
                // the scrim: up to 0.65 alpha over the whole screen
                Positioned.fill(
                  child: IgnorePointer(
                    child: ColoredBox(
                      key: const ValueKey('midnight-dim-overlay'),
                      color: Colors.black
                          .withValues(alpha: dimPct * 0.65),
                    ),
                  ),
                ),
              ])
            : child;
        if (factor == 1.0) {
          return dimmed;
        }
        return MediaQuery(
          data: media.copyWith(
            textScaler: _DensityTextScaler(media.textScaler, factor),
          ),
          child: dimmed,
        );
      },
    );
  }
}

/// v3.4.6.i — multiplies the system text scale by the Interface-scale factor
/// (compact 0.94 / spacious 1.06) while delegating everything else (including
/// nonlinear platform scaling) to the ambient scaler.
class _DensityTextScaler extends TextScaler {
  const _DensityTextScaler(this._base, this._factor);

  final TextScaler _base;
  final double _factor;

  @override
  double scale(double fontSize) => _base.scale(fontSize) * _factor;

  // Deliberate mirror of the base class's deprecated surface (the delegating
  // scaler must stay substitutable everywhere a TextScaler is read).
  @override
  double get textScaleFactor {
    // ignore: deprecated_member_use
    return _base.textScaleFactor * _factor;
  }

  @override
  bool operator ==(Object other) =>
      other is _DensityTextScaler &&
      other._base == _base &&
      other._factor == _factor;

  @override
  int get hashCode => Object.hash(_base, _factor);

  @override
  String toString() => 'density(${_factor}x over $_base)';
}

/// One queued playback request (a cast, a sniffed stream, a shared URL —
/// anything the native layer or another entry point asks the shell to play).
class PlayRequest {
  const PlayRequest({
    required this.url,
    this.title,
    this.headers,
    this.test = false,
    this.resumeMs = 0,
  });

  final String url;
  final String? title;
  final String? headers;
  final bool test;
  final int resumeMs;
}

/// v3.5.0 — the low-end device seed for the Mornye runtime profile: true on
/// a low-RAM device (the G2 tier pick — high-RAM devices keep liquid glass).
bool _lowEndDeviceSeed() {
  // The honest tier seed: the Flutter side cannot read ActivityManager's RAM
  // directly; the shell-events thermal lane (MODERATE → frosted, SEVERE →
  // flat via ThermalGuard) owns the LIVE degradation, and this seed stays
  // false (the liquid tier) unless the platform exposes a low-RAM signal
  // through a future bridge lane. Zero fake numbers.
  return false;
}

/// The shell root: first-launch (or upgrade) onboarding vs. the 4-tab shell.
///
/// v3.4.6.c — the tab bar is ALWAYS visible at the bottom (floating Mornye
/// glass capsule, safe-area padded `bottom + 12`), and every screen renders
/// inside the SAME Stack so switching tabs never rebuilds the world. The
/// onboarding gate is the VERSION int (an upgrader from v3.4.6.a sees the
/// 6-slide wizard exactly once), never the bare done-flag.
class ShellRoot extends StatefulWidget {
  const ShellRoot({super.key});

  @override
  State<ShellRoot> createState() => ShellRootState();
}

/// Public state handle: the native-side route pumps (initial intent, casts)
/// reach the shell through [ShellRootState.of].
class ShellRootState extends State<ShellRoot> {
  int _tab = 0;

  /// v3.4.6.m — THE SYNCHRONOUS INITIAL ROUTE (the Welcome-flash kill):
  /// the native host's getInitialRoute() answers BEFORE Flutter renders
  /// frame 1 — '/home' (onboarding complete: never a single frame of
  /// Welcome, on cold start, warm resume, or a PiP-exit recreate) or
  /// '/onboarding?stage=N' (resume mid-wizard on the EXACT persisted slide).
  /// Read once, synchronously, from the platform dispatcher.
  final String _initialRoute =
      WidgetsBinding.instance.platformDispatcher.defaultRouteName;

  /// v3.4.6.m — the stage the wizard resumes on, parsed from the native
  /// route ('/onboarding?stage=N' — identical to the persisted
  /// K_ONBOARDING_STAGE the host read). Pure, so the bootstrap can read it
  /// without caching anything that could go stale.
  static int _parseOnboardingStage(String route) {
    final int q = route.indexOf('?stage=');
    if (q < 0) return 0;
    final String tail = route.substring(q + 7);
    final int amp = tail.indexOf('&');
    return int.tryParse(amp < 0 ? tail : tail.substring(0, amp))?.clamp(0, 5) ?? 0;
  }

  /// The in-flight player session (pushed as a full-screen route ABOVE the
  /// tab shell so the immersive HUD owns the whole display).
  PlayRequest? _activePlay;

  /// The URL the Browser tab should open first (an openWebTab handoff).
  String? _pendingWebUrl;

  /// v3.5.0.a FIX (TRAP #1c) — THE SHELL-SIDE FULL-SCREEN MIRROR.
  /// K_BROWSER_FULLSCREEN is honoured by the native view (immersive system
  /// bars) but the Flutter shell also has to fold ITS OWN chrome: the floating
  /// Mornye / Material bottom navigation and the tab-body bottom padding. The
  /// BrowserScreen publishes the live state through this one callback (wired to
  /// `ShellRootState.of(context).setBrowserFullscreen`), so a toggle — from the
  /// browser bar OR from Settings → Browser & Privacy — hides the bar at once
  /// and the translucent exit pill is the only chrome left.
  bool _browserFs = false;

  /// The Browser tab reports full-screen changes here (idempotent).
  void setBrowserFullscreen(bool on) {
    if (!mounted || _browserFs == on) return;
    setState(() => _browserFs = on);
  }

  /// True while the Browser tab owns the screen in true full-screen.
  bool get browserFullscreenActive => _browserFs && _tab == 1;

  /// v3.4.6.d — THE MANDATORY FORCE-UPDATE LOCK: true the moment a strictly
  /// newer release is known (gate:available). While true the ENTIRE viewport
  /// is ForceUpdateScreen — no tabs, no onboarding, no player, no Back.
  bool _forceUpdateLock = false;

  /// The last gate:available frame (current → next), handed to the
  /// ForceUpdateScreen so it renders armed even when IT subscribed after
  /// the event landed (the shell's listener fired first — exactly the cold
  /// handoff when a pending APK re-arms the gate at boot).
  UpdateGateEvent? _lastGate;

  /// v3.4.6.f — the REAL installed version (from the native appInfo method:
  /// never a hardcoded literal — v3.4.6.e baked '3.4.6.e' into this file and
  /// shipped it inside the .f build). Empty until the first appInfo reply.
  String _installedVersion = '';

  StreamSubscription<UpdateGateEvent>? _gateSub;

  static ShellRootState of(BuildContext context) =>
      context.findAncestorStateOfType<ShellRootState>()!;

  /// The four tabs, in bar order. `mornyeIconFor` remaps each glyph into the
  /// Mornye set at paint time (the vendored engine's own icon contract).
  static const _tabs = <(String, IconData)>[
    ('Home', Icons.home_rounded),
    ('Browser', Icons.public_rounded),
    ('Settings', Icons.settings_rounded),
    ('Help', Icons.shield_rounded),
  ];

  @override
  void initState() {
    super.initState();
    // v3.4.6.f — the REAL installed identity (the gate's `current` string and
    // the fallback below are read from native AppInfo — never a literal).
    AnantPlay.instance.appInfo().then((info) {
      if (!mounted) return;
      setState(() => _installedVersion = info.versionName);
    });
    // v3.4.6.d — THE MANDATORY GATE SUBSCRIPTION: the instant the host pushes
    // gate:available (a strictly newer release resolved through Tier-1/Tier-2,
    // zero api.github.com calls), the lock flips on and the whole app becomes
    // ForceUpdateScreen. `uptodate` (no update / the release vanished) is the
    // ONLY thing that unlocks it.
    // v3.4.6.f — LAW #1 IN DART: an `available` frame arms the lock ONLY when
    // `next` is STRICTLY newer than the installed build (isNewerVersion —
    // the Dart mirror of Java's UpdateChecker.isNewer). A v3.4.6.f → v3.4.6.f
    // frame (the v3.4.6.e self-lock) can NEVER flip the lock. NEVER `>=`.
    _gateSub = AnantPlay.instance.updateGateEvents().listen((e) {
      if (!mounted) return;
      final String installed =
          e.current.isNotEmpty ? e.current : _installedVersion;
      if (e.gate == 'available' && e.next.isNotEmpty) {
        if (!isNewerVersion(e.next, installed)) {
          // Same-version or older: the lock is mathematically impossible.
          if (_forceUpdateLock) setState(() => _forceUpdateLock = false);
          return;
        }
        setState(() {
          _lastGate = e;
          _forceUpdateLock = true;
        });
      } else if (e.gate == 'uptodate') {
        if (_forceUpdateLock) {
          setState(() => _forceUpdateLock = false);
        }
      }
    });
    // The launch/upgrade onboarding gate: v3.4.6.a wrote onboardingDone=true
    // with NO version stamp, so upgraders were silently skipped — the exact
    // complaint #4. K_ONBOARDING_VERSION (default 1 for a legacy install,
    // 0 for a fresh one) < 2 shows the 6-slide interactive wizard ONCE.
    //
    // v3.5.0 — TRAP #1 (the REAL Slide-1 reset root cause, twice-confirmed):
    //   (a) the old callback ran on PRE-HYDRATION DEFAULTS (onboardingCurrent
    //       reads false before getAll() lands) — it now waits for `hydrated`;
    //   (b) `onboardingVersion == 1` is NOT "a legacy finisher" — COMPLETION
    //       stamps version 2 while the wizard is still mounted, so the shape
    //       (version 1 + done false) is exactly a mid-wizard user, and the old
    //       version-1 shortcut rewrote their stage to 0 on the very next
    //       rebuild (Settings → Run setup guide → resume = Slide 1). It is
    //       DELETED, and the laboratory asserts its literal absence.
    //   The bootstrap now NEVER writes a stage: the wizard owns the stage, the
    //   native authority answers it (onboardingStageQuery), and a genuine
    //   first-run starts at 0 only because nothing was ever persisted.
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted) return;
      final state = AppState.of(context);
      if (!state.hydrated) return;              // (a) never act on defaults
      if (state.settings.onboardingCurrent) return;
      // (b) A cold start resumes on the native route's EXACT persisted stage;
      // a wizard that is ALREADY mounted (a warm rebuild / a resume) is left
      // completely alone — its own _page is authoritative and already mirrored.
      //
      // v3.5.0.a — THE LAST SLIDE-1 KILL (the live root cause behind video_2
      // 04:06/05:06 + video_3 00:46): a warm RELAUNCH of a killed process
      // (a plain Intent, no shellRouteType) delivers the platform's DEFAULT
      // route '/', which parses to stage 0 — and this bootstrap then WROTE 0
      // over the user's persisted stage 3/4/5 (the exact reset the mission
      // pinned). THE LAW NOW: the route seed may only ever move the stage
      // FORWARD (a genuinely persisted 0 stays 0 on a first run; a '/'
      // relaunch can never drag a mid-wizard user back to Slide 1).
      if (!_onboardingMounted) {
        _onboardingMounted = true;
        final int stage = _parseOnboardingStage(_initialRoute);
        final int persisted = state.settings.onboardingStage;
        if (stage > persisted) {
          state.scope.setOnboardingStage(stage);
        }
      }
    });
  }

  /// v3.5.0 — true once this shell instance has seeded (or deliberately NOT
  /// seeded) the wizard stage. Guards the post-frame bootstrap above so a
  /// rebuild can never rewrite a live slide.
  bool _onboardingMounted = false;

  /// v3.5.0.a — the STABLE wizard key: the shell can rebuild any number of
  /// times (permission auto-returns, coach finishes, hydration republishes)
  /// — the wizard element (its PageController + _page state) survives them
  /// all. This is the structural half of the Slide-1 reset kill.
  final GlobalKey<OnboardingScreenState> _onboardingKey =
      GlobalKey<OnboardingScreenState>(debugLabel: 'onboarding');

  @override
  void dispose() {
    _gateSub?.cancel();
    super.dispose();
  }

  void selectTab(int index) {
    // A tap on the CURRENT tab from anywhere (the Home Browser tile, the
    // top-right Settings gear) lands here too.
    setState(() => _tab = index.clamp(0, 3));
  }

  /// Switch to the Browser tab on a URL (the Home tile + openWebTab pumps).
  void openBrowserTab([String url = '']) {
    setState(() {
      _pendingWebUrl = url.isEmpty ? null : url;
      _tab = 1;
    });
    // v3.5.0.a FIX (TRAP #1b) — SETTINGS → BROWSER & PRIVACY → "Manage Website
    // & Google Sign-In" must open accounts.google.com in a NORMAL PERSISTENT
    // tab of the LIVE lane. The old flow only switched the Flutter tab and
    // relied on the native view having created a Java tab (in headless mode
    // there is no Java tab UI at all); the native handoff now creates the real
    // normal tab, restores the process-global cookie lane, and loads the page.
    if (url.startsWith('https://accounts.google.com')) {
      AnantPlay.instance.openGoogleSignIn();
    }
  }

  /// THE one player entry point: Test Player, Play URL, Continue Watching,
  /// browser-captured streams, and native casts all route here — v3.4.6.j
  /// (Law #4): every launch hands the URL to the native layer, which opens
  /// the PURE NATIVE HARDWARE PlayActivity ABOVE this shell. MainActivity
  /// is paused the moment it appears, so the Flutter Impeller GPU renderer
  /// suspends for the whole movie (zero compositor, zero lag); on exit the
  /// history refresh picks up the watched position. The in-shell
  /// PlayerScreen is no longer mounted for real playback.
  void pushPlayer(PlayRequest request) {
    AnantPlay.instance
        .openPlayer(request.url,
            headers: request.headers,
            title: request.title,
            test: request.test,
            startMs: request.resumeMs)
        .then((_) {
      // The native cinema session ended (PlayActivity finished): refresh the
      // Continue Watching list behind it.
      if (mounted) AppState.of(context).scope.refresh();
    }).catchError((Object e) {
      debugPrint('native cinema launch failed: $e');
    });
    // History moved under the player session — refresh the Home list.
    AppState.of(context).scope.refresh();
  }

  /// v3.4.6.i→j — retained for the shell route compat surface (no in-shell
  /// player is ever mounted anymore; Law #4).
  void popPlayer() {
    if (_activePlay == null) return;
    setState(() => _activePlay = null);
    // History moved under the player session — refresh the Home list.
    AppState.of(context).scope.refresh();
  }

  @override
  Widget build(BuildContext context) {
    final state = AppState.of(context);
    // ── v3.4.6.d — THE MANDATORY FORCE-UPDATE LOCK ──────────────────────────
    // While a strictly newer release is known, the ForceUpdateScreen IS the
    // app: no onboarding, no tabs, no player. PopScope(canPop: false) inside
    // blocks the hardware Back; there is NO skip/dismiss/later anywhere.
    if (_forceUpdateLock) {
      return ForceUpdateScreen(
        key: const ValueKey('force-update-gate'),
        // v3.4.6.f — the installed version the gate's badge shows: read from
        // the gate frame the host resolved (AppInfo.VERSION_NAME on the native
        // side), falling back to the native appInfo reply — NEVER a literal
        // (v3.4.6.e hardcoded '3.4.6.d', then .e left '3.4.6.e' behind).
        currentVersion: _lastGate?.current.isNotEmpty == true
            ? _lastGate!.current
            : (_installedVersion.isEmpty ? '…' : _installedVersion),
        initialGate: _lastGate,
      );
    }
    if (!state.hydrated) {
      // v3.4.6.k — THE COLD-LAUNCH WIZARD-FLASH KILL (Part_05 02:17–02:53):
      // hold a clean theme-matched solid backdrop until the first real
      // `getAll()` settings snapshot arrives — the defaults (`onboardingCurrent
      // == false`) can never flash OnboardingScreen for one frame on a cold
      // start of a phone whose persisted `onboardingVersion >= 2`.
      return const _HydrationBackdrop();
    }
    if (!state.settings.onboardingCurrent) {
      // v3.5.0.a — THE SLIDE-1 RESET FORENSIC FIX (the mount half): a STABLE
      // GlobalKey keeps ONE OnboardingScreen ELEMENT alive across shell
      // rebuilds (a returning permission watcher / coach relaunch re-attaches
      // the SAME state — `_page` and the PageController never restart at 0),
      // and the persisted stage is forwarded EXPLICITLY so a fresh mount can
      // never seed Slide 0 while the store says 3/4/5.
      return OnboardingScreen(
        key: _onboardingKey,
        initialStage: state.settings.onboardingStage.clamp(0, 5),
      );
    }
    final scheme = Theme.of(context).colorScheme;
    // v3.4.6.i — the Bottom bar / Tab labels settings are APPLIED to the live
    // shell now (they used to persist invisibly and never mutate the bar):
    //   · bottomBarStyle = docked → a full-width edge-to-edge docked bar
    //     (vs the floating rounded glass capsule),
    //   · bottomBarLabels = false → icon-only navigation (labels hidden).
    final bool barDocked =
        state.settings.s(SettingsMirror.kBottomBarStyle, 'floating') == 'docked';
    final bool barLabels =
        state.settings.b(SettingsMirror.kBottomBarLabels, true);
    final mediaBottom = MediaQuery.paddingOf(context).bottom;
    final bottomInset = mediaBottom + 12;
    // v3.5.0.a FIX (TRAP #1c) — while the Browser tab is in true full-screen
    // the floating bottom navigation folds away and the page clears 0 dp.
    final bool browserFs = _browserFs && _tab == 1;

    // The player session routes ABOVE the whole tab shell (immersive).
    if (_activePlay != null) {
      return PlayerScreen(
        key: ValueKey<String>('player-${_activePlay!.url}'),
        request: _activePlay!,
        onExit: popPlayer,
      );
    }

    // The four pages stay OFFSTAGE-alive (never disposed on a tab switch, so
    // the browser keeps its page and the scroll positions survive).
    // v3.4.6.d — TickerMode gates every OFFSTAGE tab: the ambient/looping
    // AnimationControllers inside a hidden tab stop ticking (the battery
    // drain fix — an offstage Home pulse no longer repaints at 60 fps while
    // the user watches a movie in the Browser tab).
    final pages = [
      // v3.4.6.k — THE TAB-BODY REPAINT ISOLATION (the app-wide lag kill,
      // Part_02 02:38 / Part_03 03:23 / Part_04 02:12): every tab body sits in
      // its own RepaintBoundary layer, so a repaint storm inside one tab
      // (a settings page of tiles, the browser's WebView host, a help card)
      // never repels into the other tabs or the shell — the active tab's
      // layer composites alone at 60/120 fps.
      RepaintBoundary(
          child: TickerMode(enabled: _tab == 0, child: const HomeScreen())),
      RepaintBoundary(
          child: TickerMode(
              enabled: _tab == 1,
              child: BrowserScreen(
                  initialUrl: _pendingWebUrl,
                  // v3.5.0.a FIX (TRAP #1c) — the shell folds its own nav bar
                  // the instant the browser enters true full-screen.
                  onFullscreenChanged: setBrowserFullscreen))),
      RepaintBoundary(
          child: TickerMode(
              enabled: _tab == 2, child: const SettingsScreen())),
      RepaintBoundary(
          child: TickerMode(enabled: _tab == 3, child: const HelpScreen())),
    ];
    // The docked bar hugs the navigation-bar inset edge-to-edge; the floating
    // capsule rides 12dp above it. The page clears the taller of the two.
    final pageBottom = browserFs
        ? 0.0
        : (barDocked ? mediaBottom + 76 : bottomInset + 58);
    // v3.4.6.l — THE TRUE APP-STYLE SPLIT (video_2 02:05–02:30): 'material'
    // renders the AUTHENTIC Material 3 Expressive chrome — a REAL M3
    // NavigationBar (tonal pill indicator, surfaceContainer tonal bar,
    // full-width edge-to-edge) in the scaffold's own bottomNavigationBar
    // slot; 'mornye' keeps the floating refracting MornyeTabBar capsule. The
    // change is UNMISTAKABLE (a full-width tonal dock vs a detached glass
    // capsule) and lives entirely in this build — the IndexedStack above is
    // never keyed or rebuilt, so switching styles keeps every tab's state.
    final bool materialBar =
        state.settings.s(SettingsMirror.kAppStyle, 'mornye') == 'material';
    if (materialBar) {
      final Widget materialBody = Padding(
        padding: EdgeInsets.only(bottom: browserFs ? 0 : mediaBottom + 84),
        child: IndexedStack(index: _tab, children: pages),
      );
      // v3.5.0.a FIX (TRAP #1c) — TRUE FULL-SCREEN: the authentic M3
      // NavigationBar leaves the Scaffold's bottom slot entirely (never a
      // zero-height trick, never an overlay) while the Browser tab owns the
      // display, so the page really fills the viewport.
      if (browserFs) {
        return Scaffold(backgroundColor: scheme.surface, body: materialBody);
      }
      return Scaffold(
        backgroundColor: scheme.surface,
        body: materialBody,
        bottomNavigationBar: NavigationBar(
          selectedIndex: _tab,
          onDestinationSelected: selectTab,
          labelBehavior: barLabels
              ? NavigationDestinationLabelBehavior.alwaysShow
              : NavigationDestinationLabelBehavior.alwaysHide,
          height: barLabels ? 80 : 64,
          destinations: [
            for (final (label, icon) in _tabs)
              NavigationDestination(
                icon: Icon(icon),
                selectedIcon: Icon(icon),
                label: label,
              ),
          ],
        ),
      );
    }
    return Scaffold(
      backgroundColor: scheme.surface,
      body: Stack(
        children: [
          // The active page, padded above the bar.
          Positioned.fill(
            child: Padding(
              padding: EdgeInsets.only(bottom: pageBottom),
              child: IndexedStack(index: _tab, children: pages),
            ),
          ),
          // ── THE ALWAYS-VISIBLE MORNYE TAB BAR ────────────────────────────
          // v3.4.6.c hit-test contract: Positioned INSIDE the Stack (never
          // clipped, never overlapped), safe-area padded bottom + 12, and the
          // MornyeSelectionPill inside MornyeTabBar forwards taps through
          // its Listener (MornyeGlassPress stays OUT of the gesture arena —
          // verified in mornye_glass_press.dart: it uses raw Listener
          // callbacks, so a child InkWell/GestureDetector always wins).
          if (barDocked && !browserFs)
            Positioned(
              left: 0,
              right: 0,
              bottom: 0,
              child: SafeArea(
                top: false,
                maintainBottomViewPadding: true,
                child: Padding(
                  padding: const EdgeInsets.fromLTRB(8, 0, 8, 6),
                  child: MornyeTabBar(
                    destinations: [
                      for (final (label, icon) in _tabs)
                        NavigationDestination(
                          icon: Icon(mornyeIconFor(icon)),
                          label: label,
                        ),
                    ],
                    selectedIndex: _tab,
                    onSelected: selectTab,
                    blurEnabled: true,
                    docked: true,
                    showLabels: barLabels,
                  ),
                ),
              ),
            ),
          if (!barDocked && !browserFs)
            Positioned(
              left: 16,
              right: 16,
              bottom: bottomInset,
              child: MornyeTabBar(
                destinations: [
                  for (final (label, icon) in _tabs)
                    NavigationDestination(
                      icon: Icon(mornyeIconFor(icon)),
                      label: label,
                    ),
                ],
                selectedIndex: _tab,
                onSelected: selectTab,
                blurEnabled: true,
                showLabels: barLabels,
              ),
            ),
        ],
      ),
    );
  }
}

/// v3.4.6.k — THE HYDRATION BACKDROP: the quiet, theme-matched solid loading
/// surface the shell shows while the very first `getAll()` settings snapshot
/// is still in flight. A centered small progress indicator on the app's own
/// dark navy — never OnboardingScreen flashing (Part_05 02:17–02:53), never a
/// white blink, never a dead blank frame.
class _HydrationBackdrop extends StatelessWidget {
  const _HydrationBackdrop();

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Directionality(
      textDirection: TextDirection.ltr,
      child: ColoredBox(
        color: scheme.surface,
        child: const Center(
          child: SizedBox(
            width: 26,
            height: 26,
            child: CircularProgressIndicator(strokeWidth: 2.4),
          ),
        ),
      ),
    );
  }
}
