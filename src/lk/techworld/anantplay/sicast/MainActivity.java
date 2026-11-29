package lk.techworld.anantplay.sicast;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import io.flutter.embedding.android.FlutterActivity;
import io.flutter.embedding.engine.FlutterEngine;
import io.flutter.plugin.common.EventChannel;
import io.flutter.plugin.common.MethodCall;
import io.flutter.plugin.common.MethodChannel;

/**
 * v3.4.6 — OPTION A: THE MORNYE LIQUID-GLASS FLUTTER HOST.
 *
 * MainActivity is now a FlutterActivity hosting the ui/ module (the Mornye
 * v5.4.0 Liquid-Glass visual engine, vendored under LGPL-3.0-only — see
 * ui/lib/mornye_ui/LICENSE) rendering the 100% 1:1 Mornye UI over the SAME,
 * UNTOUCHED pure-Java backend: ReceiverService (mDNS + DLNA + cast server),
 * SelfUpdater, FeatureProbe, Troubleshooter, WatchHistory, StreamSniffer,
 * WebBrowserView (a native PlatformView), AppPrefs, SettingsBackup — zero
 * behavioral change below the bridge line.
 *
 * THE 8 CHANNELS (all handlers on the platform main thread):
 *   anantplay/cast          receiver arm/stop + live status + overlay/OEM
 *                           battery/autostart intents + official app check
 *   anantplay/player        Media3TextureBridge — native Media3 ExoPlayer
 *                           rendered into a Flutter Texture (SurfaceProducer)
 *   anantplay/subs          URL/title handoff into the subtitle workhorse
 *   anantplay/browser       the WebBrowserView PlatformView surface
 *   anantplay/settings      the full AppPrefs mirror + SettingsBackup
 *   anantplay/history       WatchHistory list/remove
 *   anantplay/updater       SelfUpdater surface + live progress events
 *   anantplay/troubleshoot  FeatureProbe 10-point run + report build
 *
 * The old v3.4.5 Java tabs/HUD are replaced by the Flutter UI. Everything
 * else — ReceiverService, PlayActivity's static notification contracts
 * (notifyCastReady / notifyNeedsMedia / statusSnapshot), BootReceiver,
 * CastTileService, UpdateActionReceiver — keeps firing unchanged.
 */
public class MainActivity extends FlutterActivity {

    private static final String CH_CAST = "anantplay/cast";
    private static final String CH_PLAYER = "anantplay/player";
    private static final String CH_SUBS = "anantplay/subs";
    private static final String CH_BROWSER = "anantplay/browser";
    private static final String CH_SETTINGS = "anantplay/settings";
    private static final String CH_HISTORY = "anantplay/history";
    private static final String CH_UPDATER = "anantplay/updater";
    private static final String CH_TROUBLE = "anantplay/troubleshoot";
    /** v3.4.6.f — the Flutter PlatformView's browser lane: headless (no Java
     *  chrome). Used at construction AND read by the live deep probe. */
    private static final boolean PLATFORM_VIEW_HEADLESS = true;
    // v3.4.6.a — THE DART-SIDE CRASH REPORTER. Uncaught Dart errors (a null
    // deref in a widget build, a broken asset path, anything FlutterError /
    // PlatformDispatcher surfaces during startup) are forwarded INTO the same
    // persistent CrashLog the native layer uses — so a "won't start" report
    // is on disk even when logcat was never attached. Inverse of a crash loop:
    // the forwarder itself is fully guarded and CANNOT throw back into Dart.
    private static final String CH_CRASHLOG = "anantplay/crashlog";

    private SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());

    /** The single native player bridge (one per engine). */
    private Media3TextureBridge playerBridge;
    /** Live receiver-status events → Flutter. */
    private EventChannel.EventSink castSink;
    /** Live updater progress/state events → Flutter. */
    private EventChannel.EventSink updateSink;
    /** Probe completion events → Flutter. */
    private EventChannel.EventSink troubleSink;
    /** v3.4.6.c — shell route events → Flutter (play / web-tab handoffs). */
    private EventChannel.EventSink shellSink;

    // ── v3.4.6.d — THE ZERO-RACE GATE CACHE (the last delivered gate payload) ─
    // The mandatory force-update gate used to be a pure fire-and-forget push:
    // the cold-start check runs on a daemon worker IMMEDIATELY after
    // configureFlutterEngine, and a fast release resolution could deliver the
    // "available" blob BEFORE Flutter's ForceUpdateScreen subscribed to the
    // anantplay/updater EventChannel. The event sank into a null sink and the
    // user was dropped straight into the app with a mandatory update parked in
    // cache — exactly the defect class this release exists to kill.
    // Every gate blob is therefore CACHED here and REPLAYED in onListen(), so
    // "check finished first" can never again mean "gate dropped".
    private volatile Map<String, Object> lastGatePayload;

    // ── v3.4.6.c — THE SHELL ROUTE PUMP ─────────────────────────────────────
    // Casts (/play), DLNA SetAVTransportURI, shares and Test taps route INTO
    // the Flutter shell's Mornye Cinema Player instead of opening the raw
    // Java PlayActivity. Native code (or a fresh launch intent) calls
    // shellRoute(...); it brings this activity forward and pushes one route
    // blob onto the anantplay/shell/events EventChannel — ShellRootState
    // renders the PlayerScreen (or switches to the Browser tab) from it.
    private static MainActivity instance;

    /** Push a route blob into the Flutter shell and bring the task forward.
     *  v3.4.6.j — route type 'play' is intercepted HERE and routed into the
     *  PURE NATIVE HARDWARE PlayActivity (Law #4: playback never runs inside
     *  Flutter's Impeller compositor anymore — MainActivity is paused while
     *  the movie plays, the GPU renderer idles at 0%). Only 'web' routes
     *  still push into the shell. */
    /** v3.4.6.m — TRUE while the Flutter shell is the resumed foreground (the
     *  floating ▶ rail's background-relaunch guard: a passive video-rect
     *  observer must never relaunch the app through the route pump). */
    static boolean shellVisible() {
        MainActivity a = instance;
        return a != null && a.shellResumed;
    }

    static void shellRoute(android.content.Context c, String type, String url,
                           String title, String headers, boolean test, long startMs) {
        if ("play".equals(type)) {
            // v3.4.6.j — the single native Cinema lane (every caller shares it).
            PlayActivity.launchNative(c, url, title, headers, test, startMs);
            return;
        }
        MainActivity a = instance;
        if (a != null && a.shellResumed) {
            // The shell is ON SCREEN: the in-app fast path — push the route
            // blob straight down the EventChannel, no launch needed.
            a.pushShellRoute(type, url, title, headers, test, startMs);
            return;
        }
        // v3.4.6.g — THE BAL-ALLOWED LAUNCH (the cast auto-open fix): the old
        // cold/backgrounded path was a bare startActivity() from the service's
        // worker thread, which Android 14–16 silently DROPS (the 3/3 "player
        // did not open despite the overlay grant" timeline — the launch never
        // happened, so no bridge session ever opened). The launch now rides a
        // PendingIntent carrying MODE_BACKGROUND_ACTIVITY_START_ALLOWED via
        // ActivityOptions.makeBasic() (API 34+; harmless basic options below),
        // with the FULL flag set — NEW_TASK | SINGLE_TOP | CLEAR_TOP |
        // REORDER_TO_FRONT — so a live-but-backgrounded shell gets onNewIntent
        // (never a recreate), and a cold process gets onCreate. The payload
        // rides the intent extras; forwardLaunchRoute delivers it.
        try {
            // v3.4.6.l — THE SLIDE-1 RESET KILL (video_3 02:46/03:03/03:36):
            // CLEAR_TOP is REMOVED from every relaunch lane. On a standard
            // launch-mode activity CLEAR_TOP destroys + recreates the instance
            // on several OEM stacks (HyperOS included) even with SINGLE_TOP set
            // — the recreated shell cold-reads the stage default and the wizard
            // lands on Slide 1. REORDER_TO_FRONT | SINGLE_TOP alone brings the
            // LIVE instance forward through onNewIntent — zero recreation.
            android.content.Intent i = new android.content.Intent(c, MainActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                            | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                            | android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    .putExtra("shellRouteType", type)
                    .putExtra("url", url)
                    .putExtra("title", title == null ? "" : title)
                    .putExtra("headersJson", headers == null ? "" : headers)
                    .putExtra("test", test)
                    .putExtra("startMs", startMs);
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(
                    c, 0x6C67, i,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT
                            | android.app.PendingIntent.FLAG_IMMUTABLE,
                    balAllowedOptions());
            pi.send();
            Diag.i("shell", "BAL-allowed shell launch sent (" + type + ")");
        } catch (Throwable t) {
            Diag.w("shell", "bal launch: " + t);
            // last resort: the legacy direct start (pre-14 behavior)
            try {
                android.content.Intent i = new android.content.Intent(c, MainActivity.class)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra("shellRouteType", type)
                        .putExtra("url", url)
                        .putExtra("title", title == null ? "" : title)
                        .putExtra("headersJson", headers == null ? "" : headers)
                        .putExtra("test", test)
                        .putExtra("startMs", startMs);
                c.startActivity(i);
            } catch (Throwable t2) {
                Diag.w("shell", "cold route: " + t2);
            }
        }
    }

    /**
     * v3.4.6.g — THE BACKGROUND-ACTIVITY-START ALLOWED OPTIONS: on Android 14–16
     * (API 34+) a PendingIntent may explicitly opt into a background activity
     * start; below 34 the basic bundle is a no-op. This is the exact contract
     * the cast auto-open probe asserts.
     */
    static android.os.Bundle balAllowedOptions() {
        try {
            android.app.ActivityOptions opts = android.app.ActivityOptions.makeBasic();
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                opts.setPendingIntentBackgroundActivityStartMode(
                        android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
            }
            return opts.toBundle();
        } catch (Throwable t) {
            return null;
        }
    }

    /** True while the shell activity is RESUMED (the in-app fast path gate). */
    private boolean shellResumed;

    /**
     * v3.4.6.g — bring the shell forward from ANY state through the BAL-ALLOWED
     * lane (ReceiverService's takeover + any native caller).
     */
    static void shellLaunchBal(android.content.Context c, String why) {
        MainActivity a = instance;
        if (a != null && a.shellResumed) return;   // already on screen
        try {
            // v3.4.6.l — the same slide-1 reset kill: NO CLEAR_TOP here either —
            // the BAL snap-back must land on the LIVE instance via onNewIntent.
            android.content.Intent i = new android.content.Intent(c, MainActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                            | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                            | android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(
                    c, 0x6C68, i,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT
                            | android.app.PendingIntent.FLAG_IMMUTABLE,
                    balAllowedOptions());
            pi.send();
            Diag.i("shell", "BAL-allowed shell launch (" + why + ")");
        } catch (Throwable t) {
            try {
                c.startActivity(new android.content.Intent(c, MainActivity.class)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable t2) {
                Diag.w("shell", "bal launch (" + why + "): " + t2);
            }
        }
    }

    private void pushShellRoute(String type, String url, String title,
                                String headers, boolean test, long startMs) {
        // Bring OUR task forward (a cast can arrive while we are backgrounded).
        try {
            android.app.ActivityManager am = getSystemService(android.app.ActivityManager.class);
            if (am != null) {
                for (android.app.ActivityManager.AppTask t : am.getAppTasks()) {
                    if (t.getTaskInfo().taskId == getTaskId()) {
                        // bringToFront + moveTaskToHome(false) — the API-31+
                        // moveToAndReturnToDefault equivalent that compiles on
                        // every platform level we build against.
                        t.moveToFront();
                        break;
                    }
                }
            }
        } catch (Throwable ignored) { }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("t", type);                 // 'play' | 'web'
        m.put("url", url == null ? "" : url);
        m.put("title", title == null ? "" : title);
        m.put("headers", headers == null ? "" : headers);
        m.put("test", test);
        m.put("startMs", startMs);
        final EventChannel.EventSink s = shellSink;
        if (s != null) {
            main.post(() -> {
                try { s.success(m); } catch (Throwable t) { Diag.w("shell", "push: " + t); }
            });
        } else {
            // The shell has not subscribed yet (engine warm-up): queue it —
            // the stream handler replays the ONE latest route on listen.
            pendingRoute = m;
        }
    }

    /** The route queued while the shell EventChannel had no listener. */
    private Map<String, Object> pendingRoute;

    // ══ v3.5.0 — THE ONBOARDING STAGE AUTHORITY (TRAP #1, the Slide-1 reset) ══
    //
    // ROOT CAUSE (v3.4.6.m and every earlier "fix" debugged the wrong layer):
    // the wizard's slide was persisted ONLY on a page change / right before a
    // system page opened. PlayActivity, the Setup Coach and a plain process
    // recreate all route through lanes that never persisted anything, and the
    // Dart shell's cold/warm re-read then restored the LAST persisted slide.
    // Worse, `ShellRoot`'s post-hydration bootstrap wrote `onboardingVersion==1
    // ? 0 : _initialOnboardingStage` — and because completion stamps version 2
    // WHILE the wizard is still mounted, a user who tapped "Run setup guide"
    // from Settings sits in exactly the `onboardingVersion==1` shape: the next
    // rebuild (any resume) rewrote the stage to 0 → Slide 1. Two independent
    // reset paths, one symptom.
    //
    // THE AUTHORITY: the stage now has ONE writer of record on the native side
    // (`noteOnboardingStage`, committed synchronously), the wizard mirrors every
    // slide it shows, and the shell re-reads it on EVERY resume through the
    // `onboardingStageQuery` lane so a route change can never resurrect a stale
    // slide. Pure Java (no android.* types) so the lab compiles and drives it.

    // The state itself lives in OnboardingStage (pure Java, zero android.*
    // types) so the SAME code the device runs is compiled and driven by the
    // lab — these three are the android-facing plumbing only.

    /** Clamp a caller-supplied stage into the six-slide range. */
    static int clampStage(int stage) { return OnboardingStage.clamp(stage); }

    /**
     * Record the slide the wizard is showing (the ONE in-memory authority the
     * resume lanes read). Returns the clamped value that was recorded.
     */
    static int noteOnboardingStage(int stage) { return OnboardingStage.note(stage); }

    /** True once this process's wizard mirrored a slide. */
    static boolean onboardingStageKnown() { return OnboardingStage.known(); }

    /**
     * The stage the shell must resume on. Precedence: the wizard's live report
     * (same process — always the freshest), the persisted
     * {@code K_ONBOARDING_STAGE} (cold start), then 0 (a genuine fresh install
     * with nothing persisted yet). Never a blind zero.
     */
    static int resumeOnboardingStage(Integer persisted) {
        return OnboardingStage.resume(persisted);
    }

    /**
     * v3.4.6.e — ReceiverService.onDestroy's instant status flip: the moment
     * the receiver is fully down, the Home hero card re-renders through the
     * anantplay/cast EventChannel. Static + null-instance-safe so the service
     * can call it from its own teardown without holding a context leak.
     */
    static void notifyReceiverDown() {
        MainActivity a = instance;
        if (a == null) return;
        try { a.main.post(a::pushCastStatus); } catch (Throwable t) {
            Diag.w("cast", "receiver-down push: " + t);
        }
    }

    /** v3.5.0 — the handoff freeze: PlayActivity.launchNative calls this so
     *  the movie's screen-time is Chromium-free (static because the launch
     *  lane is static; fully guarded, never throws). */
    static void freezeBrowserForPlayback(android.content.Context c) {
        try {
            MainActivity act = instance;
            WebBrowserView v = act == null ? null : act.browserView;
            if (v != null) v.freezeDeep();
        } catch (Throwable t) {
            Diag.w("web", "handoff freeze: " + t);
        }
    }

    /** A cold-launch intent carrying a shell route, forwarded once channels exist. */
    private void forwardLaunchRoute(Intent i) {
        if (i == null) return;
        // v3.4.6.l — THE COACH FINISH AUTO-RETURN (video_2 00:50): the guided
        // coach's Finish Setup ✓ relaunches the shell with openOnboarding=true;
        // a LIVE first-time wizard is re-presented on its persisted slide (the
        // About → Sources & Index flow), and a completed setup just lands on
        // the Home tab. Pushed as a shell route {t:'onboarding'} frame.
        if (i.getBooleanExtra("openOnboarding", false)) {
            pushShellRoute("onboarding", "", "", "", false, 0L);
            return;
        }
        String url = i.getStringExtra("url");
        String castJson = i.getStringExtra("castJson");
        boolean test = i.getBooleanExtra("test", false);
        String webUrl = i.getStringExtra("webUrl");
        if (webUrl == null) webUrl = i.getStringExtra("web");
        if (castJson != null && !castJson.isEmpty()) {
            // the notifyCastReady notification / a cold cast: decode the
            // payload exactly like PlayActivity.parseIntent's castJson leg.
            try {
                Map<String, Object> m = Cue.statusOf(castJson);
                String u = MiniJson.str(m, "url");
                String t = MiniJson.str(m, "title");
                if (t == null || t.isEmpty()) t = MiniJson.str(m, "pageTitle");
                pushShellRoute("play", u == null ? "" : u,
                        t == null ? "" : t, MiniJson.str(m, "headers"), false, 0L);
            } catch (Throwable t) {
                Diag.w("shell", "castJson: " + t);
            }
        } else if (url != null && !url.isEmpty()) {
            pushShellRoute("play", url, i.getStringExtra("title"),
                    i.getStringExtra("headersJson"), test, i.getLongExtra("startMs", 0L));
        } else if (test) {
            pushShellRoute("play", "", "Sinhala Player Test", "", true, 0L);
        } else if (webUrl != null && !webUrl.isEmpty()) {
            pushShellRoute("web", webUrl, "", "", false, 0L);
        } else {
            String found = firstHttpUrl(i);
            if (found != null) pushShellRoute("play", found, found, "", false, 0L);
        }
    }

    // ── lifecycle ─────────────────────────────────────────────────────────────

    @Override
    protected void onCreate(Bundle b) {
        // v3.4.6.a — THE REAL v3.4.6 STARTUP ROOT CAUSE (live KVM emulator
        // logcat, Android 16 / API 36): FlutterActivity.onCreate(...) runs
        // configureFlutterEngine(...) INSIDE super.onCreate(...), and that
        // method reads `prefs` (the auto-update check:
        // prefs.getBoolean(AppPrefs.K_AUTO_UPDATE, true)). With the original
        // order — super.onCreate(b) FIRST, prefs assigned AFTER — `prefs` was
        // still null at that moment:
        //   FATAL EXCEPTION: main
        //   java.lang.RuntimeException: Unable to start activity ComponentInfo
        //     {…/.MainActivity}: java.lang.NullPointerException: Attempt to
        //     invoke interface method 'boolean android.content.SharedPreferences
        //     .getBoolean(java.lang.String, boolean)' on a null object reference
        // → the activity never opened → the build was dead on arrival.
        // getSharedPreferences(...) is legal here: attachBaseContext has
        // already run by onCreate, so the ContextWrapper is live.
        prefs = getSharedPreferences("sicast", MODE_PRIVATE);
        instance = this;
        super.onCreate(b);
        // v3.4.6.h — GUARANTEE #2: THE INSTANT OFFLINE→ONLINE AUTO-TRIGGER.
        // A lightweight ConnectivityManager.NetworkCallback: the exact moment
        // connectivity returns after an offline stretch, SelfUpdater
        // .noteNetworkTransition clears the stale failure stamp and fires ONE
        // single-flight update check — the ForceUpdateScreen pops within ~1 s
        // of Wi-Fi/Mobile Data coming back (the v3.4.6.g complaint: "came back
        // online and Update Now appeared SLOWLY"). Unregistered in onDestroy.
        registerOnlineTrigger();
        // v3.4.6.c — a cold launch that carries a shell route (a cast that
        // arrived before the engine was up, ACTION_VIEW/SEND, the
        // notifyCastReady notification) is forwarded now that channels exist.
        forwardLaunchRoute(getIntent());
        // v3.4.6.e — POINT THE DEEP PROBES AT THE SHIPPED SOURCES. The
        // source-contract probes (A6, B9, C9, E4/E5/E7/E8/E11/E12, F4) read the
        // literal shipped text of the Dart/Java/Manifest files. Inside an
        // installed APK the cwd is the data dir, where those files did not
        // exist — every one of those probes answered "not provable" and FAILED
        // on the live emulator (exactly what the Android 36 K6 job showed). The
        // APK now ships the sources under assets/src-atlas/ and this unpacks
        // them once into noBackupFilesDir (never backed up, never user-visible).
        attachSourceAtlas();
        // v3.4.6.e — THE CI SELF-TEST HOOK (see runCiDeepProbe).
        maybeStartCiDeepProbe(getIntent());
    }

    /**
     * v3.4.6.m — THE SYNCHRONOUS COLD-LAUNCH ROUTE (the Welcome-flash /
     * Slide-1-reset kill, Part_0.01 05:22 / Part_0.02 02:03).
     *
     * <p>FlutterActivity calls this while the engine is created inside
     * super.onCreate(...) — BEFORE the first Dart frame exists — and the
     * returned string becomes {@code platformDispatcher.defaultRouteName},
     * which {@code _ShellRoot} reads synchronously at initState. The decision
     * therefore comes from SharedPreferences (a synchronous first read) and
     * not from the async getAll() hydration:
     * <ul>
     *   <li>{@code "/home"} — onboardingVersion ≥ 2 AND onboardingDone: a
     *       completed user NEVER renders a single frame of Welcome, on cold
     *       start, on warm resume, or on a PiP-exit recreate;</li>
     *   <li>{@code "/onboarding?stage=N"} — the EXACT persisted wizard
     *       stage (0..5), so a mid-onboarding user returning from Overlay /
     *       Battery / the Setup Coach lands on that slide — never Slide 1.</li>
     * </ul>
     * A failure of any kind answers {@code "/home"}: the hydrated settings
     * gate re-decides in Dart, exactly as before.
     */
    @Override
    public String getInitialRoute() {
        try {
            android.content.SharedPreferences p =
                getSharedPreferences("sicast", MODE_PRIVATE);
            if (AppPrefs.onboardingVersion(p) >= 2 && AppPrefs.onboardingDone(p)) {
                return "/home";
            }
            return "/onboarding?stage=" + AppPrefs.onboardingStage(p);
        } catch (Throwable t) {
            Diag.w("route", "initial route fallback: " + t);
            return "/home";
        }
    }

    /**
     * v3.4.6.e — UNPACK THE SHIPPED SOURCE ATLAS and hand it to {@link DeepProbe}.
     *
     * <p>The atlas is a deterministic, content-addressed copy of the exact
     * sources that produced this APK (Dart under ui/lib, Java under src, the
     * root AndroidManifest). It rides the APK as an asset subtree, is unpacked
     * once per install/upgrade into {@code noBackupFilesDir/src-atlas}, and is
     * read by the source-contract probes. Zero network, zero user data, and a
     * no-op when the atlas is absent (the probes then degrade to "not
     * provable" instead of lying).
     *
     * <p>Runs on a background thread: a first-launch unpack must never delay the
     * engine. Probes that run before it finishes simply re-run later, because
     * {@link DeepProbe#resetSourceCaches()} makes the readers re-read.
     */
    private void attachSourceAtlas() {
        final java.io.File dir = new java.io.File(getNoBackupFilesDir(), "src-atlas");
        DeepProbe.setSourceBase(dir);
        new Thread(() -> {
            try {
                java.io.File stamp = new java.io.File(dir, ".atlas-version");
                String want = AppInfo.VERSION_NAME + "/" + AppInfo.VERSION_CODE;
                if (stamp.isFile()) {
                    String have = new String(java.nio.file.Files.readAllBytes(stamp.toPath()),
                            java.nio.charset.StandardCharsets.UTF_8).trim();
                    if (want.equals(have)) {
                        DeepProbe.resetSourceCaches();
                        DeepProbe.noteAtlasReady();      // v3.4.6.k readiness latch
                        return;                          // already unpacked
                    }
                }
                // The atlas may be packed at the asset root (AGP's plain asset
                // merge) or under the Flutter module's bundle — try both.
                int n = unpackAssetDir("src-atlas", dir);
                if (n <= 0) n = unpackAssetDir("flutter_assets/src-atlas", dir);
                if (n <= 0) { DeepProbe.setSourceBase(null); return; }
                try {
                    java.nio.file.Files.write(stamp.toPath(),
                        want.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                } catch (Throwable ignored) { }
                DeepProbe.resetSourceCaches();
                DeepProbe.noteAtlasReady();
                Diag.i("deep", "source atlas ready: " + n + " file(s) under " + dir);
            } catch (Throwable t) {
                Diag.w("deep", "source atlas unpack failed: " + t);
                DeepProbe.setSourceBase(null);
            }
        }, "src-atlas").start();
    }

    /** Recursively copy an APK asset subtree to {@code out}; returns the file count. */
    private int unpackAssetDir(String assetPath, java.io.File out) {
        int count = 0;
        try {
            String[] kids = getAssets().list(assetPath);
            if (kids == null || kids.length == 0) {
                // a leaf: copy it
                if (!out.isDirectory()) {
                    java.io.File parent = out.getParentFile();
                    if (parent != null && !parent.isDirectory() && !parent.mkdirs()) return 0;
                    try (java.io.InputStream in = getAssets().open(assetPath);
                         java.io.OutputStream os = new java.io.FileOutputStream(out)) {
                        byte[] buf = new byte[16384];
                        for (int r; (r = in.read(buf)) > 0; ) os.write(buf, 0, r);
                    }
                    return 1;
                }
                return 0;
            }
            if (!out.isDirectory() && !out.mkdirs()) return 0;
            for (String k : kids) count += unpackAssetDir(assetPath + "/" + k, new java.io.File(out, k));
        } catch (Throwable ignored) { }
        return count;
    }

    // ═════════════════════════════════════════════════════════════════════════
    // v3.4.6.e — THE LIVE 56-FEATURE SELF-TEST HOOK (hosted Android 36 KVM CI)
    //
    // WHY: the CI smoke job only proved the activity OPENS. Every release that
    // shipped a dead Stop-Receiver button, oversized subtitles or a silently
    // disabled updater passed that gate. This hook lets the SAME emulator run
    // the SAME 56 probes the Help tab runs — inside real Android OS, against
    // real SharedPreferences, a real foreground service, a real PackageManager
    // and a real clipboard — and publish a machine-readable verdict to logcat.
    //
    // SAFETY (it can never be triggered by a user, and can never change state):
    //   · it requires an explicit launch extra (the launcher activity MUST stay
    //     exported for the home screen, so the gate is the flag itself),
    //   · it is INERT unless that flag is present: ONE boolean read on the
    //     launch intent at cold start, and nothing else at all,
    //   · the only thing it can ever do is run the user-visible "Run full app
    //     troubleshoot" action that the Help tab already exposes with one tap
    //     — no privileged action, no hidden setting, no network write,
    //   · the run itself is DeepProbe.runAll, i.e. snapshot → mutate → verify →
    //     restore in a finally block: settings and the receiver's up/down state
    //     come back exactly as the user left them,
    //   · the published line carries only booleans, counters, HTTP codes and
    //     feature names — and the full report is passed through the same
    //     PrivacyScrubber fixed-point proof the Help tab shows the user.
    // ═════════════════════════════════════════════════════════════════════════

    /** True while a CI self-test run is in flight (never re-entered). */
    private volatile boolean ciDeepProbeStarted;

    /** v3.4.6.f — GAP #4: the LIVE count of method names the Dart side
     *  actually invoked but this host answered notImplemented. The deep probe
     *  reads this instead of a hardcoded zero. */
    private static final Set<String> NOT_IMPLEMENTED_METHODS =
        ConcurrentHashMap.newKeySet();

    private static void markNotImplemented(String method) {
        NOT_IMPLEMENTED_METHODS.add(method == null ? "" : method);
    }

    /** Handle the `ci_run_deep_probe` launch extra (cold start + warm intent). */
    private void maybeStartCiDeepProbe(Intent i) {
        if (i == null) return;
        boolean want = false;
        try {
            want = i.getBooleanExtra(DeepProbe.CI_EXTRA, false);
        } catch (Throwable ignored) { }
        if (!want) return;
        runCiDeepProbe();
    }

    /**
     * The self-test driver: settle (~3 s so the receiver/auto-update cold-start
     * work finishes), run the real 56-probe matrix on a background thread, then
     * publish one line per probe + the parsed summary + the clipboard proof.
     */
    private void runCiDeepProbe() {
        if (ciDeepProbeStarted) return;
        ciDeepProbeStarted = true;
        main.postDelayed(() -> new Thread(() -> {
            // v3.4.6.k — AWAIT THE SOURCE ATLAS before any source-contract
            // verdict. The live Android 36 run proved the race: probes 75/76
            // finished in 0–7 ms against a not-yet-unpacked atlas and reported
            // a FALSE FAIL. Bounded (20 s) so a broken atlas can never hang CI.
            DeepProbe.awaitAtlas(20_000L);
            List<DeepProbe.Outcome> outcomes;
            try {
                outcomes = DeepProbe.runAll(deepHooks(), null);
                DeepProbe.remember(outcomes);
            } catch (Throwable t) {
                // The matrix itself refuses to run: publish a FAILING summary so
                // the workflow's assertion fails loudly instead of timing out.
                android.util.Log.i(DeepProbe.CI_TAG, DeepProbe.CI_SUMMARY_KEY
                        + " pass=0 fail=78 env_fail=0 total=78 clipboard_copied=false"
                        + " privacy_clean=false error=" + t.getClass().getSimpleName());
                android.util.Log.i(DeepProbe.CI_TAG, DeepProbe.CI_DONE_KEY + " aborted");
                return;
            }
            // 1 — every probe outcome, one parseable line each.
            int pass = 0, fail = 0;
            for (DeepProbe.Outcome o : outcomes) {
                if (o != null && o.pass) pass++; else fail++;
                android.util.Log.i(DeepProbe.CI_TAG, DeepProbe.ciProbeLine(o));
            }
            // 2 — THE SAME clipboard payload the Help tab hands the user, through
            //     BOTH lanes (native ClipboardManager + the Flutter Clipboard
            //     call), so CI proves the auto-copy contract on a real Android
            //     clipboard. The native write happens inline on THIS thread: the
            //     verification below must observe this thread's write.
            String report = "";
            boolean copied = false;
            try {
                report = buildDeepReport();
                if (report != null && !report.isEmpty()) {
                    try {
                        android.content.ClipboardManager cm =
                                (android.content.ClipboardManager)
                                    getSystemService(CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(android.content.ClipData.newPlainText(
                                    "AnantPlay deep report", report));
                        }
                    } catch (Throwable t) {
                        android.util.Log.i(DeepProbe.CI_TAG, "CLIPBOARD_WRITE_FAILED " + t);
                    }
                    for (int k = 0; k < 20 && !copied; k++) {
                        try {
                            android.content.ClipboardManager cm =
                                    (android.content.ClipboardManager)
                                        getSystemService(CLIPBOARD_SERVICE);
                            copied = cm != null && cm.hasPrimaryClip()
                                    && cm.getPrimaryClip() != null
                                    && cm.getPrimaryClip().getItemCount() > 0;
                        } catch (Throwable ignored) { }
                        if (!copied) {
                            try { Thread.sleep(100); } catch (InterruptedException ignored) { }
                        }
                    }
                    // the Flutter lane — the exact Help-tab call.
                    final String r = report;
                    main.post(() -> {
                        try { copyToClipboard(r); } catch (Throwable ignored) { }
                    });
                }
            } catch (Throwable t) {
                android.util.Log.i(DeepProbe.CI_TAG, "REPORT_BUILD_FAILED " + t);
            }
            boolean privacy = DeepProbe.ciPrivacyClean(report);
            // 3 — the parsed summary + the domain roll-up + the completion marker.
            android.util.Log.i(DeepProbe.CI_TAG,
                    DeepProbe.ciSummaryLine(outcomes, copied, privacy));
            android.util.Log.i(DeepProbe.CI_TAG,
                    "DEEP_PROBE_DOMAINS " + DeepProbe.ciDomainLine(outcomes)
                            + " version=" + AppInfo.VERSION_NAME
                            + " code=" + AppInfo.VERSION_CODE
                            + " sdk=" + Build.VERSION.SDK_INT);
            android.util.Log.i(DeepProbe.CI_TAG, DeepProbe.CI_DONE_KEY
                    + " pass=" + pass + " fail=" + fail + " total=" + outcomes.size());
        }, "ci-deep-probe").start(), 3000L);
    }

    /** The live engine (captured in configureFlutterEngine — the protected
     *  FlutterActivity getter is not reachable from Media3TextureBridge). */
    private FlutterEngine engine;

    FlutterEngine engineOrNull() { return engine; }

    @Override
    public void configureFlutterEngine(FlutterEngine engine) {
        this.engine = engine;
        super.configureFlutterEngine(engine);

        new MethodChannel(engine.getDartExecutor().getBinaryMessenger(), CH_CAST)
                .setMethodCallHandler(this::onCastCall);
        new MethodChannel(engine.getDartExecutor().getBinaryMessenger(), CH_PLAYER)
                .setMethodCallHandler(this::onPlayerCall);
        new MethodChannel(engine.getDartExecutor().getBinaryMessenger(), CH_SUBS)
                .setMethodCallHandler(this::onSubsCall);
        new MethodChannel(engine.getDartExecutor().getBinaryMessenger(), CH_BROWSER)
                .setMethodCallHandler(this::onBrowserCall);
        new MethodChannel(engine.getDartExecutor().getBinaryMessenger(), CH_SETTINGS)
                .setMethodCallHandler(this::onSettingsCall);
        new MethodChannel(engine.getDartExecutor().getBinaryMessenger(), CH_HISTORY)
                .setMethodCallHandler(this::onHistoryCall);
        new MethodChannel(engine.getDartExecutor().getBinaryMessenger(), CH_UPDATER)
                .setMethodCallHandler(this::onUpdaterCall);
        new MethodChannel(engine.getDartExecutor().getBinaryMessenger(), CH_TROUBLE)
                .setMethodCallHandler(this::onTroubleCall);
        // v3.4.6.a — the Dart-side crash reporter channel (see CH_CRASHLOG).
        new MethodChannel(engine.getDartExecutor().getBinaryMessenger(), CH_CRASHLOG)
                .setMethodCallHandler(this::onCrashlogCall);

        // ── EventChannels ──
        // v3.4.6.f — THE EVENTCHANNEL CONTRACT: every Dart-side consumer goes
        // through bridge.dart's SINGLETON broadcast hub, so the native side
        // sees AT MOST ONE onListen per channel name for the whole process
        // (zero duplicate onListen/onCancel — the `No active stream to
        // cancel` PlatformException in the v3.4.6.e CrashLog was the clobber
        // of FOUR parallel receiveBroadcastStream() products on this name).
        // Every onCancel below is idempotent (nulling an already-null sink is
        // a no-op, never a throw).
        new EventChannel(engine.getDartExecutor().getBinaryMessenger(), CH_CAST + "/events")
                .setStreamHandler(new EventChannel.StreamHandler() {
                    @Override public void onListen(Object a, EventChannel.EventSink s) {
                        castSink = s;
                        pushCastStatus();
                    }
                    @Override public void onCancel(Object a) {
                        // idempotent: never throws, sink simply goes dark.
                        if (castSink != null) castSink = null;
                    }
                });
        new EventChannel(engine.getDartExecutor().getBinaryMessenger(), CH_UPDATER + "/events")
                .setStreamHandler(new EventChannel.StreamHandler() {
                    @Override public void onListen(Object a, EventChannel.EventSink s) {
                        updateSink = s;
                        // v3.4.6.d — ZERO-RACE REPLAY: the launch check runs on a
                        // worker right after configureFlutterEngine, so it can beat
                        // Flutter's subscription. The cached gate blob is replayed
                        // here BEFORE the pending-state push, so ForceUpdateScreen
                        // always renders on a fast cold start.
                        replayGate(s);
                        pushUpdateState();
                    }
                    @Override public void onCancel(Object a) {
                        if (updateSink != null) updateSink = null;
                    }
                });
        new EventChannel(engine.getDartExecutor().getBinaryMessenger(), CH_TROUBLE + "/events")
                .setStreamHandler(new EventChannel.StreamHandler() {
                    @Override public void onListen(Object a, EventChannel.EventSink s) { troubleSink = s; }
                    @Override public void onCancel(Object a) {
                        if (troubleSink != null) troubleSink = null;
                    }
                });
        // v3.4.6.c — the shell route pump (cast / DLNA / share / test → the
        // in-shell Mornye Cinema Player; openWebTab → the Browser tab).
        new EventChannel(engine.getDartExecutor().getBinaryMessenger(), "anantplay/shell/events")
                .setStreamHandler(new EventChannel.StreamHandler() {
                    @Override public void onListen(Object a, EventChannel.EventSink s) {
                        shellSink = s;
                        // A route queued before the shell subscribed replays now.
                        if (pendingRoute != null) {
                            Map<String, Object> r = pendingRoute;
                            pendingRoute = null;
                            main.post(() -> {
                                try { s.success(r); } catch (Throwable ignored) { }
                            });
                        }
                    }
                    @Override public void onCancel(Object a) {
                        if (shellSink != null) shellSink = null;
                    }
                });

        // the native Media3 player bridge: hardware video inside a Flutter Texture
        playerBridge = new Media3TextureBridge(this, engine);

        // v3.4.6.c — the Browser tab's hardened native WebBrowserView.
        registerBrowserPlatformView(engine);

        // v3.4.6.g — THE ZERO-GPU-COPY VIDEO SURFACE: the player's viewport is a
        // native android.view.SurfaceView hosted as the anantplay/video_surface
        // PlatformView. exoPlayer.setVideoSurfaceView() hands the decoded YUV
        // frames straight to Android's Hardware Composer — zero Impeller GPU
        // copy per frame (the severe-overheat fix for 5–6 hour marathon
        // playback); the SurfaceProducer texture stays as the fallback lane.
        registerVideoSurfacePlatformView(engine);

        // THE immediate on-launch auto-updater (the v3.2.0 contract, unchanged):
        // direct Tier-1/Tier-2 check with live progress into the glass banner.
        SelfUpdater.setUiListener(new SelfUpdater.UiListener() {
            @Override public void onUpdateAvailable(final String version) {
                main.post(() -> pushUpdateEvent("available", version == null ? "" : version));
            }
            @Override public void onDownloadProgress(final int percent) {
                main.post(() -> pushUpdateEvent("progress", String.valueOf(percent)));
            }
            @Override public void onUpdateState(final String bilingual) {
                main.post(() -> pushUpdateEvent("state", bilingual));
            }
        });
        // v3.4.6.d — THE MANDATORY GATE EVENT PUMP: every force-update state
        // change (available with current→new versions, live 0→100% download,
        // SHA-256 verify, installer handoff, failure + retry reason, up-to-
        // date) flows onto the anantplay/updater EventChannel so the shell's
        // ForceUpdateScreen renders the blocking gate with live progress.
        SelfUpdater.setGateListener(new SelfUpdater.GateListener() {
            @Override public void onAvailable(final String current, final String next, final String apkUrl) {
                main.post(() -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("t", "gate");
                    m.put("gate", "available");
                    m.put("current", current == null ? "" : current);
                    m.put("next", next == null ? "" : next);
                    pushGate(m);
                });
            }
            @Override public void onProgress(final int percent, final long bytes, final long total) {
                main.post(() -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("t", "gate");
                    m.put("gate", "progress");
                    m.put("percent", percent);
                    m.put("bytes", bytes);
                    m.put("total", total);
                    pushGate(m);
                });
            }
            @Override public void onVerify() {
                main.post(() -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("t", "gate");
                    m.put("gate", "verify");
                    pushGate(m);
                });
            }
            @Override public void onInstaller() {
                main.post(() -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("t", "gate");
                    m.put("gate", "installer");
                    pushGate(m);
                });
            }
            @Override public void onFailed(final String reason) {
                main.post(() -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("t", "gate");
                    m.put("gate", "failed");
                    m.put("reason", reason == null ? "" : reason);
                    pushGate(m);
                });
            }
            @Override public void onUpToDate() {
                main.post(() -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("t", "gate");
                    m.put("gate", "uptodate");
                    pushGate(m);
                });
            }
        });
        if (SelfUpdater.hasPendingUpdate(this)) {
            // v3.4.6.f — LAW #1: the pending re-arm may ONLY fire when the
            // pending version is STRICTLY newer than the installed build.
            // (v3.4.6.e armed this gate with next == 3.4.6.e == installed —
            // the literal self-lock screenshot.) hasPendingUpdate() already
            // enforces the same rule through pendingFile(); this is the
            // defense-in-depth mirror at the emission site.
            String pendingVer = SelfUpdater.pendingVersion(this);
            if (UpdateChecker.isNewer(pendingVer, AppInfo.VERSION_NAME)) {
                pushUpdateEvent("pending", pendingVer);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("t", "gate");
                m.put("gate", "available");
                m.put("current", AppInfo.VERSION_NAME);
                m.put("next", pendingVer);
                pushGate(m);
            } else {
                Diag.i("cast", "pending v" + pendingVer + " not newer than installed v"
                    + AppInfo.VERSION_NAME + " — gate NOT armed (self-lock killed)");
            }
            // v3.4.6.h — a cached verified APK still re-checks the wire: a
            // NEWER release than the cached one may exist (and the network
            // refresh keeps the banner honest).
            SelfUpdater.checkOnLaunch(this);
        } else {
            // v3.4.6.d — NO silent suppression: a fresh install/upgrade checks
            // on EVERY cold start (the K_AUTO_UPDATE preference still governs
            // the periodic JOB only; the CHECK always runs so the mandatory
            // gate can lock the app when a newer release exists).
            // checkOnLaunch FIRST re-arms the gate from the PERSISTED
            // required_update_version (Frame 0, zero network) — the
            // close-and-reopen bypass of v3.4.6.g is structurally dead.
            SelfUpdater.checkOnLaunch(this);
        }
        if (SelfUpdater.ACTION_INSTALL_NOW.equals(getIntent().getAction())) {
            SelfUpdater.installPendingUpdate(this, true);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        shellResumed = true;   // v3.4.6.g — the in-app route fast path gate
        // v3.5.0 — THE THAW (Guardrail #6): resumeTimers() ALWAYS runs BEFORE
        // webView.onResume() the moment the shell becomes visible again.
        try {
            WebBrowserView v = browserView;
            if (v != null) v.thawDeep();
        } catch (Throwable t) {
            Diag.w("web", "deep thaw: " + t);
        }
        pushCastStatus();          // the auto-open overlay re-check reads this live
        // v3.4.6.l — THE OTA RETRY-ON-RESUME (the real-phone "Pending" kill):
        // when the last signed sync is older than 24 h (or never landed),
        // every foreground resume retries the single-flight sync — the About
        // page's Remote config (signed) row flips to Verified with live
        // mirror/feed/rule counts once it lands.
        try {
            if (!OtaConfigSync.syncedRecently(prefs, 24L * 60L * 60L * 1000L)) {
                OtaConfigSync.sync(this);
            }
        } catch (Throwable t) {
            Diag.w("ota", "resume retry: " + t);
        }
        // v3.4.6.b — the onboarding resume contract: a fresh status blob ALSO
        // carries the live permission/install bits (overlay, notifications,
        // battery, unknown-sources, official-app presence), so the wizard's
        // WidgetsBindingObserver re-query resolves from ONE native push.
        pushOnboardingStatus();
        // v3.4.6.d — the official app's LIVE re-detect: a fresh version read
        // on EVERY resume (never a cached installed/version state — the
        // v3.4.6.c defect: installing/updating official AnantPlay while the
        // app was open never refreshed the onboarding pill).
        pushOfficialVersion();
        // v3.4.6.d — the installer/updater resumes: if the user just granted
        // install permission in system settings, the pending update or the
        // pending official-APK install resumes automatically.
        // v3.5.0 — THE STUCK-INSTALLER WATCHDOG (01:51–02:44 field audit): a
        // committed session whose terminal status never landed (Play Protect
        // ate the confirm sheet) releases its single-flight lock HERE, so the
        // gate's Update Now button always opens a fresh session instead of
        // deadlocking on "Install permission granted — resuming installation…".
        SelfUpdater.installStallCheck(this);
        SelfUpdater.resumePendingInstall(this);
        // v3.4.6.d — WARM RESUME, still zero-race: a phone left open for hours
        // must notice a release published after it started. checkOnLaunch()
        // handles the cold path with NO suppression at all; a warm re-entry
        // only re-checks when >5 minutes have passed since the last SUCCESSFUL
        // check (lastCheck is written before networking, so it is never a lie
        // about an attempt), and the 15-minute FAILURE backoff inside
        // checkAllowed() keeps an offline phone from ever looping.
        SelfUpdater.checkOnResume(this);
        // v3.4.6.i — the AnantPlayInstaller auto-resume: the moment the
        // "Install unknown apps" grant lands for OUR package while an
        // official-APP install is parked waiting for it, the real HTTPS
        // download (0% → 100%) restarts by itself — never stuck on
        // `0 · needs-permission` / `0 · busy`.
        AnantPlayInstaller.resumeIfWaiting(this);
        // the official APK handed to PackageInstaller leaves a cache copy
        // behind when the user cancels the 1-tap sheet — sweep it on resume.
        if (AnantPlayInstaller.anantplayInstalled(this)) {
            AnantPlayInstaller.sweepCache(this);
        }
    }

    // ── v3.4.6.h — THE OFFLINE→ONLINE NETWORK CALLBACK (Guarantee #2) ────────

    /** The live network callback handle (null before onCreate / after destroy). */
    private android.net.ConnectivityManager.NetworkCallback onlineTrigger;

    /**
     * Register the lightweight connectivity watcher: onAvailable (and the
     * first NET_CAPABILITY_VALIDATED flip) is the EXACT moment the phone
     * regains network — one call into SelfUpdater.noteNetworkTransition
     * clears the offline failure stamp and fires an immediate single-flight
     * update check. Fully guarded: a callback path must never crash the app.
     */
    private void registerOnlineTrigger() {
        try {
            android.net.ConnectivityManager cm = getSystemService(android.net.ConnectivityManager.class);
            if (cm == null) return;
            // v3.4.6.h — TRAP #1: the callback's FIRST event is synchronous.
            // registerDefaultNetworkCallback() immediately replays onAvailable
            // for the network we are already on, so a cold launch that is
            // ALREADY online would fire a second, redundant check on top of the
            // launch check. Seeding `wasOffline` from the live validated state
            // means only a REAL offline→online transition triggers the instant
            // check, while a launch-while-offline still fires the moment the
            // network returns.
            final boolean onlineNow = isOnlineNow(cm);
            onlineTrigger = new android.net.ConnectivityManager.NetworkCallback() {
                private boolean wasOffline = !onlineNow;
                @Override public void onAvailable(android.net.Network network) {
                    if (wasOffline) {
                        wasOffline = false;
                        try { SelfUpdater.noteNetworkTransition(MainActivity.this); }
                        catch (Throwable t) { Diag.w("selfupd", "online trigger: " + t); }
                    }
                }
                @Override public void onCapabilitiesChanged(android.net.Network network,
                        android.net.NetworkCapabilities caps) {
                    if (caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                            && wasOffline) {
                        wasOffline = false;
                        try { SelfUpdater.noteNetworkTransition(MainActivity.this); }
                        catch (Throwable t) { Diag.w("selfupd", "validated trigger: " + t); }
                    }
                }
                @Override public void onLost(android.net.Network network) {
                    wasOffline = true;   // the NEXT onAvailable is a real transition
                }
            };
            cm.registerDefaultNetworkCallback(onlineTrigger);
            Diag.i("selfupd", "offline→online trigger registered (instant update check on reconnect)");
        } catch (Throwable t) {
            Diag.w("selfupd", "online trigger registration: " + t);
        }
    }

    /**
     * v3.4.6.h — TRUE when the ACTIVE network is validated (internet actually
     * reachable, not merely "a network attached"). Used ONLY to seed the
     * connectivity callback so registration cannot double-fire a redundant
     * check when the app was already online at startup. Never throws.
     */
    private static boolean isOnlineNow(android.net.ConnectivityManager cm) {
        try {
            android.net.Network n = cm.getActiveNetwork();
            if (n == null) return false;
            android.net.NetworkCapabilities caps = cm.getNetworkCapabilities(n);
            return caps != null
                && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        } catch (Throwable t) {
            return false;   // "probably offline" costs one extra check — never a crash
        }
    }

    /** Unregister cleanly — never leak the callback (LAW #4 zero-regressions). */
    private void unregisterOnlineTrigger() {
        try {
            if (onlineTrigger != null) {
                getSystemService(android.net.ConnectivityManager.class)
                    .unregisterNetworkCallback(onlineTrigger);
                onlineTrigger = null;
            }
        } catch (Throwable t) {
            Diag.w("selfupd", "online trigger unregister: " + t);
        }
    }

    /** v3.4.6.d — the official app's live version pill (fresh on every resume). */
    private void pushOfficialVersion() {
        EventChannel.EventSink s = castSink;
        if (s == null) return;
        try {
            String v = AnantPlayInstaller.anantplayVersion(this);
            boolean installed = AnantPlayInstaller.anantplayInstalled(this);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("t", "officialVersion");
            m.put("installed", installed);
            m.put("version", v == null ? "" : v);
            s.success(m);
        } catch (Throwable t) {
            Diag.w("cast", "officialVersion push: " + t);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        shellResumed = false;  // v3.4.6.g — casts while backgrounded ride the BAL lane
        // v3.5.0 — THE WEBVIEW DEEP-FREEZE (Blueprint A1/B1/B2/B8/B9/B10 +
        // Guardrail #6): the Chromium renderer's timers, media and loads all
        // stop the moment the shell leaves the foreground — the single
        // largest avoidable CPU/heat source in the app is now gone.
        try {
            WebBrowserView v = browserView;
            if (v != null) v.freezeDeep();
        } catch (Throwable t) {
            Diag.w("web", "deep freeze: " + t);
        }
        // The overlay watcher keeps polling while paused (it is the one thing
        // that MUST run off-screen); everything else quiets down here.
    }

    /** v3.4.6.b — the permission/install snapshot the wizard auto-advance reads.
     *  v3.4.6.m — `coach` joins the frame: Slide 6's `✓ Finish` gate reads
     *  the Setup Coach completion stamp (K_COACH_COMPLETED) live. */
    private Map<String, Object> onboardingStatusMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("t", "onboardingStatus");
        m.put("overlay", Settings.canDrawOverlays(this));
        m.put("notif", Miui.notifGranted(this));
        m.put("battery", Miui.batteryUnrestricted(this));
        m.put("installs", AnantPlayInstaller.canRequestPackageInstalls(this));
        m.put("official", AnantPlayInstaller.anantplayInstalled(this));
        m.put("coach", AppPrefs.coachCompleted(prefs));
        return m;
    }

    private void pushOnboardingStatus() {
        EventChannel.EventSink s = castSink;
        if (s != null) s.success(onboardingStatusMap());
    }

    // ── v3.4.6.j — THE INSTANT OFFICIAL-INSTALL DETECTION (video_6 05:00) ────
    // Slide 2 used to stick at `100% · 0 · confirm` while the Android
    // PackageInstaller sheet sat on top of a PAUSED Flutter activity: the
    // install completed off-screen and nothing fired until the next resume.
    // Now a dynamic ACTION_PACKAGE_ADDED / PACKAGE_REPLACED receiver watching
    // me.champdev.weblock PLUS a 1 s poll while the confirm state is active
    // detect the EXACT install instant and emit {installed, version} on the
    // cast events channel — Slide 2 flips to glowing green and auto-advances.

    /** The package-added/replaced receiver (null while not registered). */
    private android.content.BroadcastReceiver packageInstallReceiver;

    /** The 1 s confirm-state poller (null while parked). */
    private Runnable officialInstallPoll;
    private int officialInstallPollTicks;

    /** Arm the instant-detection watch (idempotent). */
    private void startOfficialInstallWatch() {
        // 1 — the dynamic receiver (the OS-broadcast lane)
        if (packageInstallReceiver == null) {
            try {
                packageInstallReceiver = new android.content.BroadcastReceiver() {
                    @Override public void onReceive(android.content.Context c, android.content.Intent i) {
                        String pkg = i.getData() == null ? "" : String.valueOf(i.getData().getSchemeSpecificPart());
                        if (!AnantPlayInstaller.PKG.equals(pkg)) return;
                        Diag.i("install", "official AnantPlay package event: " + i.getAction());
                        announceOfficialInstalled();
                    }
                };
                android.content.IntentFilter f = new android.content.IntentFilter();
                f.addAction(android.content.Intent.ACTION_PACKAGE_ADDED);
                f.addAction(android.content.Intent.ACTION_PACKAGE_REPLACED);
                f.addDataScheme("package");
                // v3.4.6.j — targeting SDK 36 (Android 16): a dynamically
                // registered receiver MUST carry the export flag on API 33+,
                // else the register itself throws SecurityException and the
                // instant-install watcher dies silently. PACKAGE_* broadcasts
                // are system-protected → RECEIVER_NOT_EXPORTED; on API 26–32
                // the flag bits are undefined and 0 (the legacy exported
                // registration) is the only correct shape — the same int-flags
                // overload exists since API 26, so ONE call covers all APIs.
                registerReceiver(packageInstallReceiver, f,
                        android.os.Build.VERSION.SDK_INT >= 33
                                ? android.content.Context.RECEIVER_NOT_EXPORTED
                                : 0);
            } catch (Throwable t) {
                Diag.w("install", "receiver register: " + t);
                packageInstallReceiver = null;
            }
        }
        // 2 — the 1 s poll (the backgrounded-activity lane: broadcasts reach a
        //     paused process, but the poll guarantees detection even when an
        //     OEM delays/reorders them; bounded at 15 minutes).
        if (officialInstallPoll == null) {
            officialInstallPollTicks = 0;
            officialInstallPoll = new Runnable() {
                @Override public void run() {
                    if (officialInstallPoll != this) return;
                    if (AnantPlayInstaller.anantplayInstalled(MainActivity.this)) {
                        announceOfficialInstalled();
                        return;
                    }
                    if (++officialInstallPollTicks > 900) {   // 15 min bounded
                        stopOfficialInstallWatch();
                        return;
                    }
                    main.postDelayed(this, 1000);
                }
            };
            main.postDelayed(officialInstallPoll, 1000);
        }
    }

    /** Disarm the watch (install seen, or bounded lifetime). */
    private void stopOfficialInstallWatch() {
        if (packageInstallReceiver != null) {
            try { unregisterReceiver(packageInstallReceiver); } catch (Throwable ignored) { }
            packageInstallReceiver = null;
        }
        officialInstallPoll = null;
    }

    /** The EXACT-instant announcement: Slide 2 flips to `Installed ✓`. */
    private void announceOfficialInstalled() {
        stopOfficialInstallWatch();
        String v = AnantPlayInstaller.anantplayVersion(this);
        Diag.i("install", "official AnantPlay installed (v" + v + ")");
        Troubleshooter.record("INSTALL", "official AnantPlay install detected instantly · v" + v);
        // the Dart InstallEvent {t:'installed', v:'0', x:'<version>'}
        pushInstallEvent("installed", 0, v);
        // the pill + auto-advance paths re-read the live state
        pushOnboardingStatus();
        pushOfficialVersion();
        try { AnantPlayInstaller.sweepCache(this); } catch (Throwable ignored) { }
    }

    // ── anantplay/cast ────────────────────────────────────────────────────────

    private void onCastCall(MethodCall call, MethodChannel.Result result) {
        String m = call.method;
        try {
            if ("status".equals(m)) {
                result.success(castStatusMap());
            } else if ("arm".equals(m)) {
                // v3.4.6.f — GAP #3: this channel is the explicit Home
                // "Start Receiver" tap, the ONLY caller allowed to clear the
                // persisted user stop.
                ReceiverService.armFromUser(this);
                main.postDelayed(this::pushCastStatus, 400);
                result.success(true);
            } else if ("stop".equals(m)) {
                // v3.4.6.e — THE REAL STOP: requestStop clears `running`
                // SYNCHRONOUSLY (the answer below is already the truth), issues
                // BOTH teardown lanes, and the veto blocks the START_STICKY
                // zombie. The status event lands twice: the immediate push
                // here and ReceiverService.onDestroy's notifyReceiverDown() —
                // whichever the sink sees first wins; both carry running=false.
                ReceiverService.requestStop(this);
                pushCastStatus();
                main.postDelayed(this::pushCastStatus, 400);
                result.success(java.util.Collections.singletonMap("up",
                        (Object) Boolean.valueOf(ReceiverService.isUp())));
            } else if ("overlayGranted".equals(m)) {
                result.success(Settings.canDrawOverlays(this));
            } else if ("openOverlay".equals(m)) {
                // v3.4.6.i — the XRECORDER-STYLE GUIDE: the MANAGE_OVERLAY page
                // opens with the translucent animated step-card floating on
                // top of it (video_1 00:06–00:20); the legacy unguided launch
                // stays as the fallback.
                PermissionGuideActivity.openOverlayWithGuide(this);
                result.success(true);
            } else if ("notifGranted".equals(m)) {
                result.success(Miui.notifGranted(this));
            } else if ("requestBattery".equals(m)) {
                Miui.requestBattery(this);
                result.success(true);
            } else if ("batteryUnrestricted".equals(m)) {
                result.success(Miui.batteryUnrestricted(this));
            } else if ("autostartState".equals(m)) {
                result.success(Miui.autostartState(this).name());
            } else if ("confirmAutostart".equals(m)) {
                Miui.confirmAutostart(this, true);
                result.success(true);
            } else if ("openAutostart".equals(m)) {
                Miui.openAutostart(this);
                result.success(true);
            } else if ("openAppDetails".equals(m)) {
                Miui.openAppDetails(this);
                result.success(true);
            } else if ("officialInstalled".equals(m)) {
                result.success(officialInstalled());
            } else if ("officialVersion".equals(m)) {
                result.success(AnantPlayInstaller.anantplayVersion(this));
            } else if ("officialUpdateFacts".equals(m)) {
                // v3.4.6.i — the official-AnantPlay update pill facts:
                // {installed, latest, updateAvailable} — the installed
                // me.champdev.weblock versionName vs the latest
                // github.com/AnantPlay/android/releases/latest tag (zero
                // GitHub-REST calls; 10-minute async cache so the pill
                // never hammers the network per frame).
                result.success(AnantPlayInstaller.officialUpdateFacts(this));
            } else if ("onboardingStatus".equals(m)) {
                // v3.4.6.b — the on-demand permission/install snapshot (the
                // same blob resume pushes; the wizard's initState re-query).
                result.success(onboardingStatusMap());
            } else if ("onboardingStageQuery".equals(m)) {
                // v3.5.0 — TRAP #1: THE RESUME AUTHORITY. The Dart shell asks
                // for the slide to resume on at EVERY resume / route pump.
                // Precedence: this process's live wizard report → the
                // persisted K_ONBOARDING_STAGE → 0. Combined with the
                // ShellRoot bootstrap guard (no write on pre-hydration
                // defaults, no write for legacy finishers) this is what makes
                // "return from Display over other apps / App battery usage /
                // the Setup Coach ALWAYS lands on the persisted slide" true.
                result.success(resumeOnboardingStage(
                        AppPrefs.safeGetInt(prefs, AppPrefs.K_ONBOARDING_STAGE, 0)));
            } else if ("openOfficial".equals(m)) {
                Miui.openAnantPlay(this);
                result.success(true);
            } else if ("openOfficialAppInfo".equals(m)) {
                // v3.5.0.a — THE OFFICIAL ANANTPLAY PiP OVERLAY KILLER
                // (video_3 03:26): a 1-tap helper that opens official
                // AnantPlay's (me.champdev.weblock) Android App Info screen,
                // where the user turns its floating red Cast PiP box off in
                // two taps (Notifications/Display over other apps → Off).
                // ZERO fork, ZERO vendored weblock code (Law #1) — this only
                // launches the OS's own details screen for the package.
                try {
                    android.content.Intent i = new android.content.Intent(
                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.fromParts("package", "me.champdev.weblock", null));
                    i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                    result.success(true);
                } catch (Throwable t) {
                    Diag.w("cast", "openOfficialAppInfo: " + t);
                    result.success(false);
                }
            } else if ("openOfficialWithCoach".equals(m)) {
                // v3.4.6.j — THE GUIDED ANANTPLAY SETUP COACH (video_5): start
                // the floating overlay (System Alert Window — ZERO
                // AccessibilityService) AND launch official AnantPlay in one
                // tap. The draggable glass card walks all 6 steps with 1-tap
                // Copy buttons; Finish Setup ✓ removes it cleanly.
                AnantPlayCoachService.start(this);
                Miui.openAnantPlay(this);
                result.success(true);
            } else if ("stopCoach".equals(m)) {
                // v3.4.6.j — leaving the guided setup early removes the overlay.
                AnantPlayCoachService.stop(this);
                result.success(true);
            } else if ("testPlayer".equals(m)) {
                // v3.4.6.j — the PURE NATIVE HARDWARE CINEMA PLAYER (Law #4):
                // the Test tap launches PlayActivity directly — a full-screen
                // opaque Activity whose arrival pauses MainActivity and
                // suspends the Flutter Impeller GPU renderer for the whole
                // playback session (zero compositor, zero lag, ~10% / 2 h).
                PlayActivity.launchNative(this, PlayActivity.TEST_URL,
                        "Sinhala Player Test", "", true, 0L);
                result.success(true);
            } else if ("shareText".equals(m)) {
                // v3.4.6.c — Help's 1-tap Share (the system ACTION_SEND sheet).
                String text = call.argument("text");
                try {
                    Intent send = new Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, text == null ? "" : text);
                    startActivity(Intent.createChooser(send, "Share report"));
                } catch (Throwable t) {
                    Diag.w("cast", "share: " + t);
                }
                result.success(true);
            } else if ("resetOnboarding".equals(m)) {
                // v3.4.6.c — "Run Setup Guide": drop the done flag AND the
                // version stamp (the shell's version gate re-opens once).
                prefs.edit()
                        .putBoolean(AppPrefs.K_ONBOARDING_DONE, false)
                        .putInt(AppPrefs.K_ONBOARDING_STAGE, 0)
                        .putInt(AppPrefs.K_ONBOARDING_VERSION, 0)
                        .apply();
                result.success(true);
            } else if ("finishOnboarding".equals(m)) {
                // v3.4.6.b — THE UNBREAKABLE FINISH PATH: a DEDICATED writer that
                // persists K_ONBOARDING_DONE directly through AppPrefs' own
                // setter — bypassing nothing (putBool would work too, but this
                // channel is the one surface that can NEVER be filtered by any
                // allowlist, backup or otherwise, and it pins the stage to 5).
                // v3.4.6.c — it ALSO stamps the wizard VERSION (2 = the current
                // 6-slide interactive wizard has been seen), so an upgrader's
                // gate never re-fires after Finish.
                AppPrefs.setOnboardingDone(prefs, true);
                AppPrefs.setOnboardingStage(prefs, 5);
                AppPrefs.setOnboardingVersion(prefs, 2);
                result.success(true);
            } else if ("canRequestPackageInstalls".equals(m)) {
                result.success(AnantPlayInstaller.canRequestPackageInstalls(this));
            } else if ("openUnknownSources".equals(m)) {
                // v3.4.6.i — the unknown-sources page opens WITH the
                // translucent guide card (the animated 'Allow from this source'
                // toggle mockup + the Xiaomi note); the legacy lane remains
                // the fallback inside the helper.
                result.success(
                        PermissionGuideActivity.openUnknownSourcesWithGuide(this));
            } else if ("installOfficialAnantPlay".equals(m)) {
                // v3.4.6.b — Slide 2's in-app installer: resolve the official
                // release → stream with live percent events → PackageInstaller
                // 1-tap sheet. Progress arrives on this channel's EventChannel.
                // v3.4.6.j — the INSTANT-install watch arms here: the
                // package-added/replaced receiver + the 1 s confirm-state poll
                // emit {installed, version} the moment the OS finishes — Slide
                // 2 can never stick at `100% · 0 · confirm` again.
                startOfficialInstallWatch();
                AnantPlayInstaller.installOfficial(this, new AnantPlayInstaller.Listener() {
                    @Override public void onProgress(final int percent, final String version) {
                        main.post(() -> pushInstallEvent("installProgress", percent, version));
                    }
                    @Override public void onState(final String state) {
                        main.post(() -> pushInstallEvent("installState", 0, state));
                    }
                });
                result.success(true);
            } else if ("watchOfficialInstall".equals(m)) {
                // v3.4.6.j — Slide 2's confirm-state watcher arm (the Dart side
                // calls this while the PackageInstaller sheet is visible).
                startOfficialInstallWatch();
                result.success(true);
            } else if ("copyToClipboard".equals(m)) {
                // v3.4.6.b — Slide 6's 1-tap Copy Index URL (the Sources &
                // Index Helper: paste into AnantPlay's Settings → Sources).
                copyToClipboard(call.<String>argument("text"));
                result.success(true);
            } else if ("saveIndexUrl".equals(m)) {
                // v3.4.6.b — the editable Saved Index URL box (one URL, trimmed;
                // K_INDEX_URL is a normal backed-up pref so it survives reset).
                String url = call.argument("url");
                String clean = url == null ? "" : url.trim();
                prefs.edit().putString(AppPrefs.K_INDEX_URL, clean).apply();
                result.success(clean);
            } else if ("openBatteryOptimization".equals(m)) {
                // v3.4.6.b — the universal background-stability deep link (every
                // device), with the OEM-aware page Miui already resolves.
                // v3.4.6.i — now WITH the translucent guide card (the mock list
                // highlighting 'No restrictions ✓').
                PermissionGuideActivity.openBatteryWithGuide(this);
                result.success(true);
            } else if ("oemName".equals(m)) {
                result.success(String.valueOf(Build.MANUFACTURER));
            } else if ("requestNotifications".equals(m)) {
                // v3.4.6.d — Slide 3's REAL in-app notifications grant (the
                // v3.4.6.c defect: the Notifications step opened the OVERLAY
                // page). API 33+: the native POST_NOTIFICATIONS runtime dialog
                // fires IN-APP (zero leaving the app); below 33 the system
                // toggles notifications through app details. A permanently
                // denied state falls back to ACTION_APP_NOTIFICATION_SETTINGS.
                requestNotificationsInApp();
                result.success(true);
            } else if ("openNotificationSettings".equals(m)) {
                // v3.4.6.d — the fallback lane: the app's own notification
                // settings page (the one Android 16's per-app toggle lives on).
                // v3.4.6.i — WITH the translucent 'Show notifications' guide.
                try {
                    Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
                    PermissionGuideActivity.stackedLaunch(this, i,
                            PermissionGuideActivity.GUIDE_NOTIFICATIONS);
                } catch (Throwable t) {
                    Diag.w("cast", "notif settings: " + t);
                    Miui.openAppDetails(this);
                }
                result.success(true);
            } else if ("watchOverlayGrant".equals(m)) {
                // v3.4.6.j — THE 90-SECOND BOUNDED OVERLAY RETURN-WATCHER
                // (200 ms poll, v3.4.6.m): the user is heading into
                // ACTION_MANAGE_OVERLAY_PERMISSION; the INSTANT it flips true
                // we snap MainActivity back to the front through the BAL-allowed
                // PendingIntent lane — the ESET-style instant auto-return.
                watchPermissionGrant("overlay");
                result.success(true);
            } else if ("watchInstallPermission".equals(m)) {
                // v3.4.6.j — the same 90 s watcher (v3.4.6.m: 200 ms poll) for the
                // unknown-sources install grant (the HyperOS Danger-warning
                // countdown comfortably fits in 90 s).
                watchPermissionGrant("installs");
                result.success(true);
            } else if ("watchBatteryGrant".equals(m)) {
                // v3.4.6.j — NEW: the battery-unrestricted watcher (slide 5's
                // "No restrictions ✓" flip) with the identical 90 s / 200 ms (v3.4.6.m) /
                // BAL snap-back contract.
                watchPermissionGrant("battery");
                result.success(true);
            } else if ("enterPip".equals(m)) {
                // v3.4.6.d — THE DEAD-CHANNEL FIX #1: the player's PiP button
                // invoked 'enterPip' and nothing answered. Real picture-in-
                // picture on the host activity (the Flutter engine keeps
                // rendering inside the PiP window).
                enterPipMode();
                result.success(true);
            } else if ("openExternal".equals(m)) {
                // v3.4.6.d — THE DEAD-CHANNEL FIX #2: the player's External
                // (VLC) button invoked 'openExternal' and nothing answered.
                // The URL is handed to the best external video player on the
                // device (VLC by default, mx/ system viewer as fallbacks).
                openExternalPlayer(call.<String>argument("url"));
                result.success(true);
            } else {
                markNotImplemented(call.method);
                result.notImplemented();
            }
        } catch (Throwable t) {
            result.error("cast", String.valueOf(t), null);
        }
    }

    private boolean officialInstalled() {
        try {
            getPackageManager().getPackageInfo(OnboardingWizard.ANANTPLAY_PKG, 0);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** The receiver status blob the Home hero card renders. */
    private Map<String, Object> castStatusMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        // v3.4.6.f — the frame discriminator the Dart castStatus() view
        // filters on; the OTHER frames on this shared EventChannel carry
        // their own t values and must never be read as receiver statuses.
        m.put("t", "castStatus");
        m.put("up", ReceiverService.isUp());
        m.put("port", ReceiverService.port());
        m.put("discoverable", ReceiverService.castDiscoverable());
        m.put("mdns", ReceiverService.isAnnounced());
        return m;
    }

    private void pushCastStatus() {
        EventChannel.EventSink s = castSink;
        if (s != null) s.success(castStatusMap());
    }

    // ── v3.4.6.d — the notifications runtime grant + the overlay return-watch ──

    /** The API-33+ in-app POST_NOTIFICATIONS dialog request code. */
    private static final int REQ_NOTIF = 30410;

    /**
     * v3.4.6.d — Slide 3's REAL notifications grant, in priority order:
     * granted already → push the fresh status; API 33+ → the native in-app
     * runtime dialog (onRequestPermissionsResult pushes the update); anything
     * else / permanently denied → the app's notification settings page.
     */
    private void requestNotificationsInApp() {
        if (Miui.notifGranted(this)) {
            pushOnboardingStatus();
            return;
        }
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIF);
                return;   // onRequestPermissionsResult pushes the fresh status
            } catch (Throwable t) {
                Diag.w("cast", "requestPermissions: " + t);
            }
        }
        // Permanently denied (or pre-33 with notifications off): the settings lane.
        // v3.4.6.i — WITH the translucent 'Show notifications' guide card.
        try {
            PermissionGuideActivity.openNotificationsWithGuide(this);
        } catch (Throwable t) {
            Diag.w("cast", "notif settings: " + t);
            Miui.openAppDetails(this);
        }
    }

    /** v3.4.6.d — the dialog answered: push the live snapshot to Flutter. */
    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIF) {
            pushOnboardingStatus();
            pushCastStatus();
        }
    }

    // ══ v3.4.6.j — THE 90-SECOND PERMISSION AUTO-RETURN WATCHERS ═════════════
    // (video_6 01:40–02:55 / video_4 01:30, the ESET-style instant return).
    // The old 30 s / 500 ms watcher died mid-countdown under Xiaomi HyperOS's
    // 10-second Danger warning (users landed back in the app a minute later
    // with the toggle ON but the wizard stuck). The new contract, shared by
    // all three permissions:
    //   · 90 s bounded lifetime (225 ticks) — survives the full HyperOS
    //     warning + toggle round trip with margin;
    //   · 200 ms polling (v3.4.6.m) — the EXACT millisecond flip is caught in-budget;
    //   · the return relaunch rides the BAL-ALLOWED PendingIntent lane
    //     (MODE_BACKGROUND_ACTIVITY_START_ALLOWED, API 34+) with
    //     NEW_TASK | SINGLE_TOP | REORDER_TO_FRONT — the same ESET-style
    //     instant foreground snap the cast auto-open uses;
    //   · ZERO AccessibilityService (the permanent law).

    /** The one shared watcher (one permission at a time, the live one). */
    private Runnable permissionWatcher;
    private int permissionWatchTicks;

    /** Which permission the live watcher polls. */
    private String watchKind;

    private boolean readWatchState(String kind) {
        switch (kind == null ? "" : kind) {
            case "overlay":  try { return Settings.canDrawOverlays(this); } catch (Throwable t) { return false; }
            case "installs": return AnantPlayInstaller.canRequestPackageInstalls(this);
            case "battery":  return Miui.batteryUnrestricted(this);
            default: return false;
        }
    }

    /** Arm the bounded watcher for one permission kind (overlay/installs/battery). */
    private void watchPermissionGrant(String kind) {
        stopOverlayWatcher();
        watchKind = kind;
        permissionWatchTicks = 0;
        permissionWatcher = new Runnable() {
            @Override public void run() {
                if (permissionWatcher != this) return;   // superseded or stopped
                permissionWatchTicks++;
                if (readWatchState(watchKind)) {
                    stopOverlayWatcher();
                    Diag.i("perm", watchKind + " grant observed in "
                            + (permissionWatchTicks * 200 / 1000f) + " s — BAL snap-back");
                    Troubleshooter.record("PERM", watchKind + " granted — instant auto-return fired");
                    // THE ESET-STYLE SNAP-BACK: the BAL-allowed PendingIntent
                    // relaunch (NEW_TASK | SINGLE_TOP | REORDER_TO_FRONT).
                    shellLaunchBal(MainActivity.this, "permission-granted-" + watchKind);
                    pushOnboardingStatus();
                    return;
                }
                if (permissionWatchTicks >= 600) {       // 90 s bounded lifetime (600 × 150 ms)
                    stopOverlayWatcher();
                    return;
                }
                // v3.5.0.a — 150 ms poll (was 200 ms): the real-phone Install
                // unknown apps round trip (video_3) snaps the shell back within
                // ~150 ms of the toggle flipping — the ESET-class instant
                // return, with the BAL relaunch firing the same frame.
                main.postDelayed(this, 150);
            }
        };
        // v3.5.0.a — 150 ms poll: instant permission auto-return (≤ 150 ms after
        // the grant flips on a normal Android 16 build).
        main.postDelayed(permissionWatcher, 150);
    }

    private void stopOverlayWatcher() {
        permissionWatcher = null;
        watchKind = null;
    }

    /** v3.4.6.d — real Picture-in-Picture on the Flutter host. */
    private void enterPipMode() {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                android.app.PictureInPictureParams p = new android.app.PictureInPictureParams.Builder().build();
                enterPictureInPictureMode(p);
            } else {
                Diag.w("cast", "pip needs API 26+");
            }
        } catch (Throwable t) {
            Diag.w("cast", "pip: " + t);
        }
    }

    /** v3.4.6.d — hand the stream to an external video player (VLC first). */
    private void openExternalPlayer(String url) {
        if (url == null || url.isEmpty()) return;
        try {
            android.net.Uri u = android.net.Uri.parse(url);
            // VLC's exported player activity first (the default choice), then
            // the generic ACTION_VIEW lane with a video MIME type.
            Intent vlc = new Intent(Intent.ACTION_VIEW).setDataAndType(u, "application/x-mpegURL")
                    .setPackage("org.videolan.vlc").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                startActivity(vlc);
                return;
            } catch (Throwable notInstalled) {
                Intent generic = new Intent(Intent.ACTION_VIEW).setDataAndType(u, "video/*")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(Intent.createChooser(generic, "Open with"));
            }
        } catch (Throwable t) {
            Diag.w("cast", "external: " + t);
        }
    }

    /** v3.4.6.b — Slide 2's live installer stream (progress/state on the cast events channel). */
    private void pushInstallEvent(String t, int v, String extra) {
        EventChannel.EventSink s = castSink;
        if (s == null) return;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("t", t);
        m.put("v", String.valueOf(v));
        m.put("x", extra == null ? "" : extra);
        s.success(m);
    }

    /** v3.4.6.b — the 1-tap Copy Index URL (system clipboard, guarded). */
    private void copyToClipboard(String text) {
        try {
            android.content.ClipboardManager cm =
                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null && text != null) {
                cm.setPrimaryClip(android.content.ClipData.newPlainText("AnantPlay index", text));
            }
        } catch (Throwable t) {
            Diag.w("cast", "clipboard refused: " + t);
        }
    }

    private void pushUpdateEvent(String t, String v) {
        EventChannel.EventSink s = updateSink;
        if (s == null) return;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("t", t);
        m.put("v", v);
        s.success(m);
    }

    /** v3.4.6.d — post one already-built event blob (null-safe, guarded). */
    private void pushEvent(EventChannel.EventSink s, Map<String, Object> m) {
        if (s == null) return;
        try { s.success(m); } catch (Throwable t) { Diag.w("shell", "pushEvent: " + t); }
    }

    /** v3.4.6.d — THE ZERO-RACE GATE DELIVERY: cache the blob, then push it.
     *  Cached FIRST so a not-yet-subscribed Flutter side still receives the
     *  last state the moment onListen() runs (see replayGate below).
     *  v3.4.6.f — LAW #1 DEFENSE IN DEPTH: an `available` blob whose `next`
     *  is not STRICTLY newer than `current` is rewritten to `uptodate` right
     *  here — a same-version lock can never pass through this pump, whatever
     *  upstream produced it. */
    private void pushGate(Map<String, Object> m) {
        if (m == null) return;
        if ("available".equals(m.get("gate"))) {
            String current = String.valueOf(m.get("current"));
            String next = String.valueOf(m.get("next"));
            if (!UpdateChecker.isNewer(next, current)) {
                Diag.i("cast", "gate pump refused same-version arm (" + current
                    + " → " + next + ") — rewriting to uptodate");
                m = new LinkedHashMap<>();
                m.put("t", "gate");
                m.put("gate", "uptodate");
            }
        }
        lastGatePayload = m;
        pushEvent(updateSink, m);
    }

    /** v3.4.6.d — REPLAY the latest gate blob into a freshly-subscribed sink.
     *  v3.4.6.f — LAW #1: the replay path (the exact cold-boot handoff that
     *  produced the v3.4.6.e → v3.4.6.e lock) re-arms ONLY a strictly-newer
     *  cached blob; a same-version cached blob is rewritten to uptodate. */
    private void replayGate(EventChannel.EventSink s) {
        Map<String, Object> m = lastGatePayload;
        if (m == null) {
            // nothing cached yet: at least re-arm any strictly-newer verified
            // pending APK (never a same-version one).
            if (SelfUpdater.hasPendingUpdate(this)
                    && UpdateChecker.isNewer(SelfUpdater.pendingVersion(this), AppInfo.VERSION_NAME)) {
                Map<String, Object> avail = new LinkedHashMap<>();
                avail.put("t", "gate");
                avail.put("gate", "available");
                avail.put("current", AppInfo.VERSION_NAME);
                avail.put("next", SelfUpdater.pendingVersion(this));
                lastGatePayload = avail;
                m = avail;
            } else {
                return;
            }
        } else if ("available".equals(m.get("gate"))) {
            String current = String.valueOf(m.get("current"));
            String next = String.valueOf(m.get("next"));
            if (!UpdateChecker.isNewer(next, current)) {
                m = new LinkedHashMap<>();
                m.put("t", "gate");
                m.put("gate", "uptodate");
                lastGatePayload = m;
            }
        }
        pushEvent(s, m);
    }

    private void pushUpdateState() {
        if (SelfUpdater.hasPendingUpdate(this)) {
            pushUpdateEvent("pending", SelfUpdater.pendingVersion(this));
        }
    }

    // ── anantplay/player ─────────────────────────────────────────────────────

    private void onPlayerCall(MethodCall call, MethodChannel.Result result) {
        if (playerBridge == null) {
            result.error("player", "bridge not ready", null);
            return;
        }
        playerBridge.handle(call, result);
    }

    // ── anantplay/subs ────────────────────────────────────────────────────────

    private void onSubsCall(MethodCall call, MethodChannel.Result result) {
        // v3.4.6.c — the subtitle workhorse rides ON the Media3TextureBridge
        // session (its cues render as the active Sinhala cue on the frames
        // stream, styled live by the Mornye HUD). These handoffs only need to
        // surface through the shell when no bridge session is live.
        try {
            if ("openPlayerSearch".equals(call.method)) {
                String url = call.argument("url");
                String title = call.argument("title");
                pushShellRoute("play", url == null ? "" : url,
                        title == null ? "" : title, "", false, 0L);
                result.success(true);
            } else {
                markNotImplemented(call.method);
                result.notImplemented();
            }
        } catch (Throwable t) {
            result.error("subs", String.valueOf(t), null);
        }
    }

    // ── anantplay/browser ────────────────────────────────────────────────────

    private void onBrowserCall(MethodCall call, MethodChannel.Result result) {
        try {
            if ("openInPlayer".equals(call.method)) {
                // v3.4.6.k — the captured/sniffed stream AND the zero-ad
                // YouTube lane land in the NATIVE hardware PlayActivity: the
                // YouTube payload also carries the caption track URL (auto-
                // translated to Sinhala inside the player) + the SponsorBlock
                // auto-skip segments.
                String url = call.argument("url");
                String headers = call.argument("headers");
                String title = call.argument("title");
                String captionUrl = call.argument("captionUrl");
                String segments = call.argument("segments") == null
                        ? "" : String.valueOf(call.argument("segments"));
                try {
                    android.content.Intent i = new android.content.Intent(this, PlayActivity.class)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                                    | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                                    | android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                            .putExtra("url", url == null ? "" : url)
                            .putExtra("title", title == null ? "" : title)
                            .putExtra("headers", headers == null ? "" : headers);
                    if (captionUrl != null && !captionUrl.isEmpty())
                        i.putExtra("ytCaptionUrl", captionUrl);
                    if (!segments.isEmpty() && !segments.equals("[]"))
                        i.putExtra("ytSegments", segments);
                    startActivity(i);
                    Diag.i("browser", "openInPlayer → native cinema (url="
                            + PlayActivity.hostOf(url) + ", captions="
                            + (captionUrl != null && !captionUrl.isEmpty()) + ")");
                } catch (Throwable t) {
                    Diag.w("browser", "native open: " + t);
                    pushShellRoute("play", url == null ? "" : url,
                            title == null ? "" : title, headers == null ? "" : headers,
                            false, 0L);
                }
                result.success(true);
            } else if ("openWebTab".equals(call.method)) {
                // v3.4.6.c — the shell's live Browser tab (was: a PlayActivity
                // web handoff that rendered the OLD Java browser screen).
                String url = call.argument("url");
                pushShellRoute("web", url == null ? "" : url, "", "", false, 0L);
                result.success(true);
            } else if ("tabsState".equals(call.method)) {
                // v3.5.0.a FIX (TRAP #1) — the Flutter chrome's reconcile pull:
                // the BrowserScreen asks for the truth on mount/resume instead
                // of assuming the native push already arrived.
                WebBrowserView v = browserView;
                result.success(v == null ? "" : v.uiTabsJson());
            } else if ("openGoogleSignIn".equals(call.method)) {
                // v3.5.0.a FIX (TRAP #1b) — Settings → Browser & Privacy →
                // "Manage Website & Google Sign-In": open accounts.google.com
                // in a NORMAL PERSISTENT tab of the LIVE browser lane. In the
                // old headless build this opened a Java tab the user could not
                // see; now it switches to the Browser tab, creates the normal
                // tab, restores the cookie lane and shows the page.
                openBrowserTabFromNative("https://accounts.google.com/");
                result.success(true);
            } else if ("setBrowserFullscreen".equals(call.method)) {
                // v3.5.0.a FIX (TRAP #1c) — the Flutter full-screen toggle:
                // true full-screen (immersive system bars + the native edge
                // exit pill) PLUS the Flutter shell hiding its own bottom bar
                // and browser chrome. The pref is the single source of truth.
                Boolean on = call.argument("on");
                boolean want = on != null ? on
                        : !AppPrefs.browserFullscreen(prefs);
                prefs.edit().putBoolean(AppPrefs.K_BROWSER_FULLSCREEN, want).apply();
                WebBrowserView v = browserView;
                if (v != null) v.uiApplyFullscreen(want);
                pushBrowserTabs(v == null ? "" : v.uiTabsJson());
                result.success(want);
            } else if ("newTab".equals(call.method)) {
                WebBrowserView v = browserView;
                if (v != null) v.uiNewTab();
                result.success(v != null);
            } else if ("newGhostTab".equals(call.method)) {
                WebBrowserView v = browserView;
                if (v != null) v.uiNewGhostTab();
                result.success(v != null);
            } else if ("switchTab".equals(call.method)) {
                WebBrowserView v = browserView;
                Integer idx = call.argument("index");
                if (v != null && idx != null) v.uiSwitchTab(idx);
                result.success(v != null);
            } else if ("closeTab".equals(call.method)) {
                WebBrowserView v = browserView;
                Integer idx = call.argument("index");
                if (v != null && idx != null) v.uiCloseTab(idx);
                result.success(v != null);
            } else if ("closeAllTabs".equals(call.method)) {
                WebBrowserView v = browserView;
                if (v != null) v.uiCloseAllTabs();
                result.success(v != null);
            } else if ("loadNative".equals(call.method)) {
                // v3.4.6.c — load a URL inside the ATTACHED browser
                // PlatformView (the Browser tab's own omnibar handoffs).
                WebBrowserView v = browserView;
                if (v != null) {
                    String url = call.argument("url");
                    if (url != null && !url.isEmpty()) v.load(url);
                    result.success(true);
                } else {
                    result.success(false);
                }
            } else if ("applyBrowserTheme".equals(call.method)) {
                // v3.4.6.i — the Browser tab re-applies the themed background
                // (#FFFFFF light / #0F172A dark), the live user-agent (the
                // Desktop-site toggle) and the page color-scheme hint whenever
                // it (re)builds — the WebView is long-lived inside the shell.
                WebBrowserView v = browserView;
                if (v != null) v.applyTheme();
                result.success(v != null);
            } else if ("openHome".equals(call.method)) {
                // v3.4.6.j — the Browser bar's home button: the LIVE engine
                // home (the search engine's own page — the Settings switch
                // takes effect immediately, never a stale google.com).
                WebBrowserView v = browserView;
                if (v != null) v.load(WebBrowserView.homeUrlFor(prefs));
                result.success(v != null);
            } else if ("fetchUrl".equals(call.method)) {
                // v3.4.6.j — THE SOURCES-HUB INDEX READER (video_4 03:30–04:05
                // fix): the 1 MiB / 10 s / redirect-following / gzip-aware /
                // jsDelivr-mirror lane (SelfUpdateCore.fetchIndexFeed), run OFF
                // the main thread. The reply carries the body AND, on failure,
                // the EXACT sanitized reason (e.g. "HTTP 404",
                // "UnknownHostException: raw.githubusercontent.com") — never a
                // vague "unreachable (offline ok)". Zero GitHub-REST calls.
                final String url = call.argument("url");
                final MethodChannel.Result r = result;
                new Thread(() -> {
                    String body = "";
                    String error = "";
                    boolean mirror = false;
                    try {
                        SelfUpdateCore.IndexFetch f = SelfUpdateCore.fetchIndexFeed(url);
                        body = f.ok() ? f.body : "";
                        error = f.ok() ? "" : f.error;
                        mirror = f.viaMirror;
                        if (!f.ok()) {
                            Diag.w("browser", "fetchUrl failed: " + f.error);
                        }
                    } catch (Throwable t) {
                        Diag.w("browser", "fetchUrl: " + t);
                        error = String.valueOf(t);
                    }
                    final String b = body;
                    final String e = error;
                    final boolean m = mirror;
                    main.post(() -> {
                        try {
                            Map<String, Object> out = new LinkedHashMap<>();
                            out.put("body", b);
                            out.put("error", e);
                            out.put("mirror", m);
                            r.success(out);
                        } catch (Throwable ignored) { }
                    });
                }, "fetch-url").start();
            } else {
                markNotImplemented(call.method);
                result.notImplemented();
            }
        } catch (Throwable t) {
            result.error("browser", String.valueOf(t), null);
        }
    }

    /**
     * v3.5.0.a FIX (TRAP #1) — THE TAB-STATE PUMP: the headless WebBrowserView
     * hands its live model here; it rides the SAME shell event channel the
     * sniff/yt routes already use (t = 'browserTabs'), so the BrowserScreen's
     * single existing subscription receives it — no second stream, no fan-out.
     */
    private void pushBrowserTabs(String json) {
        if (json == null || json.isEmpty()) return;
        final EventChannel.EventSink s = shellSink;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("t", "browserTabs");
        m.put("url", json);
        if (s != null) {
            main.post(() -> { try { s.success(m); } catch (Throwable ignored) { } });
        }
        // A tab-state frame is LIVE STATE, never a queued user action: if the
        // shell has not subscribed yet it PULLS the truth on mount
        // (browserTabsState). Deliberately NOT written to pendingRoute — that
        // single slot carries a real cast/play handoff and must never be
        // overwritten by chrome traffic.
    }

    /**
     * v3.5.0.a FIX (TRAP #1b) — open a URL in a NORMAL persistent browser tab
     * and bring the user to the Browser tab. Shared by the Google sign-in row
     * and any native handoff that must land on the LIVE lane (never the dead
     * Java screen the headless build no longer shows).
     */
    private void openBrowserTabFromNative(String url) {
        main.post(() -> {
            try {
                WebBrowserView v = browserView;
                if (v != null) {
                    v.uiRestoreCookieLane();       // TRAP #2 — persistent lane first
                    v.uiNewTabAt(url);
                } else {
                    // The Browser tab was never mounted: route the shell there
                    // with the URL; the PlatformView loads it on creation.
                    pushShellRoute("web", url, "", "", false, 0L);
                }
            } catch (Throwable t) {
                Diag.w("browser", "native tab: " + t);
            }
        });
    }

    // ── the Browser tab's native PlatformView (anantplay/webview) ────────────

    /** The one attached browser view (null while the Browser tab is offstage). */
    private WebBrowserView browserView;

    /** v3.4.6.j — main-thread home reload after a search-engine change. */
    private void syncBrowserEngineHome() {
        main.post(() -> {
            try {
                WebBrowserView v = browserView;
                if (v != null) v.applySearchEngineHome();
            } catch (Throwable t) {
                Diag.w("browser", "engine home sync: " + t);
            }
        });
    }

    /**
     * v3.4.6.c — the PlatformView factory hosting the hardened WebBrowserView
     * (MIXED_CONTENT_NEVER_ALLOW · BridgeGuard Blob capture · StreamSniffer ·
     * ad-block counter · reader dark — the full native browser, now INSIDE the
     * Mornye shell instead of the old Java screen). PlatformViewFactory is an
     * abstract class (create() + onDispose()), NOT a lambda.
     */
    private void registerBrowserPlatformView(FlutterEngine engine) {
        engine.getPlatformViewsController()
                .getRegistry()
                .registerViewFactory("anantplay/webview",
                        new io.flutter.plugin.platform.PlatformViewFactory(
                                io.flutter.plugin.common.StandardMessageCodec.INSTANCE) {
                            @Override
                            public io.flutter.plugin.platform.PlatformView create(
                                    android.content.Context context, int viewId, Object args) {
                                // v3.4.6.d — HEADLESS: embedded in the Flutter
                                // shell, the view renders ONLY the hardened
                                // Chromium WebView viewport (zero Java browser
                                // chrome — the old toolbar/tab strip/speed dial
                                // never appear; BrowserScreen owns the UI).
                                final WebBrowserView v = new WebBrowserView(
                                    MainActivity.this, PLATFORM_VIEW_HEADLESS);
                                browserView = v;
                                // v3.5.0.a FIX (TRAP #1) — THE VISIBILITY FIX:
                                // headless mode omits 100% of the Java chrome
                                // (no [N] pill, no tab sheet, no full-screen
                                // pill), so the view now pushes its live tab /
                                // ghost / full-screen model to the Flutter
                                // BrowserScreen, which renders the controls the
                                // user actually sees and taps.
                                try { v.setHost(tabsJson -> pushBrowserTabs(tabsJson)); }
                                catch (Throwable t) { Diag.w("browser", "host: " + t); }
                                if (args instanceof Map) {
                                    Object url = ((Map<?, ?>) args).get("url");
                                    if (url instanceof String && !((String) url).isEmpty()) {
                                        v.load((String) url);
                                    }
                                }
                                return new io.flutter.plugin.platform.PlatformView() {
                                    @Override public View getView() { return v; }
                                    @Override public void dispose() {
                                        if (browserView == v) browserView = null;
                                        try { v.destroy(); } catch (Throwable ignored) { }
                                    }
                                };
                            }
                        });
    }

    // ── anantplay/settings ───────────────────────────────────────────────────

    /**
     * v3.4.6.g — THE ZERO-GPU-COPY VIDEO SURFACE PlatformView: a pure
     * android.view.SurfaceView whose holder is handed to the live bridge
     * session via exoPlayer.setVideoSurfaceView(). Decoded frames go from
     * MediaCodec through the Surface's BufferQueue straight to the Hardware
     * Composer and the display panel — Flutter/Impeller never composits the
     * video (no per-frame GPU copy at 60–120 Hz). That is the ~60–70% GPU
     * power cut that keeps a 5–6 hour marathon movie session cool; the
     * SurfaceProducer texture remains the automatic fallback lane when no
     * session is live or the platform view is not hosted.
     */
    private void registerVideoSurfacePlatformView(FlutterEngine engine) {
        engine.getPlatformViewsController()
                .getRegistry()
                .registerViewFactory("anantplay/video_surface",
                        new io.flutter.plugin.platform.PlatformViewFactory(
                                io.flutter.plugin.common.StandardMessageCodec.INSTANCE) {
                            @Override
                            public io.flutter.plugin.platform.PlatformView create(
                                    android.content.Context context, int viewId, Object args) {
                                final android.view.SurfaceView sv = new android.view.SurfaceView(context);
                                // v3.4.6.g — THE Z-ORDER CONTRACT (Trap #3): keep the
                                // video surface BELOW the Flutter window so the HWC
                                // composites it UNDER the glass HUD bars, the subtitle
                                // overlay and any modal bottom sheet — never on top of
                                // them. setZOrderMediaOverlay(false) is the default but
                                // is stated explicitly: the SurfaceView must never punch
                                // above the Flutter UI. Hybrid composition (the Dart
                                // PlatformViewLink + initExpensiveAndroidView lane) hosts
                                // it in the real view hierarchy so this holds.
                                sv.setZOrderMediaOverlay(false);
                                // attach on the main looper the moment the view
                                // exists; the bridge re-attaches on every open.
                                main.post(() -> {
                                    Media3TextureBridge b = playerBridge;
                                    if (b != null) b.attachSurfaceView(sv);
                                });
                                return new io.flutter.plugin.platform.PlatformView() {
                                    @Override public View getView() { return sv; }
                                    @Override public void dispose() {
                                        Media3TextureBridge b = playerBridge;
                                        if (b != null) main.post(() -> b.detachSurfaceView(sv));
                                    }
                                };
                            }
                        });
    }

    private void onSettingsCall(MethodCall call, MethodChannel.Result result) {
        String m = call.method;
        try {
            if ("getAll".equals(m)) {
                result.success(gatherSettings());
            } else if ("cacheStats".equals(m)) {
                // v3.4.6.j — Storage & Cache: the LIVE real-bytes breakdown
                // (app cache & WebView · subtitle cache · update cache · watch
                // history) the new sub-page renders.
                result.success(cacheStatsMap());
            } else if ("clearCache".equals(m)) {
                // v3.4.6.j — Clear all cache (app+WebView+subs+updates; the
                // history has its own row). Reply = the freed bytes.
                final MethodChannel.Result r = result;
                new Thread(() -> {
                    final long freed = clearAllCache();
                    main.post(() -> {
                        try { r.success(freed); } catch (Throwable ignored) { }
                    });
                }, "clear-cache").start();
            } else if ("putString".equals(m)) {
                final String key = call.<String>argument("key");
                prefs.edit().putString(key,
                        orEmpty(call.argument("value"))).apply();
                // v3.4.6.j — the Search engine switch takes effect IMMEDIATELY:
                // reload the live Browser tab onto the newly chosen engine's
                // own home instead of waiting for a restart.
                if (AppPrefs.K_SEARCH_ENGINE.equals(key)) syncBrowserEngineHome();
                result.success(true);
            } else if ("putBool".equals(m)) {
                prefs.edit().putBoolean(call.<String>argument("key"),
                        Boolean.TRUE.equals(call.argument("value"))).apply();
                result.success(true);
            } else if ("putInt".equals(m)) {
                // v3.4.6.h — THE TYPE-SAFETY LAW: any Number from the Dart
                // StandardMessageCodec (int or long) lands through the ONE
                // canonical writer, so a Long key (subSyncStepMs…) can never
                // again be stored an Integer (the v3.4.6.g ClassCastException
                // that killed Settings + Backup + the rebuild + search-engine
                // probes 30/56/65/70 in ONE write).
                Object v = call.argument("value");
                String key = call.<String>argument("key");
                // v3.4.6.m — THE WIZARD-STAGE SYNCHRONOUS WRITER: the stage is
                // persisted RIGHT BEFORE a system settings screen or the Setup
                // Coach opens (the Dart _persistStageBeforeLeaving contract),
                // so the write must be durable at that exact moment — commit(),
                // never apply() (a process death mid-grant used to resume the
                // wizard on a stale slide; combined with the ShellRoot
                // pre-hydration stage-0 write it reset users to Slide 1).
                if (AppPrefs.K_ONBOARDING_STAGE.equals(key) && v instanceof Number) {
                    boolean committed = false;
                    try {
                        // v3.5.0 — TRAP #1: every stage write ALSO updates the
                        // in-memory authority, so the resume lanes and the
                        // onboardingStageQuery answer can never disagree with
                        // what is on disk.
                        committed = prefs.edit().putInt(AppPrefs.K_ONBOARDING_STAGE,
                                noteOnboardingStage(((Number) v).intValue())).commit();
                    } catch (Throwable t) {
                        Diag.w("settings", "stage commit: " + t);
                    }
                    result.success(committed);
                    return;
                }
                boolean ok = v instanceof Number && AppPrefs.putTyped(prefs,
                        key, ((Number) v).longValue());
                result.success(ok);
            } else if ("putLong".equals(m)) {
                // v3.4.6.h — the explicit Long writer (the Subtitle Studio's
                // Sync-step control now rides this lane; canonicalized the
                // same way whatever number shape arrives).
                Object v = call.argument("value");
                boolean ok = v instanceof Number && AppPrefs.putTyped(prefs,
                        call.<String>argument("key"), ((Number) v).longValue());
                result.success(ok);
            } else if ("getBool".equals(m)) {
                result.success(prefs.getBoolean(call.<String>argument("key"),
                        Boolean.TRUE.equals(call.argument("def"))));
            } else if ("getInt".equals(m)) {
                Object d = call.argument("def");
                // v3.4.6.h — the type-safe int read (heals a Long-in-an-int
                // slot instead of ever throwing).
                result.success(AppPrefs.safeGetInt(prefs,
                        call.<String>argument("key"),
                        d instanceof Number ? ((Number) d).intValue() : 0));
            } else if ("getString".equals(m)) {
                Object d = call.argument("def");
                result.success(prefs.getString(call.<String>argument("key"),
                        d == null ? null : String.valueOf(d)));
            } else if ("exportBackup".equals(m)) {
                result.success(SettingsBackup.export(AppInfo.VERSION_NAME,
                        System.currentTimeMillis(), gatherSettings()));
            } else if ("importPreview".equals(m)) {
                SettingsBackup.Import r = SettingsBackup.parseImport(orEmpty(call.argument("json")));
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("ok", r.ok);
                out.put("error", r.error);
                out.put("errorSi", r.errorSi);
                out.put("rejected", r.rejected);
                out.put("count", r.values.size());
                result.success(out);
            } else if ("importBackup".equals(m)) {
                // v3.4.6.f — GAP #2: a REAL import (the UI previously only
                // showed a toast). Strict SettingsBackup validation first,
                // then apply every validated key synchronously and publish a
                // fresh gatherSettings() snapshot. Device-only onboarding
                // keys are NEVER overwritten by a restored backup.
                SettingsBackup.Import r =
                        SettingsBackup.parseImport(orEmpty(call.argument("json")));
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("ok", r.ok);
                out.put("error", r.error);
                out.put("errorSi", r.errorSi);
                out.put("rejected", r.rejected);
                if (!r.ok) {
                    out.put("applied", 0);
                    out.put("count", 0);
                    out.put("snapshot", gatherSettings());
                    result.success(out);
                    return;
                }
                int applied = 0;
                for (Map.Entry<String, Object> e : r.values.entrySet()) {
                    String key = e.getKey();
                    if (AppPrefs.K_ONBOARDING_DONE.equals(key)
                            || AppPrefs.K_ONBOARDING_STAGE.equals(key)
                            || AppPrefs.K_ONBOARDING_VERSION.equals(key)) {
                        continue;   // this device's wizard state stays untouched
                    }
                    // v3.4.6.h — every restored value lands through the ONE
                    // canonical writer: a Long key is putLong'd even when the
                    // parsed JSON number arrived as an Integer (MiniJson boxes
                    // small numbers as Integer), so a restore can never poison
                    // gatherSettings() again.
                    if (AppPrefs.putTyped(prefs, key, e.getValue())) applied++;
                }
                out.put("applied", applied);
                out.put("count", applied);
                out.put("snapshot", gatherSettings());
                result.success(out);
            } else if ("resetAll".equals(m)) {
                prefs.edit().clear().apply();
                result.success(true);
            } else {
                markNotImplemented(call.method);
                result.notImplemented();
            }
        } catch (Throwable t) {
            result.error("settings", String.valueOf(t), null);
        }
    }

    private static String orEmpty(Object o) { return o == null ? "" : String.valueOf(o); }

    /**
     * v3.4.6.i — THE RAW-MIRROR LAW (the FAIL 68 / snap-back kill).
     *
     * <p>The v3.4.6.h hand-maintained whitelist NEVER included the keys the
     * Flutter UI actually writes — aspectMode, fontFamily, accentHex, autoZip,
     * autoTranslateNonSi, continueWatching, homeTipDismissed, a probe's
     * round-trip string — so {@code AppState._optimistic} refreshed the mirror
     * from this map right after every write and each of those settings
     * SNAPPED BACK to its default on the very next frame (probe 68's
     * {@code string ✗} is exactly this: the write lands in SharedPreferences,
     * the read-back goes through the whitelist and the key is missing).
     *
     * <p>The fix: start from the FULL live {@link SharedPreferences#getAll()}
     * map — every key any surface ever wrote is now visible to the Dart
     * mirror — and then OVERLAY the normalized typed readers so known keys
     * are healed/canonicalized exactly like the backup surface (a corrupt
     * stored value still repairs on read; a Long key still reads a Long).
     * SettingsBackup.export() filters through BACKUP_KEYS itself, so the
     * backup surface is unchanged; unknown keys simply ride along in the live
     * mirror where nothing reads them.
     */
    private Map<String, Object> gatherSettings() {
        Map<String, Object> m = new LinkedHashMap<>(prefs.getAll());
        // v3.4.6.b — THE FINISH-BUTTON ROOT CAUSE FIX: the shell decides
        // Onboarding vs Home from this map, and onboardingDone/onboardingStage
        // were NEVER included (deliberately kept out of the BACKUP surface —
        // but gatherSettings() is the LIVE mirror, not the backup export!).
        // Live values are read through AppPrefs' own typed readers so a
        // corrupt stored value is normalized exactly like every other key.
        m.put(AppPrefs.K_ONBOARDING_DONE, AppPrefs.onboardingDone(prefs));
        m.put(AppPrefs.K_ONBOARDING_STAGE, AppPrefs.onboardingStage(prefs));
        // v3.4.6.c — the VERSION int the shell's upgrade gate reads (a v3.4.6.a
        // install answers 1 → the new wizard shows exactly once).
        m.put(AppPrefs.K_ONBOARDING_VERSION, AppPrefs.onboardingVersion(prefs));
        m.put(AppPrefs.K_THEME_MODE, AppPrefs.themeMode(prefs));
        m.put(AppPrefs.K_DYNAMIC_COLOR, AppPrefs.dynamicColor(prefs));
        m.put(AppPrefs.K_ACCENT, AppPrefs.accent(prefs));
        m.put(AppPrefs.K_UI_LANG, AppPrefs.uiLang(prefs));
        // v3.4.6.j — THE DUAL APP STYLE ('mornye' default | 'material') + the
        // history presentation: both round-trip through the live mirror.
        m.put(AppPrefs.K_APP_STYLE, AppPrefs.appStyle(prefs));
        m.put(AppPrefs.K_HISTORY_VIEW, AppPrefs.historyView(prefs));
        // v3.4.6.i — the FULL density string (spacious no longer collapses).
        m.put(AppPrefs.K_DENSITY, AppPrefs.density(prefs));
        m.put(AppPrefs.K_SHOW_WEB_TAB, AppPrefs.showWebTab(prefs));
        m.put(AppPrefs.K_DEFAULT_LANG, prefs.getString(AppPrefs.K_DEFAULT_LANG, Langs.DEFAULT));
        String reg = prefs.getString(AppPrefs.K_REGISTER, null);
        if (reg != null) m.put(AppPrefs.K_REGISTER, reg);
        m.put(AppPrefs.K_AUTO_FETCH, prefs.getBoolean(AppPrefs.K_AUTO_FETCH, true));
        m.put(AppPrefs.K_CINEMA_POLISH, AppPrefs.cinemaPolish(prefs));
        m.put(AppPrefs.K_FONT_SP, AppPrefs.fontSp(prefs));
        m.put(AppPrefs.K_SUB_COLOR, AppPrefs.subColor(prefs));
        m.put(AppPrefs.K_SUB_BG, AppPrefs.subBg(prefs));
        m.put(AppPrefs.K_SUB_BG_OPACITY, AppPrefs.subBgOpacity(prefs));
        m.put(AppPrefs.K_SUB_BOLD, AppPrefs.subBold(prefs));
        m.put(AppPrefs.K_SUB_BOTTOM_PCT, AppPrefs.subBottomPct(prefs));
        m.put(AppPrefs.K_SYNC_STEP_MS, AppPrefs.syncStepMs(prefs));
        m.put(AppPrefs.K_SEEK_STEP_MS, AppPrefs.seekStepMs(prefs));
        m.put(AppPrefs.K_GESTURES, AppPrefs.gestures(prefs));
        m.put(AppPrefs.K_AUTO_PIP, AppPrefs.autoPip(prefs));
        m.put(AppPrefs.K_KEEP_SCREEN_ON, AppPrefs.keepScreenOn(prefs));
        m.put(AppPrefs.K_AUTO_RESUME, AppPrefs.autoResume(prefs));
        m.put(AppPrefs.K_HUD_HIDE_MS, AppPrefs.hudHideMs(prefs));
        m.put(AppPrefs.K_DOH_DIAG, AppPrefs.dohDiag(prefs));
        m.put(AppPrefs.K_RECEIVER_NAME, AppPrefs.receiverName(prefs));
        m.put(AppPrefs.K_DLNASTART, AppPrefs.dlnaEnabled(prefs));
        m.put(AppPrefs.K_MDNS, AppPrefs.mdnsEnabled(prefs));
        m.put(AppPrefs.K_WORKER_URL, prefs.getString(AppPrefs.K_WORKER_URL, BridgeApi.DEFAULT_WORKER_URL));
        m.put(AppPrefs.K_AUTO_UPDATE, prefs.getBoolean(AppPrefs.K_AUTO_UPDATE, true));
        m.put(AppPrefs.K_AUTO_OPEN_SNIFFED, prefs.getBoolean(AppPrefs.K_AUTO_OPEN_SNIFFED, true));
        m.put(AppPrefs.K_WEB_DESKTOP_UA, prefs.getBoolean(AppPrefs.K_WEB_DESKTOP_UA, false));
        m.put(AppPrefs.K_AD_BLOCK, prefs.getBoolean(AppPrefs.K_AD_BLOCK, true));
        m.put(AppPrefs.K_WEB_LINKS, prefs.getString(AppPrefs.K_WEB_LINKS, ""));
        m.put(AppPrefs.K_FREE_TRANSLATOR, prefs.getBoolean(AppPrefs.K_FREE_TRANSLATOR, true));
        m.put(AppPrefs.K_SURFACE_STYLE, prefs.getString(AppPrefs.K_SURFACE_STYLE, AppPrefs.SURFACE_GLASS));
        // v3.4.6.h — every int read in the live mirror is type-safe (heals a
        // mismatched stored Number instead of ever throwing ClassCastException).
        m.put(AppPrefs.K_BORDER_ALPHA, AppPrefs.safeGetInt(prefs, AppPrefs.K_BORDER_ALPHA, 30));
        m.put(AppPrefs.K_BOTTOM_BAR_STYLE, prefs.getString(AppPrefs.K_BOTTOM_BAR_STYLE, AppPrefs.BAR_FLOATING));
        m.put(AppPrefs.K_BOTTOM_BAR_LABELS, prefs.getBoolean(AppPrefs.K_BOTTOM_BAR_LABELS, true));
        m.put(AppPrefs.K_SHOW_TROUBLE_TAB, prefs.getBoolean(AppPrefs.K_SHOW_TROUBLE_TAB, true));
        m.put(AppPrefs.K_MOTION, prefs.getBoolean(AppPrefs.K_MOTION, true));
        m.put(AppPrefs.K_ACCENT_GLOW, prefs.getBoolean(AppPrefs.K_ACCENT_GLOW, true));
        m.put(AppPrefs.K_GLASS_CLARITY, AppPrefs.glassClarity(prefs));
        m.put(AppPrefs.K_GLASS_OUTLINES, AppPrefs.glassOutlines(prefs));
        m.put(AppPrefs.K_ICON_GLASS, AppPrefs.iconGlass(prefs));
        m.put(AppPrefs.K_UI_FONT, AppPrefs.uiFont(prefs));
        m.put(AppPrefs.K_SUB_COLOR_HEX, prefs.getString(AppPrefs.K_SUB_COLOR_HEX, ""));
        m.put(AppPrefs.K_SUB_OUTLINE, AppPrefs.safeGetInt(prefs, AppPrefs.K_SUB_OUTLINE, 0));
        m.put(AppPrefs.K_SUB_SHADOW, prefs.getBoolean(AppPrefs.K_SUB_SHADOW, false));
        m.put(AppPrefs.K_OMNIBAR_POS, prefs.getString(AppPrefs.K_OMNIBAR_POS, "bottom"));
        m.put(AppPrefs.K_SPEEDDIAL_COLS, AppPrefs.safeGetInt(prefs, AppPrefs.K_SPEEDDIAL_COLS, 3));
        // v3.4.6.i — the search-engine default is google on BOTH shores now
        // (the AppPrefs reader already defaulted to google; the raw read here
        // used 'ddg', so a fresh install's mirror disagreed with the engine).
        m.put(AppPrefs.K_SEARCH_ENGINE, AppPrefs.searchEngine(prefs));
        m.put(AppPrefs.K_WEB_CUSTOM_UA, prefs.getString(AppPrefs.K_WEB_CUSTOM_UA, ""));
        m.put(AppPrefs.K_READER_DARK, prefs.getBoolean(AppPrefs.K_READER_DARK, true));
        m.put(AppPrefs.K_FAVICONS, prefs.getBoolean(AppPrefs.K_FAVICONS, true));
        m.put(AppPrefs.K_SHOW_BLOCK_COUNT, prefs.getBoolean(AppPrefs.K_SHOW_BLOCK_COUNT, true));
        m.put(AppPrefs.K_ORIENTATION, prefs.getString(AppPrefs.K_ORIENTATION, "auto"));
        m.put(AppPrefs.K_EXTERNAL_PLAYER, prefs.getString(AppPrefs.K_EXTERNAL_PLAYER, "vlc"));
        m.put(AppPrefs.K_VOLUME_BOOST, AppPrefs.safeGetInt(prefs, AppPrefs.K_VOLUME_BOOST, 100));
        // v3.4.6.h — THE TYPE-SAFE LONG READ (the crash site itself): the
        // v3.4.6.g gatherSettings ran a blind prefs.getLong on a slot the
        // Dart bridge had stored an Integer into — safeGetLong heals it.
        m.put(AppPrefs.K_SLEEP_TIMER_MS, AppPrefs.safeGetLong(prefs, AppPrefs.K_SLEEP_TIMER_MS, -1L));
        m.put(AppPrefs.K_SKIP_VERSION, prefs.getString(AppPrefs.K_SKIP_VERSION, ""));
        m.put(AppPrefs.K_WEB_TABS, prefs.getString(AppPrefs.K_WEB_TABS, ""));
        m.put(AppPrefs.K_MIDNIGHT_DIMMER, AppPrefs.midnightDimmer(prefs));
        m.put(AppPrefs.K_MIDNIGHT_DIM_PCT, AppPrefs.midnightDimPct(prefs));
        // v3.4.6.b — the Sources & Index Helper's saved URL (backed-up key).
        m.put(AppPrefs.K_INDEX_URL, prefs.getString(AppPrefs.K_INDEX_URL, AppPrefs.DEFAULT_INDEX_URL));
        return m;
    }

    // ── anantplay/history ────────────────────────────────────────────────────

    private void onHistoryCall(MethodCall call, MethodChannel.Result result) {
        try {
            if ("list".equals(call.method)) {
                Object lim = call.argument("limit");
                int limit = lim instanceof Number ? ((Number) lim).intValue() : 20;
                List<WatchHistory.Item> items = WatchHistory.continueWatching(
                        WatchHistory.load(prefs), Math.max(1, Math.min(limit, WatchHistory.MAX)));
                result.success(WatchHistory.toJson(items));
            } else if ("remove".equals(call.method)) {
                WatchHistory.save(prefs, WatchHistory.remove(WatchHistory.load(prefs),
                        call.<String>argument("key")));
                result.success(true);
            } else if ("clear".equals(call.method)) {
                // v3.4.6.j — Storage & Cache: clear the whole Continue Watching
                // list (its own row; the cache clear never touches it).
                WatchHistory.save(prefs, new ArrayList<WatchHistory.Item>());
                result.success(true);
            } else {
                markNotImplemented(call.method);
                result.notImplemented();
            }
        } catch (Throwable t) {
            result.error("history", String.valueOf(t), null);
        }
    }

    // ══ v3.4.6.j — STORAGE & CACHE (video_1 00:50, the real MB breakdown) ════

    /** A directory's total size (bytes; 0 when missing/unreadable). */
    private static long dirSize(File dir) {
        if (dir == null || !dir.isDirectory()) return 0;
        long total = 0;
        try {
            File[] files = dir.listFiles();
            if (files == null) return 0;
            for (File f : files) {
                total += f.isDirectory() ? dirSize(f) : Math.max(0, f.length());
            }
        } catch (Throwable ignored) { }
        return total;
    }

    /** The live Storage & Cache breakdown (bytes): app cache & WebView,
     *  subtitle cache, update cache, watch history. */
    private Map<String, Object> cacheStatsMap() {
        File cacheDir = getCacheDir();
        long appCache = Math.max(0, dirSize(cacheDir) - dirSize(new File(cacheDir, "updates")));
        long subs = dirSize(new File(getFilesDir(), "subs"));
        long updates = dirSize(new File(cacheDir, "updates"));
        long history = 0;
        try {
            String h = prefs.getString(WatchHistory.K_HISTORY, "[]");
            history = h == null ? 0 : h.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        } catch (Throwable ignored) { }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("t", "cacheStats");
        m.put("appCache", appCache);
        m.put("subs", subs);
        m.put("updates", updates);
        m.put("history", history);
        m.put("total", appCache + subs + updates + history);
        return m;
    }

    /** v3.4.6.j — Clear all cache: the app/WebView cache, the subtitle cache
     *  and the update cache in one tap (the watch history NEVER — it has its
     *  own row). Returns the freed bytes.
     *  v3.5.0 — THE 20:36 CRASH KILL (field audit: pressing Back from Storage
     *  &amp; Cache crashed/relaunched the app): the old sweep recursively
     *  deleted EVERYTHING under getCacheDir() — including Chromium's LIVE
     *  app_webview/ and code_cache/ subdirs the renderer still held open and
     *  the flutter_assets scratch space — while the WebView was mounted. The
     *  new sweep deletes ONLY the app's own safe cache subdirectories
     *  (updates/, subtitles/, http/ + stale top-level temp files) and asks
     *  Chromium itself to clear its caches through WebView.clearCache(false)
     *  on the UI thread — the live dirs are never touched, so Back from the
     *  page never crashes. */
    private long clearAllCache() {
        long freed = 0;
        File cacheDir = getCacheDir();
        // the app's OWN cache subdirectories — never a live Chromium dir
        String[] safeSubs = {"updates", "subtitles", "http", "tmp"};
        try {
            for (String sub : safeSubs) {
                freed += deleteTree(new File(cacheDir, sub));
            }
            // stale top-level temp files only (never directories: a dir under
            // cacheDir/ can belong to the live renderer or the Flutter engine)
            File[] files = cacheDir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.isFile() && (f.getName().startsWith("tmp") || f.getName().endsWith(".tmp"))) {
                        freed += deleteTree(f);
                    }
                }
            }
        } catch (Throwable t) {
            Diag.w("storage", "app cache clear: " + t);
        }
        try {
            freed += deleteTree(new File(getFilesDir(), "subs"));
        } catch (Throwable t) {
            Diag.w("storage", "subs clear: " + t);
        }
        // v3.5.0 — the WebView's own caches clear through the framework API
        // on the UI thread (zero recursive deletes of live renderer dirs).
        try {
            runOnUiThread(() -> {
                try {
                    if (browserView != null) browserView.clearWebViewCaches();
                } catch (Throwable t) {
                    Diag.w("storage", "webview cache clear: " + t);
                }
            });
        } catch (Throwable t) {
            Diag.w("storage", "webview cache clear dispatch: " + t);
        }
        Diag.i("storage", "clear all cache freed " + (freed / 1024) + " KiB");
        Troubleshooter.record("STORAGE", "clear all cache freed "
                + (freed / 1024) + " KiB (app+subs+updates · live Chromium dirs untouched · 20:36 crash kill)");
        return freed;
    }

    /** Delete a file or tree, returning the bytes actually removed. */
    private static long deleteTree(File f) {
        if (f == null || !f.exists()) return 0;
        long size = 0;
        try {
            if (f.isDirectory()) {
                File[] children = f.listFiles();
                if (children != null) {
                    for (File c : children) size += deleteTree(c);
                }
            }
            long len = Math.max(0, f.length());
            if (f.delete()) size += len;
        } catch (Throwable ignored) { }
        return size;
    }

    // ── anantplay/updater ────────────────────────────────────────────────────

    private void onUpdaterCall(MethodCall call, MethodChannel.Result result) {
        try {
            if ("checkNow".equals(call.method)) {
                SelfUpdater.checkNow(this);
                result.success(true);
            } else if ("updateNow".equals(call.method)) {
                // v3.4.6.d — Update Now on the force-update gate: if a
                // verified APK is already pending, resume its install; a
                // failed/missing download re-runs the full resolve → permission
                // → download (single-flight) → verify → install pipeline.
                // v3.5.0 — THE NEVER-DEADLOCKED BUTTON: a stalled (abandoned)
                // session is released FIRST, so this tap ALWAYS opens a fresh
                // PackageInstaller session from the verified cached APK.
                SelfUpdater.freshInstallIfStalled(this);
                if (SelfUpdater.hasPendingUpdate(this)) {
                    SelfUpdater.installPendingUpdate(this, true);
                } else {
                    SelfUpdater.updateNow(this);
                }
                result.success(true);
            } else if ("pending".equals(call.method)) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("pending", SelfUpdater.hasPendingUpdate(this));
                m.put("version", SelfUpdater.pendingVersion(this));
                result.success(m);
            } else if ("appInfo".equals(call.method)) {
                // v3.4.6.f — the REAL installed identity, so the Dart side
                // gates the ForceUpdateScreen on the package's own version
                // (v3.4.6.e hardcoded a '3.4.6.e' literal that outlived its
                // release). Never a literal again.
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("versionName", AppInfo.VERSION_NAME);
                m.put("versionCode", AppInfo.VERSION_CODE);
                m.put("packageName", getPackageName());
                result.success(m);
            } else {
                markNotImplemented(call.method);
                result.notImplemented();
            }
        } catch (Throwable t) {
            result.error("updater", String.valueOf(t), null);
        }
    }

    // ── anantplay/troubleshoot ───────────────────────────────────────────────

    // v3.4.6.a — the Dart-side crash reporter (see CH_CRASHLOG). The payload is
    // {kind: 'FlutterError'|'PlatformError', zone: str, error: str, stack: str}.
    // The report lands in the SAME CrashLog file the native recorder writes,
    // stamped with THIS build's versionCode so stale reports auto-clear on the
    // next update. Every branch is guarded: a crash inside the crash reporter
    // must never itself crash the app — the worst case is a Diag ring entry.
    private void onCrashlogCall(MethodCall call, MethodChannel.Result result) {
        try {
            if (!"report".equals(call.method)) { markNotImplemented(call.method);
                result.notImplemented(); return; }
            final Object kindArg = call.argument("kind");
            final Object zoneArg = call.argument("zone");
            final Object errorArg = call.argument("error");
            final Object stackArg = call.argument("stack");
            final String kind = kindArg instanceof String ? (String) kindArg : "Dart";
            final String zone = zoneArg instanceof String ? (String) zoneArg : "main";
            final String error = errorArg instanceof String ? (String) errorArg : "unknown";
            final String stack = stackArg instanceof String ? (String) stackArg : "";
            final String deviceInfo = "sdk " + Build.VERSION.SDK_INT + " (Dart " + kind + ", zone " + zone + ")";
            final String report = CrashLog.format(
                    System.currentTimeMillis(), AppInfo.VERSION_NAME, AppInfo.VERSION_CODE,
                    deviceInfo, "flutter-main",
                    new IllegalStateException(error + "\n" + stack));
            new Thread(() -> {
                try {
                    boolean ok = CrashLog.writeAtomically(getFilesDir(), report);
                    Diag.e("crashlog", "dart-side crash recorded (" + kind + ", persisted=" + ok + ")");
                } catch (Throwable t) {
                    Diag.e("crashlog", "dart-side crash persist refused: " + t);
                }
            }, "crashlog").start();
            result.success(true);
        } catch (Throwable t) {
            Diag.e("crashlog", "report handler refused: " + t);
            try { result.success(false); } catch (Throwable ignored) { }
        }
    }

    private void onTroubleCall(MethodCall call, MethodChannel.Result result) {
        try {
            if ("runProbe".equals(call.method)) {
                final android.content.Context ctx = this;
                final int port = ReceiverService.port();
                final String worker = prefs.getString(AppPrefs.K_WORKER_URL, BridgeApi.DEFAULT_WORKER_URL);
                new Thread(() -> {
                    try {
                        List<FeatureProbe.Outcome> outcomes = FeatureProbe.runAll(
                                port, worker, ctx.getFilesDir(), false, null);
                        FeatureProbe.remember(outcomes);
                        main.post(() -> {
                            EventChannel.EventSink s = troubleSink;
                            if (s != null) s.success(probeJson(outcomes));
                        });
                    } catch (final Throwable t) {
                        main.post(() -> {
                            EventChannel.EventSink s = troubleSink;
                            if (s != null) s.success(MiniJson.quote("probe failed: " + t));
                        });
                    }
                }, "probe").start();
                result.success(true);
            } else if ("runDeepProbe".equals(call.method)) {
                // v3.4.6.f — THE 6-DOMAIN FULL-APP DEEP TROUBLESHOOTER: 56 live
                // probes across every feature in the app, transactional
                // (the user's settings + receiver state are snapshotted BEFORE
                // and restored in DeepProbe.runAll's finally), each outcome
                // PASS/FAIL + ms + detail, the full report privacy-scrubbed.
                // LIVE PROGRESS: the listener pushes one frame per completed
                // probe ({t:'deep', done:n, total:56, outcome:{…}}) so the
                // Help tab renders "Running 56 deep feature probes… 32/56";
                // the final full outcome list lands when the run ends and the
                // clipboard auto-copy happens on the Dart side.
                new Thread(() -> {
                    try {
                        DeepProbe.Listener progress = new DeepProbe.Listener() {
                            int done = 0;
                            @Override public void onProbeStart(int id, String domain, String name) {
                                // v3.4.6.g — THE LIVE STEP-BY-STEP FEED: the
                                // start frame lets the Help tab render
                                // "▶ Checking #34 Security hardening flags…"
                                // the instant a probe begins — the user watches
                                // every feature being verified live, not just
                                // the counter.
                                Map<String, Object> frame = new LinkedHashMap<>();
                                frame.put("t", "deepStart");
                                frame.put("id", id);
                                frame.put("domain", domain);
                                frame.put("name", name);
                                main.post(() -> {
                                    EventChannel.EventSink s = troubleSink;
                                    // v3.4.6.g — send the MAP, not a JSON string:
                                    // the Dart deepStartEvents() filter routes Maps
                                    // (StandardMessageCodec encodes LinkedHashMap
                                    // natively). The old MiniJson.write(frame) string
                                    // was dropped by `e is Map` → the live feed was
                                    // dead on the real phone (Trap #2).
                                    if (s != null) s.success(frame);
                                });
                            }
                            @Override public void onProbeDone(DeepProbe.Outcome o) {
                                done++;
                                Map<String, Object> frame = new LinkedHashMap<>();
                            frame.put("t", "deep");
                            frame.put("done", done);
                            frame.put("total", 64);
                            frame.put("outcome", deepOutcomeMap(o));
                            main.post(() -> {
                                EventChannel.EventSink s = troubleSink;
                                // v3.4.6.g — the MAP lane (see onProbeStart): the
                                // Dart deepProgressEvents() filter routes Maps, so
                                // the live counter + ✓/✗ feed work on the real phone.
                                if (s != null) s.success(frame);
                            });
                            }
                        };
                        List<DeepProbe.Outcome> outcomes = DeepProbe.runAll(deepHooks(), progress);
                        DeepProbe.remember(outcomes);
                        main.post(() -> {
                            EventChannel.EventSink s = troubleSink;
                            if (s != null) s.success(deepProbeJson(outcomes));
                        });
                    } catch (final Throwable t) {
                        main.post(() -> {
                            EventChannel.EventSink s = troubleSink;
                            if (s != null) s.success(MiniJson.quote("deep probe failed: " + t));
                        });
                    }
                }, "deep-probe").start();
                result.success(true);
            } else if ("lastResults".equals(call.method)) {
                result.success(probeJson(FeatureProbe.lastResults()));
            } else if ("lastDeepResults".equals(call.method)) {
                result.success(deepProbeJson(DeepProbe.lastResults()));
            } else if ("nativeCrashTop".equals(call.method)) {
                // v3.4.6.k — THE HONEST CRASH GATE'S DART HALF (probe 87): the
                // raw native last_crash.txt top lines (THIS build only —
                // CrashLog version-stamps and auto-expires older records), so
                // the Dart audit can FAIL on a native uncaught crash too, not
                // just Dart-side FlutterError events.
                java.util.List<String> top = new java.util.ArrayList<>();
                try {
                    for (String line : Troubleshooter.crashTop(
                            CrashLog.read(getFilesDir()), 8)) top.add(line);
                } catch (Throwable t) {
                    top.add("crash log unreadable: " + t.getClass().getSimpleName());
                }
                result.success(top);
            } else if ("auditReceiverRoundTrip".equals(call.method)) {
                // v3.4.6.k — THE TRANSACTIONAL RECEIVER ROUND TRIP (the
                // Part_03 04:18 non-disruptive law): the Dart layer's stop/
                // start audit rides THIS native lane so the standing user-stop
                // veto + the receiver state are snapshotted BEFORE and
                // restored in a finally — the raw 'stop'/'arm' channel pair
                // persisted a user stop and the re-arm was vetoed by it,
                // leaving the Cast Receiver STOPPED after every full
                // troubleshoot run (exactly the video's defect).
                final MethodChannel.Result r = result;
                new Thread(() -> {
                    boolean wasUp = ReceiverService.isUp();
                    boolean wasUserStop = ReceiverService.userStopped();
                    boolean stopLegOk = false, startLegOk = false, restored = false;
                    try {
                        if (wasUp) {
                            ReceiverService.requestStop(MainActivity.this);
                            for (int i = 0; i < 20 && ReceiverService.isUp(); i++)
                                try { Thread.sleep(100); } catch (InterruptedException ignored) { }
                            stopLegOk = !ReceiverService.isUp();
                            // clear the transient veto the probe lane set, arm,
                            // then put the ORIGINAL veto back in the finally
                            ReceiverService.setUserStop(MainActivity.this, false);
                            ReceiverService.arm(MainActivity.this, "dart-audit");
                            for (int i = 0; i < 40 && !ReceiverService.isUp(); i++)
                                try { Thread.sleep(100); } catch (InterruptedException ignored) { }
                            startLegOk = ReceiverService.isUp();
                        } else {
                            ReceiverService.setUserStop(MainActivity.this, false);
                            ReceiverService.arm(MainActivity.this, "dart-audit");
                            for (int i = 0; i < 40 && !ReceiverService.isUp(); i++)
                                try { Thread.sleep(100); } catch (InterruptedException ignored) { }
                            startLegOk = ReceiverService.isUp();
                            ReceiverService.requestStop(MainActivity.this);
                            for (int i = 0; i < 20 && ReceiverService.isUp(); i++)
                                try { Thread.sleep(100); } catch (InterruptedException ignored) { }
                            stopLegOk = !ReceiverService.isUp();
                        }
                        restored = ReceiverService.isUp() == wasUp;
                    } catch (Throwable t) {
                        Diag.w("trouble", "receiver audit: " + t);
                    } finally {
                        // THE ALWAYS-RESTORE CONTRACT: the exact pre-run
                        // running + userStop pair comes back, whatever happened.
                        try {
                            ReceiverService.setUserStop(MainActivity.this, wasUserStop);
                            if (wasUp && !ReceiverService.isUp()) {
                                ReceiverService.setUserStop(MainActivity.this, false);
                                ReceiverService.arm(MainActivity.this, "dart-audit-restore");
                                ReceiverService.setUserStop(MainActivity.this, wasUserStop);
                            } else if (!wasUp && ReceiverService.isUp()) {
                                ReceiverService.requestStop(MainActivity.this);
                            }
                        } catch (Throwable t) {
                            Diag.w("trouble", "receiver audit restore: " + t);
                        }
                    }
                    final Map<String, Object> reply = new LinkedHashMap<>();
                    reply.put("wasUp", wasUp);
                    reply.put("wasUserStop", wasUserStop);
                    reply.put("stopLegOk", stopLegOk);
                    reply.put("startLegOk", startLegOk);
                    reply.put("restored", restored && ReceiverService.isUp() == wasUp
                            && ReceiverService.userStopped() == wasUserStop);
                    main.post(() -> {
                        try { r.success(reply); } catch (Throwable ignored) { }
                    });
                }, "si-audit-recv").start();
            } else if ("deepReport".equals(call.method)) {
                // v3.4.6.e — the full structured report (Status Summary +
                // Domains A–F + Last Crash + Timeline), scrubbed, for the
                // clipboard auto-copy + Copy Again + Share.
                result.success(buildDeepReport());
            } else {
                markNotImplemented(call.method);
                result.notImplemented();
            }
        } catch (Throwable t) {
            result.error("trouble", String.valueOf(t), null);
        }
    }

    /** v3.4.6.e — one outcome as the LIVE progress frame's nested map. */
    private Map<String, Object> deepOutcomeMap(DeepProbe.Outcome o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", o.id);
        m.put("domain", o.domain);
        m.put("name", o.name);
        m.put("pass", o.pass);
        m.put("ms", o.ms);
        m.put("detail", o.detail == null ? "" : o.detail);
        return m;
    }

    /** v3.4.6.e — the deep outcomes as the Dart EventChannel JSON. */
    private String deepProbeJson(List<DeepProbe.Outcome> outcomes) {
        StringBuilder sb = new StringBuilder("[");
        boolean first = true;
        for (DeepProbe.Outcome o : outcomes) {
            if (!first) sb.append(',');
            first = false;
            sb.append(MiniJson.write(deepOutcomeMap(o)));
        }
        return sb.append(']').toString();
    }

    /**
     * v3.4.6.e — THE STRUCTURED DEEP REPORT: Status Summary + the Domain A–F
     * probe ledger + Last Crash + the timeline, end-to-end privacy-scrubbed.
     * This is the payload the Help tab auto-copies to the clipboard.
     *
     * v3.4.6.f — THE HONEST VERDICT LAW: every FAIL ✗ is pulled to the VERY
     * TOP of the report (its own block, before anything else), so nothing is
     * ever hidden behind 50 passing lines — the v3.4.6.e report hid a dead
     * worker (HTTP 0) and a captured crash behind "54/54 PASS".
     */
    String buildDeepReport() {
        List<DeepProbe.Outcome> outcomes = DeepProbe.lastResults();
        StringBuilder sb = new StringBuilder(8192);
        sb.append("AnantPlay Sinhala Player v").append(AppInfo.VERSION_NAME)
            .append(" (").append(AppInfo.VERSION_CODE).append(") — Deep Troubleshoot Report\n");
        sb.append("Android SDK ").append(Build.VERSION.SDK_INT)
            .append(" · privacy-safe (zero phone details / PII)\n\n");
        int pass = DeepProbe.passCount(outcomes);
        int fail = outcomes.size() - pass;
        // ── THE FAILS FIRST, at the very top, impossible to miss ──
        sb.append("== VERDICT: ").append(pass).append('/').append(outcomes.size())
            .append(" PASS · ").append(fail).append(" FAIL ==\n");
        if (fail > 0) {
            sb.append("== EVERY FAIL (nothing hidden) ==\n");
            for (DeepProbe.Outcome o : outcomes) {
                if (!o.pass) {
                    sb.append(String.format(java.util.Locale.US, "  FAIL %d. %s — %s%n",
                        o.id, o.name, o.detail == null ? "" : o.detail));
                }
            }
            sb.append('\n');
        }
        sb.append("== Status Summary ==\n");
        sb.append("probes: ").append(pass).append('/').append(outcomes.size()).append(" PASS\n");
        sb.append("receiver: ").append(ReceiverService.isUp() ? "up (port " + ReceiverService.port() + ")" : "down").append('\n');
        sb.append("official app: ").append(officialInstalled() ? "installed" : "not installed").append('\n');
        sb.append("permissions: notif=").append(Miui.notifGranted(this) ? "on" : "off")
            .append(" · overlay=").append(Settings.canDrawOverlays(this) ? "on" : "off")
            .append(" · battery=").append(Miui.batteryUnrestricted(this) ? "on" : "off").append('\n');
        sb.append('\n');
        String lastDomain = "";
        for (DeepProbe.Outcome o : outcomes) {
            if (!lastDomain.equals(o.domain)) {
                lastDomain = o.domain;
                sb.append("\n== Domain ").append(o.domain).append(" — ")
                    .append(domainTitle(o.domain)).append(" ==\n");
            }
            sb.append(String.format(java.util.Locale.US, "%s %d. %s — %d ms — %s%n",
                o.pass ? "PASS" : "FAIL", o.id, o.name, o.ms,
                o.detail == null ? "" : o.detail));
        }
        sb.append('\n');
        // Last crash (top-first) + the timeline, through the same scrubber.
        try {
            String crash = CrashLog.read(getFilesDir());
            java.util.List<String> top = Troubleshooter.crashTop(crash, 14);
            sb.append("== Last Crash (top-first) ==\n");
            if (top.isEmpty()) sb.append("(none captured)\n");
            else for (String l : top) sb.append(l).append('\n');
            sb.append('\n');
        } catch (Throwable ignored) { }
        try {
            java.util.List<String> lines = Troubleshooter.timelineLines();
            sb.append("== Timeline ==\n");
            for (String l : lines) sb.append(l).append('\n');
        } catch (Throwable ignored) { }
        return PrivacyScrubber.scrub(sb.toString());
    }

    private static String domainTitle(String d) {
        switch (d) {
            case "A": return "Auto-Updater Law";
            case "B": return "Home & Cast Receiver";
            case "C": return "Settings & Customizations";
            case "D": return "Browser";
            case "E": return "Cinema Player & Subtitles";
            case "F": return "Permissions, Security & Privacy";
            // v3.4.6.h — THE MISPRINTED HEADER FIX: the old default swept F, G
            // and every future domain into "Permissions & Privacy" (the
            // v3.4.6.g report printed "== Domain G — Permissions & Privacy =="
            // above the deep-systems probes). Each domain carries its OWN
            // title now.
            case "G": return "Deep Systems, Thermal & Cast";
            case "H": return "Live Flutter UI (Dart)";
            default: return "App Systems";
        }
    }

    /**
     * v3.4.6.g — THE MAIN-THREAD WebView READ (FAIL #34/#35's fix): the hardening
     * facts are read from the REAL WebSettings of the live WebBrowserView — but
     * ONLY on the UI looper. A background probe thread blocks behind a
     * CountDownLatch(1) for at most 3 s; any exception inside the read is caught
     * and reported with its EXACT class + message (never a bare RuntimeException
     * out of the probe, never a 1 ms threw:RuntimeException).
     */
    private boolean[] liveHardeningOnMain() {
        // v3.4.6.g — THE MAIN-THREAD FAST-PATH (Trap #4, probes 34/35): if we
        // are ALREADY on the main looper, read directly. Posting to main and
        // then awaiting a CountDownLatch FROM the main thread would deadlock
        // (the posted runnable can never run while main blocks in await) and
        // time out into a spurious RuntimeException on real Android 16. The
        // probes run on the deep-probe worker, but any main-thread caller is
        // now safe too — zero deadlock, zero RuntimeException.
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            return WebBrowserView.liveHardeningState();
        }
        final boolean[][] answer = new boolean[1][];
        final String[] failure = new String[1];
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        try {
            main.post(() -> {
                try {
                    answer[0] = WebBrowserView.liveHardeningState();
                } catch (Throwable t) {
                    failure[0] = t.getClass().getName()
                            + (t.getMessage() == null ? "" : ": " + t.getMessage());
                } finally {
                    done.countDown();
                }
            });
        } catch (Throwable postFail) {
            failure[0] = "main-post refused: " + postFail.getClass().getSimpleName();
            done.countDown();
        }
        try {
            if (!done.await(3, java.util.concurrent.TimeUnit.SECONDS)) {
                throw new IllegalStateException(
                        "WebView hardening read did not answer within 3 s (main thread busy)");
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
        if (failure[0] != null) {
            throw new IllegalStateException("WebView hardening read failed: " + failure[0]);
        }
        if (answer[0] == null) {
            throw new IllegalStateException("WebView hardening read returned nothing");
        }
        return answer[0];
    }

    private DeepProbe.Hooks deepHooks() {
        final android.content.Context ctx = this;
        final SharedPreferences p = prefs;
        // v3.4.6.h — THE FROZEN WORKER URL (FAIL 47's structural fix): resolve
        // the user's real worker URL ONCE, before ANY probe mutates prefs —
        // the live network legs (probe 47) must test the USER'S worker, never
        // a probe-written placeholder (C13's example.workers.dev).
        final String frozenWorkerUrl = AppPrefs.workerUrl(p);
        // v3.4.6.h — the exact sanitized reason behind the last worker HTTP 0
        // (Law #2: never a cryptic bare "HTTP 0").
        final java.util.concurrent.atomic.AtomicReference<String> lastWorkerError =
            new java.util.concurrent.atomic.AtomicReference<>("");
        return new DeepProbe.Hooks() {
            @Override public Map<String, Object> snapshotPrefs() {
                Map<String, Object> m = new LinkedHashMap<>();
                Map<String, ?> all = p.getAll();
                for (Map.Entry<String, ?> e : all.entrySet()) m.put(e.getKey(), e.getValue());
                return m;
            }
            @Override public void restorePrefs(Map<String, Object> snapshot) {
                android.content.SharedPreferences.Editor ed = p.edit().clear();
                for (Map.Entry<String, Object> e : snapshot.entrySet()) {
                    Object v = e.getValue();
                    if (v instanceof Boolean) ed.putBoolean(e.getKey(), (Boolean) v);
                    else if (v instanceof Integer) ed.putInt(e.getKey(), (Integer) v);
                    else if (v instanceof Long) ed.putLong(e.getKey(), (Long) v);
                    else if (v instanceof Float) ed.putFloat(e.getKey(), (Float) v);
                    else if (v instanceof String) ed.putString(e.getKey(), (String) v);
                }
                ed.commit();   // synchronous: the restore is complete before the run returns
            }
            @Override public void putPref(String key, Object value) {
                // v3.4.6.h — the canonical writer: the deep probe's own
                // mutation leg can never poison a Long slot with an Integer
                // (and the G1 audit now PROVES the healing on purpose).
                AppPrefs.putTyped(p, key, value);
            }
            @Override public Object getPref(String key) {
                return p.getAll().get(key);
            }
            @Override public boolean receiverUp() { return ReceiverService.isUp(); }
            @Override public boolean armReceiver() {
                // v3.4.6.h — THE RE-ARM RETRY (live Android 36): a start handed
                // to a service instance that was still tearing down needs one
                // more kick after the destroy completes. Two bounded attempts,
                // each verified by BOTH isUp() and a published port; an instance
                // that truly cannot arm still returns false (an honest FAIL).
                for (int attempt = 0; attempt < 2; attempt++) {
                    ReceiverService.arm(ctx, "deep-probe");
                    for (int i = 0; i < 40 && !ReceiverService.isUp(); i++) {
                        try { Thread.sleep(100); } catch (InterruptedException ignored) { }
                    }
                    // v3.4.6.g — "up" is not yet "serving": wait for the published
                    // port too, so B1/B3/B4 read a receiver that can answer HTTP.
                    if (ReceiverService.isUp() && awaitPort() > 0) return true;
                    try { Thread.sleep(300); } catch (InterruptedException ignored) { }
                }
                return ReceiverService.isUp() && ReceiverService.port() > 0;
            }
            @Override public boolean stopReceiver() {
                ReceiverService.requestStop(ctx);
                for (int i = 0; i < 20 && ReceiverService.isUp(); i++) {
                    try { Thread.sleep(100); } catch (InterruptedException ignored) { }
                }
                return ReceiverService.isUp();
            }
            @Override public boolean userStopped() { return ReceiverService.userStopped(); }
            @Override public void restoreUserStopped(boolean veto) {
                ReceiverService.setUserStop(ctx, veto);
            }
            @Override public int receiverPort() { return ReceiverService.port(); }
            /**
             * v3.4.6.g — THE PORT-PUBLICATION RACE (found by live Android 36 CI).
             * ReceiverService.isUp() flips the moment {@code running = this} is
             * assigned, but port() stays -1 until the HTTP server object exists.
             * armReceiver() returns on isUp(), so a probe that read port()
             * immediately could see -1 and bail out with HTTP 0 — a FALSE
             * "DLNA/mDNS down" verdict on a slow emulator (probes 9 + 10).
             * Wait, bounded, for the real port; a receiver that never binds
             * still returns -1 and the probe still FAILS honestly.
             */
            private int awaitPort() {
                for (int i = 0; i < 30; i++) {
                    int p = ReceiverService.port();
                    if (p > 0) return p;
                    try { Thread.sleep(100); } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return ReceiverService.port();
                    }
                }
                return ReceiverService.port();
            }
            @Override public int receiverInfoHttp() {
                int port = awaitPort();
                if (port <= 0) return 0;
                // The receiver is started asynchronously: isUp() flips before
                // the server socket accepts. Give the freshly armed service a
                // bounded readiness window instead of reporting a false
                // environment failure on a cold emulator.
                for (int attempt = 0; attempt < 12; attempt++) {
                    int code = httpCode(port, "/info");
                    if (code != 0) return code;
                    try { Thread.sleep(100); } catch (InterruptedException ignored) { }
                }
                return 0;
            }
            private int httpCode(int port, String path) {
                try {
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                        new java.net.URL("http://127.0.0.1:" + port + path).openConnection();
                    c.setConnectTimeout(1500); c.setReadTimeout(1500);
                    int code = c.getResponseCode();
                    c.disconnect();
                    return code;
                } catch (Throwable t) { return 0; }
            }
            @Override public int[] dlnaDescHttp() {
                int port = awaitPort();   // the same bounded port-readiness wait
                if (port <= 0) return new int[]{0, 0};
                for (int attempt = 0; attempt < 12; attempt++) {
                    int[] r = dlnaOnce(port);
                    if (r[0] != 0) return r;
                    try { Thread.sleep(100); } catch (InterruptedException ignored) { }
                }
                return new int[]{0, 0};
            }
            private int[] dlnaOnce(int port) {
                try {
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                        new java.net.URL("http://127.0.0.1:" + port + "/dlna/desc.xml").openConnection();
                    c.setConnectTimeout(1500); c.setReadTimeout(1500);
                    int code = c.getResponseCode();
                    boolean didl = false;
                    if (code == 200) {
                        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[4096];
                        try (java.io.InputStream in = c.getInputStream()) {
                            for (int n; (n = in.read(buf)) > 0 && bos.size() < 262144; ) bos.write(buf, 0, n);
                        }
                        didl = new String(bos.toByteArray(), java.nio.charset.StandardCharsets.UTF_8)
                            .contains("MediaRenderer");
                    }
                    c.disconnect();
                    return new int[]{code, didl ? 1 : 0};
                } catch (Throwable t) { return new int[]{0, 0}; }
            }
            @Override public boolean mdnsWireUp() {
                MdnsResponder r = ReceiverService.liveResponder();
                return r != null && r.isRunning();
            }
            @Override public boolean officialInstalled() {
                return AnantPlayInstaller.anantplayInstalled(ctx);
            }
            @Override public String officialVersion() {
                return AnantPlayInstaller.anantplayVersion(ctx);
            }
            @Override public boolean historyRoundTrip(String key) {
                try {
                    WatchHistory.Item it = new WatchHistory.Item(
                        "Deep Probe Round Trip", "https://example.com/probe.m3u8",
                        "", "url", 60000L, 300000L, System.currentTimeMillis());
                    WatchHistory.save(p, WatchHistory.upsert(WatchHistory.load(p), it));
                    List<WatchHistory.Item> items = WatchHistory.continueWatching(
                        WatchHistory.load(p), 20);
                    boolean found = false;
                    for (WatchHistory.Item x : items) found = found || x.url.equals(it.url);
                    WatchHistory.save(p, WatchHistory.remove(WatchHistory.load(p), it.key()));
                    return found;
                } catch (Throwable t) {
                    return false;
                }
            }
            @Override public boolean urlValid(String url) {
                return url != null && url.startsWith("http");
            }
            @Override public boolean notificationsGranted() { return Miui.notifGranted(ctx); }
            @Override public boolean overlayGranted() { return Settings.canDrawOverlays(ctx); }
            @Override public boolean batteryUnrestricted() { return Miui.batteryUnrestricted(ctx); }
            @Override public boolean installsGranted() {
                return AnantPlayInstaller.canRequestPackageInstalls(ctx);
            }
            @Override public int workerHealthHttp() {
                // v3.4.6.h — THE FROZEN WORKER URL: deepHooks() is constructed
                // BEFORE any probe mutates prefs, so this hook resolves the
                // USER'S REAL worker URL once, at construction (the v3.4.6.g
                // 5 ms HTTP 0 root cause: probe C13 wrote a probe URL into
                // K_WORKER_URL mid-run and the full-snapshot restore only ran
                // at the END — probe 47 then DNS-failed on the nonexistent
                // worker.example.workers.dev in ~5 ms and reported a broken
                // worker on a perfectly healthy phone).
                try {
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                        new java.net.URL(frozenWorkerUrl + "/health").openConnection();
                    c.setConnectTimeout(5000); c.setReadTimeout(6000);
                    int code = c.getResponseCode();
                    c.disconnect();
                    return code;
                } catch (Throwable t) {
                    lastWorkerError.set(t.getClass().getName()
                        + (t.getMessage() == null ? "" : ": " + briefWorkerError(t.getMessage())));
                    return 0;
                }
            }
            @Override public int workerResolveHttp() {
                // v3.4.6.f — THE REAL SUBTITLE-RESOLUTION LEG (probe 47's
                // second half): /api/resolve?title=The+Odyssey, same 5 s/6 s
                // caps, honestly reported (0 = unreachable → the probe
                // FAILS, never a fake PASS). v3.4.6.h — frozen URL + the
                // EXACT exception class/reason for the report.
                try {
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                        new java.net.URL(frozenWorkerUrl + "/api/resolve?title=The+Odyssey").openConnection();
                    c.setConnectTimeout(5000); c.setReadTimeout(6000);
                    int code = c.getResponseCode();
                    c.disconnect();
                    return code;
                } catch (Throwable t) {
                    lastWorkerError.set(t.getClass().getName()
                        + (t.getMessage() == null ? "" : ": " + briefWorkerError(t.getMessage())));
                    return 0;
                }
            }
            @Override public String workerLastError() {
                // v3.4.6.h — the EXACT sanitized reason the last worker leg
                // failed with ("java.net.UnknownHostException: Unable to
                // resolve host …"), so Probe 47 can NEVER print a cryptic
                // bare "HTTP 0" again (LAW #2: 100% honest diagnostics).
                return lastWorkerError.get();
            }
            @Override public java.util.List<String> crashTopLines() {
                // v3.4.6.f — THE CRASH GATE's live data: CrashLog.read() for
                // THIS build, top-first (CrashLog itself version-stamps every
                // record, so older-version reports auto-expire on upgrade).
                try {
                    String crash = CrashLog.read(ctx.getFilesDir());
                    return Troubleshooter.crashTop(crash, 8);
                } catch (Throwable t) {
                    return java.util.Collections.singletonList(
                        "crash log unreadable: " + t.getClass().getSimpleName());
                }
            }
            @Override public boolean[] updateTiersLive() {
                boolean t1 = false, t2 = false;
                try {
                    String tag = SelfUpdateCore.resolveLatestTagByRedirect(
                        "https://github.com/" + SelfUpdateCore.REPO + "/releases/latest");
                    t1 = tag != null && tag.matches("v[0-9]+\\.[0-9]+\\.[0-9]+(\\.[a-z])?");
                } catch (Throwable ignored) { }
                try {
                    String body = SelfUpdateCore.httpGet(SelfUpdateCore.rawLatestJsonUrl());
                    t2 = body != null && body.contains("\"version\"");
                } catch (Throwable ignored) { }
                return new boolean[]{t1, t2};
            }
            @Override public boolean forceGateArmed() {
                // v3.4.6.h — GUARANTEE #5 (Probe 5's honest verdict): armed
                // IFF a STRICTLY-newer release is actually known (persisted
                // required version or verified pending APK). The v3.4.6.g hook
                // answered lastGatePayload != null — an uptodate/failed blob
                // counted as "armed" and Probe 5 printed a false "gate armed
                // (update pending)" on a fully up-to-date phone.
                return SelfUpdater.isGateArmed(MainActivity.this);
            }
            @Override public int missingChannelHandlers() {
                // v3.4.6.f — GAP #4: the LIVE registry of notImplemented calls
                // this process actually observed (the CI wiring verifier is
                // still the static gate; this is the runtime mirror).
                return NOT_IMPLEMENTED_METHODS.size();
            }
            @Override public boolean[] browserHardening() {
                // v3.4.6.g — FAIL #34/#35's 1–2 ms RuntimeException fix: the old
                // code called WebBrowserView.liveHardeningState() DIRECTLY on
                // DeepProbe's background thread, and touching WebView/WebSettings
                // off the UI looper throws RuntimeException on real Android 16.
                // The read now dispatches cleanly onto the main handler behind a
                // CountDownLatch(1) with a 3 s timeout — an exception anywhere is
                // caught and reported with its exact class + message, never a
                // bare RuntimeException out of the probe.
                return liveHardeningOnMain();
            }
            @Override public boolean headlessBrowser() {
                // The same constant the PlatformView factory uses to construct
                // WebBrowserView (no separate hardcoded probe answer).
                WebBrowserView v = browserView;
                return v != null ? v.isHeadless() : PLATFORM_VIEW_HEADLESS
                    && WebBrowserView.platformViewHeadless();
            }
            @Override public boolean backupRoundTrip() {
                try {
                    Map<String, Object> snapshot = gatherSettings();
                    String doc = SettingsBackup.export(AppInfo.VERSION_NAME,
                        System.currentTimeMillis(), snapshot);
                    SettingsBackup.Import imp = SettingsBackup.parseImport(doc);
                    return imp.ok && imp.values.size() >= 50;
                } catch (Throwable t) {
                    return false;
                }
            }
            @Override public boolean sinhalaShapingOk() {
                String hostile = "{\\an8}<i>ආයුබෝවන්</i> &amp; මොකක්ද\u200bකරන්නේ";
                String clean = Cue.stripMarkup(hostile);
                String conjunct = Cue.stripMarkup("<i>ශ්‍රී ලංකා</i>\u200b");
                return !clean.contains("{\\") && !clean.contains("<i>")
                    && conjunct.equals("ශ්‍රී ලංකා") && conjunct.indexOf('\u200D') >= 0;
            }
            @Override public boolean playerBridgeLive() {
                return playerBridge != null;
            }
            // v3.5.0 — Domain N's two live lanes: the resolved engine setting
            // and the REAL ruleset size the AdBlockEngine holds (bundled asset
            // + the signed OTA adRules lane, loaded on App.onCreate).
            @Override public String netEngine() {
                return AppPrefs.netEngine(prefs);
            }
            @Override public int adRulesLoaded() {
                return AdBlockEngine.size();
            }
        };
    }

    /** v3.4.6.h — one sanitized line of a worker failure message (≤ 110 chars,
     *  single line — the shape Probe 47's report line carries). */
    private static String briefWorkerError(String message) {
        String one = message.replace('\n', ' ').replace('\r', ' ').trim();
        return one.length() <= 110 ? one : one.substring(0, 110) + "…";
    }

    private String probeJson(List<FeatureProbe.Outcome> outcomes) {
        StringBuilder sb = new StringBuilder("[");
        boolean first = true;
        for (FeatureProbe.Outcome o : outcomes) {
            if (!first) sb.append(',');
            first = false;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", o.id);
            m.put("name", o.name);
            m.put("pass", o.pass);
            m.put("ms", o.ms);
            m.put("detail", o.detail);
            sb.append(MiniJson.write(m));
        }
        return sb.append(']').toString();
    }

    // ── shared URL intents (ACTION_VIEW / ACTION_SEND route into the shell player) ──

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        // v3.4.6.c — a shared/opened URL, the SelfUpdater INSTALL_NOW action or
        // a queued cast all land here while we are alive: forward through the
        // shell route pump (the Mornye Cinema Player opens IN the shell).
        forwardLaunchRoute(i);
        // v3.4.6.e — a warm `am start --ez ci_run_deep_probe true` self-test.
        maybeStartCiDeepProbe(i);
        if (SelfUpdater.ACTION_INSTALL_NOW.equals(i.getAction())) {
            SelfUpdater.installPendingUpdate(this, true);
        }
    }

    @Override
    protected void onDestroy() {
        instance = null;
        stopOverlayWatcher();          // v3.4.6.d — never leak the 500 ms poll
        stopOfficialInstallWatch();    // v3.4.6.j — never leak the install watcher
        unregisterOnlineTrigger();     // v3.4.6.h — never leak the network callback
        // v3.5.0 — B9: a destroyed shell never leaves a live Chromium renderer
        // behind (the Flutter-disposed PlatformView alone does not cover the
        // headless browserView instance path).
        try {
            WebBrowserView v = browserView;
            if (v != null) v.destroy();
        } catch (Throwable t) {
            Diag.w("web", "browser destroy: " + t);
        }
        if (playerBridge != null) playerBridge.dispose();
        SelfUpdater.setUiListener(null);
        super.onDestroy();
    }

    private String firstHttpUrl(Intent i) {
        if (i == null) return null;
        if (Intent.ACTION_VIEW.equals(i.getAction()) && i.getData() != null) {
            String s = String.valueOf(i.getData());
            if (s.startsWith("http")) return s;
        }
        if (Intent.ACTION_SEND.equals(i.getAction())) {
            CharSequence cs = i.getCharSequenceExtra(Intent.EXTRA_TEXT);
            if (cs != null) {
                java.util.regex.Matcher mm = HTTP_URL.matcher(String.valueOf(cs));
                if (mm.find()) return mm.group();
            }
        }
        return null;
    }

    private static final java.util.regex.Pattern HTTP_URL =
            java.util.regex.Pattern.compile("https?://\\S+");
}
