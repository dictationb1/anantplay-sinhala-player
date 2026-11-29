package lk.techworld.anantplay.sicast;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.ScaleGestureDetector;
import android.webkit.CookieManager;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Format;
import androidx.media3.common.Player;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.common.text.CueGroup;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.ResolvingDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/* OUR OWN PLAYER — where the zero-accessibility architecture pays off completely:
 *
 * The video AnantPlay handed over via /play (same URL, same headers, same cookie —
 * Cast.describe's payload) plays in OUR ExoPlayer, the SAME media3 1.11.1 engine and
 * the same DataSource recipe official AnantPlay itself uses (PlayerActivity.java:
 * 1087-1140). Because the player is ours:
 *
 *   · Sinhala subtitles render from the worker's cue list against the player's OWN
 *     position — frame-exact by construction, zero clock drift, zero cue matching;
 *   · the Sinhala font (NotoSansSinhala), size, mask and position are ours to style;
 *   · AnantPlay's Remote (and its own player) keep working: /status, /do and the
 *     resume-on-stop loop are driven from the SAME timeline;
 *   · no AccessibilityService, no overlay permission for the video itself, and while
 *     a movie plays WE are the foreground app — the one state HyperOS never kills.
 *
 * v3.2.0 — THE FLAWLESS SINHALA SUBTITLE + HUD OVERHAUL (the field screenshot's
 * five visible defects, all fixed at the source):
 *
 *   1. EDGE-TO-EDGE INSETS (the "ArrowTV Player" title sat UNDER the 20:52 status
 *      bar clock): the root now has a real OnApplyWindowInsetsListener — the HUD's
 *      top bar pads by statusBars()|displayCutout() and the bottom control bar by
 *      navigationBars(), so system chrome and our controls can never overlap.
 *   2. ONE-PLACE TYPEFACE (the garbled-bold bug): applyLangStyle() is now the ONLY
 *      place that touches subView's typeface, and it applies BOLD the Android-correct
 *      way — Typeface.create(sinhalaFamily, bold?BOLD:NORMAL) — never the
 *      setTypeface(tf, style) second-arg form that silently dropped the studio bold
 *      on every language change / cue render.
 *   3. SCRIPT-RATIO VALIDATION (wrong language shown as "සිංහල"): a fetched cue
 *      list is validated by SubLangDetect.looksSinhala before it is ever announced
 *      as Sinhala; a non-Sinhala list is routed to FreeSubTranslator (the on-device
 *      keyless engine) instead of mislabeled.
 *   4. THE STATUS PILL IS A SEARCH BUTTON (raw JSON banners): junk titles
 *      ("ArrowTV Player"…) never reach Cinemeta — ONE subtle pill opens the 1-tap
 *      movie-title search dialog (type a name + optional S/E → /api/resolve →
 *      instant Sinhala subs).
 *   5. URL-PASTED .srt/.zip SUBS + the free translator everywhere: the subs panel
 *      accepts a pasted subtitle URL (auto-downloads, unzips, detects language,
 *      translates when not Sinhala) — plus "Free translate now" for whatever is
 *      showing. Worker 404 "job not on this isolate" is retried silently, never
 *      painted across the video. */
@UnstableApi   // ExoPlayer's API surface (like AnantPlay's own PlayerActivity)
public class PlayActivity extends Activity {

    static final String TEST_URL = "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8";

    // ── the cast protocol surface (read by ReceiverService, never null-safe blocks) ──
    private static volatile PlayActivity currentInstance;
    private static volatile String snapshot = ReceiverServer.idleJson();

    public static PlayActivity current() { return currentInstance; }
    /** /status — the never-blocking snapshot the player keeps fresh. */
    public static String statusSnapshot() { return snapshot; }

    // ══ v3.4.6.c — THE BRIDGE SESSION MIRROR ═════════════════════════════════
    // The Mornye Cinema Player (Media3TextureBridge) also owns /status while a
    // session is live: ReceiverService answers the cast remote from this
    // static snapshot even though PlayActivity itself is not on screen.
    // adoptBridgeSession(title,url) claims it; (null,null) releases it.
    private static volatile String bridgeTitle;
    private static volatile long bridgePos;
    private static volatile long bridgeDur;
    private static volatile boolean bridgePlaying;

    /** Claim the /status surface for the in-shell bridge player (null title = release). */
    static void adoptBridgeSession(String title, String url) {
        bridgeTitle = title;
        bridgePos = 0;
        bridgeDur = 0;
        bridgePlaying = false;
    }

    /** The bridge's 4 Hz position refresh (called from its frame pump). */
    static void bridgePosition(long pos, long dur, boolean playing) {
        if (bridgeTitle == null) return;
        bridgePos = pos;
        bridgeDur = dur;
        bridgePlaying = playing;
        if (currentInstance == null) {
            // No PlayActivity is alive — the bridge IS the player the cast
            // remote talks to; publish its snapshot directly.
            snapshot = ReceiverServer.statusJson(
                    bridgeTitle, bridgePos, bridgeDur, bridgePlaying, false);
        }
    }

    /** True while the in-shell bridge player holds a live session. */
    static boolean bridgeSessionLive() { return bridgeTitle != null; }

    /**
     * v3.4.6.j — THE PURE NATIVE HARDWARE CINEMA ROUTER. Every playback
     * launch (cast /play, DLNA SetAVTransportURI, ACTION_VIEW/SEND, the Test
     * tap, Play URL, Continue Watching, the browser's Play in Cinema) now
     * lands on THIS full-screen opaque Activity: Android calls
     * MainActivity.onPause() the moment we come forward, which SUSPENDS the
     * Flutter Impeller GPU renderer (0% CPU / 0% GPU) for the whole movie —
     * the video_2 lag-and-heat fix (Law #4: the marathon engine).
     *
     * (v3.4.6.d had inverted this: the activity trampolined INTO the Flutter
     * shell's in-compositor player and finished. The user's video_2 00:40–
     * 02:15 showed exactly what that costs: continuous SurfaceFlinger layer
     * compositing at 120 Hz, subtitle/dock overlap, >50% battery in 2 hours.)
     */
    static void trampolineToShell(android.content.Context c, String url, String title,
                                  String headersJson, boolean test) {
        launchNative(c, url, title, headersJson, test, 0L);
    }

    /** v3.4.6.j — the one native Cinema launch lane every caller shares.
     *  v3.5.0 — the launch ALSO deep-freezes the browser WebView (the movie
     *  owns the screen; Chromium's timers/media/loads stop NOW — Blueprint
     *  A1/B1/B2 + Guardrail #6's ref-counted pauseTimers contract). */
    static void launchNative(android.content.Context c, String url, String title,
                             String headersJson, boolean test, long startMs) {
        // v3.5.0 — THE EMPTY-URL GUARD (19:05 field audit: an empty/cancelled
        // Play-URL dialog launched a spinning player): a blank or whitespace
        // url NEVER opens the player — dead taps are refused right here.
        if (!test && (url == null || url.trim().isEmpty())) {
            Diag.w("player", "refused a blank play url (cancelled/empty dialog)");
            return;
        }
        try {
            try { MainActivity.freezeBrowserForPlayback(c); } catch (Throwable ignored) { }
            android.content.Intent i = new android.content.Intent(c, PlayActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                            | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                            | android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    .putExtra("url", url == null ? "" : url)
                    .putExtra("title", title == null ? "" : title)
                    .putExtra("headers", headersJson == null ? "" : headersJson)
                    .putExtra("startMs", startMs);
            if (test) i.putExtra("test", true);
            c.startActivity(i);
            Diag.i("player", "native hardware cinema launch (zero-Flutter-compositor)");
        } catch (Throwable t) {
            Diag.w("player", "native launch: " + t);
        }
    }

    /**
     * v3.4.6.k — THE BAL-ALLOWED NATIVE CINEMA LAUNCH (the DLNA cast fix,
     * Part_05 02:06–02:12). A DLNA SetAVTransportURI / HTTP /play arrives on
     * the ReceiverService worker thread while THIS app is backgrounded (the
     * phone sits on the sender app or the Home screen); Android 14–16
     * silently drops a plain startActivity() from that state. The launch now
     * rides a PendingIntent carrying
     * ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED (API 34+) with
     * NEW_TASK | SINGLE_TOP | CLEAR_TOP | REORDER_TO_FRONT — landing on
     * PLAYACTIVITY (the native hardware cinema), never MainActivity. Below
     * API 34 the same PendingIntent is still the most launch-permissive lane
     * available (the SAW grant covers the rest).
     */
    static void launchBal(android.content.Context c, String url, String title,
                          String headersJson, boolean test, long startMs) {
        // v3.5.0 — the same empty-url guard as launchNative (never a spinning
        // player from a cancelled dialog).
        if (!test && (url == null || url.trim().isEmpty())) {
            Diag.w("player", "refused a blank cast url (empty payload)");
            return;
        }
        android.content.Intent i = new android.content.Intent(c, PlayActivity.class)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                        | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                        | android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                .putExtra("url", url == null ? "" : url)
                .putExtra("title", title == null ? "" : title)
                .putExtra("headers", headersJson == null ? "" : headersJson)
                .putExtra("startMs", startMs);
        if (test) i.putExtra("test", true);
        try {
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(
                    c, 0x6B70, i,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT
                            | android.app.PendingIntent.FLAG_IMMUTABLE,
                    MainActivity.balAllowedOptions());
            pi.send();
            Diag.i("player", "BAL-allowed native cinema launch sent");
        } catch (Throwable t) {
            Diag.w("player", "bal native launch: " + t + " — falling back to direct");
            try {
                c.startActivity(i);
            } catch (Throwable t2) {
                Diag.w("player", "native launch fallback: " + t2);
            }
        }
    }

    public static boolean canReadSharedMedia(Context c) {
        String p = Build.VERSION.SDK_INT >= 33 ? "android.permission.READ_MEDIA_VIDEO" : "android.permission.READ_EXTERNAL_STORAGE";
        return c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    /** A file:// cast arrived without the media permission: a one-tap notification. */
    public static void notifyNeedsMedia(Context c, String title) {
        post(c, 9, c.getString(R.string.need_media_title),
            c.getString(R.string.need_media_text, title == null ? "" : title),
            new Intent(c, MainActivity.class).putExtra("needMedia", true));
    }

    /**
     * A cast arrived but Android refuses our background activity launch (no overlay
     * permission — the XIAOMI default). The cast still succeeded: this high-priority
     * notification carries the whole payload and opens the player on one tap.
     * v3.4.6.d — the tap lands on MAINACTIVITY (the Flutter shell): its
     * forwardLaunchRoute decodes the castJson and pushes the SAME Mornye
     * Cinema Player every other entry point uses — never the old Java player.
     */
    public static void notifyCastReady(Context c, String title, String castJson) {
        post(c, 10, c.getString(R.string.cast_ready_title, title == null ? "AnantPlay cast" : title),
            c.getString(R.string.cast_ready_text),
            new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("castJson", castJson));
    }

    private static void post(Context c, int id, String title, String text, Intent target) {
        try {
            if (!Miui.notifGranted(c)) {          // user revoked notifications: nothing to show
                Diag.w("notify", "POST_NOTIFICATIONS not granted — prompt skipped");
                return;
            }
            PendingIntent open = PendingIntent.getActivity(c, id, target,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            if (nm == null) return;
            Notification.Builder b = new Notification.Builder(c, App.CHANNEL_CAST)
                .setSmallIcon(R.drawable.ic_stat_si)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setPriority(Notification.PRIORITY_HIGH)
                .setCategory(Notification.CATEGORY_EVENT)
                .setContentIntent(open)
                .setAutoCancel(true);
            nm.notify(id, b.build());
        } catch (Throwable t) {
            Diag.w("notify", "prompt failed: " + t);
        }
    }

    // ── instance state ──
    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private SubtitleStore store;
    private BridgeApi api;

    private ExoPlayer player;
    private SurfaceView surface;
    // v3.4.6.l — the clamped loudness enhancer + its audio session (see
    // applyVolumeBoost for the full buzz-kill contract).
    private android.media.audiofx.LoudnessEnhancer boostFx;
    private int audioSessionId;
    private TextView subView;         // the Sinhala (or fallback English) line
    private TextView notice;          // transient toasts ("+10 s", "Brightness 40%")
    private TextView hudTitle;        // v3.4.6.l — aliases into the CinemaHud chrome
    private TextView timeNow, timeTotal;
    private ScrubBar seek;
    private CapsuleBar brightCapsule, volCapsule;
    private View playPause;
    private View spinner;
    private FrameLayout hud;          // chrome.root (the full-screen HUD overlay)
    private LinearLayout hudTopBar, hudBottomBar;   // chrome.topBar / bottomBar
    private TextView errorBox;
    // ══ v3.4.6.l — THE MODULAR NEXT-LEVEL CINEMA ENGINE ═════════════════════
    // CinemaHud (the chrome) + CinemaGestures (the gesture engine) +
    // CinemaSheets (the dark-glass sheets). The v3.3 hand-rolled HUD, its gray
    // medallion plates, the purple settings sheet and the inline gesture blob
    // are RETIRED — the fields above (hudTitle/seek/timeNow/...) stay as live
    // aliases into the chrome so the ticker / snapshot / statusJson surface
    // below keeps its contract unchanged.
    private CinemaHud.Chrome chrome;
    private TextView scrubPill, aspectPill;   // the gesture feedback pills
    // ══ v3.5.0.a — THE MORPHE PLAYER LAYER ═════════════════════════════
    /** The top Speed Ruler capsule (hold-and-drag lane). */
    private CinemaGestures.SpeedRuler speedRuler;
    /** The bottom pull-to-lock zone (hold-and-drag lane). */
    private CinemaGestures.LockZone lockZone;
    /** The compact locked-speed badge (tap = reset 1.0x). */
    private TextView lockedBadge;
    /** True while the speed is locked via the Release-to-Lock gesture. */
    private boolean speedLocked;
    /** True while Ghost Mode owns the session (surface detached + offload). */
    private boolean ghostMode;
    /** v3.5.0.a Phase 5 — the LIVE STREAM CAPTION bridge (armed on live media). */
    private LiveCaptionBridge liveCaptionBridge;
    /** v3.5.0.a Phase 5 — the live text-lane re-enable state (restored on disarm). */
    private boolean liveTextLaneOn;
    // ══ v3.5.0.a Phase 3 — A-B LOOP · REPLAY SLOWER · DRC ═══════════════════
    /** A-B Loop: point A (ms; -1 = idle), set by radial/seekbar-long-press/sheet. */
    private long abLoopA = -1L;
    /** A-B Loop: point B (ms; -1 = A armed only). A→B loops on the ticker. */
    private long abLoopB = -1L;
    /** Replay Slower: the speed to restore once the 5 s @ 0.75× span ends. */
    private float replaySlowerRestore = 1f;
    /** Replay Slower: the main-handler restore token (cancelable). */
    private Runnable replaySlowerToken;
    /** v3.5.0.a Phase 3 — the night-mode DRC engine (API 28+; null below). */
    private android.media.audiofx.DynamicsProcessing drcFx;
    /** v3.5.0.a Phase 3 — true once the fresh-session default speed was applied. */
    private boolean defaultSpeedApplied;
    /** v3.5.0.a — the pre-ghost surface state (re-attach on exit). */
    private boolean ghostSurfaceWasAttached;
    /** v3.5.0.a — the live modal sheet handle (the Video Effects sheet). */
    private UiSheet.Handle sheetHandle;
    /** v3.5.0.a Phase 3 — the Video Effects sheet handle (CinemaSheets lane). */
    private UiSheet.Handle fxSheet;
    /** v2.2: the language chip row + register/Option-C row (shown with the pill). */
    // v3.4.2 — langChips / extraActions / subActions are DELETED: their content moved
    // into the Subtitles sheet, off the video surface entirely.

    /** v2.1: the never-silent subtitle status pill + its 1-tap action row.
     *  v3.2.0: the pill is also the JUNK-TITLE search entry (tapping it on a
     *  junk-title state opens the movie-title search dialog). */
    private TextView statusPill;
    /** v3.5.0 — the dedup cache for the per-tick subtitle setText (A5). */
    private String lastSubText;

    private Typeface siFont;
    /** v3.4.0 - the REAL 600 weight (was a synthetic bold of the 400 face). */
    private Typeface siFontSemi;

    private String url, title, headersJson, cookie, mime;
    /** v3.3.0 — the cast's top-level ua/referer/origin (Cast.describe forwards them). */
    private String uaHeader, refererHeader, originHeader;
    private long startAt;
    private boolean live, testMode, dragging, dashFlag;
    private int season, episode;
    private String imdb;
    /** AnantPlay's cast payload `subs` URLs — side-loaded subtitle files the phone
     *  player already had (Cast.describe forwards every StringArrayList extra). */
    private java.util.ArrayList<String> castSubs;

    // ══ v3.4.6.k — THE ZERO-AD YOUTUBE CINEMA LANE (LAW #3) ══════════════════
    /** The YouTube timedtext track URL (auto-translated to Sinhala in-player). */
    private String ytCaptionUrl;
    /** SponsorBlock auto-skip segment bounds in MS: [s0,e0,s1,e1,…]. */
    private double[] ytSegments;
    private volatile boolean ytCuesApplied;

    private volatile List<Cue> cues = new ArrayList<>();
    private volatile long subDelayMs;                  // the ±nudge display offset
    private volatile boolean fetching, enFallbackOn;
    private volatile int fetchGen;                     // a re-cast invalidates the in-flight fetch
    private String state = "idle";                     // idle|fetching|ready|local|not-found|needs-key|error
    private String stateDetail = "";
    /** v2.2: the active subtitle language (registry code, si default) + the
     *  register override (null = auto: the worker picks by movie genre). */
    private volatile String activeLang = Langs.DEFAULT;
    private volatile String registerOverride = null;
    /** v2.2 two-stage: set when a base-nmt .srt is showing and a silent cinema
     *  upgrade may still land (the delayed re-check hot-swaps it). */
    private volatile String polishWatchToken = null;
    private volatile boolean polishHotSwapped = false;
    private boolean hudVisible = true;
    // v3.4.2 — Continue watching: the millisecond to resume at, applied once on ready
    private long resumeMs = 0;
    private boolean resumeApplied = false;
    private boolean finished;
    private volatile boolean expectTakeover = true;   // cleared ~3 s after open: PiP waits for the hand-over
    /** v3.2.0 — the junk-title verdict for THIS playback (cached at parse). */
    private boolean titleIsJunk;

    // ── v3.3.0 — THE CINEMA PLAYER STATE ──────────────────────────────────────
    /** The black host the surface is CENTERED in (VideoViewport sizes the child). */
    private FrameLayout videoHost, subLayer;
    /** v3.3.1 — the root FrameLayout, kept so transient overlays (the ⏪/⏩
     *  double-tap ripples) mount on a FRAME parent, never on hudCenter's
     *  LinearLayout parent (the v3.3.0 ClassCastException). */
    private FrameLayout rootView;
    /** The subtitle pill column (below the top bar, never on top of it). */
    private LinearLayout pillBox, hudCenter, unlockPill;
    /** v3.3.1 — FrameLayout.LayoutParams, because pillBox's parent is the root
     *  FrameLayout. This was a LinearLayout.LayoutParams in v3.3.0: every
     *  measure pass died in FrameLayout.onMeasure(FrameLayout.java:195). */
    private FrameLayout.LayoutParams pillLp;
    /** The decoded video geometry (Media3 onVideoSizeChanged). */
    private int videoW, videoH;
    private float videoPar = 1f;
    /** v3.4.6.m — a quality switch whose ASPECT differs is HELD here until the
     *  new track's first rendered frame (onRenderedFirstFrame applies it) —
     *  the one-frame geometry flip the audit saw as the quality-switch glitch. */
    private VideoSize pendingVideoSize;
    private int aspectMode = VideoViewport.FIT;
    /** v3.4.1 — proof that at least one cue has actually been painted this track. */
    private boolean firstCueRendered;
    /** v3.4.1 — one-shot: the playhead is outside the cue range and we said so once. */
    private boolean cueRangeWarned;

    // ── v3.4.1 — LAYER 4: the stream's OWN captions, translated live ─────────
    /** True while Layer 4 is translating the embedded track line by line. */
    private volatile boolean liveTranslateOn;
    /** The English line currently on screen (so a late translation can replace it). */
    private volatile String liveLine = "";
    /** line → Sinhala, an LRU of 400 lines: zero re-translation, zero lag on rewind. */
    private final java.util.Map<String, String> liveCache =
        new java.util.LinkedHashMap<String, String>(64, 0.75f, true) {
            @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, String> e) {
                return size() > 400;
            }
        };
    /** Lines with a translation in flight (never two requests for the same line). */
    private final java.util.Set<String> livePending =
        java.util.Collections.synchronizedSet(new java.util.HashSet<String>());
    /** Lock: every touch is swallowed except the tiny unlock pill. */
    private boolean locked;
    /** v3.4.6.m — the unlock pill's 2.5 s auto-hide (reset on EVERY swallowed
     *  touch while locked; only tapping the pill itself unlocks — Part_02
     *  00:00–00:36, the REAL lock contract). */
    private final Runnable hideUnlockPill = new Runnable() {
        @Override public void run() {
            if (unlockPill != null && locked) unlockPill.setVisibility(View.GONE);
        }
    };
    /** v3.4.6.m — the LIVE sleep-timer countdown pill (repainted by the ticker;
     *  the sleep runnable still PAUSES the player when the deadline passes). */
    private TextView sleepPill;
    /** v3.4.6.m — the armed sleep deadline (elapsedRealtime ms, 0 = off). */
    private volatile long sleepUntilMs;
    /** The measured window insets (status bar / gesture bar), in px. */
    private int statusInset, navInset;
    /** The 403 recovery leg: one automatic retry, then the honest error card. */
    private boolean triedHeaderRecovery;
    /** v3.5.0 — one YouTube re-resolve per session (never a re-resolve loop). */
    private boolean ytReResolved;
    /** v3.5.0 — the bounded startup watchdog (the 00:00-spin kill). */
    static final long STARTUP_STALL_MS = 25_000L;
    private boolean startupReady, startupErrored;
    private final Runnable startupWatchdog = new Runnable() {
        @Override public void run() {
            if (startupReady || startupErrored || isFinishing()) return;
            long pos = player == null ? 0 : player.getCurrentPosition();
            if (pos > 1500L) return;                     // real progress: not a stall
            startupErrored = true;
            String why = (url == null || url.isEmpty())
                ? "no stream URL was resolved (the ad-free extractor returned nothing)"
                : "no frame after " + (STARTUP_STALL_MS / 1000L) + " s at 00:00";
            holdUntil = 0;
            showError("Stream did not start — " + why);
            Troubleshooter.record("PLAYER", "startup watchdog: " + why);
            updateSnapshot();
        }
    };

    /** v3.5.0 — (re)arm the bounded startup watchdog for THIS media item. */
    private void startStartupWatchdog() {
        startupErrored = false;
        startupReady = false;
        main.removeCallbacks(startupWatchdog);
        main.postDelayed(startupWatchdog, STARTUP_STALL_MS);
    }

    /** A short single-line brief for a message (never a newline in the pill). */
    static String brief(String s, int max) {
        if (s == null) return "";
        String one = s.replace('\n', ' ').replace('\r', ' ').trim();
        return one.length() <= max ? one : one.substring(0, max) + "…";
    }
    private Map<String, String> httpHeaders;

    // ── v3.4.1 — the DLNA relay ladder + the TRANSITIONING hold (defects #1 & #2) ──
    /** The decoded AnantPlay relay for THIS playback (null / !isRelay for a normal stream). */
    private StreamHttpConfig.Relay relayInfo;
    /** 0 = not on the ladder, 1 = clean relay, 2 = decoded-upstream origin, 3 = direct unwrap. */
    private int relayStage;
    /**
     * Uptime millis until which {@link #statusJson()} must answer {@code {"loading":true}}
     * (→ UPnP {@code TRANSITIONING}) instead of the media shape.
     *
     * <p>WHY THIS EXISTS (the field takeover at 237.250): a fresh Media3 player is
     * {@code STATE_IDLE} with {@code playWhenReady == false}, so the v3.4.0 status JSON
     * looked like "the TV stopped" and {@code DlnaEndpoint.transportState()} mapped it to
     * {@code NO_MEDIA_PRESENT} — AnantPlay's remote then tore the cast down and popped its
     * own player over ours. The hold keeps the remote on {@code TRANSITIONING} through
     * buffering, every automatic 403 stage, and the 15 s startup grace, so a retry can
     * never look like a stop.
     */
    private long holdUntil;
    /** The v3.4.1 startup / per-stage grace: long enough for a 403 ladder to finish. */
    private static final long HOLD_MS = 15000L;
    /** The error card + the last exact message (for 📋 Copy). */
    private LinearLayout errorCard;
    private String lastErrorMsg = "";

    // ══ v3.4.3 — CAST SESSION CORRELATION (Replit QA-0016 / QA-0024) ══════════
    /** The duplicate-retry window: the same Cast/DLNA payload inside this many
     *  milliseconds is a RETRY, not a new stream (official AnantPlay re-posts /play
     *  and the DLNA SetAVTransportURI arrives twice on some renderers). */
    static final long DUP_CAST_MS = CastPolicy.DUP_CAST_MS;

    /** Monotonic across the whole process: every accepted cast opens a new session. */
    private static final java.util.concurrent.atomic.AtomicInteger CAST_SESSIONS =
        new java.util.concurrent.atomic.AtomicInteger(0);

    /** THIS playback's session id (0 = not yet correlated). */
    private volatile int castSessionId;
    /** The last accepted cast payload identity + when it landed. */
    private volatile String lastCastKey = "";
    private volatile long lastCastAtMs;

    /**
     * v3.4.3 — IS THIS CAST A DUPLICATE RETRY? (pure, so the lab proves it)
     *
     * <p>The identity is the payload itself (cast JSON, else URL). The SAME identity
     * inside {@link #DUP_CAST_MS} is the remote retrying itself — v3.4.2 released the
     * live player and rebuilt it for that, which is the audible "double audio / stutter
     * on every cast" the audit recorded. A different identity, or the same one after
     * the window, is a real new cast.
     */
    static boolean isDuplicateCast(String key, long nowMs, String lastKey, long lastAtMs) {
        // the rule itself lives in the pure CastPolicy so the lab can prove it
        return CastPolicy.isDuplicateCast(key, nowMs, lastKey, lastAtMs);
    }

    /** The payload identity used for duplicate detection (cast JSON, else URL). */
    private static String castKeyOf(String castJson, String url) {
        if (castJson != null && !castJson.trim().isEmpty()) return "c:" + castJson.trim();
        if (url != null && !url.trim().isEmpty()) return "u:" + url.trim();
        return "";
    }

    /**
     * Accept or reject an incoming cast for THIS activity instance.
     *
     * <p>On acceptance it opens a NEW session id — which is what immediately makes every
     * in-flight subtitle fetch, recovery retry and delayed task from the previous
     * session stale (they all compare {@code fetchGen} / the session they started in).
     */
    private boolean acceptCast(String key) {
        long now = android.os.SystemClock.uptimeMillis();
        if (isDuplicateCast(key, now, lastCastKey, lastCastAtMs)) {
            Diag.i("player", "duplicate cast ignored (retry within " + DUP_CAST_MS + " ms)");
            Troubleshooter.record("CAST", "duplicate cast retry ignored — session " + castSessionId);
            return false;
        }
        lastCastKey = key;
        lastCastAtMs = now;
        castSessionId = CAST_SESSIONS.incrementAndGet();
        Diag.i("player", "cast session " + castSessionId + " accepted");
        Troubleshooter.record("CAST", "session " + castSessionId + " accepted");
        return true;
    }

    /** This playback's cast session id (0 before the first accepted cast). */
    int castSessionId() { return castSessionId; }

    /** The path part of a URL ("…/x/y.m4s"), for a log line that carries no query. */
    private static String pathOf(String url) {
        if (url == null) return "";
        int se = url.indexOf("://");
        int slash = url.indexOf('/', se < 0 ? 0 : se + 3);
        if (slash < 0) return "/";
        int q = url.indexOf('?', slash);
        return q < 0 ? url.substring(slash) : url.substring(slash, q);
    }

    // ───────────────────────────────────────────────────────────────────────────
    // lifecycle
    // ───────────────────────────────────────────────────────────────────────────

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        currentInstance = this;
        // v3.4.6.j — THE CAST WATCHDOG SIGNAL (TRAP #2): this Activity IS the
        // native player now (no Media3TextureBridge router), so the 5-second
        // ReceiverService /play watchdog is signalled the instant we open,
        // before engine warm-up. A cast can never falsely report
        // "player did not open despite the overlay grant".
        try {
            ReceiverService.markPlayerOpened(getIntent() == null
                    ? null : getIntent().getStringExtra("url"));
        } catch (Throwable ignored) { }
        snapshot = ReceiverServer.loadingJson();
        prefs = getSharedPreferences("sicast", MODE_PRIVATE);
        // v3.4.6.m — LOW DATA MODE, re-applied LIVE: the Flutter settings page
        // (or a cinema sheet) can flip the key while a movie plays — the prefs
        // listener re-paints the track-selection caps the instant it changes.
        try { prefs.registerOnSharedPreferenceChangeListener(lowDataListener); }
        catch (Throwable ignored) { }
        // v3.4.3 — the player's chrome follows the UI language too (zero Sinhala leaks).
        Chrome.setUiLang(AppPrefs.uiLang(prefs));
        // v2.2: the user's default subtitle language (si default)
        activeLang = Langs.isKnown(prefs.getString("defaultLang", null)) ? prefs.getString("defaultLang", Langs.DEFAULT) : Langs.DEFAULT;
        store = new SubtitleStore(getFilesDir());
        // v3.4.6.k — the OTA multi-mirror bridge: the verified manifest's
        // mirror #1 is the base unless the user set their own worker URL.
        api = new BridgeApi(OtaConfigSync.workerUrl(prefs));
        // v3.4.0 - real weight 400 from the subset; falls back safely, never crashes.
        siFont = UiTokens.si(this, false);
        siFontSemi = UiTokens.si(this, true);
        parseIntent();

        // ══ v3.4.6.j — THE SINGLE ZERO-LAG CINEMA PLAYER (LAW #4) ════════════
        // The v3.4.6.d "zero-UI router" (which forwarded into the Flutter
        // shell's in-compositor player and finished) is GONE: playback runs
        // HERE, in a pure native hardware SurfaceView Activity with ZERO
        // Impeller compositor running while the movie plays. MainActivity
        // receives onPause() when we open, suspending the Flutter GPU
        // renderer for the whole session; /status, WatchHistory and the cast
        // remote are driven from THIS timeline (the field-proven v3.4.2–
        // 3.4.4 engine, revived as THE player).
        Diag.i("player", "pure native hardware cinema (Impeller suspended · "
                + launchSource() + ")");

        // ══ v3.4.6.k — THE BLANK-DARK-SCREEN SHOWSTOPPER FIX (Part_04 04:50,
        // Part_05 03:29) ════════════════════════════════════════════════════
        // v3.4.6.j removed the zero-UI router trampoline from onCreate() but
        // never restored the launch sequence the native engine needs: buildUi()
        // (setContentView) and startPlayback() were never invoked, so the
        // Activity opened with ZERO content view — the 100% blank dark screen
        // with no video and no controls the audit caught on BOTH "Test Player"
        // AND "Play in Cinema". The v3.4.6.c field-proven sequence is restored
        // verbatim below: buildUi FIRST (SurfaceView + HUD + spinner + error
        // card), then the engine, the ticker and the subtitle pipeline.
        acceptCast(castKeyOf(getIntent() == null ? null : getIntent().getStringExtra("castJson"), url));
        recoverTitleFromCast();   // v3.4.1 — a junk title may still carry the real slug
        if (url == null) {        // nothing playable — leave cleanly, no half UI
            Diag.e("player", "no playable url — closing");
            finish();
            return;
        }
        buildUi();                                  // ← the missing setContentView
        if (titleIsJunk) promptJunkTitle();         // v3.4.1 — the 1-tap intro prompt
        startPlayback();                            // ← the missing engine start
        startTicker();                              // HUD clock + /status pump
        // v3.5.0 — THERMAL GUARD (Blueprint §10 + Guardrail #7): the
        // PowerManager listener arms once per activity; the 1 Hz ticker
        // polls ThermalGuard.level() (headroom pre-empt at < 0.40, resolution
        // NEVER touched unless the user opted into K_THERMAL_AUTO_PROTECT).
        try { ThermalGuard.start(this); } catch (Throwable t) {
            Diag.w("thermal", "guard start: " + t);
        }
        applyVolumeBoost();
        armSleepTimer(AppPrefs.sleepTimerMs(prefs));
        Troubleshooter.record("PLAYER", "launch source=" + launchSource()
            + " · title=\"" + (title == null ? "" : title) + "\" · state=open");
        // the never-silent launch pill: the subtitle pipeline is ALIVE from the
        // very first frame ("… ලබාගනිමින්…" → "✓ සූදානම්" once cues land).
        if (!testMode) {
            if (titleIsJunk) {
                setState("not-found", Chrome.pick("චිත්‍රපටයේ නම හඳුනාගත නොහැක — තට්ටු කර සොයන්න · tap to search the movie name"));
            } else {
                setState("fetching", Chrome.pick("සිංහල උපසිරැසි ලබාගනිමින්… · fetching Sinhala subtitles…"));
            }
        }
        main.postDelayed(() -> { expectTakeover = false; armAutoPip(); }, 3000);
        // v3.4.6.k — the zero-ad YouTube lane: the timedtext caption track
        // replaces the title-based search (the captions ARE the subtitle source)
        // and the SponsorBlock auto-skip rides the ticker.
        if (ytCaptionUrl != null && !ytCaptionUrl.isEmpty()) {
            startYouTubeCaptions();
        } else if (!titleIsJunk && (testMode || prefs.getBoolean("autoFetch", true))) {
            fetchSinhala();
        }
        Diag.i("player", "open: " + title + " · " + url);
    }

    /** v3.1.2 — the structured launch source for the Troubleshooter timeline. */
    private String launchSource() {
        Intent i = getIntent();
        if (i == null) return "unknown";
        if (i.getBooleanExtra("test", false)) return "test-player";
        String u = i.getStringExtra("url");
        if (u != null) return "manual-url";
        String action = i.getAction();
        if (Intent.ACTION_VIEW.equals(action)) return "webview";
        if (Intent.ACTION_SEND.equals(action)) return "share";
        if (i.getStringExtra("castJson") != null) return "cast";
        return "unknown";
    }

    private void parseIntent() {
        Intent i = getIntent();
        testMode = i.getBooleanExtra("test", false);
        title = i.getStringExtra("title");
        url = i.getStringExtra("url");
        resumeMs = Math.max(0, i.getLongExtra("startMs", 0));   // v3.4.2 Continue watching
        if (testMode) {
            url = TEST_URL;
            if (title == null) title = "Sinhala Player Test";
            applyTestCues();
            return;
        }
        if (url != null) {   // manual play from MainActivity / the WebView sniffer
            title = title == null ? url : title;
            headersJson = i.getStringExtra("headers");   // v3.0.0: the sniffer's Referer/Cookie/UA
            cookie = i.getStringExtra("cookie");
            uaHeader = i.getStringExtra("ua");
            refererHeader = i.getStringExtra("referer");
            originHeader = i.getStringExtra("origin");
            // v3.4.6.k — the zero-ad YouTube lane: the timedtext caption URL
            // (piped through FreeSubTranslator for live Sinhala subtitles) and
            // the SponsorBlock auto-skip segments (MS).
            ytCaptionUrl = i.getStringExtra("ytCaptionUrl");
            ytSegments = parseYtSegments(i.getStringExtra("ytSegments"));
            titleIsJunk = TitleCleaner.isJunkTitle(title);
            return;
        }
        // v3.0.0 — share ANY video link straight into the Sinhala player:
        //   ACTION_VIEW (a http(s) URL opened with "සිංහල Player" from any
        //   browser's link sheet) and ACTION_SEND text/plain (AnantPlay's own
        //   Share ⋮ → "Copy link" or any app's share sheet). Both land here with
        //   automatic subtitles — zero Cast, zero WebView needed.
        String action = i.getAction();
        if (Intent.ACTION_VIEW.equals(action) && i.getData() != null) {
            String u = String.valueOf(i.getData());
            if (u.startsWith("http://") || u.startsWith("https://")) {
                url = u;
                title = u;
                Diag.i("player", "ACTION_VIEW play: " + u);
                titleIsJunk = TitleCleaner.isJunkTitle(title);
                return;
            }
        }
        if (Intent.ACTION_SEND.equals(action)) {
            CharSequence cs = i.getCharSequenceExtra(Intent.EXTRA_TEXT);
            String found = cs == null ? null : firstUrlIn(cs.toString());
            if (found != null) {
                url = found;
                CharSequence subj = i.getCharSequenceExtra(Intent.EXTRA_SUBJECT);
                title = subj != null && subj.toString().trim().length() >= 2
                    ? subj.toString().trim() : url;
                Diag.i("player", "ACTION_SEND play: " + url);
                titleIsJunk = TitleCleaner.isJunkTitle(title);
                return;
            }
        }
        String json = i.getStringExtra("castJson");   // the real /play payload
        if (json != null) {
            noteCastLaunch();   // v3.5.0 — the bounce-back guard arms here
            Map<String, Object> m = null;
            try { m = Cue.statusOf(json); } catch (Exception e) { Diag.w("player", "cast json: " + e); }
            if (m != null) {
                url = MiniJson.str(m, "url");
                title = MiniJson.str(m, "title");
                if (title == null || title.isEmpty()) title = MiniJson.str(m, "pageTitle");
                if (title == null || title.isEmpty()) title = "AnantPlay cast";
                headersJson = MiniJson.str(m, "headers");
                cookie = MiniJson.str(m, "cookie");
                // v3.3.0 — AnantPlay's cast can carry the UA/Referer/Origin either inside
                // the nested "headers" object OR as top-level keys (Cast.describe copies
                // the phone player's intent extras verbatim, and both shapes occur in
                // the wild). Read BOTH; StreamHttpConfig merges them.
                uaHeader = MiniJson.str(m, "ua");
                if (uaHeader == null) uaHeader = MiniJson.str(m, "userAgent");
                refererHeader = MiniJson.str(m, "referer");
                if (refererHeader == null) refererHeader = MiniJson.str(m, "referrer");
                originHeader = MiniJson.str(m, "origin");
                mime = MiniJson.str(m, "mime");
                imdb = MiniJson.str(m, "imdb");
                Number at = MiniJson.num(m, "at");
                startAt = at == null ? 0 : at.longValue();
                Number s = MiniJson.num(m, "season"), e = MiniJson.num(m, "episode");
                season = s == null ? 0 : s.intValue();
                episode = e == null ? 0 : e.intValue();
                Boolean lv = (Boolean) MiniJson.objGet(m, "live");
                live = lv != null && lv;
                Boolean dash = (Boolean) MiniJson.objGet(m, "dash");
                dashFlag = dash != null && dash;
                Object subsObj = MiniJson.objGet(m, "subs");
                if (subsObj instanceof List) {
                    castSubs = new java.util.ArrayList<>();
                    for (Object so : (List<?>) subsObj) if (so != null) castSubs.add(String.valueOf(so));
                }
                titleIsJunk = TitleCleaner.isJunkTitle(title);
            }
        }
        if (url == null) {   // nothing playable arrived
            Diag.e("player", "no url in intent");
            finish();
        }
    }

    /** v3.4.2 — persist the playhead whenever the player leaves the foreground.
     *  v3.5.0 — THE DLNA CAST BOUNCE-BACK GUARD (17:35–18:52 field audit):
     *  Official AnantPlay's Cast Remote yanks focus back right after our
     *  launch. If onPause() fires within 1.5 s of the cast launch while we
     *  are NOT finishing and the screen is interactive, we re-front the
     *  player ONCE through the BAL PendingIntent lane — the Remote cannot
     *  steal the movie screen on the first exchange (its later voluntary
     *  opens stay untouched). */
    @Override
    protected void onPause() {
        super.onPause();
        saveHistory();
        armCastRefrontGuard();
    }

    // ── v3.5.0 — the single-shot cast bounce-back guard ────────────────────
    /** The uptime ms of the most recent cast launch (0 = none). */
    private long lastCastLaunchAtMs;
    /** True after the guard re-fronted once (never a loop). */
    private boolean castRefrontUsed;

    /** Record that THIS instance was opened by a cast (called from the cast lanes). */
    void noteCastLaunch() {
        lastCastLaunchAtMs = android.os.SystemClock.uptimeMillis();
        castRefrontUsed = false;
    }

    private void armCastRefrontGuard() {
        try {
            if (lastCastLaunchAtMs <= 0 || castRefrontUsed) return;
            long since = android.os.SystemClock.uptimeMillis() - lastCastLaunchAtMs;
            if (since > 1500 || since < 0) return;
            if (isFinishing()) return;
            android.view.Display d = getWindowManager().getDefaultDisplay();
            if (d != null && d.getState() != android.view.Display.STATE_ON) return;
            castRefrontUsed = true;
            Diag.i("player", "cast bounce-back guard: re-fronting once ("
                + since + " ms after the cast launch)");
            Troubleshooter.record("CAST", "DLNA bounce-back guard fired — PlayActivity re-fronted ONCE "
                + since + " ms after the cast launch (the Remote cannot yank the movie screen)");
            android.content.Context c = this;
            android.os.Handler h = main;
            h.postDelayed(() -> {
                try {
                    android.content.Intent i = new android.content.Intent(c, PlayActivity.class)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                                    | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                                    | android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                    android.app.PendingIntent pi = android.app.PendingIntent.getActivity(
                            c, 0x6B71, i,
                            android.app.PendingIntent.FLAG_UPDATE_CURRENT
                                    | android.app.PendingIntent.FLAG_IMMUTABLE,
                            MainActivity.balAllowedOptions());
                    pi.send();
                } catch (Throwable t) {
                    Diag.w("player", "bounce-back re-front: " + t);
                }
            }, 250);
        } catch (Throwable t) {
            Diag.w("player", "bounce-back guard: " + t);
        }
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        // v3.4.6.k — signal the /play watchdog the instant a re-target opens
        // here too (a bare second cast must never falsely time out).
        try {
            ReceiverService.markPlayerOpened(i.getStringExtra("url"));
        } catch (Throwable ignored) { }
        // singleTask: a second cast (or the takeover reorder) lands here on the live
        // instance. A bare intent (the takeover) just brings us forward; only a
        // genuinely new payload rebuilds the player — no stale stream, no double audio.
        String newCast = i.getStringExtra("castJson");
        String newUrl = i.getStringExtra("url");
        boolean newTest = i.getBooleanExtra("test", false);
        // v3.0.0: a re-shared link (ACTION_VIEW data / ACTION_SEND text) counts too
        String action = i.getAction();
        if (newCast == null && newUrl == null && !newTest) {
            if (Intent.ACTION_VIEW.equals(action) && i.getData() != null
                && String.valueOf(i.getData()).startsWith("http")) newUrl = String.valueOf(i.getData());
            else if (Intent.ACTION_SEND.equals(action) && i.getStringExtra(Intent.EXTRA_TEXT) != null) {
                String u = firstUrlIn(String.valueOf(i.getCharSequenceExtra(Intent.EXTRA_TEXT)));
                if (u != null) newUrl = u;
            }
        }
        if (newCast == null && newUrl == null && !newTest) return;   // takeover / re-delivery
        String oldCast = getIntent().getStringExtra("castJson");
        setIntent(i);
        if (newCast != null && newCast.equals(oldCast == null ? "" : oldCast)) return;   // same cast again
        // ══ v3.4.3 — P0 FIX #5: STRICT IDEMPOTENCE FOR A CAST RETRY (QA-0016) ══════
        // AnantPlay's Remote re-posts the SAME /play payload (and a DLNA renderer can
        // send SetAVTransportURI twice). v3.4.2 released the live player and rebuilt it
        // for that retry — a visible stutter, a fresh subtitle fetch and a new session.
        // A retry of the SAME payload inside 2 s is now a no-op: the stream that is
        // already playing stays untouched.
        if (!acceptCast(castKeyOf(newCast, newUrl))) return;
        // v3.1.0 (Bug 2 hardening): a malformed re-cast must never kill the
        // player that is already running — parse defensively, keep the old
        // stream alive when the new payload does not produce a playable url.
        try {
            Diag.i("player", "re-targeted by a new cast (session " + castSessionId + ") — reloading");
            String prevUrl = url;
            // v3.4.3 — CANCEL EVERY TASK FROM THE OLDER SESSION FIRST (QA-0016): the
            // in-flight subtitle fetch, the Cinema-Polish re-check, the delayed HUD/PiP
            // armers and any pending recovery retry all belong to the previous cast.
            // Bumping fetchGen + clearing the handler queue is what makes "cancelled"
            // true rather than merely no-op'd by a flag.
            fetchGen++;
            fetching = false;
            polishWatchToken = null;
            polishHotSwapped = false;
            triedHeaderRecovery = false;
            relayStage = 0;
            holdUntil = 0;
            resumeApplied = false;
            // Clearing the queue kills the 4 Hz ticker too, so it is re-armed right
            // after (the HUD clock must keep running across a re-cast).
            if (main != null) { main.removeCallbacksAndMessages(null); startTicker(); }
            if (player != null) { try { player.release(); } catch (Throwable ignored) { } player = null; }
            cues = new ArrayList<>();
            enFallbackOn = false;
            subDelayMs = 0;
            parseIntent();
            recoverTitleFromCast();   // v3.4.1 — re-cast: recover the real name again
            if (url != null) {
                startPlayback();
                // v3.4.6.k — a fresh YouTube lane re-pipes its captions too
                if (ytCaptionUrl != null && !ytCaptionUrl.isEmpty()) {
                    ytCuesApplied = false;
                    startYouTubeCaptions();
                } else if (!titleIsJunk) {
                    fetchSinhala();
                }
            } else {
                Diag.w("player", "re-cast had no playable url — resuming the previous stream");
                url = prevUrl;
                startPlayback();   // rebuild the previous stream; no half-dead activity
            }
        } catch (Throwable t) {
            // absolute last resort: the player may be torn down — finish cleanly
            // instead of a crash dialog (CrashLog still records the reason).
            Diag.e("player", "re-target failed: " + t);
            finish();
        }
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacks(startupWatchdog);   // v3.5.0 — never leak
        finished = true;
        saveResumePoint();   // v3.1.0 — Auto-Resume: keep the last position before teardown
        saveHistory();       // v3.4.2 — the Home Continue-watching row learns this title
        // v2.2 leak fix: the two-stage Cinema Polish re-check (and the 4 Hz ticker,
        // the HUD/pill hide timers, the delayed PiP arming) all live on `main`.
        // Clearing the queue here is what makes the re-check "cancelled in
        // onDestroy()" true rather than merely no-op'd by the `finished` flag —
        // nothing keeps the Activity, its ExoPlayer or its store reachable after
        // the screen is gone, and no late hot-swap can touch a dead view.
        if (main != null) main.removeCallbacksAndMessages(null);
        // v3.4.6.m — the Low-Data live listener leaves with the activity.
        try { if (prefs != null) prefs.unregisterOnSharedPreferenceChangeListener(lowDataListener); }
        catch (Throwable ignored) { }
        if (currentInstance == this) {
            currentInstance = null;
            snapshot = ReceiverServer.idleJson();
        }
        if (boostFx != null) {
            try { boostFx.setEnabled(false); } catch (Throwable ignored) { }
            try { boostFx.release(); } catch (Throwable ignored) { }
            boostFx = null;
        }
        if (player != null) {
            try { player.release(); } catch (Throwable ignored) { }
            player = null;
        }
        // v3.5.0.a FIX (TRAP #4) — THE LIVE-CAPTION THREAD LEASE. The single
        // bounded executor in LiveCaptionBridge was documented as "hard
        // shutdown from PlayActivity.onDestroy" but NOTHING called it: every
        // player session leaked one translation thread (and its live-chunk
        // cache lease) for the life of the process. It is now released with
        // the activity — after the player is gone, so no queued cue can touch
        // a released surface.
        try {
            if (liveCaptionBridge != null) {
                liveCaptionBridge.disarm();
                LiveCaptionBridge.shutdownPool();
                liveCaptionBridge = null;
            }
        } catch (Throwable t) {
            Diag.w("lcap", "destroy: " + t);
        }
        Diag.i("player", "closed");
        super.onDestroy();
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inPip, Configuration c) {
        super.onPictureInPictureModeChanged(inPip, c);
        if (hud != null) hud.setVisibility(inPip || !hudVisible ? View.GONE : View.VISIBLE);
        armTicker();   // v3.4.6.m — a HUD visibility flip re-arms the throttled pump
    }

    /** Android 12+: let the system enter PiP itself (no onUserLeaveHint race).
     *  v3.1.0: gated by the Playback settings' Auto-PiP toggle. */
    private void armAutoPip() {
        if (Build.VERSION.SDK_INT < 31) return;
        if (!AppPrefs.autoPip(prefs)) return;
        try {
            setPictureInPictureParams(new android.app.PictureInPictureParams.Builder()
                .setAutoEnterEnabled(true).build());
        } catch (Throwable t) {
            Diag.w("pip", "auto-enter: " + t);
        }
    }

    /** Explicit PiP action; the separate Auto-PiP preference still controls auto-entry. */
    private void enterPictureInPicture() {
        if (Build.VERSION.SDK_INT < 26) {
            flash("Picture-in-picture requires Android 8 or later");
            return;
        }
        try {
            enterPictureInPictureMode(new android.app.PictureInPictureParams.Builder().build());
        } catch (Throwable t) {
            Diag.w("pip", "manual PiP: " + t);
            flash("Picture-in-picture is unavailable");
        }
    }

    @Override
    protected void onUserLeaveHint() {
        // keep watching in the small window instead of going under something else — but
        // never during the cast hand-over (AnantPlay's Remote opens on top of us for
        // ~0.8 s before our takeover brings the player back)
        if (expectTakeover) return;
        if (!AppPrefs.autoPip(prefs)) return;                   // v3.1.0: the user's choice
        try {
            if (player != null && player.isPlaying() && Build.VERSION.SDK_INT >= 26)
                enterPictureInPictureMode(new android.app.PictureInPictureParams.Builder().build());
        } catch (Throwable t) {
            Diag.w("pip", t.toString());
        }
    }

    // ───────────────────────────────────────────────────────────────────────────
    // the player (same recipe as AnantPlay's PlayerActivity.java:1087-1140)
    // ───────────────────────────────────────────────────────────────────────────

    private void startPlayback() {
        try {
            // ══ v3.4.6.m — THE DUPLICATE-EXOPLAYER KILL (the thermal audit's
            // double-engine complaint) ══════════════════════════════════════
            // Media3TextureBridge exposes NO static pause/release surface (its
            // ExoPlayer lives behind MainActivity's private instance and adding
            // a public method there is out of bounds this phase), so the
            // strongest in-bounds moves happen here: OUR static /status mirror
            // releases any live bridge claim the moment the native engine owns
            // the screen, and the gap is logged honestly (a Diag.w line, then
            // skip — the bridge player parks with the Flutter shell once
            // MainActivity.onPause() lands).
            if (bridgeSessionLive()) {
                adoptBridgeSession(null, null);
                Diag.w("player", "bridge /status claim released for the native takeover — "
                    + "Media3TextureBridge has no static pause lane callable from here");
            }
            // ══ v3.3.0 — THE 403 KILLER (see StreamHttpConfig's class docs for the
            // four line-by-line differences from official PlayerActivity.java:1087-1103).
            // 1. the headers are NORMALISED (browser UA, Origin derived from Referer,
            //    Accept, dedupe, hop-by-hop dropped) in ONE pure, lab-proven place;
            // 2. the UA goes through setUserAgent() — never into the property map, so
            //    nothing can silently overwrite it (official AnantPlay does the same);
            // 3. a ResolvingDataSource adds the WebView's cookie FOR EACH REQUEST'S OWN
            //    HOST (segments live on a different CDN host than the playlist);
            // 4. a 401/403/451 error triggers ONE automatic header-recovery retry.
            hold();   // v3.4.1 — never report "stopped" while the first frame loads
            relayInfo = StreamHttpConfig.relay(url);
            if (httpHeaders == null) {
                Map<String, String> extra = new LinkedHashMap<>();
                if (uaHeader != null) extra.put("User-Agent", uaHeader);
                if (refererHeader != null) extra.put("Referer", refererHeader);
                if (originHeader != null) extra.put("Origin", originHeader);
                httpHeaders = StreamHttpConfig.normalize(headersJson, cookie, url, extra);
            }
            // ══ v3.4.1 — THE RELAY LADDER (defect #1) ═══════════════════════════
            // This cast came from AnantPlay's DLNA relay (http://<lan-ip>:<port>/<b64>/…).
            // Stage 1 is a CLEAN pass-through: Chrome UA + Accept only. The v3.4.0 engine
            // sent `Origin: http://192.168.x.x:34783` here, which the relay discards on
            // arrival anyway (Chromecast.java:330-341) — so it could never have helped,
            // and it is the fake header the field log recorded.
            if (relayInfo.isRelay) {
                if (relayStage == 0) relayStage = 1;
                if (relayStage == 1) {
                    Map<String, String> clean = StreamHttpConfig.relayClean();
                    String ck = httpHeaders.get("Cookie");
                    if (ck != null && !ck.trim().isEmpty()) clean.put("Cookie", ck);
                    httpHeaders = clean;
                }
            }
            Map<String, String> headers = new LinkedHashMap<>(httpHeaders);
            String ua = headers.remove("User-Agent");
            if (ua == null || ua.trim().isEmpty()) ua = StreamHttpConfig.CHROME_UA;
            // ══ v3.4.3 — P0 FIX #1 (Replit QA-0017): THE COOKIE IS NEVER A GLOBAL DEFAULT ══
            // A DefaultHttpDataSource "default request property" is attached to EVERY
            // request the factory makes — playlist, segments, and the segments a
            // DIFFERENT CDN host serves. v3.4.2 therefore replayed the cast's Origin-A
            // Cookie to whatever Host B the manifest pointed at. The cookie is lifted
            // out of the defaults here and re-attached per request below, and only
            // when the request host really is the origin host.
            final String castCookie = headers.remove("Cookie");
            final String originUrl = url;                       // the host the cookie belongs to
            final boolean credentials = StreamHttpConfig.hasCredentials(headers)
                || (castCookie != null && !castCookie.trim().isEmpty());
            Troubleshooter.record("HTTP", (relayInfo.isRelay ? "relay stage " + relayStage :
                    triedHeaderRecovery ? "recovery" : "first") + " attempt · url="
                + hostOf(url) + " · headers=" + StreamHttpConfig.describe(httpHeaders)
                + " · cookie=" + (castCookie == null || castCookie.trim().isEmpty()
                    ? "none" : "origin-scoped to " + hostOf(originUrl)));

            DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent(ua)
                .setDefaultRequestProperties(headers)       // v3.4.3: NO Cookie in here, ever
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(30000)
                // v3.4.3 — P0 FIX #2 (Replit QA-0018): an authenticated HTTPS request may
                // not be redirected across protocols, so it can never be silently
                // downgraded to plaintext HTTP with its Cookie/Authorization attached.
                // The plaintext LAN relay (http://192.168.x.x:port) keeps the ability to
                // upgrade to the real upstream, which is what makes it work at all.
                .setAllowCrossProtocolRedirects(
                    StreamHttpConfig.allowCrossProtocolRedirects(url, credentials));
            // v3.4.3 — THE PER-HOST COOKIE LAYER (the leak fix, in one place):
            //   · the WebView's own cookie for THIS request host, always (official
            //     PlayerActivity.java:1099-1103 behaviour, unchanged);
            //   · the cast's origin cookie ONLY when this request host is the validated
            //     origin host or a same-site suffix of it (StreamHttpConfig.scopedCookie),
            //     so Origin A's credential can never reach an unrelated Host B.
            final boolean viaRelay = relayInfo != null && relayInfo.isRelay;
            // v3.5.0 — TRAP #2: THE REAL HTTP STACK PICK. When K_NET_ENGINE is
            // "auto" AND the GMS Cronet provider has landed, the inner factory
            // is the Media3 CronetDataSource (Chromium's stack, HTTP/3 capable)
            // instead of DefaultHttpDataSource. The Cookie/Relay resolving layer
            // below is IDENTICAL on both lanes — only the transport differs, so
            // the 403 ladder and the per-host cookie scoping keep their exact
            // semantics. A not-yet-ready provider simply keeps the classic lane.
            DataSource.Factory innerHttp = http;
            try {
                androidx.media3.datasource.DataSource.Factory cronet = cronetFactoryOrNull();
                if (cronet != null) {
                    innerHttp = cronet;
                    Diag.i("player", "HTTP lane: Cronet (GMS provider, user K_NET_ENGINE=auto)");
                }
            } catch (Throwable t) {
                Diag.w("player", "cronet lane: " + t);
            }
            DataSource.Factory cookieLayer = new ResolvingDataSource.Factory(innerHttp, spec -> {
                try {
                    // v3.4.3 — QA-0025: a DASH/HLS segment the manifest referenced
                    // RELATIVELY lands on the relay host WITHOUT the base64 origin
                    // segment, so the relay cannot know what to fetch. Re-insert it.
                    if (viaRelay) {
                        String rebased = StreamHttpConfig.rebaseOntoRelay(url, spec.uri.toString());
                        if (rebased != null && !rebased.equals(spec.uri.toString())) {
                            spec = spec.withUri(Uri.parse(rebased));
                            Diag.i("player", "relay-relative segment re-based: "
                                + hostOf(rebased) + pathOf(rebased));
                        }
                    }
                    final String reqUrl = spec.uri.toString();
                    String ck = CookieManager.getInstance().getCookie(reqUrl);
                    String scoped = StreamHttpConfig.scopedCookie(reqUrl, originUrl, castCookie);
                    if (scoped.isEmpty()) {
                        if (ck == null || ck.isEmpty()) return spec;
                        return spec.withAdditionalHeaders(Collections.singletonMap("Cookie", ck));
                    }
                    String merged = (ck == null || ck.isEmpty()) ? scoped
                        : (ck.contains(scoped) ? ck : ck + "; " + scoped);
                    return spec.withAdditionalHeaders(Collections.singletonMap("Cookie", merged));
                } catch (Throwable t) { return spec; }
            });
            DefaultDataSource.Factory data = new DefaultDataSource.Factory(this, cookieLayer);

            // Resolve the mime BEFORE building the source: an extensionless HLS/DASH URL
            // and a progressive .mp4 must not be handed to the wrong parser.
            mime = StreamHint.mime(url, mime, dashFlag);

            // ══ v3.4.6.j — THE MARATHON HARDWARE ENGINE (Law #4) ════════════════
            //   · DefaultRenderersFactory(EXTENSION_RENDERER_MODE_OFF): hardware
            //     MediaCodec decoders FIRST — zero software/ffmpeg extension lane;
            //     decoder fallback is enabled ONLY for a codec that cannot
            //     initialize at all (Android 16 KVM / unusual 10-bit or AV1
            //     streams), so a movie never dies with DecoderInitializationException;
            //   · setVideoChangeFrameRateStrategy(ONLY_IF_SEAMLESS): Android 16
            //     drops the display refresh from 120 Hz to the VIDEO's native
            //     24/25/30/60 Hz while playback is seamless — HWC scanout at
            //     the movie's own cadence, the single biggest idle-power win;
            //   · DefaultLoadControl 30–60 s buffer: a long streaming buffer
            //     means a handful of network wakeups per minute instead of a
            //     15 s drumbeat, and the radio returns to idle between them;
            //   · WAKE_MODE_LOCAL: the wake lock rides the player exactly
            //     while playing (released on pause/stop — never held during
            //     idle HUD browsing).
            DefaultRenderersFactory hardwareRenderers = new DefaultRenderersFactory(this)
                    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
                    .setEnableDecoderFallback(true);
            // v3.4.6.m — THE HARDWARE-FIRST DECODER LANE (the thermal audit,
            // Part_02 00:55–03:24): every decoder list is STABLY re-ordered so
            // hardware codecs win the race and software stays the fallback —
            // never a decoder dropped, never a resolution downgrade. (media3
            // 1.11.1 has no ExoPlayer.Builder.setMediaCodecSelector — the
            // selector rides the renderers factory, so THIS is the effective
            // call; the builder-lane variant is applied below for the day a
            // media3 exposes it.)
            CodecPolicy.applyHardwareFirst(hardwareRenderers);
            // v3.5.0 — TRAP #2: the REAL FFmpeg AUDIO extension (AC3/EAC3/DTS/
            // TrueHD/ALAC). Reflective + honest: only flips the renderers mode
            // when org.jellyfin.media3:media3-ffmpeg-decoder is really on the
            // classpath AND its JNI library answered — otherwise a pure no-op.
            // VIDEO stays strictly on hardware MediaCodec (the extension is
            // consulted only where the platform has no decoder at all).
            CodecPolicy.applyFfmpegAudio(hardwareRenderers);
            // v3.4.6.l — the AUDIO SESSION: claimed once per build so the clamped
            // LoudnessEnhancer attaches to THIS player's own sink (the v3.4.0 bus
            // buzz kill; see applyVolumeBoost). A rebuild (retry ladder) first
            // detaches the previous enhancer — the old session dies with the old
            // player and a dangling effect must never survive it.
            if (boostFx != null) {
                try { boostFx.setEnabled(false); } catch (Throwable ignored) { }
                try { boostFx.release(); } catch (Throwable ignored) { }
                boostFx = null;
            }
            audioSessionId = ((android.media.AudioManager) getSystemService(AUDIO_SERVICE))
                    .generateAudioSessionId();
            ExoPlayer.Builder playerBuilder = new ExoPlayer.Builder(this)
                .setRenderersFactory(hardwareRenderers)
                // v3.4.6.l — the frame-rate toggle (customization sheet + Flutter
                // Playback settings): OFF keeps the platform default strategy.
                .setVideoChangeFrameRateStrategy(AppPrefs.frameRateMatch(prefs)
                    ? C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS
                    : C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
                .setLoadControl(new DefaultLoadControl.Builder()
                    // v3.5.0 — THE NETWORK-CLASS PROFILE (Blueprint §11.1):
                    // Wi-Fi 30/60/2.5/5 · 5G 20/45/2/4 · 4G 15/30/1.5/4 ·
                    // Low-data 10/20/1/3 — re-derived at every playback start.
                    .setBufferDurationsMs(NetProfiles.current(this).minBufferMs,
                        NetProfiles.current(this).maxBufferMs,
                        NetProfiles.current(this).playbackBufferMs,
                        NetProfiles.current(this).rebufferMs)
                    .build())
                .setMediaSourceFactory(new DefaultMediaSourceFactory(data))
                .setHandleAudioBecomingNoisy(true)
                .setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true);
            // v3.4.6.m — the builder lane of the same hardware-first policy
            // (reflective: a guarded no-op on media3 1.11.1 — see CodecPolicy).
            CodecPolicy.applyHardwareFirst(playerBuilder);
            player = playerBuilder.build();
            // v3.5.0 — TRAP #2: the REAL network-engine lane. K_NET_ENGINE
            // ("auto" | "classic") now decides something: "auto" starts the GMS
            // Cronet provider install ONCE per process (CronetBridge, async,
            // reflective) and every later MediaSource uses the Cronet
            // DataSource; "classic" keeps DefaultHttpDataSource. The 403 relay,
            // the per-host cookies and the Range/Referer headers are identical
            // on both lanes — only the HTTP stack differs.
            prepareNetworkEngine();
            try { player.setAudioSessionId(audioSessionId); } catch (Throwable ignored) { }
            player.setWakeMode(C.WAKE_MODE_LOCAL);
            applyVolumeBoost();
            player.setVideoSurfaceView(surface);
            // v3.4.6.m — LOW DATA MODE (the caller decides ON/OFF; CodecPolicy
            // only paints the caps): ON = 480p / 1.2 Mbps, OFF = the caps
            // cleared for full optimal hardware-decoded quality.
            TrackSelectionParameters.Builder trackParams =
                player.getTrackSelectionParameters().buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true);   // our cues first, like AnantPlay
            CodecPolicy.applyLowDataMode(trackParams, AppPrefs.lowDataMode(prefs));
            player.setTrackSelectionParameters(trackParams.build());
            // v3.5.0.a — THE REAL VIDEO EFFECTS LANE: the persisted preset rides
            // the freshly built player (Off = the zero-overhead direct path).
            applyVideoEffectsPreset();
            // v3.5.0.a Phase 3 — THE FRESH-SESSION DEFAULT SPEED (K_DEFAULT_SPEED,
            // 0.25×–3.0×): applied once per playback start, reported honestly.
            applyDefaultSpeedOnce();
            // v3.5.0.a Phase 3 — the night-mode DRC lane (offload-coordinated).
            applyDrcNight();
            // v3.5.0.a — the first-launch gesture guide (K_PLAYER_GUIDE_SEEN).
            maybeShowGestureGuide();
            // v3.4.6.m — the one-line engine identity at playback start.
            Diag.i("player", "engine: " + (CodecPolicy.summary().isEmpty()
                ? "sw-decode-only" : CodecPolicy.summary())
                + (AppPrefs.lowDataMode(prefs) ? " · low-data 480p/1.2 Mbps" : " · full quality"));
            player.addListener(new Player.Listener() {
                @Override public void onPlaybackStateChanged(int s) {
                    // v3.4.1 — buffering IS a transition: keep the remote on TRANSITIONING
                    if (s == Player.STATE_BUFFERING) hold();
                    if (s == Player.STATE_READY) holdUntil = 0;   // a real frame is up
                    // v3.4.6.m — THE CENTER BUFFERING RING contract (the spinner
                    // field aliases chrome.bufferRing now): BUFFERING → ring
                    // visible + the disc's play/pause glyph HIDDEN; anything else
                    // → ring gone + glyph per play state. CinemaHud.paintBuffering
                    // owns both sides of that contract.
                    spinner.setVisibility(s == Player.STATE_BUFFERING ? View.VISIBLE : View.GONE);
                    CinemaHud.paintBuffering(chrome, s == Player.STATE_BUFFERING);
                    armTicker();   // v3.4.6.m — a state change re-arms the throttled pump
                    // v3.1.2 — the Media3 transition lands in the Troubleshooter timeline
                    Troubleshooter.record("PLAYER", "media3 state=" + stateName(s));
                    if (s == Player.STATE_READY) onReady();
                    updateSnapshot();
                }
                @Override public void onIsPlayingChanged(boolean p) {
                    setPlayPauseIcon(p);
                    if (p) {
                        scheduleHudHide();
                        startTicker();   // v3.4.6.j — re-arm the pump the instant play resumes (0 Hz → live rate)
                    }
                    updateSnapshot();
                }
                @Override public void onVideoSizeChanged(VideoSize vs) {
                    // v3.3.0 — the decoded geometry: width, height AND the anamorphic
                    // ratio. This is the callback v3.2.0 never had, which is why a
                    // 16:9 movie was stretched to fill a 20:9 portrait screen.
                    // v3.4.6.m — THE QUALITY-SWITCH VIEWPORT GLITCH GUARD: never
                    // trust a zero/empty size, and when the new track's ASPECT
                    // differs hold the current stable geometry until the first
                    // rendered frame (applying mid-switch flipped the surface
                    // for one visible frame — the glitch the audit recorded).
                    if (vs == null || vs.width <= 0 || vs.height <= 0) return;
                    if (videoW > 0 && videoH > 0 && aspectDiffers(vs)) {
                        pendingVideoSize = vs;
                        Diag.i("player", "video geometry held until first frame: "
                            + videoW + "x" + videoH + " → " + vs.width + "x" + vs.height);
                        return;
                    }
                    pendingVideoSize = null;
                    setVideoSize(vs.width, vs.height, vs.pixelWidthHeightRatio);
                }
                @Override public void onRenderedFirstFrame() {
                    // v3.4.6.m — the held quality-switch geometry applies NOW:
                    // the new track's first frame is actually on the panel, so
                    // swapping the surface box can no longer glitch.
                    VideoSize held = pendingVideoSize;
                    if (held != null) {
                        pendingVideoSize = null;
                        setVideoSize(held.width, held.height, held.pixelWidthHeightRatio);
                    }
                }
                @Override public void onPlayerError(PlaybackException e) {
                    Diag.e("player", "error: " + e.getErrorCodeName());
                    lastErrorName = e.getErrorCodeName();   // v3.1.2 — the diag accessor backing
                    final long pos = player == null ? 0 : player.getCurrentPosition();
                    int code = httpStatusOf(e);
                    Troubleshooter.record("PLAYER", "media3 ERROR " + e.getErrorCodeName()
                        + (code > 0 ? " · HTTP " + code : "")
                        + (e.getCause() == null ? "" : " · cause " + e.getCause()));
                    // ── v3.4.1: THE 3-STAGE RELAY LADDER / 403 RECOVERY LEG ──────
                    if (code > 0 && StreamHttpConfig.recoverable(code)) {
                        if (relayInfo != null && relayInfo.isRelay) {
                            // STAGE 1 → STAGE 2: the real upstream origin, decoded out of
                            // the base64 segment. NEVER the phone's LAN address.
                            if (relayStage < 2) {
                                relayStage = 2;
                                httpHeaders = StreamHttpConfig.relayOriginHeaders(relayInfo, httpHeaders);
                                hold();
                                Diag.i("player", "HTTP " + code + " → relay stage 2 (upstream origin "
                                    + relayInfo.upstreamOrigin + ")");
                                Troubleshooter.record("HTTP", "HTTP " + code
                                    + " → relay stage 2: decoded upstream Origin/Referer "
                                    + StreamHttpConfig.describe(httpHeaders));
                                flash("HTTP " + code + " — relay stage 2…");
                                rebuildAt(pos);
                                updateSnapshot();
                                return;
                            }
                            // STAGE 2 → STAGE 3: leave the relay entirely. The signed
                            // url= stream + the token's Edge-Cache-Cookie, which also
                            // fixes the relay's DASH pass-through hole (it rewrites HLS
                            // only — Chromecast.java:348-354).
                            if (relayStage < 3 && relayInfo.hasDirect()) {
                                relayStage = 3;
                                String direct = StreamHttpConfig.directUrl(relayInfo);
                                httpHeaders = StreamHttpConfig.directHeaders(relayInfo);
                                if (direct != null && !direct.isEmpty()) {
                                    url = direct;                       // the real stream
                                    mime = null;                        // re-derive from .mpd/.m3u8
                                    dashFlag = false;
                                }
                                hold();
                                Diag.i("player", "HTTP " + code + " → relay stage 3 (direct upstream "
                                    + hostOf(url) + ")");
                                Troubleshooter.record("HTTP", "HTTP " + code
                                    + " → relay stage 3: direct upstream unwrap with the token's "
                                    + "Edge-Cache-Cookie · headers=" + StreamHttpConfig.describe(httpHeaders));
                                flash("HTTP " + code + " — direct upstream…");
                                rebuildAt(pos);
                                updateSnapshot();
                                return;
                            }
                        } else if (!triedHeaderRecovery) {
                            triedHeaderRecovery = true;
                            httpHeaders = StreamHttpConfig.recovery(url, httpHeaders);
                            hold();
                            Diag.i("player", "HTTP " + code + " → retrying ONCE with recovery headers: "
                                + StreamHttpConfig.describe(httpHeaders));
                            Troubleshooter.record("HTTP", "HTTP " + code + " → automatic recovery retry with "
                                + StreamHttpConfig.describe(httpHeaders));
                            flash("HTTP " + code + " — retrying with browser headers…");
                            rebuildAt(pos);
                            updateSnapshot();
                            return;
                        }
                    }
                    // ── v3.5.0 — TRAP #2: THE "00:00 SPIN" KILLER ──────────────
                    // A YouTube InnerTube URL is THE canonical expiring source:
                    // the googlevideo URL carries a signature that dies with the
                    // extractor session, so a 403 arrives seconds into playback
                    // and the v3.4.6 ladder above had no YouTube lane (the
                    // recovery retry re-attempts the SAME dead URL, the card
                    // never appears, and the player sits at 00:00 forever).
                    // The honest lane: invalidate the extractor's cache entry,
                    // re-resolve ONCE from InnerTube with the NEW headers, and
                    // resume at the saved position. If the re-resolve fails, the
                    // existing error card renders — never an infinite spin.
                    String vid = YouTubeExtractor.videoIdOf(url);
                    if (vid != null && !ytReResolved) {
                        ytReResolved = true;
                        hold();
                        flash("YouTube link expired — re-resolving the ad-free stream…");
                        Diag.i("yt", "403/expired googlevideo URL — re-extract " + vid);
                        final long resumeAt = pos;
                        new Thread(() -> {
                            try {
                                YouTubeExtractor.invalidate(vid);
                                // v3.5.0.a F-7 — Tier 1 NewPipeExtractor first
                                // on the 403-recovery lane too (null = fall
                                // through to the hardened InnerTube lane).
                                YouTubeExtractor.Result r = null;
                                try {
                                    ExtractorRouter.Resolved np = ExtractorRouter.resolve(vid);
                                    if (np != null) r = ExtractorRouter.toResult(np, vid);
                                } catch (Throwable routerFail) {
                                    Diag.w("yt", "re-resolve NewPipe tier: " + routerFail);
                                }
                                if (r == null || !r.ok()) r = YouTubeExtractor.extract(vid);
                                String fresh = r.hd != null ? r.hd.url
                                        : (r.lowData != null ? r.lowData.url : "");
                                if (fresh.isEmpty()) throw new IllegalStateException("no muxed format");
                                main.post(() -> {
                                    url = fresh;
                                    mime = null;
                                    dashFlag = false;
                                    httpHeaders = null;
                                    relayInfo = null;
                                    relayStage = 0;
                                    Troubleshooter.record("YT", "expired stream re-resolved (" + vid + ")");
                                    rebuildAt(resumeAt);
                                    updateSnapshot();
                                });
                            } catch (Throwable t2) {
                                Diag.w("yt", "re-resolve failed: " + t2);
                                main.post(() -> {
                                    showError("YouTube stream expired and could not be re-resolved ("
                                        + BridgeApi.brief(String.valueOf(t2), 90) + ")");
                                    updateSnapshot();
                                });
                            }
                        }, "si-yt-resolve").start();
                        return;
                    }
                    showError(e.getErrorCodeName() + (code > 0 ? " · HTTP " + code : "")
                        + (e.getCause() == null ? "" : " · " + e.getCause().getMessage()));
                    diagnoseStreamFailure(e, pos);   // v2.3.0: DoH ISP-block check + retry advice
                    updateSnapshot();
                }
                @Override public void onCues(CueGroup g) {
                    // v3.4.6.m — cues arriving is a ticker RE-ARM event: the 1 Hz
                    // HUD-hidden subtitle cadence starts the moment cues exist
                    // (and the pump parks again when they are gone).
                    armTicker();
                    // v3.5.0.a Phase 5 — LIVE STREAM CAPTIONS: while the live
                    // caption bridge is armed, the rolling CueGroup feeds it
                    // (dedup + Tier-6 4-engine EN→SI translate + main-post
                    // render — see LiveCaptionBridge).
                    if (liveCaptionBridge != null && liveCaptionBridge.armed()) {
                        liveCaptionBridge.onCues(g);
                    }
                    if (enFallbackOn && cues.isEmpty()) renderFallbackEnglish(g);   // the stream's own CC
                }
            });
            // v3.5.0 — TRAP #2: A BLANK / NON-HTTP SOURCE IS REFUSED BEFORE A
            // MEDIA ITEM IS BUILT. The 00:00 spin had two shapes: an expired
            // googlevideo URL (handled by the re-resolve lane above) and an
            // EMPTY string reaching Uri.parse (the dock pushed a "yt" frame with
            // url="" when InnerTube refused the video). An empty media item
            // never errors — it just sits at 00:00 forever. Refuse it loudly.
            if (url == null || !url.regionMatches(true, 0, "http", 0, 4)) {
                throw new IllegalStateException(
                    "refused a non-http source — nothing to play (url="
                        + (url == null ? "null" : "'" + brief(url, 60) + "'") + ")");
            }
            MediaItem item = MediaItem.fromUri(Uri.parse(url));
            if (mime != null && !mime.isEmpty())
                item = item.buildUpon().setMimeType(mime).build();
            player.setMediaItem(item);
            player.prepare();
            // v3.5.0 — TRAP #2: THE STARTUP WATCHDOG (never an infinite 00:00).
            // A source that neither reaches READY nor raises an error inside
            // STARTUP_STALL_MS (an expired URL that hangs, a dead CDN, a stalled
            // manifest) used to sit at 00:00 indefinitely. The watchdog raises
            // the honest error card ONCE (guarded by startupReady/startupErrored
            // so a healthy session is never touched, and armed ONLY after the
            // media item exists — a refused source can never arm it).
            startStartupWatchdog();
            if (startAt > 10000 && !live) player.seekTo(startAt);   // Cast.play's castAt carry-on
            else if (!live && AppPrefs.autoResume(prefs)) {
                // v3.1.0 — Auto-Resume Last Position (Playback settings): a
                // re-opened URL jumps to where it was left (never near the end,
                // which would look like a broken replay).
                try {
                    // v3.4.6.h — TRAP #2 TYPE-SAFETY: never a raw getLong()
                    // (an Integer in a Long slot is a fatal ClassCastException).
                    long saved = AppPrefs.safeGetLong(prefs, resumeKey(), 0);
                    long dur = player.getDuration();
                    if (saved > 10000 && (dur <= 0 || saved < dur - 15000)) {
                        player.seekTo(saved);
                        startAt = saved;
                        flash("↻ " + ReceiverServer.clock(saved) + Chrome.pick(" සිට · resumed"));
                    }
                } catch (Throwable ignored) { }
            }
            player.setPlayWhenReady(true);
        } catch (Throwable t) {
            Diag.e("player", "start: " + t);
            showError(String.valueOf(t));
        }
    }

    // ── /status + /do (the cast surface; called on the main thread by the service) ──

    /**
     * v3.4.6.m — LOW DATA MODE, LIVE: re-reads the preference and paints (or
     * clears) the track-selection caps on the LIVE player. Called at playback
     * start, from the sheet write lane (putBool) and from the prefs listener
     * (so the Flutter settings page flipping the key mid-movie takes effect
     * without any restart).
     */
    private void applyLowDataModeLive() {
        if (player == null) return;
        try {
            TrackSelectionParameters.Builder b = player.getTrackSelectionParameters().buildUpon();
            CodecPolicy.applyLowDataMode(b, AppPrefs.lowDataMode(prefs));
            player.setTrackSelectionParameters(b.build());
            Diag.i("player", "engine: low-data "
                + (AppPrefs.lowDataMode(prefs) ? "480p/1.2 Mbps (live)" : "cleared — full quality (live)"));
        } catch (Throwable t) {
            Diag.w("player", "low-data live apply: " + t);
        }
    }

    /** v3.4.6.m — the one-key prefs listener that re-applies Low Data Mode live. */
    private final SharedPreferences.OnSharedPreferenceChangeListener lowDataListener =
        (sharedPrefs, key) -> {
            if (AppPrefs.K_LOW_DATA_MODE.equals(key)) {
                main.post(this::applyLowDataModeLive);
            }
        };

    String statusJson() {
        // v3.4.1 — THE TRANSITIONING HOLD. While the startup grace, a buffer or an
        // automatic 403 stage is in flight, answer the LOADING shape: the remote then
        // renders TRANSITIONING and never decides the TV stopped (defect #2).
        long now = SystemClock.uptimeMillis();
        // v3.4.3 — BOUNDED recovery (QA-0024): TRANSITIONING is honest while a stage is
        // running, but never past RECOVERY_CAP_MS. After that the stream really is gone.
        if (recovering() && recoveryDeadline > 0 && now > recoveryDeadline) {
            Diag.w("player", "recovery exceeded " + RECOVERY_CAP_MS + " ms — reporting idle");
            Troubleshooter.record("HTTP", "recovery bound reached — reporting NO_MEDIA_PRESENT");
            recoveryDeadline = 0;
            return ReceiverServer.idleJson();
        }
        if (now < holdUntil) return ReceiverServer.loadingJson();
        if (player == null) return ReceiverServer.idleJson();
        // a player that is IDLE *after* the hold means every stage genuinely failed
        if (player.getPlaybackState() == Player.STATE_IDLE) return ReceiverServer.idleJson();
        long dur = player.getDuration();
        live = dur == C.TIME_UNSET || player.isCurrentMediaItemLive();
        return ReceiverServer.statusJson(title, player.getCurrentPosition(), dur, player.getPlayWhenReady(), live);
    }

    /** Extend the TRANSITIONING hold (called on every stage start and on BUFFERING). */
    private void hold() { holdUntil = SystemClock.uptimeMillis() + HOLD_MS; }

    /** v3.4.3 — the hard bound on the whole recovery ladder (stage 2 → 3 → retry). */
    static final long RECOVERY_CAP_MS = 60000L;
    private long recoveryDeadline;

    /** True while an automatic 403 stage or header-recovery retry is in flight. */
    private boolean recovering() { return relayStage >= 2 || triedHeaderRecovery; }

    String castAction(String a, long to) {
        if (player == null) return ReceiverServer.idleJson();
        if ("toggle".equals(a)) player.setPlayWhenReady(!player.getPlayWhenReady());
        else if ("seek".equals(a)) { player.seekTo(to); showControls(); }
        else if ("stop".equals(a)) { finish(); return ReceiverServer.idleJson(); }
        return statusJson();
    }

    /**
     * v3.5.0 — TRAP #2: resolve the HTTP lane for THIS session.
     *
     * <p>{@code K_NET_ENGINE} was a ZERO-EFFECT toggle in the v3.5.0 delta (the
     * Setting existed, no engine did). It is real now:
     * <ul>
     *   <li>{@code auto} → {@link CronetBridge#prepare(true)} starts the GMS
     *       Cronet provider install on a daemon thread; when it has landed (or
     *       the process already installed it) the MediaSource factory is rebuilt
     *       around the Cronet DataSource, so the NEXT playback start rides
     *       Chromium (HTTP/3 capable). This session continues on the classic
     *       lane so playback NEVER waits on an install;</li>
     *   <li>{@code classic} → no reflection, no thread, DefaultHttpDataSource —
     *       an honest, auditable choice.</li>
     * </ul>
     * Guarded end to end: any failure leaves the classic lane intact.
     */
    private void prepareNetworkEngine() {
        boolean auto;
        try {
            auto = !"classic".equals(AppPrefs.netEngine(prefs));
        } catch (Throwable t) {
            auto = true;
        }
        try {
            CronetBridge.prepare(auto);
            Diag.i("player", "net lane: K_NET_ENGINE=" + (auto ? "auto" : "classic")
                    + " · " + CronetBridge.status());
        } catch (Throwable t) {
            Diag.w("player", "net lane prepare: " + t);
        }
    }

    /**
     * v3.5.0 — TRAP #2: the Cronet DataSource factory, wrapped for the SAME
     * cookie/redirect semantics the classic lane uses. Returns null whenever the
     * engine is not ready (the caller then keeps DefaultHttpDataSource).
     */
    private androidx.media3.datasource.DataSource.Factory cronetFactoryOrNull() {
        try {
            Object f = CronetBridge.dataSourceFactory();
            if (f == null) return null;
            if (f instanceof androidx.media3.datasource.DataSource.Factory) {
                return (androidx.media3.datasource.DataSource.Factory) f;
            }
        } catch (Throwable t) {
            Diag.w("player", "cronet factory: " + t);
        }
        return null;
    }

    /**
     * STATE_READY: the seek bar learns the duration; live shows the LIVE mark.
     * v3.4.6.l — THE HONEST DURATION CONTRACT (video_2 05:41, the broken
     * "0:00:16 / 0:00" readout): the total is ONLY ever painted when
     * {@code getDuration() != C.TIME_UNSET && > 0}; while metadata resolves the
     * right-hand clock reads {@code --:--} and updates smoothly the moment the
     * real duration lands (a 0 ms or TIME_UNSET total can never appear).
     */
    private void onReady() {
        if (player == null) return;
        startupReady = true;                        // v3.5.0 — the watchdog stands down
        main.removeCallbacks(startupWatchdog);
        long dur = player.getDuration();
        live = dur == C.TIME_UNSET || player.isCurrentMediaItemLive();
        if (live) {
            seek.setVisibility(View.INVISIBLE);
            timeTotal.setText("LIVE");
        } else if (dur > 0) {
            seek.setVisibility(View.VISIBLE);
            seek.setDuration((long) Math.max(1, dur));
            timeTotal.setText(ReceiverServer.clock(dur));
        } else {
            seek.setVisibility(View.VISIBLE);
            timeTotal.setText("--:--");
        }
        hudTitle.setText(title);
        showStatus();
        scheduleHudHide();
        // v3.5.0.a Phase 5 — THE LIVE CAPTION BRIDGE: a LIVE stream (duration
        // unset / isCurrentMediaItemLive) arms it; a VOD disarms it. While
        // armed, the text track lane is re-enabled so native cues flow through
        // onCues → the bridge's dedup + 4-engine translate + main-post render.
        syncLiveCaption();
        // v3.4.2 — 1-tap resume from Continue watching: seek to the saved millisecond
        // exactly once, as soon as the real duration is known.
        if (resumeMs > 0 && !resumeApplied) {
            resumeApplied = true;
            long to = dur > 0 ? Math.min(resumeMs, dur - 1000) : resumeMs;
            if (to > 0) {
                player.seekTo(to);
                flash("Resumed · " + WatchHistory.clock(to));
            }
        }
    }

    /** v3.1.2 — Media3 state int → the exact name for the timeline. */
    static String stateName(int s) {
        if (s == Player.STATE_IDLE) return "IDLE";
        if (s == Player.STATE_BUFFERING) return "BUFFERING";
        if (s == Player.STATE_READY) return "READY";
        if (s == Player.STATE_ENDED) return "ENDED";
        return "state-" + s;
    }

    // ── v3.1.2 — the privacy-safe diagnostic accessors (booleans + counters only) ──

    /** The last Media3 error-code name, "" while none (v3.1.2 diag accessor backing). */
    private volatile String lastErrorName = "";

    /** The player's own state name (idle|buffering|ready|ended|error). */
    public String playerStateForDiag() {
        if (player == null) return "idle";
        try {
            if (!lastErrorName.isEmpty()) return "error";
            if (player.getPlaybackState() == Player.STATE_READY) return "ready";
            if (player.getPlaybackState() == Player.STATE_BUFFERING) return "buffering";
            if (player.getPlaybackState() == Player.STATE_ENDED) return "ended";
            return "idle";
        } catch (Throwable t) { return "idle"; }
    }

    /** The last Media3 error-code name ("" while none). */
    public String playerErrorForDiag() { return lastErrorName; }

    /** The subtitle pipeline state (idle|fetching|ready|local|not-found|needs-key|error). */
    public String subsStateForDiag() { return state; }

    /** The last subtitle status detail line. */
    public String subsDetailForDiag() { return stateDetail; }

    /** The loaded cue count. */
    public int cueCountForDiag() { List<Cue> c = cues; return c == null ? 0 : c.size(); }

    private void updateSnapshot() {
        PlayActivity p = currentInstance;
        if (p == null) return;
        snapshot = p.statusJson();
    }

    // ───────────────────────────────────────────────────────────────────────────
    // Sinhala subtitles — the v3.2.0 three-layer zero-quota pipeline
    // ───────────────────────────────────────────────────────────────────────────

    /**
     * The subtitle pipeline v3.2.0 — the full chain, never silent, never
     * mislabeled, never quota-dead:
     *   0. local cache (instant, offline)
     *   1. CAST-SUPPLIED SUBS: AnantPlay's own `subs` URLs — the English .srt the
     *      phone player already had, translated by the worker's /api/subs-direct
     *      (no IMDb needed) OR by FreeSubTranslator when the worker quota refuses;
     *   2. the worker's /subtitles job: human Sinhala first, else multi-provider
     *      AI translation (azure → google_v3 → gemini → workers_ai), polled on the
     *      deterministic token URL (200 .srt | 202 progress | 404 → re-ensure);
     *   3. v3.2.0 VALIDATION + FREE FALLBACK: every cue list destined for the
     *      Sinhala slot is SCRIPT-CHECKED (SubLangDetect.looksSinhala over the
     *      middle-cue sample); a list that is NOT Sinhala is routed to
     *      FreeSubTranslator (on-device, keyless, cached) instead of being
     *      displayed as "සිංහල උපසිරැසි සූදානම්" — the exact wrong-language
     *      field failure, fixed at the source.
     * Every state change lands in the status pill; every failure names its cause. */
    /**
     * v3.4.1 — RECOVER THE REAL MOVIE NAME FROM THE CAST URL (defect #4.1).
     *
     * <p>The field log's title was {@code "ArrowTV Player"} — the page's own branding —
     * but the relay URL in the very same cast carried
     * {@code "slug":"influencers-MAyBtWlRaw8"} inside its {@code t=} token. That slug is
     * the movie. Recovering it means the user never sees the "pick a movie" prompt at
     * all, and the cache key becomes the real name, so the right cues are found.
     *
     * <p>Falls back to a slug-looking path segment when the token has none.
     */
    private void recoverTitleFromCast() {
        if (!(titleIsJunk || TitleCleaner.isJunkTitle(title))) return;
        final String raw = title;
        try {
            StreamHttpConfig.Relay r = StreamHttpConfig.relay(url);
            String slug = r.slug;
            if (slug == null) slug = slugFromUrl(url);
            String real = TitleCleaner.fromSlug(slug);
            if (real != null && !real.isEmpty()) {
                title = real;
                titleIsJunk = false;
                Diag.i("subs", "junk title \"" + raw + "\" → real movie \"" + real + "\" (cast slug)");
                Troubleshooter.record("SUBS", "junk title \"" + raw + "\" recovered from the cast slug: "
                    + real);
            }
        } catch (Throwable t) {
            Diag.w("subs", "slug recovery: " + t);
        }
    }

    /** The last dash-bearing path segment of a URL — a scraper's movie slug, or null. */
    static String slugFromUrl(String u) {
        if (u == null) return null;
        String s = u;
        int q = s.indexOf('?');
        if (q > 0) s = s.substring(0, q);
        int hash = s.indexOf('#');
        if (hash > 0) s = s.substring(0, hash);
        String best = null;
        for (String seg : s.split("/")) {
            if (seg.length() < 6 || seg.indexOf('-') < 0) continue;
            if (seg.contains("://") || seg.contains(":")) continue;
            boolean letters = false;
            for (int i = 0; i < seg.length(); i++) if (Character.isLetter(seg.charAt(i))) { letters = true; break; }
            if (letters) best = seg;
        }
        return best;
    }

    /**
     * v3.4.1 — THE 1-TAP INTRO PROMPT (defect #4.1).
     *
     * <p>When the cast reports only the player's branding, the subtitle pill becomes a
     * single friendly tap target during the opening minutes: one tap opens the movie
     * title search, and the 5-layer engine takes over from there. Drawn with a vector
     * (UiIcons) — never an emoji glyph, which is what made the v3.4.0 UI look messy.
     */
    private void promptJunkTitle() {
        try {
            setState("junk", t2("චිත්‍රපටයේ නම දෙන්න — තත්පර 5න් සිංහල උපසිරැසි · Tap to pick the movie title"), -1);
            if (statusPill != null) {
                UiIcons.setCompound(statusPill, R.drawable.ic_search, 0xFFFDE68A, 16, Gravity.START);
                statusPill.setClickable(true);
                statusPill.setOnClickListener(v -> openTitleSearch());
            }
            Troubleshooter.record("SUBS", "junk title: the 1-tap movie-title prompt is on screen");
        } catch (Throwable t) {
            Diag.w("subs", "junk prompt: " + t);
        }
    }

    /**
     * v3.4.1 — is THIS playback's title junk for caching purposes?
     *
     * <p>Recomputed live rather than read from the {@code titleIsJunk} field, because a
     * later real title (typed by the user, or recovered from the cast slug) must
     * immediately make the cache usable again.
     */
    private boolean isJunkForCache() {
        if (title == null) return true;
        return titleIsJunk || TitleCleaner.isJunkTitle(title);
    }

    /**
     * v3.4.1 — the ONLY writer into the subtitle cache.
     *
     * <p>Refuses to persist anything under a junk title: that is exactly how
     * "ArrowTV Player" ended up owning 906 cues belonging to some other movie.
     */
    private void saveCues(String key, List<Cue> list) {
        if (key == null || list == null || list.isEmpty()) return;
        if (isJunkForCache()) {
            Diag.i("subs", "cache write refused: junk title \"" + title + "\"");
            return;
        }
        try {
            store.save(key, list);
        } catch (Throwable t) {
            Diag.w("subs", "cache write: " + t);
        }
    }

    private void fetchSinhala() {
        if (fetching || testMode) return;
        fetching = true;
        final int myGen = ++fetchGen;   // a re-cast bumps this: the in-flight fetch goes stale
        new Thread(() -> {
            try {
                boolean series = episode > 0 || season > 0;
                String type = series ? "series" : "movie";
                String key = type + ":t:" + (title == null ? "" : title.toLowerCase(Locale.ROOT)) + ":" + season + ":" + episode + ":" + activeLang;
                // ══ v3.4.1 — NEVER TRUST A JUNK TITLE'S CACHE (defect #4.1) ═════════
                // The field log: title="ArrowTV Player" → "cues loaded: 906 · source=cached".
                // The cache key was "movie:t:arrowtv player:0:0:si", so every cast that
                // reported the player's own branding loaded whatever movie happened to
                // be cached under that key first. A junk title now never READS a cache
                // entry (and saveCues() never writes one).
                final boolean junkKey = isJunkForCache();
                if (!junkKey) {
                    List<Cue> cached = store.load(key);
                    if (cached != null) {
                        applyCues(cached, "cached");
                        return;
                    }
                }
                setState("fetching", BridgeApi.searchingText(), myGen);
                // ── 1. cast-supplied subs first (v2.1): instant, no IMDb needed ──
                if (castSubs != null && !castSubs.isEmpty()) {
                    for (String subUrl : castSubs) {
                        if (myGen != fetchGen) return;
                        if (subUrl == null || !(subUrl.startsWith("http://") || subUrl.startsWith("https://"))) continue;
                        try {
                            setState("fetching", Chrome.pick("cast subtitle ලබාගනිමින්… · fetching the cast's own subtitle…"), myGen);
                            byte[] raw = httpGet(subUrl, null);
                            List<Cue> enCues = SrtLoader.load(raw, "cast.srt");
                            if (enCues.size() < 8) continue;   // not a real track
                            // v3.2.0 — the script check FIRST: the cast's sub may
                            // already BE Sinhala (a Baiscope link!) — then it just shows.
                            if ("si".equals(activeLang) && SubLangDetect.looksSinhala(SubLangDetect.sampleOf(enCues))) {
                                applyCues(enCues, "cast-subs (human Sinhala)");
                                saveCues(key, enCues);
                                return;
                            }
                            setState("fetching", Chrome.pick("cast subtitle පරිවර්තනය වෙමින්… · translating the cast's subtitle…"), myGen);
                            Map<String, Object> job = api.subsDirect(CueText.of(enCues), title, activeLang, registerOverride);
                            String token = tokenOf(job);
                            if (pollToDone(token, myGen)) {
                                List<Cue> got = SrtLoader.load(api.srt(token).getBytes(java.nio.charset.StandardCharsets.UTF_8), "si.srt");
                                if (myGen != fetchGen) return;
                                // v3.2.0 — validate before announcing Sinhala
                                if (validateOrTranslate(got, key, myGen, "cast-subs → " + String.valueOf(job.get("provider")))) return;
                            }
                        } catch (BridgeApi.HttpException he) {
                            Diag.w("subs", "cast subs leg: HTTP " + he.status);
                            if (he.status == 429 || he.status >= 500) {
                                // v3.2.0 — the WORKER quota leg is dead → the FREE
                                // keyless on-device translator takes the SAME cues.
                                if (freeTranslateCastSubs(key, myGen)) return;
                                continue;  // try the next leg
                            }
                        } catch (Exception e) {
                            Diag.w("subs", "cast subs leg: " + e);
                        }
                    }
                }
                // ── 2. the worker job (human Sinhala → multi-provider AI) ──
                String id = imdb;
                if (id == null || id.isEmpty()) {
                    // v2.3.0: NOISY-TITLE CLEANING before Cinemeta (Phase 2, Killer #2).
                    // v3.2.0: JUNK TITLES NEVER REACH CINEMETA (the raw-JSON banner
                    // fix): "ArrowTV Player" and friends open the title-search pill.
                    if (titleIsJunk || TitleCleaner.isJunkTitle(title)) {
                        setState("not-found", Chrome.pick("චිත්‍රපටයේ නම හඳුනාගත නොහැක — තට්ටු කර සොයන්න · tap to search the movie name"), myGen);
                        return;   // NEVER "no Cinemeta match for: ArrowTV Player"
                    }
                    TitleCleaner.Clean cleaned = TitleCleaner.clean(title);
                    String lookupTitle = cleaned.title;
                    if (cleaned.season != null && season == 0) season = cleaned.season;
                    if (cleaned.episode != null && episode == 0) episode = cleaned.episode;
                    if (cleaned.changed) {
                        Diag.i("subs", "title cleaned for lookup: \"" + title + "\" → \"" + lookupTitle + "\""
                            + (cleaned.year != null ? " (" + cleaned.year + ")" : ""));
                    }
                    Map<String, Object> r = api.resolve(lookupTitle, series, season, episode);
                    if (r == null && cleaned.changed) {
                        // the cleaned form failed → one honest retry with the raw title
                        Diag.w("subs", "cleaned title did not resolve — retrying with the raw title");
                        r = api.resolve(title, series, season, episode);
                    }
                    Troubleshooter.record("SUBS", "TitleCleaner \"" + title + "\" → \"" + lookupTitle + "\""
                        + (cleaned.year != null ? " (" + cleaned.year + ")" : "")
                        + " · /api/resolve " + (r == null ? "no-match" : "ok imdb=" + String.valueOf(r.get("imdb"))));
                    if (r == null) {
                        setState("not-found", "Cinemeta couldn't match \"" + lookupTitle + Chrome.pick("\" — the title search helps · නම සොයන්න"), myGen);
                        fallbackEnglishTrack();
                        return;
                    }
                    id = String.valueOf(r.get("imdb"));
                }
                for (int round = 0; round < 4; round++) {
                    Map<String, Object> job = api.subtitles(type, id, season, episode, title, activeLang, registerOverride);
                    String status = String.valueOf(job.get("status"));
                    if ("needs-key".equals(status)) {
                        // v3.2.0 — no provider keys on the worker AND nothing cached:
                        // the free keyless translator is the honest fallback…
                        // v3.5.0.a Phase 5 — TIER 5 FIRST: the silent SL-site
                        // auto-pick runs before the translation lane (a real
                        // Sinhala .srt beats a machine translation).
                        if (lkAutoPick(key, myGen)) return;
                        if (freeTranslateCurrentCues(key, myGen, "free-fallback (no worker keys)")) return;
                        setState("needs-key", "සිංහල උපසිරැසි නැහැ — Worker එකේ provider key එකක් set කරන්න "
                            + "(AZURE_TRANSLATOR_KEY / GOOGLE_V3_KEY / GEMINI_API_KEY) · no translation provider configured on the worker", myGen);
                        fallbackEnglishTrack();
                        return;
                    }
                    if ("not-found".equals(status)) {
                        // v3.5.0.a Phase 5 — TIER 5: the worker has nothing for
                        // this title — the silent SL-site auto-pick takes its
                        // turn BEFORE the honest not-found line.
                        if (lkAutoPick(key, myGen)) return;
                        if (freeTranslateCurrentCues(key, myGen, "free-fallback (not-found)")) return;
                        setState("not-found", Chrome.pick("මෙම තේමාවට උපසිරැසි හමු නොවීය — local .srt loader එක බාවිතා කරන්න · ")
                            + "no subtitles found — use the local .srt loader", myGen);
                        fallbackEnglishTrack();
                        return;
                    }
                    Map<String, Object> si = (Map<String, Object>) MiniJson.objGet(job, "si");
                    String token = si == null ? null : String.valueOf(si.get("token"));
                    if ("done".equals(status) && token != null && !token.isEmpty()) {
                        // v2.2 two-stage: read the quality headers with the .srt
                        java.util.Map<String, String> withQ = api.srtWithQuality(token);
                        String text = withQ.get("text");
                        List<Cue> got = SrtLoader.load(text.getBytes(java.nio.charset.StandardCharsets.UTF_8), "si.srt");
                        if (myGen != fetchGen) return;   // re-cast happened meanwhile
                        String quality = withQ.containsKey("X-Sub-Quality") ? withQ.get("X-Sub-Quality") : "";
                        String polish = withQ.containsKey("X-Polish-Status") ? withQ.get("X-Polish-Status") : "";
                        String source = String.valueOf(job.get("source"));
                        if ("base-nmt".equals(quality) && "pending".equals(polish)) {
                            polishWatchToken = token;      // the delayed re-check hot-swaps it
                            polishHotSwapped = false;
                            schedulePolishRecheck(key, myGen);
                        } else if ("cinema-polished".equals(quality)) {
                            polishHotSwapped = true;       // already upgraded
                        }
                        if (validateOrTranslate(got, key, myGen, source + ("cinema-polished".equals(quality) ? " · cinema" : ""))) return;
                        continue;   // validation sent it to the free translator and that failed → next round
                    }
                    if ("translating".equals(status) && token != null && !token.isEmpty()) {
                        if (pollToDone(token, myGen)) {
                            List<Cue> got = SrtLoader.load(api.srt(token).getBytes(java.nio.charset.StandardCharsets.UTF_8), "si.srt");
                            if (myGen != fetchGen) return;
                            if (validateOrTranslate(got, key, myGen, String.valueOf(job.get("provider")))) return;
                            continue;
                        }
                        continue;   // token went cold — re-ensure the job on a warm isolate
                    }
                    setState("error", "worker status: " + status, myGen);
                    fallbackEnglishTrack();
                    return;
                }
                setState("error", "subtitles did not become ready — try Refetch", myGen);
                // v3.5.0.a Phase 5 — TIER 5 → TIER 6 before the error card.
                if (lkAutoPick(key, myGen)) return;
                if (freeTranslateCurrentCues(key, myGen, "free-fallback (worker never ready)")) return;
                fallbackEnglishTrack();
            } catch (BridgeApi.HttpException he) {
                // v3.4.6.j — THE ALWAYS-TRANSLATE LADDER (video_2 01:30, the
                // "worker unreachable (HttpException)" HUD complaint): ANY worker
                // HTTP failure — 429 quota, 5xx, 401, 403, 404, 0 — routes
                // THROUGH the free keyless on-device translator BEFORE an error
                // is ever painted. The raw exception class NEVER reaches the
                // HUD; only a genuinely total failure shows the honest line
                // (with the still-working lanes named).
                Diag.e("subs", "worker HTTP " + he.status + ": " + BridgeApi.brief(he.body, 300));
                if (lkAutoPick(null, myGen)) return;
                if (freeTranslateCurrentCues(null, myGen, "free-fallback (worker " + he.status + ")")) return;
                setState("error", BridgeApi.explain(he.status) + " · " + BridgeApi.brief(he.body, 90), myGen);
                fallbackEnglishTrack();
            } catch (java.io.IOException io) {
                Diag.w("subs", "network: " + io);
                // v3.4.6.j — the offline worker degrades to the free lane too
                // (a cached translation may still be on disk).
                if (lkAutoPick(null, myGen)) return;
                if (freeTranslateCurrentCues(null, myGen, "free-fallback (offline)")) return;
                setState("error", BridgeApi.explain(io), myGen);
                fallbackEnglishTrack();
            } catch (Exception ex) {
                Diag.e("subs", "fetch: " + ex);
                if (lkAutoPick(null, myGen)) return;
                if (freeTranslateCurrentCues(null, myGen, "free-fallback (exception)")) return;
                setState("error", BridgeApi.explain(ex), myGen);
                fallbackEnglishTrack();
            } finally {
                fetching = false;
            }
        }, "si-subs").start();
    }

    /**
     * v3.2.0 — THE SCRIPT VALIDATION + FREE-TRANSLATOR BRIDGE. A cue list
     * fetched for the Sinhala slot must actually BE Sinhala (SubLangDetect over
     * the middle-cue sample). When it is: normal apply+cache. When it is NOT
     * (the mislabeled "English CC" / SubDL track of the field report): the list
     * goes to FreeSubTranslator.translate (on-device, keyless, disk-cached) and
     * the RESULT is what shows — never a false "සිංහල උපසිරැසි සූදානම්".
     * Returns true when something was applied (the caller stops). */
    private boolean validateOrTranslate(List<Cue> got, String key, int myGen, String how) {
        if (got == null || got.isEmpty()) return false;
        if (!"si".equals(activeLang) || SubLangDetect.looksSinhala(SubLangDetect.sampleOf(got))) {
            applyCues(got, how);
            if (key != null) saveCues(key, got);
            return true;
        }
        // the list is NOT Sinhala but was fetched FOR Sinhala → free-translate it
        Diag.w("subs", "fetched track is not Sinhala (" + SubLangDetect.describe(
            SubLangDetect.sinhalaRatio(SubLangDetect.sampleOf(got))) + ") — routing to the free keyless translator");
        Troubleshooter.record("SUBS", "script check: fetched track NOT Sinhala → free on-device translator engaged");
        return freeTranslate(got, key, myGen, how);
    }

    /**
     * v3.5.0.a Phase 5 — TIER 5: THE SILENT LkSubFinder TOP-MATCH AUTO-PICK.
     * When Tiers 1–4 (cache · sidecars · embedded/ExtractorRouter · worker)
     * come up empty, the background thread silently crawls the LIVE_OK Sri
     * Lankan subtitle sites' search pages (Zoom.lk · PirateLK · Subz.lk ·
     * SubDL · Subsource · YIFY — never the Cloudflare-gated browser-mediated
     * ones), picks the TOP subtitle link, downloads + extracts it
     * (SrtLoader: .srt/.zip with the 5 MB bomb cap), attaches it — and only
     * when it is an ENGLISH file does the Tier-6 4-engine translation chain
     * take it. ZERO user search nag: a completely autonomous lane.
     */
    private boolean lkAutoPick(String key, int myGen) {
        try {
            if (title == null || title.trim().isEmpty()
                    || titleIsJunk || TitleCleaner.isJunkTitle(title)) return false;
            TitleCleaner.Clean cleaned = TitleCleaner.clean(title);
            String q = cleaned.title;
            setState("fetching", Chrome.pick("ශ්‍රී ලංකා උපසිරැසි අඩවි සොයමින්… · silently checking SL subtitle sites…"), myGen);
            java.util.Map<String, String> browserLike = new java.util.LinkedHashMap<>();
            browserLike.put("User-Agent",
                "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36");
            browserLike.put("Accept", "text/html,application/xhtml+xml");
            for (LkSubFinder.Site site : LkSubFinder.sites()) {
                if (myGen != fetchGen) return false;         // a re-cast owns the screen
                if (!LkSubFinder.LIVE_OK.contains(site.name)) continue;
                try {
                    byte[] html = httpGet(site.urlFor(q), browserLike);
                    String body = new String(html, java.nio.charset.StandardCharsets.UTF_8);
                    String link = firstSubtitleLink(body, site.home);
                    if (link == null) {
                        Diag.i("lk5", site.name + ": no subtitle link on the search page");
                        continue;
                    }
                    byte[] raw = httpGet(link, browserLike);
                    List<Cue> got = SrtLoader.load(raw, link);   // .srt or .zip (5 MB cap)
                    if (got.size() < 8) continue;                 // not a real track
                    if ("si".equals(activeLang)
                            && !SubLangDetect.looksSinhala(SubLangDetect.sampleOf(got))) {
                        // an ENGLISH file while Sinhala is wanted → Tier 6 translates
                        return freeTranslate(got, key, myGen, "lk-autopick (" + site.name + ")");
                    }
                    applyCues(got, "lk-autopick · " + site.name + " (top match)");
                    if (key != null) saveCues(key, got);
                    Troubleshooter.record("SUBS", "Tier 5 auto-pick landed: " + site.name
                        + " · " + got.size() + " cues");
                    return true;
                } catch (Exception e) {
                    Diag.w("lk5", site.name + ": " + e);
                }
            }
            return false;   // honest: nothing on the SL sites either → Tier 6 next
        } catch (Throwable t) {
            Diag.w("lk5", "autopick: " + t);
            return false;
        }
    }

    /** The first crawl-able subtitle link (href → .srt/.zip/.ass/.vtt) in a page body. */
    private static String firstSubtitleLink(String html, String base) {
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("href=\"([^\"]+)\"")
                .matcher(html);
            while (m.find()) {
                String href = m.group(1);
                if (href == null || href.isEmpty()) continue;
                String abs = href.startsWith("http://") || href.startsWith("https://")
                        ? href : String.valueOf(android.net.Uri.parse(base).buildUpon()
                            .encodedPath("").appendEncodedPath(href).build());
                // normalize a relative path against the site home
                if (!(abs.startsWith("http://") || abs.startsWith("https://"))) {
                    android.net.Uri home = android.net.Uri.parse(base);
                    abs = home.getScheme() + "://" + home.getHost()
                            + (href.startsWith("/") ? href : "/" + href);
                }
                if (LkSubFinder.isSubtitleDownload(abs)) return abs;
            }
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** The free translator core (thread context, gen-guarded). */
    private boolean freeTranslate(List<Cue> source, String key, int myGen, String how) {
        try {
            setState("fetching", Chrome.pick("නොමිලේ පරිවර්තනය (බිලක් නැති) වෙමින්… · free keyless translation…"), myGen);
            // v3.5.0.a Phase 5 — TIER 6: the 4-ENGINE RESILIENT FAILOVER (A
            // translate.googleapis → B clients5 → C MyMemory → D the user's
            // own Gemini BYOK key, when set in Settings → Playback & Subtitles).
            FreeSubTranslator.Result r = FreeSubTranslator.translate(getFilesDir(), source, activeLang,
                    AppPrefs.geminiApiKey(prefs), ms -> {
                try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
            });
            if (myGen != fetchGen) return true;   // a re-cast owns the screen now
            if (r.cues != null && !r.cues.isEmpty() && SubLangDetect.looksSinhala(SubLangDetect.sampleOf(r.cues))) {
                applyCues(r.cues, (how == null || how.isEmpty() ? "" : how + " → ") + "free translator"
                    + (r.cacheHits > 0 ? " (cached)" : ""));
                if (key != null) saveCues(key, r.cues);
                return true;
            }
            // the translator did not land → show the source text HONESTLY labeled
            applyCues(source, "free translation incomplete — showing the source track");
            return true;
        } catch (Exception e) {
            Diag.w("subs", "free translator: " + e);
            return false;
        }
    }

    /** Free-translate the cast's own English subs (the 429/5xx leg's fallback). */
    private boolean freeTranslateCastSubs(String key, int myGen) {
        try {
            for (String subUrl : castSubs) {
                if (subUrl == null || !(subUrl.startsWith("http://") || subUrl.startsWith("https://"))) continue;
                byte[] raw = httpGet(subUrl, null);
                List<Cue> enCues = SrtLoader.load(raw, "cast.srt");
                if (enCues.size() >= 8 && !SubLangDetect.looksSinhala(SubLangDetect.sampleOf(enCues))) {
                    return freeTranslate(enCues, key, myGen, "cast-subs");
                }
                if (enCues.size() >= 8) {
                    applyCues(enCues, "cast-subs (free fallback)");
                    return true;
                }
            }
        } catch (Exception e) {
            Diag.w("subs", "free cast fallback: " + e);
        }
        return false;
    }

    /** Free-translate whatever cue list is CURRENTLY loaded (the subs panel's
     *  "Free translate now" + the worker needs-key/429 fallback). */
    private boolean freeTranslateCurrentCues(String key, int myGen, String how) {
        List<Cue> current = cues;
        if (current == null || current.isEmpty()) return false;
        // the English source is the en side when present
        List<Cue> source = new ArrayList<>(current.size());
        for (Cue c : current) source.add(new Cue(c.i, c.t0, c.t1, c.ts, c.en, c.enf, c.en));
        return freeTranslate(source, key, myGen, how);
    }

    /** The manual "Free translate now" button (the subs panel). */
    private void manualFreeTranslate() {
        final int myGen = fetchGen;
        new Thread(() -> {
            if (freeTranslateCurrentCues(null, myGen, "manual")) return;
            setState("error", Chrome.pick("පරිවර්තනය අසාර්ථක — නැවත උත්සාහ කරන්න · free translation failed — retry"), myGen);
        }, "si-free").start();
    }

    /** Extract the si token from a job body ({si:{token}} in both paths). */
    private static String tokenOf(Map<String, Object> job) {
        Map<String, Object> si = (Map<String, Object>) MiniJson.objGet(job, "si");
        return si == null ? null : String.valueOf(si.get("token"));
    }

    /** Poll the deterministic /sub/<token>.srt URL until it answers a real .srt.
     *  Returns true with the text in `polledSrt`, false when the token went cold
     *  (isolate miss → caller re-ensures the job) or the job errored.
     *  v3.2.0: the 404 "job not on this isolate" retry is SILENT (a Diag line,
     *  never a pill) — the field screenshot's raw "404 job not on this isolate"
     *  banners across the video died here. */
    private String polledSrt;
    private boolean pollToDone(String token, int myGen) throws Exception {
        for (int poll = 0; poll < 240; poll++) {
            if (myGen != fetchGen) return false;
            try {
                String body = api.srt(token);
                if (body.trim().startsWith("{")) {
                    Map<String, Object> p = null;
                    try { p = Cue.statusOf(body); } catch (Exception ignored) { }
                    if (p != null && "translating".equals(p.get("status"))) {
                        setState("fetching", BridgeApi.progressText(p), myGen);
                        SystemClock.sleep(4000);
                        continue;
                    }
                    if (p != null && "error".equals(p.get("status"))) {
                        setState("error", "worker job error: " + BridgeApi.brief(String.valueOf(p.get("error")), 120), myGen);
                        return false;
                    }
                }
                polledSrt = body;
                return true;
            } catch (BridgeApi.HttpException he) {
                if (he.status == 404) {
                    // the isolate forgot the job — SILENT re-ensure (the caller
                    // retries the /subtitles ensure; no JSON banner on the video)
                    Diag.i("subs", "404 isolate miss at poll " + poll + " — silently re-ensuring the job");
                    return false;
                }
                if (he.status == 429) {
                    Diag.w("subs", "worker 429 (quota) at poll " + poll + " — free translator takes over");
                    return false;   // v3.2.0: the caller's catch routes to FreeSubTranslator
                }
                if (he.status == 410 || he.status >= 500) {
                    Diag.e("subs", "worker HTTP " + he.status + ": " + BridgeApi.brief(he.body, 300));
                    setState("error", BridgeApi.explain(he.status) + " · " + BridgeApi.brief(he.body, 90), myGen);
                    return false;
                }
                SystemClock.sleep(4000);
            }
        }
        return false;
    }

    /** Manual fetch with a title override (the subs panel's Go button + the
     *  v3.2.0 in-player title-search dialog). */
    private void manualFetch(String t, int s, int e) {
        title = t;
        season = s;
        episode = e;
        imdb = null;
        titleIsJunk = false;
        fetchGen++;                 // the in-flight fetch (if any) goes stale
        fetching = false;
        cues = new ArrayList<>();
        fetchSinhala();
    }

    private void applyCues(List<Cue> loaded, String how) {
        // ══ v3.4.1 — THE CUE-MATCH GUARD (defect #4.2) ═══════════════════════════
        // The 4 Hz ticker walks the list and BREAKS at the first cue whose t0 is past
        // the playhead, which is only correct on a list sorted by t0. A translated or
        // merged track can arrive unsorted, and then cues silently never matched —
        // "loaded but not rendering". Sorting here makes the ticker's contract true.
        List<Cue> sorted = loaded;
        boolean ordered = true;
        for (int i = 1; i < loaded.size(); i++) {
            if (loaded.get(i - 1).t0 > loaded.get(i).t0) { ordered = false; break; }
        }
        if (!ordered) {
            sorted = new ArrayList<>(loaded);
            try {
                java.util.Collections.sort(sorted, (a, b) -> Long.compare(a.t0, b.t0));
            } catch (Throwable t) {
                Diag.w("subs", "sort: " + t);
            }
            Diag.i("subs", "cue list was UNSORTED — repaired (" + sorted.size() + " cues)");
            Troubleshooter.record("SUBS", "cue list was unsorted — repaired before rendering");
        }
        cues = sorted;
        // a fresh track always resets the "first cue rendered" proof + the offset guard
        firstCueRendered = false;
        paintSubtitleBadge();
        cueRangeWarned = false;
        boolean hasEn = false;
        for (Cue c : sorted) if (c.en != null && !c.en.isEmpty()) { hasEn = true; break; }
        setState("ready", "සිංහල උපසිරැසි සූදානම් · " + sorted.size() + " cues · " + how
            + (hasEn ? "" : " · human Sinhala"));
        Diag.i("subs", "applied " + sorted.size() + " cues (" + how + ")");
        Troubleshooter.record("SUBS", "cues loaded: " + sorted.size() + " · source=" + how + " · render=on");
        // …and prove the view can actually paint them
        main.post(this::repairSubtitleView);
        armTicker();   // v3.4.6.m — cues arrived → the 1 Hz HUD-hidden cadence starts
    }

    /**
     * v3.4.1 — SUBTITLE VISIBILITY GUARD (defect #4.2).
     *
     * <p>Once cues exist the ONLY acceptable state for the subtitle view is "paintable":
     * visible-capable, alpha 1, and above the video surface. v3.4.0 could leave it with
     * alpha 0 or buried behind the surface (both from the Cinema-Polish pass), so a
     * perfectly loaded track rendered nothing at all. This repairs the three properties
     * and logs the repair, so the Troubleshooter shows it instead of the user guessing.
     */
    private void repairSubtitleView() {
        if (subView == null) return;
        boolean fixed = false;
        try {
            if (subView.getAlpha() < 1f) { subView.setAlpha(1f); fixed = true; }
            if (subLayer != null) {
                if (subLayer.getAlpha() < 1f) { subLayer.setAlpha(1f); fixed = true; }
                if (subLayer.getVisibility() != View.VISIBLE) { subLayer.setVisibility(View.VISIBLE); fixed = true; }
                {
                    // v3.4.1 — indexOfChild/getChildCount live on ViewGroup, not View
                    if (subLayer.getParent() instanceof android.view.ViewGroup) {
                        android.view.ViewGroup host = (android.view.ViewGroup) subLayer.getParent();
                        if (host.indexOfChild(subLayer) < host.getChildCount() - 1) {
                            subLayer.bringToFront(); fixed = true;   // above the video surface
                        }
                    }
                }
            }
            if (subView.getTextSize() < dp(8)) { applyStudioStyle(); fixed = true; }
        } catch (Throwable t) {
            Diag.w("subs", "subtitle guard: " + t);
        }
        if (fixed) {
            Diag.i("subs", "subtitle view repaired (alpha/visibility/z-order)");
            Troubleshooter.record("SUBS", "subtitle view repaired: alpha/visibility/z-order");
        }
    }

    /** Nothing in Sinhala: offer the stream's own text track (the "CC English" habit).
     *  v3.2.0 — the fallback is HONESTLY LABELED as the stream's own CC, never as
     *  Sinhala, and auto-translate stays one tap away in the subs panel. */
    private void fallbackEnglishTrack() {
        if (enFallbackOn || finished || player == null) return;
        main.post(() -> {
            try {
                player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).build());
                enFallbackOn = true;
                // ══ v3.4.1 — LAYER 4 TURNS ON HERE (defect #4.3) ══════════════════
                // Layers 1-3 found no external SRT, but the stream itself may carry an
                // English CC track (WebVTT / CEA-608 / SubRip inside HLS-DASH). The text
                // track is now enabled and onCues() feeds every line through
                // FreeSubTranslator, so Sinhala appears WITHOUT any provider, key or
                // download. This is the layer that makes "never fail" literally true.
                liveTranslateOn = true;
                setState(state, stateDetail
                    + Chrome.pick(" · stream CC → සිංහල live (Layer 4) · tap for the subtitles sheet"));
                Diag.i("subs", "Layer 4 ON — embedded stream captions will be translated live");
                Troubleshooter.record("SUBS", "Layer 4 enabled: the stream's own text track is on, "
                    + "each line translated to Sinhala on the fly (in-memory cache, 400 lines)");
            } catch (Throwable t) {
                Diag.w("subs", "fallback track: " + t);
            }
        });
    }

    private void renderFallbackEnglish(CueGroup g) {
        StringBuilder sb = new StringBuilder();
        for (androidx.media3.common.text.Cue c : g.cues) {
            if (c.text == null) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(c.text);
        }
        String clean = Cue.stripMarkup(sb.toString());
        if (!liveTranslateOn) {
            main.post(() -> {
                if (subView != null) {
                    // the stream's own CC track: system font, base direction from the language
                    applyLangStyle();
                    subView.setText(clean);
                    subView.setVisibility(clean.isEmpty() ? View.GONE : View.VISIBLE);
                }
            });
            return;
        }
        // ── v3.4.1 — LAYER 4: Sinhala if we already have it, English until we do ──
        liveLine = clean;
        String known;
        synchronized (liveCache) { known = liveCache.get(clean); }
        final String show = known != null ? known : clean;
        main.post(() -> {
            if (subView == null) return;
            applyLangStyle();
            subView.setText(show);
            subView.setVisibility(show.isEmpty() ? View.GONE : View.VISIBLE);
            if (!firstCueRendered && !show.isEmpty()) {
                firstCueRendered = true;
                paintSubtitleBadge();
                Diag.i("subs", "first cue rendered \u2713 (layer 4, stream CC)");
                Troubleshooter.record("SUBS", "[SUBS] first cue rendered \u2713 · source=layer4 stream CC");
            }
        });
        if (known == null && !clean.isEmpty()) queueLiveTranslation(clean);
    }

    /**
     * v3.4.1 — translate ONE caption line to Sinhala, off the UI thread.
     *
     * <p>FreeSubTranslator is the on-device, keyless, disk-cached engine, so a repeated
     * line costs nothing; the in-memory {@link #liveCache} then makes a rewind instant.
     * Only the line that is still on screen is replaced — a late answer for an earlier
     * line is cached but never painted over the current one.
     */
    private void queueLiveTranslation(final String line) {
        if (line == null || line.isEmpty() || !livePending.add(line)) return;
        new Thread(() -> {
            try {
                List<Cue> one = new ArrayList<>(1);
                one.add(new Cue(1, 0, 2000, "00:00:00,000 --> 00:00:02,000", line, null, null));
                FreeSubTranslator.Result r = FreeSubTranslator.translate(getFilesDir(), one, activeLang,
                    ms -> { try { Thread.sleep(ms); } catch (InterruptedException ignored) { } });
                String si = null;
                if (r != null && r.cues != null && !r.cues.isEmpty()) {
                    Cue c = r.cues.get(0);
                    si = c.si != null && !c.si.isEmpty() ? c.si : c.en;
                }
                if (si != null && !si.isEmpty()) {
                    synchronized (liveCache) { liveCache.put(line, si); }
                    if (line.equals(liveLine)) {
                        final String out = si;
                        main.post(() -> {
                            if (subView != null) {
                                subView.setText(out);
                                subView.setVisibility(View.VISIBLE);
                            }
                        });
                    }
                }
            } catch (Throwable t) {
                Diag.w("subs", "layer 4 translate: " + t);
            } finally {
                livePending.remove(line);
            }
        }, "layer4-sub").start();
    }

    /** A local .srt/.zip the user picked (SAF) — human Sinhala from Baiscope/Zoom/etc.
     *  v3.2.0 — the script check routes non-Sinhala local files to the free
     *  translator automatically (Auto-Translate Non-Sinhala toggle, default ON). */
    void onLocalCues(List<Cue> loaded, String name) {
        cues = loaded;
        enFallbackOn = false;
        armTicker();   // v3.4.6.m — a local track is a cues-arrive event too
        if ("si".equals(activeLang) && prefs.getBoolean("autoTranslateNonSi", true)
            && !loaded.isEmpty() && !SubLangDetect.looksSinhala(SubLangDetect.sampleOf(loaded))) {
            Diag.i("subs", "local " + name + " is not Sinhala — free-translating");
            manualFreeTranslateWith(loaded, name);
            return;
        }
        setState("local", name + " · " + loaded.size() + " cues");
        Diag.i("subs", "local " + name + ": " + loaded.size() + " cues");
    }

    /** Free-translate a SPECIFIC cue list (the local-file path). */
    private void manualFreeTranslateWith(List<Cue> source, String name) {
        final int myGen = fetchGen;
        setState("fetching", Chrome.pick("නොමිලේ පරිවර්තනය වෙමින්… · free keyless translation…"));
        new Thread(() -> {
            if (freeTranslate(source, null, myGen, "local:" + name)) return;
            applyCues(source, "local " + name + " (source track)");
        }, "si-free-local").start();
    }

    /**
     * v2.2 two-stage: ONE delayed re-check (worker docs: polish lands in
     * ~15–30 s). If the SAME token now serves cinema-polished quality, the
     * SubtitleStore hot-swaps silently mid-playback — playback never pauses,
     * the status pill flashes "✨ Cinema Polish Ready". Runs at most twice.
     */
    private void schedulePolishRecheck(final String key, final int myGen) {
        if (!AppPrefs.cinemaPolish(prefs)) return;   // v3.1.0: Cinema Polish toggle OFF
        main.postDelayed(() -> {
            if (myGen != fetchGen || finished) return;
            new Thread(() -> {
                try {
                    String token = polishWatchToken;
                    if (token == null || polishHotSwapped) return;
                    java.util.Map<String, String> withQ = api.srtWithQuality(token);
                    if (!"cinema-polished".equals(withQ.get("X-Sub-Quality"))) {
                        // still pending → one more polite look, then stop asking
                        if (!polishHotSwapped) main.postDelayed(() -> {
                            if (myGen == fetchGen && !finished && !polishHotSwapped) {
                                new Thread(() -> {
                                    try {
                                        String t2 = polishWatchToken;
                                        if (t2 == null) return;
                                        java.util.Map<String, String> w2 = api.srtWithQuality(t2);
                                        if ("cinema-polished".equals(w2.get("X-Sub-Quality"))) hotSwapCues(w2.get("text"), key);
                                    } catch (Exception ignored) { }
                                }).start();
                            }
                        }, 20000);
                        return;
                    }
                    hotSwapCues(withQ.get("text"), key);
                } catch (Exception ignored) { }
            }).start();
        }, 20000);
    }

    /** The silent upgrade: same timestamps contract, fresh wording. */
    private void hotSwapCues(String text, String key) {
        try {
            List<Cue> got = SrtLoader.load(text.getBytes(java.nio.charset.StandardCharsets.UTF_8), "si.srt");
            if (got.isEmpty()) return;
            polishHotSwapped = true;
            polishWatchToken = null;
            main.post(() -> {
                cues = got;                       // SubtitleStore swap without touching playback
                setState(state, Chrome.pick("Cinema Polish Ready · සිනමා ප්‍රඥප්තිය සූදානම්"));
                Diag.i("subs", "cinema polish hot-swapped (" + got.size() + " cues)");
            });
            saveCues(key, got);
        } catch (Exception e) {
            Diag.w("subs", "polish swap skipped: " + e);
        }
    }

    private void applyTestCues() {
        cues = testSinhalaCues();
        setState("ready", "test cues");
        armTicker();   // v3.4.6.m — the demo track is a cues-arrive event too
    }

    /** The Sinhala demo track (the Test Player's original 3 lines). */
    private static List<Cue> testSinhalaCues() {
        List<Cue> demo = new ArrayList<>();
        demo.add(new Cue(0, 500, 4000, "00:00:00,500 --> 00:00:04,000", "", "", "ආයුබෝවන්! සිංහල Player ක්‍රියාත්මකයි"));
        demo.add(new Cue(1, 4600, 9000, "00:00:04,600 --> 00:00:09,000", "", "", "මෙය AnantPlay Cast මඟින් එවන වීඩියෝවකි — උපසිරැසි සිංහලෙන්."));
        demo.add(new Cue(2, 9500, 15000, "00:00:09,500 --> 00:00:15,000", "", "", "ඔබේ චිත්‍රපටිය AnantPlay තුළ විවෘත කර Cast ඔබන්න — මෙය ස්වයංක්‍රීයව විවෘත වේ."));
        return demo;
    }

    /**
     * The English source of the demo track — what the test-mode language lane
     * feeds FreeSubTranslator so the Test Player honors the language chips
     * (Part_0.04 04:29–05:17: the demo cues ignored the switch).
     */
    private static List<Cue> testEnglishCues() {
        List<Cue> demo = new ArrayList<>();
        demo.add(new Cue(0, 500, 4000, "00:00:00,500 --> 00:00:04,000", "Hello! The Sinhala Player is running", null, null));
        demo.add(new Cue(1, 4600, 9000, "00:00:04,600 --> 00:00:09,000", "This is a video sent via AnantPlay Cast — subtitles follow your language.", null, null));
        demo.add(new Cue(2, 9500, 15000, "00:00:09,500 --> 00:00:15,000", "Open your movie in AnantPlay and press Cast — this player opens automatically.", null, null));
        return demo;
    }

    /**
     * v3.4.6.m — THE TEST-MODE LANGUAGE LANE: si restores the original demo
     * instantly; any other language pipes the English demo through
     * FreeSubTranslator (on-device, keyless, cached) and applies the result.
     */
    private void applyTestCuesForLang(final String code) {
        if ("si".equals(code)) {
            applyTestCues();
            setState("ready", "test cues · " + Langs.nativeOf(code));
            return;
        }
        final int myGen = fetchGen;
        new Thread(() -> {
            try {
                FreeSubTranslator.Result r = FreeSubTranslator.translate(
                    getFilesDir(), testEnglishCues(), code, ms -> {
                        try { Thread.sleep(Math.min(ms, 400)); }
                        catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
                    });
                if (myGen != fetchGen) return;
                final List<Cue> out = r.cues.isEmpty() ? testEnglishCues() : r.cues;
                main.post(() -> {
                    if (myGen != fetchGen || finished) return;
                    cues = out;
                    setState("ready", "test cues · " + Langs.nativeOf(code));
                    armTicker();
                });
            } catch (Throwable t) {
                Diag.w("subs", "test cue translate: " + t);
            }
        }, "si-test-lang").start();
    }

    // ═════════════════════════════════════════════════════════════════════════
    // v3.4.6.k — THE ZERO-AD YOUTUBE CAPTION LANE (LAW #3): timedtext json3 →
    // cues → FreeSubTranslator → live Sinhala subtitles + the SponsorBlock
    // auto-skip segments. Zero YouTube player, zero ad server.
    // ═════════════════════════════════════════════════════════════════════════

    /** "[{start:1.5,end:9.2,category:sponsor},…]" (seconds) → [s0,e0,s1,e1,…] ms. */
    static double[] parseYtSegments(String json) {
        if (json == null || json.isEmpty()) return null;
        try {
            java.util.List<Object> arr = MiniJson.arr(MiniJson.parse(json));
            java.util.List<Double> out = new ArrayList<>();
            for (Object o : arr) {
                if (!(o instanceof Map)) continue;
                Map<String, Object> m = (Map<String, Object>) o;
                Number s = MiniJson.num(m, "start"), e = MiniJson.num(m, "end");
                if (s == null || e == null || e.doubleValue() <= s.doubleValue()) continue;
                out.add(s.doubleValue() * 1000d);
                out.add(e.doubleValue() * 1000d);
            }
            if (out.isEmpty()) return null;
            double[] a = new double[out.size()];
            for (int i = 0; i < a.length; i++) a[i] = out.get(i);
            return a;
        } catch (Throwable t) {
            Diag.w("yt", "segments parse: " + t);
            return null;
        }
    }

    /** Kick the caption lane off-thread (called right after startPlayback). */
    private void startYouTubeCaptions() {
        final String capUrl = ytCaptionUrl;
        if (capUrl == null || capUrl.isEmpty() || ytCuesApplied) return;
        final int myGen = fetchGen;
        new Thread(() -> {
            try {
                // 1 — the timedtext json3 body (6 s budget)
                String u = capUrl + (capUrl.contains("?") ? "&" : "?") + "fmt=json3";
                byte[] raw = httpGet(u, null);
                List<Cue> enCues = parseJson3(raw);
                if (enCues.isEmpty()) {
                    Diag.w("yt", "caption track empty — Sinhala lane skipped");
                    return;
                }
                if (myGen != fetchGen) return;
                // 2 — pipe the English cues straight through FreeSubTranslator
                // for the live Sinhala subtitles (cache-first, batched, ZWJ-safe).
                main.post(() -> setState("fetching", Chrome.pick(
                    "YouTube උපසිරැසි සිංහලට පරිවර්තනය වෙමින්… · translating the YouTube captions…"), myGen));
                FreeSubTranslator.Result r = FreeSubTranslator.translate(
                        getFilesDir(), enCues, "si", ms -> {
                            try { Thread.sleep(Math.min(ms, 400)); }
                            catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
                        });
                if (myGen != fetchGen) return;
                List<Cue> out = r.cues.isEmpty() ? enCues : r.cues;
                main.post(() -> {
                    if (myGen != fetchGen || finished) return;
                    ytCuesApplied = true;
                    applyCues(out, r.cues.isEmpty() ? "yt-captions (English)"
                        : "yt-captions (Sinhala, FreeSubTranslator)");
                    saveCues("movie:t:" + (title == null ? "" : title.toLowerCase(Locale.ROOT)) + ":0:0:si", out);
                });
                Diag.i("yt", "caption lane applied: " + out.size() + " cues ("
                    + (r.cues.isEmpty() ? "en fallback" : "si translated") + ")");
            } catch (Throwable t) {
                Diag.w("yt", "caption lane: " + t);
            }
        }, "si-yt-caps").start();
    }

    /** The YouTube timedtext json3 body → cue list (en text, exact timings). */
    static List<Cue> parseJson3(byte[] raw) {
        List<Cue> out = new ArrayList<>();
        try {
            Object o = MiniJson.parse(new String(raw, java.nio.charset.StandardCharsets.UTF_8));
            for (Object ev : MiniJson.arr(MiniJson.objGet(o, "events"))) {
                if (!(ev instanceof Map)) continue;
                Map<String, Object> m = (Map<String, Object>) ev;
                Number t0 = MiniJson.num(m, "tStartMs");
                Number d = MiniJson.num(m, "dDurationMs");
                if (t0 == null) continue;
                long start = t0.longValue();
                long dur = d == null ? 2000 : d.longValue();
                StringBuilder text = new StringBuilder();
                for (Object seg : MiniJson.arr(MiniJson.objGet(m, "segs"))) {
                    if (seg instanceof Map) {
                        String s = MiniJson.str((Map<String, Object>) seg, "utf8");
                        if (s != null) text.append(s);
                    }
                }
                String line = text.toString().replace("\n", " ").trim();
                if (line.isEmpty()) continue;
                Cue c = new Cue(out.size(), start, start + dur, null, line, null, null);
                out.add(c);
            }
        } catch (Throwable t) {
            Diag.w("yt", "json3 parse: " + t);
        }
        return out;
    }

    // ───────────────────────────────────────────────────────────────────────────
    // the native renderer — our cues against the player's own position
    // ───────────────────────────────────────────────────────────────────────────

    private final Runnable ticker = new Runnable() {
        int tick;   // legacy 4 Hz counter (Auto-Resume cadence guard below)
        @Override public void run() {
            if (finished) return;
            boolean playing = false;
            try { playing = player != null && player.isPlaying(); } catch (Throwable ignored) { }
            // ══ v3.4.6.k — THE SPONSORBLOCK AUTO-SKIP (LAW #3) ══════════════════
            // The zero-ad YouTube lane carries sponsor.ajay.app segments; while
            // the playhead sits inside one, the player jumps cleanly to its end
            // (one flash pill, never a seek storm — one skip per segment entry).
            if (playing && player != null && ytSegments != null && ytSegments.length > 0) {
                try {
                    long pos = player.getCurrentPosition();
                    for (int i = 0; i < ytSegments.length; i += 2) {
                        if (pos >= ytSegments[i] && pos < ytSegments[i + 1] - 400) {
                            long to = (long) ytSegments[i + 1];
                            player.seekTo(to);
                            flash("sponsor skipped · " + Chrome.pick("වෙළඳ ප්‍රචාරණය මඟ හැරියා"));
                            Diag.i("yt", "sponsor segment " + (i / 2 + 1) + " skipped ("
                                + (ytSegments[i] / 1000) + "s → " + (to / 1000) + "s)");
                            break;
                        }
                    }
                } catch (Throwable ignored) { }
            }
            // v3.5.0.a Phase 3 — THE A-B LOOP DUTY: the playhead passes B →
            // jump cleanly back to A (one seek, no storm).
            if (playing) abLoopTick();
            if (player != null && !enFallbackOn) {
                long pos = player.getCurrentPosition() - subDelayMs;
                Cue hit = null;
                List<Cue> cs = cues;
                for (Cue c : cs) {
                    if (pos >= c.t0 && pos < c.t1) { hit = c; break; }
                    if (c.t0 > pos) break;
                }
                if (hit != null) {
                    String text = hit.si == null || hit.si.isEmpty() ? hit.en : hit.si;
                    // v3.4.1 — the first painted cue is a PROOF, not an assumption
                    if (!firstCueRendered && text != null && !text.trim().isEmpty()) {
                        firstCueRendered = true;
                        paintSubtitleBadge();
                        if (subView != null && (subView.getAlpha() < 1f
                                || (subLayer != null && subLayer.getVisibility() != View.VISIBLE))) {
                            main.post(PlayActivity.this::repairSubtitleView);
                        }
                        Diag.i("subs", "first cue rendered \u2713 at " + pos + " ms ("
                            + (hit.si != null && !hit.si.isEmpty() ? "si" : "en") + ")");
                        Troubleshooter.record("SUBS", "[SUBS] first cue rendered \u2713 · cue t0="
                            + hit.t0 + " · playhead=" + pos + " ms · offset=" + subDelayMs + " ms");
                    }
                    // v3.2.0 — the text was ALREADY stripped at parse time
                    // (Cue.stripMarkup); the renderer only types the view.
                    // v3.2.0 — ONE-place typeface: applyLangStyle() (called on
                    // lang switch + studio change) already set family+bold; the
                    // per-cue render does NOT re-touch the typeface (the v3.1.x
                    // per-cue reset was the bold/garble bug).
                    // v3.5.0 — THE TEXT DEDUP (A5): the per-tick setText only
                    // fires when the cue text CHANGED — no 4 Hz layout churn.
                    if (lastSubText == null || !lastSubText.equals(text == null ? "" : text)) {
                        lastSubText = text == null ? "" : text;
                        subView.setText(lastSubText);
                    }
                    subView.setVisibility(View.VISIBLE);
                } else {
                    subView.setVisibility(View.GONE);
                    // v3.4.1 — "loaded but nothing shows" has exactly one more cause we
                    // can name: the playhead sits outside every cue's window (a wrong
                    // track, or a track for a different cut). Say it ONCE, with numbers,
                    // instead of leaving the user staring at a silent screen.
                    if (!cueRangeWarned && !cs.isEmpty()) {
                        Cue first = cs.get(0), last = cs.get(cs.size() - 1);
                        if (pos > last.t1 + 5000 || pos < first.t0 - 60000) {
                            cueRangeWarned = true;
                            Troubleshooter.record("SUBS", "cues loaded but the playhead is OUTSIDE the "
                                + "cue range · playhead=" + pos + " ms · cues " + first.t0
                                + "–" + last.t1 + " ms · adjust the subtitle offset in the sheet");
                        }
                    }
                }
                if (hudVisible) {
                    paintClock();
                    if (!dragging) seek.setPosition(Math.max(0, player.getCurrentPosition()));
                }
                // v3.4.6.j — the Auto-Resume cadence is now WALL-CLOCK guarded
                // (~1 s), independent of the pump rate below.
                long now = SystemClock.elapsedRealtime();
                // v3.5.0 — THE 8 s THROTTLE (P4: flash churn kill; the
                // onPause/onDestroy saveHistory() flushes stay the source of truth).
                if (now - lastResumeSave >= 8000) {
                    lastResumeSave = now;
                    saveResumePoint();
                }
            }
            // v3.4.6.m — the LIVE sleep countdown pill rides whatever cadence runs.
            paintSleepPill();
            updateSnapshot();
            // ══ v3.4.6.m — THE UI TICK THROTTLE (the cadence law, rebuilt) ══
            //   · HUD visible + playing         → 4 Hz (the live seekbar/times pump);
            //   · HUD hidden + subtitles active → 1 Hz (the lightweight cue check;
            //     the SponsorBlock skip duty counts as active work too);
            //   · HUD hidden + nothing active   → 0 Hz (PARKED — zero CPU wakeups;
            //     the HUD-show and cues-arrive events re-arm through armTicker());
            //   · paused                        → 0 Hz (the v3.4.6.j park law;
            //     onIsPlayingChanged re-arms the instant play resumes).
            long interval = tickIntervalMs();
            if (interval > 0) main.postDelayed(this, interval);
        }
    };

    /**
     * v3.4.6.m — THE ADAPTIVE TICK CADENCE (one law, computed live):
     * 4 Hz while the HUD is visible · 1 Hz when it is hidden and subtitles (or
     * the SponsorBlock skip duty) are active · 0 Hz otherwise (parked). Every
     * state-change site calls {@link #armTicker()} which re-posts — or parks —
     * the pump from THIS computation, never a stale self-repost.
     */
    private long tickIntervalMs() {
        if (finished) return 0;
        boolean playing = false;
        try { playing = player != null && player.isPlaying(); } catch (Throwable ignored) { }
        if (!playing) return 0;                          // paused: parked
        if (hudVisible) return 250;                      // 4 Hz only while the HUD shows
        List<Cue> cs = cues;
        boolean subsActive = (cs != null && !cs.isEmpty()) || enFallbackOn;
        boolean skipDuty = ytSegments != null && ytSegments.length > 0;
        // v3.5.0.a Phase 3 — an armed A-B loop is always active duty (1 Hz).
        boolean abDuty = abLoopB > 0;
        return (subsActive || skipDuty || abDuty) ? 1000 : 0;      // 1 Hz · else parked
    }

    /**
     * v3.4.6.m — THE ONE RE-ARM LANE: computes the current cadence and posts
     * (or parks) the ticker accordingly. Thread-safe (the cadence reads the
     * player, so the decision runs on the main looper); every state-change
     * site — HUD show/hide, lock, play/pause, cues arriving, sheets, PiP —
     * calls this, so the pump can never stay parked or keep a stale rate.
     */
    private void armTicker() {
        main.post(() -> {
            if (finished) return;
            main.removeCallbacks(ticker);
            long ms = tickIntervalMs();
            if (ms > 0) main.postDelayed(ticker, ms);
        });
    }

    /** The monotonic Auto-Resume guard (v3.4.6.j). */
    private long lastResumeSave;

    /** v3.4.6.j — one cue pass while PARKED (a paused seek still re-renders the
     *  active subtitle line without waking the pump). */
    private void paintCueOnce() {
        if (player == null || enFallbackOn) return;
        try {
            long pos = player.getCurrentPosition() - subDelayMs;
            Cue hit = null;
            for (Cue c : cues) {
                if (pos >= c.t0 && pos < c.t1) { hit = c; break; }
                if (c.t0 > pos) break;
            }
            if (hit != null) {
                String text = hit.si == null || hit.si.isEmpty() ? hit.en : hit.si;
                if (lastSubText == null || !lastSubText.equals(text == null ? "" : text)) {
                    lastSubText = text == null ? "" : text;
                    subView.setText(lastSubText);
                }
                subView.setVisibility(View.VISIBLE);
            } else {
                subView.setVisibility(View.GONE);
            }
            updateSnapshot();
        } catch (Throwable ignored) { }
    }

    /** v3.4.6.m — startTicker is the public re-arm: the adaptive cadence
     *  (armTicker) decides whether the pump runs at 4 Hz, 1 Hz or parks. */
    private void startTicker() {
        armTicker();
        // v3.5.0 — the 1 Hz thermal poll (Blueprint §10): rides this EXISTING
        // ticker, so the guard costs zero extra wakeups. The level only ever
        // degrades COSMETICS (the glass tier); video resolution is untouched
        // unless the user opted into K_THERMAL_AUTO_PROTECT.
        main.post(this::pollThermalGuard);
    }

    /** v3.5.0 — one honest thermal poll on the existing HUD cadence. */
    private void pollThermalGuard() {
        if (finished) return;
        try {
            ThermalGuard.Level lvl = ThermalGuard.level(this);
            if (lvl != lastThermalLevel) {
                lastThermalLevel = lvl;
                Diag.i("thermal", "level=" + lvl + " (cosmetic degrade only; resolution untouched)");
                if (lvl != ThermalGuard.Level.NORMAL) {
                    CinemaHud.announceSubtitles(chrome, main,
                        "Thermal " + lvl + " — optimising GPU/glass (video quality kept)");
                }
            }
        } catch (Throwable t) {
            // a thermal read must NEVER touch playback
        }
        main.postDelayed(this::pollThermalGuard, 1000L);
    }

    /** The last thermal level this session painted (dedupe). */
    private ThermalGuard.Level lastThermalLevel = ThermalGuard.Level.NORMAL;

    private void setState(String s, String detail) {
        setState(s, detail, -1);
    }

    /** v2.3.0: gen-guarded setState — a STALE fetch thread (the user switched
     *  language / re-cast mid-poll) can no longer flip the status pill after the
     *  fact. gen < 0 = unconditional (lifecycle/UI-originated states). */
    private void setState(String s, String detail, int gen) {
        if (gen >= 0 && gen != fetchGen) return;   // a stale thread stays quiet
        state = s;
        stateDetail = detail == null ? "" : detail;
        main.post(this::showStatus);
        if ("error".equals(s) || "not-found".equals(s) || "needs-key".equals(s)) {
            main.post(this::showSubActions);   // failures expose their 1-tap fixes
        }
    }

    /** v3.4.6.l — the "first cue rendered" compact badge (the old green dock
     *  dot is retired; the chrome badge under the title carries the same proof). */
    private void paintSubtitleBadge() {
        if (chrome == null) return;
        List<Cue> c = cues;
        String label = (c == null ? 0 : c.size()) + " cues · " + Langs.nativeOf(activeLang);
        CinemaHud.announceSubtitles(chrome, main, label);
    }

    /** Failures surface their 1-tap fixes: the status pill lingers 6 s. */
    private void showSubActions() {
        // v3.4.6.m — REAL LOCK: failure fixes stay hidden behind the lock.
        if (locked) return;
        if (statusPill != null) {
            statusPill.setVisibility(View.VISIBLE);
            statusPill.setAlpha(1f);
            main.removeCallbacks(pillHide);
            main.postDelayed(pillHide, 6000);   // failures stay a little longer
        }
    }

    /** The status pill state → bilingual line + color (the never-silent HUD).
     *  v3.2.0: the junk-title search state ("🔍 … තට්ටු කර සොයන්න") tints as a
     *  gentle action color and tapping it opens the title-search dialog. */
    private void showStatus() {
        // v3.4.6.l — the compact auto-fading chrome badge (CinemaHud) replaces
        // the v3.3 second banner line: ONE subtle badge under the title, 2.5 s.
        if (chrome != null && stateDetail != null && !stateDetail.isEmpty()) {
            CinemaHud.announceSubtitles(chrome, main, stateDetail);
        }
        // v3.4.6.m — REAL LOCK: while locked only the unlock pill may show; a
        // background fetch state change must not re-open the status pill.
        if (locked) return;
        if (statusPill != null) {
            boolean good = "ready".equals(state) || "local".equals(state);
            statusPill.setText(stateDetail);
            statusPill.setTextColor(good ? 0xFF8CFF8C : "fetching".equals(state) ? 0xFFFDE68A : 0xFFFFB3B3);
            statusPill.setVisibility(View.VISIBLE);
            statusPill.setAlpha(1f);
            // v3.4.2 — the pill auto-fades after 2.5 s (screenshot 2: it was stuck over
            // an actor's forehead forever because nothing ever faded it).
            main.removeCallbacks(pillHide);
            if (good) main.postDelayed(pillHide, 2500);
        }
    }

    private final Runnable pillHide = new Runnable() {
        @Override public void run() {
            if (statusPill != null && ("ready".equals(state) || "local".equals(state))) {
                statusPill.animate().alpha(0f).setDuration(220)
                    .withEndAction(() -> statusPill.setVisibility(View.GONE)).start();
            }
        }
    };

    // ───────────────────────────────────────────────────────────────────────────
    // the UI — built in code (the project's zero-XML-layout idiom)
    // ───────────────────────────────────────────────────────────────────────────

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    /**
     * v3.3.0 — THE CINEMA UI (rebuilt from scratch; the v3.2.0 hand-rolled HUD is
     * gone). Five strict layers, bottom to top:
     *
     *   1. videoHost — black, MATCH_PARENT; the SurfaceView inside it is sized by
     *      {@link VideoViewport} on every onVideoSizeChanged/onLayoutChange, so a
     *      16:9 movie is a 1080×608 letterbox in portrait and NEVER a 2.4× vertical
     *      stretch (v3.2.0 screenshot 2/3's exact defect).
     *   2. subLayer — the subtitle text, padded ABOVE the bottom control zone.
     *   3. pillBox — the never-silent subtitle status/actions, BELOW the top bar
     *      (fixed reserve = statusInset + 50dp, so it can never collide with ← Back).
     *   4. hud — the 3-zone control overlay (top WRAP · centre weight=1 · bottom WRAP):
     *      three stacked zones in a LinearLayout(VERTICAL), which makes an overlap
     *      between the top bar and the bottom chips PHYSICALLY IMPOSSIBLE.
     *   5. errorCard / sheets — centred, never under the bars.
     */
    private void buildUi() {
        if (AppPrefs.keepScreenOn(prefs))
            getWindow().setFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON, WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // v3.4.2 — the orientation mode (auto sensor / lock landscape / lock portrait).
        // "Auto" is FULL_SENSOR, so the picture genuinely follows the phone.
        applyOrientation();
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams wl = getWindow().getAttributes();
            wl.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(wl);
        }
        aspectMode = VideoViewport.modeFrom(AppPrefs.aspectMode(prefs));

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        rootView = root;                      // v3.3.1 — the overlay parent

        // ── LAYER 1 — the video host (centred, aspect-correct) ────────────────
        videoHost = new FrameLayout(this);
        videoHost.setBackgroundColor(Color.BLACK);
        root.addView(videoHost, new FrameLayout.LayoutParams(-1, -1));
        surface = new SurfaceView(this);
        surface.getHolder().setFormat(PixelFormat.OPAQUE);
        videoHost.addView(surface, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        videoHost.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> applyVideoSize());

        // ── LAYER 2 — the subtitles (a padded layer, so the chips can never eat them)
        subLayer = new FrameLayout(this);
        subLayer.setClipChildren(false);
        root.addView(subLayer, new FrameLayout.LayoutParams(-1, -1));
        subView = new TextView(this);
        UiFonts.markSubtitle(subView);
        applyLangStyle();
        // v3.4.2 — CENTER_HORIZONTAL only: the line is centred horizontally and anchored
        // by subLayoutParams() at Gravity.BOTTOM. The v3.4.1 Gravity.CENTER here is part
        // of why screenshot 2's subtitle rendered across the actors' faces.
        subView.setGravity(Gravity.CENTER_HORIZONTAL);
        subView.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY);
        subView.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        subView.setLineSpacing(dp(2), 1.2f);   // v3.2.0 contract; applyStudioStyle() refines it
        applyStudioStyle();
        subLayer.addView(subView, subLayoutParams());

        // ── LAYER 3 — the never-silent pill column (BELOW the top bar) ────────
        pillBox = new LinearLayout(this);
        pillBox.setOrientation(LinearLayout.VERTICAL);
        pillBox.setGravity(Gravity.CENTER_HORIZONTAL);
        // v3.3.1 — FrameLayout.LayoutParams: pillBox is a child of the root
        // FrameLayout, so LinearLayout.LayoutParams here threw
        // ClassCastException inside FrameLayout.onMeasure on the first layout.
        pillLp = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        pillLp.topMargin = dp(50);
        root.addView(pillBox, pillLp);

        statusPill = new TextView(this);
        statusPill.setTextColor(0xFFFDE68A);
        statusPill.setTextSize(12.5f);
        // v3.5.0 — THE SINGLE-LINE PILL (the 16:08/19:05 garbled-banner kill):
        // ONE compact ellipsized line — two stacked banners never collide again.
        statusPill.setMaxLines(1);
        statusPill.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        statusPill.setPadding(dp(14), dp(8), dp(14), dp(8));
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(0xE60E1424);
        pillBg.setCornerRadius(dp(14));
        pillBg.setStroke(dp(1), 0x33FFFFFF);
        statusPill.setBackground(pillBg);
        statusPill.setVisibility(View.GONE);
        statusPill.setOnClickListener(v -> { if (titleIsJunk || "not-found".equals(state)) openTitleSearch(); });
        LinearLayout.LayoutParams pillTextLp = new LinearLayout.LayoutParams(-2, -2);
        pillTextLp.topMargin = dp(6);
        pillBox.addView(statusPill, pillTextLp);
        // v3.4.6.m — the LIVE sleep-timer countdown pill (the ticker repaints it
        // while a timer is armed; the sleep runnable pauses the player at 0).
        sleepPill = new TextView(this);
        sleepPill.setTextColor(0xFFC6D0E2);
        sleepPill.setTextSize(11.5f);
        sleepPill.setGravity(Gravity.CENTER);
        GradientDrawable sleepBg = new GradientDrawable();
        sleepBg.setColor(0xE60E1424);
        sleepBg.setCornerRadius(dp(14));
        sleepBg.setStroke(dp(1), 0x33FFFFFF);
        sleepPill.setBackground(sleepBg);
        sleepPill.setPadding(dp(14), dp(7), dp(14), dp(7));
        sleepPill.setVisibility(View.GONE);
        LinearLayout.LayoutParams sleepLp = new LinearLayout.LayoutParams(-2, -2);
        sleepLp.topMargin = dp(6);
        pillBox.addView(sleepPill, sleepLp);

        // the pill's 1-tap fixes (they STACK under the pill — v3.2.0 floated them at a
        // fixed 64dp top margin, which is exactly how "< Back" ended up on top of them)
        // ── v3.4.2 — THE OVERLAPPING-FLOATING-ROWS DELETION (screenshot 3) ──────
        //
        // v3.4.1 built three absolutely-positioned pill rows here (Retry / Provider /
        // Local .srt / ±0.25s, the language chips with the squished vertical box, and
        // Spoken/Formal + AI Studio). They sat in the same overlay band as the centre
        // −10 / Pause / +10 transport and collided with it on every phone. They are
        // GONE from the video surface: every one of those controls now lives inside the
        // Subtitles sheet (showSubtitleToolsSheet()), which is opened from the Subtitles
        // chip. ONE status indicator remains — the pill above — never two.

        // v3.1.2 CRASH FIX, KEPT FOREVER (the audit trail the lab asserts): the notice
        // background used to be View.setBackgroundResource(0x88000000), which treats a
        // bare int as a RESOURCE id → Resources$NotFoundException thrown from buildUi()
        // inside PlayActivity.onCreate, surfacing as the Android 16
        // TransactionExecutor.executeNonLifecycleItem "keeps stopping" crash on Test
        // Player, Play Video URL and EVERY cast arrival. setBackgroundColor(int) is the
        // ARGB API — same translucent black, zero resource lookup, zero crash.
        // ── the transient gesture/toast pill (centre, above the chips) ────────
        notice = new TextView(this);
        notice.setTextColor(Color.WHITE);
        notice.setTextSize(14);
        notice.setBackgroundColor(0x88000000);
        notice.setPadding(dp(14), dp(8), dp(14), dp(8));
        notice.setGravity(Gravity.CENTER);
        notice.setVisibility(View.GONE);
        FrameLayout.LayoutParams noticeLp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        noticeLp.bottomMargin = dp(150);
        root.addView(notice, noticeLp);

        // ── the buffering spinner (centre) ────────────────────────────────────
        // v3.4.6.m — RETIRED as a root-mounted ProgressBar (it rendered BEHIND
        // the translucent hero disc — the audit's "spinner behind the Play/Pause
        // circle" defect). The spinner surface is now the ring CinemaHud draws
        // INSIDE the hero disc; `spinner` aliases chrome.bufferRing so the
        // STATE_BUFFERING listener lane drives the same contract.

        // ── LAYER 4 — THE NEXT-LEVEL CINEMA HUD (v3.4.6.l, the modular engine) ──
        // Gradient scrims + icon-only ripple targets + the tabular clock, built
        // by CinemaHud; the HUD is an overlay on the SAME root, so the
        // SurfaceView stays attached beneath it (never detached, never paused).
        chrome = CinemaHud.build(this, prefs, hudOps());
        hud = chrome.root;
        hudTitle = chrome.title;
        timeNow = chrome.timeNow;
        timeTotal = chrome.timeTotal;
        seek = chrome.seek;
        playPause = chrome.playPause;
        // v3.4.6.m — the center buffering ring IS the spinner surface now.
        spinner = chrome.bufferRing;
        hudTopBar = chrome.topBar;
        hudBottomBar = chrome.bottomBar;
        root.addView(hud, new FrameLayout.LayoutParams(-1, -1));
        // v3.5.0.a Phase 3 — THE STATUS BADGE WIRING: FX→the effects sheet,
        // GHOST→toggle, A→B→clear the loop, locked-speed→reset 1.0x. All taps
        // are main-thread (the badges are chrome views).
        try {
            if (chrome.fxBadge != null)
                chrome.fxBadge.setOnClickListener(v -> openVideoEffectsSheet());
            if (chrome.ghostBadge != null)
                chrome.ghostBadge.setOnClickListener(v -> toggleGhostMode());
            if (chrome.abBadge != null)
                chrome.abBadge.setOnClickListener(v -> {
                    if (abLoopB > 0) clearAbLoop(); else armAbLoop();
                });
            if (chrome.speedBadge != null)
                chrome.speedBadge.setOnClickListener(v -> {
                    speedLocked = false;
                    if (lockedBadge != null) lockedBadge.setVisibility(View.GONE);
                    applySpeed(1f);
                    flash("1.0x");
                });
        } catch (Throwable t) {
            Diag.w("hud", "badge wire: " + t);
        }
        // v3.5.0.a Phase 3 — the live overlay opacity + immersive shell state.
        applyOverlayOpacityLive();
        refreshStatusBadges();
        // v3.5.0.a Phase 3 — the seekbar long-press arms the A-B Loop.
        seek.setLongPress(this::armAbLoop);
        seek.setListener(new ScrubBar.Listener() {
            @Override public void onScrubStart() { dragging = true; }
            @Override public void onScrub(long positionMs) {
                if (timeNow != null) timeNow.setText(ReceiverServer.clock(positionMs));
            }
            @Override public void onScrubEnd(long positionMs) {
                dragging = false;
                if (player != null) { player.seekTo(positionMs); updateSnapshot(); }
                boolean playing = false;
                try { playing = player != null && player.isPlaying(); } catch (Throwable ignored) { }
                if (!playing) paintCueOnce();
            }
        });
        timeNow.setOnClickListener(v -> {
            // v3.4.6.l — tap the clock: elapsed <-> remaining ("-10:16")
            chrome.remainingTime = !chrome.remainingTime;
            paintClock();
        });

        // ── the gesture feedback pills (scrub / pinch-aspect) ─────────────────
        scrubPill = CinemaGestures.scrubPill(this);
        FrameLayout.LayoutParams scrubLp = new FrameLayout.LayoutParams(-2, -2,
            Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        scrubLp.topMargin = dp(84);
        root.addView(scrubPill, scrubLp);

        // ══ v3.5.0.a — THE MORPHE HOLD-AND-DRAG LAYER'S VIEWS ═════════════════
        // The Speed Ruler capsule (top, 10 stops) + the Lock Zone (bottom, the
        // pull-to-lock ring) + the persistent locked-speed badge. All three are
        // zero-cost at rest (GONE) and blur-free (flat dark glass, Guardrail #5).
        speedRuler = new CinemaGestures.SpeedRuler(this);
        int rulerW = (int) (getResources().getDisplayMetrics().widthPixels * 0.72f);
        rulerW = Math.max(dp(260), Math.min(dp(340), rulerW));
        FrameLayout.LayoutParams rulerLp = new FrameLayout.LayoutParams(
            rulerW, dp(74), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        rulerLp.topMargin = dp(46);
        root.addView(speedRuler, rulerLp);

        lockZone = new CinemaGestures.LockZone(this);
        FrameLayout.LayoutParams zoneLp = new FrameLayout.LayoutParams(dp(220), dp(150),
            Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        zoneLp.bottomMargin = dp(88);
        root.addView(lockZone, zoneLp);

        lockedBadge = new TextView(this);
        lockedBadge.setTextColor(Color.WHITE);
        lockedBadge.setTextSize(12.5f);
        lockedBadge.setTypeface(Typeface.DEFAULT_BOLD);
        lockedBadge.setGravity(Gravity.CENTER);
        lockedBadge.setPadding(dp(14), dp(7), dp(14), dp(7));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setColor(0xE6233348);
        badgeBg.setCornerRadius(dp(16));
        badgeBg.setStroke(dp(1), 0xFF7DD3FC);
        lockedBadge.setBackground(badgeBg);
        lockedBadge.setVisibility(View.GONE);
        lockedBadge.setClickable(true);
        lockedBadge.setOnClickListener(v -> {
            // tapping the badge resets to 1.0x and clears the lock
            speedLocked = false;
            lockedBadge.setVisibility(View.GONE);
            applySpeed(1f);
            flash("1.0x");
        });
        FrameLayout.LayoutParams badgeLp = new FrameLayout.LayoutParams(-2, -2,
            Gravity.TOP | Gravity.START);
        badgeLp.leftMargin = dp(16);
        badgeLp.topMargin = dp(0);
        root.addView(lockedBadge, badgeLp);
        aspectPill = CinemaGestures.aspectPill(this);
        root.addView(aspectPill, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        // the bright/volume capsules flank the transport inside the chrome's
        // centre zone — mounted on the ROOT so they never re-measure the HUD.
        LinearLayout capsuleRow = new LinearLayout(this);
        capsuleRow.setOrientation(LinearLayout.HORIZONTAL);
        capsuleRow.setGravity(Gravity.CENTER_VERTICAL);
        brightCapsule = new CapsuleBar(this, R.drawable.ic_brightness, 0xFF0A0A14, 26, 104);
        brightCapsule.setVisibility(View.GONE);
        capsuleRow.addView(brightCapsule, new LinearLayout.LayoutParams(-2, -2));
        capsuleRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        capsuleRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        volCapsule = new CapsuleBar(this, R.drawable.ic_volume, 0xFF0A0A14, 26, 104);
        volCapsule.setVisibility(View.GONE);
        capsuleRow.addView(volCapsule, new LinearLayout.LayoutParams(-2, -2));
        root.addView(capsuleRow, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL | Gravity.CENTER_HORIZONTAL));

        // ── LAYER 5 — the non-intrusive error card (never under the top bar) ──
        errorCard = buildErrorCard();
        root.addView(errorCard, new FrameLayout.LayoutParams(dp(300), -2, Gravity.CENTER));
        errorCard.setVisibility(View.GONE);

        // ── the LOCK pill: the ONLY thing touchable while locked ──────────────
        unlockPill = new LinearLayout(this);
        unlockPill.setOrientation(LinearLayout.HORIZONTAL);
        unlockPill.setGravity(Gravity.CENTER_VERTICAL);
        unlockPill.setPadding(dp(12), dp(8), dp(12), dp(8));
        GradientDrawable ub = new GradientDrawable();
        ub.setColor(0xE60E1424);
        ub.setCornerRadius(dp(18));
        ub.setStroke(dp(1), 0x55FFFFFF);
        unlockPill.setBackground(ub);
        ImageView unlockIcon = new ImageView(this);
        unlockIcon.setImageDrawable(UiIcons.tinted(this, R.drawable.ic_lock, 0xFFE2E8F0, 14));
        unlockPill.addView(unlockIcon, new LinearLayout.LayoutParams(-2, -2));
        TextView unlockText = new TextView(this);
        unlockText.setText(Chrome.pick("Tap to unlock · අගුළු හරින්න"));
        unlockText.setTextColor(0xFFE2E8F0);
        unlockText.setTextSize(11.5f);
        unlockPill.addView(unlockText, new LinearLayout.LayoutParams(-2, -2));
        unlockPill.setOnClickListener(v -> setLocked(false));
        unlockPill.setVisibility(View.GONE);
        FrameLayout.LayoutParams unlockLp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        unlockLp.bottomMargin = dp(24);
        unlockLp.rightMargin = dp(16);
        root.addView(unlockPill, unlockLp);

        // ── the insets: measured ONCE, applied to the four bars that matter ───
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets top = insets.getInsets(
                android.view.WindowInsets.Type.statusBars() | android.view.WindowInsets.Type.displayCutout());
            android.graphics.Insets bottom = insets.getInsets(
                android.view.WindowInsets.Type.navigationBars() | android.view.WindowInsets.Type.displayCutout());
            statusInset = top.top;
            navInset = bottom.bottom;
            // v3.4.6.l — the chrome bars: display-cutout safe insets, ZERO clipping
            // (the top bar sits strictly below statusBars|displayCutout + 8dp).
            if (hudTopBar != null)
                hudTopBar.setPadding(dp(16), statusInset + dp(8), dp(8), dp(8));
            if (hudBottomBar != null)
                hudBottomBar.setPadding(dp(20), dp(4), dp(20), navInset + dp(10));
            if (pillLp != null) { pillLp.topMargin = statusInset + dp(50); pillBox.setLayoutParams(pillLp); }
            if (subLayer != null) subLayer.setPadding(0, statusInset + dp(40), 0, navInset + dp(96));
            if (unlockPill != null) {
                FrameLayout.LayoutParams ul = (FrameLayout.LayoutParams) unlockPill.getLayoutParams();
                ul.bottomMargin = navInset + dp(24);
                unlockPill.setLayoutParams(ul);
            }
            applyVideoSize();
            return insets;
        });

        wireGestures(root);
        setContentView(root);
        UiFonts.applyTree(root, prefs);
        applyMidnightDimmer();          // v3.4.2 — the dark-room veil, if enabled
        applyImmersive(false);          // bars visible while the HUD is up
        if (AppPrefs.lockOnStart(prefs)) setLocked(true);
    }

    /**
     * v3.3.0 — THE 3-ZONE CINEMA HUD.
     *
     * A LinearLayout(VERTICAL) with THREE stacked zones — top WRAP_CONTENT, centre
     * height 0 + weight 1, bottom WRAP_CONTENT. Because the zones are siblings in a
     * vertical LinearLayout, the top bar and the bottom chips can never be laid out
     * on top of each other, on ANY screen size or aspect ratio. Every zone is padded
     * by the REAL window insets (statusBars|displayCutout on top, navigationBars at
     * the bottom) in buildUi's inset listener.
     */


    /** Legacy helper retained for the scrollable in-sheet tool rows. */
    private TextView chip(String text, View.OnClickListener click) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(0xFFE2E8F0);
        t.setTextSize(11.5f);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFF1E2A4A);
        g.setCornerRadius(dp(14));
        t.setBackground(g);
        t.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = lp.rightMargin = dp(4);
        t.setLayoutParams(lp);
        t.setOnClickListener(click);
        return t;
    }

    /** v3.3.1 — the ONE card radius the player paints (the user's Customize choice:
     *  Sharp 6dp / Rounded 16dp / Apple Pill 28dp). v3.3.0 hard-coded dp(16) here,
     *  so the Card-corner-radius setting had no effect inside the player. */
    private int radiusCard() { return dp(ThemeEngine.radii(AppPrefs.cardRadius(prefs))[1]); }
    private int radiusSheet() { return dp(ThemeEngine.radii(AppPrefs.cardRadius(prefs))[1]); }



    // ── v3.2.0 — THE IN-PLAYER SETTINGS SHEET (the ⚙ button) ──────────────────

    /** The translucent bottom sheet: playback speed · aspect ratio · LIVE
     *  subtitle style · sync · free-translate · the language quick switch —
     *  everything customizable WITHOUT leaving the movie. */


    private UiSheet.Handle settingsSheet;
    private UiSheet.Handle trackSheet;
    private UiSheet.Handle subtitleSheet;
    private UiSheet.Handle speedSheet;
    // v3.4.6.m — the legacy-dialog replacement sheets (orientation · all
    // languages · title search · audio-to-SRT · the SL finder): every one of
    // them is a dark-glass UiSheet now — ZERO legacy system dialogs remain.
    private UiSheet.Handle orientationSheet;
    private UiSheet.Handle langSheet;
    private UiSheet.Handle titleSearchSheet;

    // ══ v3.4.6.l — THE CINEMA OPS SURFACES (CinemaHud + CinemaSheets) ═════════
    // The chrome's one-click surface: every target routes to the SAME methods
    // the v3.3 dock did (nothing about the player surface changed — only the
    // look, the physics and the modularity).
    private CinemaHud.Ops hudOps() {
        return new CinemaHud.Ops() {
            @Override public void onBack() { finish(); }
            @Override public void onLock() { setLocked(true); }
            @Override public void onAudioTracks() { openTrackSheet(); }
            @Override public void onSubtitles() { openSubtitlesSheet(); }
            @Override public void onPlayerSettings() { openSettingsSheet(); }
            @Override public void onPlayPause() { toggle(); }
            @Override public void onSeekRelative(long ms) { skip(ms); }
            @Override public void onRotate() { showOrientationSheet(); }
            @Override public void onCycleAspect() { cycleAspect(); }
            @Override public void onCycleSpeed() { openSpeedSheet(); }
            @Override public void onPip() { enterPictureInPicture(); }
            @Override public void onExternalPlayer() { openExternalPlayer(); }
            @Override public void onSearchSubs() { openTitleSearch(); }
        };
    }

    /** v3.4.6.l — the Subtitles sheet (wrapping chip flow, sync stepper, live
     *  style sliders): the video and the live subtitle stay visible above it. */
    void openSubtitlesSheet() {
        if (subtitleSheet != null) { subtitleSheet.dismiss(); subtitleSheet = null; return; }
        subtitleSheet = CinemaSheets.subtitles(this, prefs, sheetOps());
        applyStudioStyle();
    }

    /** v3.4.6.l — the Audio / Video tracks sheet. */
    void openTrackSheet() {
        if (trackSheet != null) { trackSheet.dismiss(); trackSheet = null; return; }
        trackSheet = CinemaSheets.tracks(this, prefs, sheetOps());
    }

    /** v3.4.6.l — the Speed sheet (0.25x–3.0x slider + instant preset chips). */
    void openSpeedSheet() {
        if (speedSheet != null) { speedSheet.dismiss(); speedSheet = null; return; }
        speedSheet = CinemaSheets.speed(this, prefs, sheetOps());
    }

    /** v3.4.6.l — the FULL Player Customization sheet, synced 1:1 with the
     *  Flutter Playback & Subtitles settings page (same keys, same values). */
    void openSettingsSheet() {
        if (settingsSheet != null) { settingsSheet.dismiss(); settingsSheet = null; return; }
        settingsSheet = CinemaSheets.customization(this, prefs, sheetOps());
    }

    /** The CinemaSheets surface: every knob lands through the canonical
     *  AppPrefs-backed writers (putString/putInt/putLong), so the Flutter
     *  shell's next getAll() agrees byte-for-byte with this sheet. */
    private CinemaSheets.Ops sheetOps() {
        return new CinemaSheets.Ops() {
            @Override public void switchLang(String code) { PlayActivity.this.switchLang(code); }
            @Override public void nudge(long ms) { PlayActivity.this.nudge(ms); }
            @Override public void openLkFinder() { dismissSheets(); openLkFinder(); }
            @Override public void pickLocalSubs() { dismissSheets(); pickLocal(); }
            @Override public void freeTranslate() { dismissSheets(); manualFreeTranslate(); }
            @Override public void retrySubs() {
                dismissSheets();
                fetchGen++; fetching = false; fetchSinhala();
            }
            @Override public void selectTrack(TrackGroup g, int index) {
                try {
                    if (player != null) player.setTrackSelectionParameters(
                        player.getTrackSelectionParameters().buildUpon()
                            .setOverrideForType(new TrackSelectionOverride(g, index)).build());
                    flash("track selected");
                } catch (Throwable t) { Diag.w("tracks", "select: " + t); }
            }
            @Override public Player player() { return player; }
            @Override public void setSpeed(float speed) {
                try {
                    if (player != null) player.setPlaybackSpeed(speed);
                    prefs.edit().putInt(AppPrefs.K_PLAY_SPEED, Math.round(speed * 100)).apply();
                    if (chrome != null && chrome.speedLabel != null)
                        chrome.speedLabel.setText(String.format(Locale.US, "%.2gx", speed));
                    flash(String.format(Locale.US, "%.2gx", speed));
                } catch (Throwable t) { Diag.w("sheet", "speed: " + t); }
            }
            @Override public void applyAspect(String mode) {
                prefs.edit().putString(AppPrefs.K_ASPECT_MODE, mode).apply();
                aspectMode = VideoViewport.modeFrom(mode);
                applyVideoSize();
                flash(VideoViewport.modeLabel(aspectMode));
            }
            @Override public void applyOrientation(String mode) {
                prefs.edit().putString(AppPrefs.K_ORIENTATION, mode).apply();
                PlayActivity.this.applyOrientation();
                flash("Auto".equals(mode) ? "Orientation auto"
                    : ("landscape".equals(mode) ? "Landscape" : "Portrait"));
            }
            @Override public void armSleep(long ms) {
                prefs.edit().putLong(AppPrefs.K_SLEEP_TIMER_MS, ms).apply();
                armSleepTimer(ms);
            }
            @Override public void setVolumeBoost(int pct) {
                prefs.edit().putInt(AppPrefs.K_VOLUME_BOOST, pct).apply();
                applyVolumeBoost();
            }
            @Override public void setDoubleTapSec(int sec) {
                prefs.edit().putInt(AppPrefs.K_DOUBLE_TAP_SEC, sec).apply();
                flash(sec + " s double-tap");
            }
            @Override public void setLongPressSpeedPerMille(int perMille) {
                prefs.edit().putInt(AppPrefs.K_LONG_PRESS_SPEED, perMille).apply();
                flash(String.format(Locale.US, "%.2gx hold", perMille / 1000f));
            }
            @Override public void setAutoHideMs(long ms) {
                prefs.edit().putLong(AppPrefs.K_HUD_HIDE_MS, ms).apply();
                scheduleHudHide();
                flash((ms / 1000) + " s auto-hide");
            }
            @Override public void putBool(String key, boolean v) {
                prefs.edit().putBoolean(key, v).apply();
                // v3.4.6.m — the sheet write lane re-applies Low Data Mode live
                // when its key flips (the prefs listener covers the Flutter side).
                if (AppPrefs.K_LOW_DATA_MODE.equals(key)) applyLowDataModeLive();
            }
            @Override public boolean getBool(String key, boolean def) {
                return prefs.getBoolean(key, def);
            }
            @Override public void openMoreTools() { dismissSheets(); showLangSheet(); }   // v3.4.6.m — the searchable dark-glass sheet
            @Override public void sheetOpened() { applyStudioStyle(); }
            // ══ v3.5.0.a Phase 3 — THE CINEMA EXPANSION LANES ════════════════
            @Override public void applyVideoEffect(String id) {
                prefs.edit().putString(AppPrefs.K_VIDEO_EFFECT, id).apply();
                applyVideoEffectsPreset();          // LIVE PREVIEW: video keeps playing
                flash(CinemaVideoEffects.labelOf(id));
            }
            @Override public void setDefaultSpeed(int perMille) {
                int pm = AppPrefs.normalizeDefaultSpeed(perMille);
                prefs.edit().putInt(AppPrefs.K_DEFAULT_SPEED, pm).apply();
                flash(String.format(Locale.US, "default %.2gx", pm / 1000f));
            }
            @Override public void applyOverlayOpacity(int pct) {
                prefs.edit().putInt(AppPrefs.K_OVERLAY_OPACITY, AppPrefs.normalizeOverlayOpacity(pct)).apply();
                PlayActivity.this.applyOverlayOpacityLive();
            }
            @Override public void openGestureGuide() {
                dismissSheets();
                maybeShowGestureGuideForced();
            }
            @Override public void armAbLoop() { PlayActivity.this.armAbLoop(); }
            @Override public void replaySlower() { PlayActivity.this.replaySlower(); }
        };
    }

    private void dismissSheets() {
        try { if (subtitleSheet != null) subtitleSheet.dismiss(); } catch (Throwable ignored) { }
        try { if (trackSheet != null) trackSheet.dismiss(); } catch (Throwable ignored) { }
        try { if (speedSheet != null) speedSheet.dismiss(); } catch (Throwable ignored) { }
        try { if (settingsSheet != null) settingsSheet.dismiss(); } catch (Throwable ignored) { }
        try { if (fxSheet != null) fxSheet.dismiss(); } catch (Throwable ignored) { }
        try { if (orientationSheet != null) orientationSheet.dismiss(); } catch (Throwable ignored) { }
        try { if (langSheet != null) langSheet.dismiss(); } catch (Throwable ignored) { }
        try { if (titleSearchSheet != null) titleSearchSheet.dismiss(); } catch (Throwable ignored) { }
        subtitleSheet = trackSheet = speedSheet = settingsSheet = fxSheet = null;
        orientationSheet = langSheet = titleSearchSheet = null;
    }

    /** v3.4.0 - Player settings as a real modal sheet (60% height: the video stays visible). */


    /**
     * v3.3.0 — THE ASPECT-RATIO APPLIER (replaces v3.2.0's resize method, which
     * only ever set MATCH_PARENT and therefore stretched every video).
     *
     * The surface's box is computed by {@link VideoViewport#compute} from the DECODED
     * size (onVideoSizeChanged) and the host's real measured size (onLayoutChange),
     * then centred on black. Fit = letterbox, Fill = proportional crop, 16:9 = a
     * forced 16:9 box, Stretch = the only distorting mode and only on request.
     */
    private void applyVideoSize() {
        if (surface == null || videoHost == null) return;
        int cw = videoHost.getWidth(), ch = videoHost.getHeight();
        if (cw <= 0 || ch <= 0) return;
        int[] size = VideoViewport.compute(videoW, videoH, videoPar, cw, ch, aspectMode);
        // v3.3.1 — never an unchecked cast: if the surface ever gets re-parented
        // or re-typed, we rebuild a correct FrameLayout.LayoutParams instead of
        // throwing ClassCastException on the UI thread.
        FrameLayout.LayoutParams lp = surface.getLayoutParams() instanceof FrameLayout.LayoutParams
            ? (FrameLayout.LayoutParams) surface.getLayoutParams()
            : new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER);
        lp.width = size[0];
        lp.height = size[1];
        lp.gravity = Gravity.CENTER;
        surface.setLayoutParams(lp);
        surface.requestLayout();
    }

    /** Media3 tells us the real decoded geometry — remember it and re-size. */
    private void setVideoSize(int w, int h, float par) {
        videoW = w;
        videoH = h;
        videoPar = par;
        applyVideoSize();
    }

    /**
     * v3.4.6.m — does the incoming track's DISPLAY aspect differ from the one
     * currently painted? (anamorphic-safe: width × pixelWidthHeightRatio).
     * Used by onVideoSizeChanged to decide whether the change is held for the
     * first rendered frame.
     */
    private boolean aspectDiffers(VideoSize vs) {
        try {
            float par = vs.pixelWidthHeightRatio;
            if (Float.isNaN(par) || Float.isInfinite(par) || par <= 0f) par = 1f;
            float cur = (videoW * videoPar) / (float) Math.max(1, videoH);
            float next = (vs.width * par) / (float) Math.max(1, vs.height);
            return Math.abs(cur - next) > 0.01f;
        } catch (Throwable t) {
            return false;
        }
    }

    /** v3.4.6.l — the aspect target: Fit → Fill → 16:9 → Stretch → Fit. */
    private void cycleAspect() {
        aspectMode = VideoViewport.next(aspectMode);
        prefs.edit().putString(AppPrefs.K_ASPECT_MODE, VideoViewport.modeName(aspectMode)).apply();
        if (chrome != null && chrome.aspectButton != null)
            chrome.aspectButton.setContentDescription("Aspect ratio: " + VideoViewport.modeLabel(aspectMode));
        applyVideoSize();
        flash(VideoViewport.modeLabel(aspectMode));
    }

    /** The ⏩ chip: 0.75x → 1.0x → 1.25x → 1.5x → 2.0x → 0.75x. */
    private void cycleSpeed() {
        // v3.4.2 — 0.5× … 2.5× (the brief's range), not the old 0.75–2.0
        float[] steps = {0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 2.5f};
        float cur = 1f;
        try { if (player != null) cur = player.getPlaybackParameters().speed; } catch (Throwable ignored) { }
        int next = 1;
        for (int i = 0; i < steps.length; i++) if (Math.abs(steps[i] - cur) < 0.01f) next = (i + 1) % steps.length;
        float f = steps[next];
        try { if (player != null) player.setPlaybackSpeed(f); } catch (Throwable ignored) { }
        prefs.edit().putInt(AppPrefs.K_PLAY_SPEED, Math.round(f * 100)).apply();
        if (chrome != null && chrome.speedLabel != null)
            chrome.speedLabel.setText(String.format(Locale.US, "%.2gx", f));
        flash(String.format(Locale.US, "%.2gx", f));
    }

    /** 1-tap Portrait ↔ Landscape (setRequestedOrientation, like VLC's rotate button). */
    private void rotateScreen() {
        int cur = getResources().getConfiguration().orientation;
        setRequestedOrientation(cur == Configuration.ORIENTATION_LANDSCAPE
            ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        flash(cur == Configuration.ORIENTATION_LANDSCAPE ? "Portrait" : "Landscape");
        main.postDelayed(this::applyVideoSize, 350);
    }

    /** Lock every touch; the single unlock pill is the only way back. */
    /** v3.4.0 - the sleep timer: 0 = off, -1 = end of video, else a one-shot pause. */
    private void armSleepTimer(long ms) {
        main.removeCallbacks(sleepRunnable);
        // v3.4.6.m — the LIVE countdown: the wall-clock deadline feeds the
        // sleepPill the ticker repaints; the runnable still pauses on expiry.
        sleepUntilMs = ms > 0 ? SystemClock.elapsedRealtime() + ms : 0L;
        if (ms > 0) {
            main.postDelayed(sleepRunnable, ms);
            flash("Sleep timer " + (ms / 60000L) + "m");
            paintSleepPill();
        } else if (ms < 0) {
            flash("Sleep at end of video");
            if (sleepPill != null) sleepPill.setVisibility(View.GONE);
        } else {
            flash("Sleep timer off");
            if (sleepPill != null) sleepPill.setVisibility(View.GONE);
        }
    }

    /** v3.4.6.m — repaint the live countdown pill ("Sleep · 29:59"). */
    private void paintSleepPill() {
        if (sleepPill == null) return;
        if (sleepUntilMs <= 0L || locked) {
            sleepPill.setVisibility(View.GONE);
            return;
        }
        long left = Math.max(0L, sleepUntilMs - SystemClock.elapsedRealtime());
        sleepPill.setText(Chrome.pick("නිදක්කරය · Sleep") + " · " + ReceiverServer.clock(left));
        sleepPill.setVisibility(View.VISIBLE);
    }

    private final Runnable sleepRunnable = new Runnable() {
        @Override public void run() {
            try {
                if (player != null) player.pause();   // the REAL action (kept)
                sleepUntilMs = 0L;                    // v3.4.6.m — the countdown ends with the timer
                if (sleepPill != null) sleepPill.setVisibility(View.GONE);
                flash("Sleep timer - paused");
                armTicker();                          // paused → the pump parks
            } catch (Throwable t) {
                Diag.w("player", "sleep: " + t);
            }
        }
    };

    /**
     * v3.4.6.l — THE CLAMPED LOUDNESS ENHANCER (video_2 04:41–04:55, the
     * horrible audio buzz + black-screen glitch on a real phone).
     *
     * <p>THE ROOT CAUSE: the v3.4.0 lane pushed the boost straight into
     * {@code player.setVolume(1.5f)} — a raw amplitude multiply ABOVE 1.0 that
     * clips the float PCM bus on nearly every Android 16 device (the buzz), and
     * the > 1.0 value also destabilised the audio path on some sinks.
     *
     * <p>THE CONTRACT (LAW: never above 1.0 on the player bus):
     * <ul>
     *   <li>boost ≤ 100% — the enhancer is DISABLED and DETACHED, the player
     *       volume stays exactly 1.0 (digital pass-through, zero DSP);</li>
     *   <li>boost &gt; 100% — the player volume still stays 1.0 and the extra
     *       headroom rides a real {@link android.media.audiofx.LoudnessEnhancer}
     *       on the player's OWN audio session, with the gain clamped to a
     *       safe +6 dB ceiling (200% is exactly +6.02 dB — anything above is
     *       DSP clipping by definition, so it is unreachable by construction);</li>
     *   <li>any failure of the effect (no enhancer on the build, a dead audio
     *       session) degrades to the plain 1.0 bus — never a crash, never a buzz.</li>
     * </ul>
     */
    private void applyVolumeBoost() {
        int pct = AppPrefs.volumeBoost(prefs);
        try {
            if (player != null) player.setVolume(1f);   // the bus NEVER exceeds 1.0
        } catch (Throwable t) {
            Diag.w("player", "volume boost: " + t);
        }
        // v3.4.6.l — the player's audio session id (attached in startPlayback).
        int session = audioSessionId;
        boolean wantFx = pct > 100 && session != 0;
        try {
            if (!wantFx) {
                if (boostFx != null) {
                    try { boostFx.setEnabled(false); } catch (Throwable ignored) { }
                    boostFx.release();
                    boostFx = null;
                    Diag.i("player", "loudness enhancer disabled (boost " + pct + "%)");
                }
                return;
            }
            if (boostFx == null) {
                boostFx = new android.media.audiofx.LoudnessEnhancer(session);
            }
            // the safe clamp: dB = 20*log10(pct/100), hard-capped at +6 dB
            double db = 20d * Math.log10(pct / 100d);
            int gainMb = (int) Math.round(Math.min(6.02, Math.max(0d, db)) * 1000d);
            boostFx.setTargetGain(gainMb);
            boostFx.setEnabled(true);
            Diag.i("player", "loudness enhancer +" + (gainMb / 1000d) + " dB (boost " + pct + "%)");
            // v3.5.0 — THE BRIGHT BOOST READOUT (the dim/garbled 23:56 fix):
            // a bold #FFFFFF single-line pill, visible even over bright video.
            main.post(() -> flashBoost(pct));
        } catch (Throwable t) {
            // degrade to the plain bus: never a buzz, never a crash
            boostFx = null;
            Diag.w("player", "loudness enhancer unavailable — plain 1.0 bus: " + t);
        }
    }

    private int aspectIndex() {
        String v = AppPrefs.aspectMode(prefs);
        if (AppPrefs.ASPECT_FILL.equals(v)) return 1;
        if (AppPrefs.ASPECT_169.equals(v)) return 2;
        if (AppPrefs.ASPECT_STRETCH.equals(v)) return 3;
        return 0;
    }

    private int sleepIndex() {
        long v = AppPrefs.sleepTimerMs(prefs);
        if (v == 900000L) return 1;
        if (v == 1800000L) return 2;
        if (v >= 3600000L) return 3;
        return 0;
    }

    private int registerIndex() {
        String r = prefs.getString(AppPrefs.K_REGISTER, null);
        return "spoken".equals(r) ? 1 : ("formal".equals(r) ? 2 : 0);
    }

    private void setLocked(boolean on) {
        locked = on;
        main.removeCallbacks(hideUnlockPill);
        if (on) {
            // ══ v3.4.6.m — THE REAL LOCK (Part_02 00:00–00:36) ═══════════════
            // The audit: tapping Lock did NOT lock — Play/Pause, seek, sheets
            // and the full HUD all stayed live while "Tap to unlock" was up.
            // Locking now kills EVERY control surface, and dispatchTouchEvent
            // swallows every gesture below; ONLY the unlock pill stays alive.
            hudVisible = false;
            if (hud != null) hud.setVisibility(View.GONE);
            if (chrome != null) chrome.root.setAlpha(1f);
            hideGesturePills();
            if (statusPill != null) statusPill.setVisibility(View.GONE);
            if (sleepPill != null) sleepPill.setVisibility(View.GONE);
            dismissSheets();
            applyImmersive(true);          // true fullscreen behind the lock
            revealUnlockPill();            // the 2.5 s affordance (re-revealed by any touch)
            armTicker();                   // HUD gone → the cadence drops immediately
            flash("Locked");
        } else {
            if (unlockPill != null) unlockPill.setVisibility(View.GONE);
            showControls();                // the HUD + inset law return in one lane
            showStatus();                  // the never-silent pill repaints
            armTicker();                   // HUD back → the 4 Hz pump re-arms
            flash("Unlocked");
        }
    }

    /**
     * v3.4.6.m — show the unlock pill for 2.5 s (the timer RESETS on every
     * swallowed touch while locked; only tapping the pill itself unlocks).
     */
    private void revealUnlockPill() {
        if (unlockPill == null) return;
        unlockPill.setVisibility(View.VISIBLE);
        try { unlockPill.bringToFront(); } catch (Throwable ignored) { }
        main.removeCallbacks(hideUnlockPill);
        main.postDelayed(hideUnlockPill, 2500);
    }

    /**
     * v3.4.6.m — THE TOP-LEVEL LOCK INTERCEPTOR (the ONE place the swallow
     * lives): while locked EVERY touch dies here — Play/Pause taps, double-tap
     * seek, long-press speed, scrub-seek, pinch-zoom, brightness/volume
     * swipes, sheet opens. The ONLY exceptions are events that land inside the
     * unlock pill's bounds: those pass through so the pill's own click lane
     * (setLocked(false)) can run.
     */
    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (locked) {
            if (unlockPill != null && unlockPill.getVisibility() == View.VISIBLE
                    && insideUnlockPill(e)) {
                return super.dispatchTouchEvent(e);   // the pill's own lane
            }
            revealUnlockPill();   // every swallowed touch re-offers the affordance
            return true;          // swallowed — nothing below ever sees it
        }
        return super.dispatchTouchEvent(e);
    }

    /** Hit test for the unlock pill (screen coordinates, dp-toleranced). */
    private boolean insideUnlockPill(MotionEvent e) {
        try {
            int[] loc = new int[2];
            unlockPill.getLocationOnScreen(loc);
            float x = e.getRawX(), y = e.getRawY();
            int tol = dp(10);
            return x >= loc[0] - tol && x <= loc[0] + unlockPill.getWidth() + tol
                && y >= loc[1] - tol && y <= loc[1] + unlockPill.getHeight() + tol;
        } catch (Throwable t) {
            return false;
        }
    }

    /** v3.4.6.m — the one lane that hides every gesture feedback surface. */
    private void hideGesturePills() {
        if (scrubPill != null) scrubPill.setVisibility(View.GONE);
        if (speedRuler != null) speedRuler.hide();
        if (lockZone != null) lockZone.hide();
        if (aspectPill != null) aspectPill.setVisibility(View.GONE);
        if (brightCapsule != null) brightCapsule.setVisibility(View.GONE);
        if (volCapsule != null) volCapsule.setVisibility(View.GONE);
        if (notice != null) notice.setVisibility(View.GONE);
    }

    // ── v3.2.0 — THE 1-TAP MOVIE TITLE SEARCH (the junk-title pill's action) ──

    /** The in-player title search dialog: type the movie/series name (+ optional
     *  S/E) → instant /api/resolve → instant Sinhala subtitles. This is the
     *  REPLACEMENT for the raw "no Cinemeta match for: ArrowTV Player" JSON
     *  banners — junk titles route HERE, never to Cinemeta. */
    /**
     * v3.4.6.m — THE TITLE-SEARCH INPUT SHEET (the old rectangular system dialog is
     * dead): a rounded dark-glass UiSheet with the movie/series field, the
     * optional S01E02 field, IME-safe insets (the panel pads above the
     * keyboard AND the gesture bar) and one prominent accent pill that runs
     * the exact same manualFetch lane the old dialog's positive button did.
     */
    private void openTitleSearch() {
        if (titleSearchSheet != null) { titleSearchSheet.dismiss(); titleSearchSheet = null; return; }
        ThemeEngine.Palette p = pal();
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setPadding(dp(20), dp(6), dp(20), dp(10));
        b.addView(UiSheet.header(this, p, t2("නම සොයන්න · Title search"),
            Chrome.pick("නම + අදාළ S/E · name + optional S01E02")),
            new LinearLayout.LayoutParams(-1, -2));
        final EditText nameIn = sheetInput(t2("චිත්‍රපට / කතා මාලාවේ නම · movie / series name"));
        b.addView(nameIn, new LinearLayout.LayoutParams(-1, -2));
        final EditText seIn = sheetInput(t2("අදාළ නම්: S01E02 (හිස් = චිත්‍රපටයක්) · optional S01E02"));
        seIn.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        b.addView(seIn, new LinearLayout.LayoutParams(-1, -2));
        // the prominent "Get Subtitles" pill (accent, rounded 999, bold).
        Button go = new Button(this);
        go.setAllCaps(false);
        go.setText(t2("සිංහල උපසිරැසි ලබාගන්න · Get Subtitles"));
        go.setTextSize(14f);
        go.setTextColor(0xFF0A0A14);
        go.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable goBg = new GradientDrawable();
        goBg.setColor(p.accent);
        goBg.setCornerRadius(dp(999));
        go.setPadding(dp(16), dp(12), dp(16), dp(12));
        go.setBackground(goBg);
        LinearLayout.LayoutParams goLp = new LinearLayout.LayoutParams(-1, -2);
        goLp.topMargin = dp(14);
        b.addView(go, goLp);
        go.setOnClickListener(v -> {
            String name = nameIn.getText().toString().trim();
            if (name.length() < 2) {
                flash(t2("නමක් ලියන්න · type a name first"));
                return;
            }
            int s = season, e = episode;
            String se = seIn.getText().toString().trim().toLowerCase(Locale.ROOT);
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("s(\\d{1,2})\\s*e(\\d{1,3})").matcher(se);
            if (m.find()) { s = Integer.parseInt(m.group(1)); e = Integer.parseInt(m.group(2)); }
            hudTitle.setText(name);
            flash("Fetching " + name + Chrome.pick(" උපසිරැසි… · subtitles…"));
            if (titleSearchSheet != null) { titleSearchSheet.dismiss(); titleSearchSheet = null; }
            manualFetch(name, s, e);
        });
        UiSheet.Handle h = UiSheet.show(this, p, prefs, b, 44, null);
        titleSearchSheet = h;
        b.setTag(h);
        // v3.4.6.m — IME-SAFE PADDING: the sheet panel pads by navigationBars()
        // AND ime() (this listener folds the UiSheet's own nav padding in, so
        // the fields never sit under the keyboard or the gesture bar).
        if (h != null && h.panel != null) {
            h.panel.setOnApplyWindowInsetsListener((v, insets) -> {
                try {
                    android.graphics.Insets nav = insets.getInsets(
                        android.view.WindowInsets.Type.navigationBars());
                    android.graphics.Insets ime = insets.getInsets(
                        android.view.WindowInsets.Type.ime());
                    v.setPadding(0, 0, 0, Math.max(nav.bottom, ime.bottom) + dp(10));
                } catch (Throwable ignored) { }
                return insets;
            });
        }
    }

    /**
     * v3.4.6.m — the one dark-glass sheet input style (rounded field, light
     * text, hint, single line) used by the title-search sheet.
     */
    private EditText sheetInput(String hint) {
        EditText in = new EditText(this);
        in.setHint(hint);
        in.setTextSize(13.5f);
        in.setTextColor(0xFFE2E8F0);
        in.setHintTextColor(0xFF8C97AB);
        in.setSingleLine(true);
        in.setAllCaps(false);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x2431465F);
        g.setCornerRadius(dp(12));
        g.setStroke(dp(1), 0x2E4E6E8E);
        in.setBackground(g);
        in.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(8);
        in.setLayoutParams(lp);
        return in;
    }

    /** The tiny bilingual helper (PlayActivity has no AppPrefs.pick dependency loop). */
    private String t2(String s) { return Chrome.pick(s); }

    // ── v3.2.0 — THE URL SUBTITLE LOADER (paste a .srt/.zip/.gz link) ──────────

    /** Download a subtitle URL (HTTPS-only, ≤5 MB zip-bomb safe), extract via
     *  SrtLoader (.zip/.gz/.srt all supported), script-check, auto-translate
     *  non-Sinhala, attach to the playing video. */
    private void loadSubsFromUrl(String subUrl) {
        final int myGen = fetchGen;
        setState("fetching", Chrome.pick("URL උපසිරැසි ලබාගනිමින්… · fetching the subtitle URL…"), myGen);
        new Thread(() -> {
            try {
                byte[] raw = httpGet(subUrl, null);
                List<Cue> loaded = SrtLoader.load(raw, subUrl);
                if (myGen != fetchGen) return;
                main.post(() -> onLocalCues(loaded, StreamSniffer.hostOf(subUrl)));
            } catch (Exception e) {
                Diag.e("subs", "url subs: " + e);
                setState("error", "URL උපසිරැසි බාගැනීම අසාර්ථක — " + e.getMessage(), myGen);
            }
        }, "si-urlsubs").start();
    }

    private TextView label(String t) {
        TextView l = new TextView(this);
        l.setText(t);
        l.setTextColor(0xFF9FB0D8);
        l.setTextSize(11.5f);
        l.setPadding(dp(2), dp(8), 0, dp(2));
        return l;
    }

    private LinearLayout step(String l, String r, Runnable minus, Runnable plus) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button a = btn(l);
        a.setOnClickListener(v -> minus.run());
        row.addView(a, new LinearLayout.LayoutParams(0, -2, 1f));
        Button b = btn(r);
        b.setOnClickListener(v -> plus.run());
        row.addView(b, new LinearLayout.LayoutParams(0, -2, 1f));
        return row;
    }

    private Button btn(String t) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(t);
        b.setTextSize(12.5f);
        b.setTextColor(Color.WHITE);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFF1A2440);
        g.setCornerRadius(dp(10));
        b.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(6);
        b.setLayoutParams(lp);
        return b;
    }

    /** A plain text icon-button (the project's zero-asset idiom). */
    /**
     * v3.4.2 — THE GIANT-ICON FIX (screenshots 1 and 3).
     *
     * <p>v3.4.1 drew a 24dp-intrinsic vector into a 36dp plate with <b>zero padding</b>:
     * the glyph touched the plate's edge and read as "icons bursting out of their
     * circles". Every HUD icon is now a {@value #ICON_BOX_DP}dp container with
     * {@code (44 - size)/2}dp of real internal padding, so a 20dp vector sits crisply
     * centred inside an accessible 44dp touch target.
     */
    private static final int ICON_BOX_DP = 48;

    private View icon(int resId, float sizeDp, View.OnClickListener click) {
        return UiGlassIcon.create(this, prefs, resId, Color.WHITE, Math.round(sizeDp),
            ICON_BOX_DP, iconDescription(resId), click);
    }

    private String iconDescription(int resId) {
        if (resId == R.drawable.ic_back) return "Back";
        if (resId == R.drawable.ic_lock) return "Lock player controls";
        if (resId == R.drawable.ic_rotate) return "Change screen orientation";
        if (resId == R.drawable.ic_pip) return "Enter picture-in-picture";
        if (resId == R.drawable.ic_vlc_external) return "Open in external player";
        if (resId == R.drawable.ic_settings) return "Player settings";
        if (resId == R.drawable.ic_replay_10) return "Seek back";
        if (resId == R.drawable.ic_forward_10) return "Seek forward";
        if (resId == R.drawable.ic_play_filled) return "Play";
        if (resId == R.drawable.ic_pause_filled) return "Pause";
        return "Player control";
    }













    /** v3.4.6.l — the hero disc glyph swap lives in CinemaHud (24dp, ONE place).
     *  v3.4.6.m — the Chrome carries the glyph state: while STATE_BUFFERING the
     *  ring owns the disc (glyph hidden), and the glyph repaints on resume. */
    private void setPlayPauseIcon(boolean playing) {
        CinemaHud.paintPlayPause(chrome, playing);
    }

    /** A pill button with a leading vector (replaces pillBtn("\uD83D\uDCAC Subtitles")). */
    private View pillBtn(int resId, String label, View.OnClickListener click) {
        View v = pillBtn(label, click);
        if (v instanceof TextView) UiIcons.setCompound((TextView) v, resId, 0xFFE2E8F0, 13, Gravity.START);
        return v;
    }

    /** A mode chip with a leading vector (aspect / speed). */
    private TextView chip(int resId, String text, View.OnClickListener click) {
        TextView t = chip(text, click);
        UiIcons.setCompound(t, resId, 0xFFE2E8F0, 13, Gravity.START);
        return t;
    }

    /** A full-width sheet button with a leading vector. */
    private Button btn(int resId, String text) {
        Button b = btn(text);
        UiIcons.setCompound(b, resId, Color.WHITE, 15, Gravity.START);
        return b;
    }

    /** v2.1: a compact pill button for the subtitle action row. */
    private View pillBtn(String label, View.OnClickListener click) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextColor(0xFFE2E8F0);
        t.setTextSize(12f);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFF1E2A4A);
        g.setCornerRadius(dp(14));
        t.setBackground(g);
        t.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = lp.rightMargin = dp(4);
        t.setLayoutParams(lp);
        t.setOnClickListener(click);
        return t;
    }

    /**
     * v3.4.2 — the old floating action rows are deleted, so "expose the 1-tap fixes" now
     * means exactly two things: the single status pill stays readable, and the
     * Subtitles chip is one tap away. Nothing is ever laid over the transport.
     */


    /**
     * v2.2 script-safe styling — the ONE place the subtitle view's typeface and
     * base text direction are derived from the active language.
     *
     * v3.2.0 — THE BOLD/GARBLE FIX (the field screenshot's broken Sinhala): the
     * old body had TWO competing setters — applyLangStyle() set the family and
     * applyStudioStyle() re-called setTypeface(getTypeface(), BOLD), which
     * DROPPED the studio bold whenever a language switch or per-cue render ran
     * first. NOW this method is the ONLY typeface setter and it applies BOLD the
     * Android-correct way — Typeface.create(family, style) — merging family +
     * the studio's bold flag in ONE call, on every switch AND every studio
     * change. setTypeface(tf, style) with a null family NEVER happens again. */
    private void applyLangStyle() {
        if (subView == null) return;
        // Subtitle family is independent from the app chrome. The Noto choice uses
        // the bundled regular/semibold Sinhala files; Cinema Bold uses bundled Inter.
        boolean bold = AppPrefs.subBold(prefs);
        Typeface tf;
        String family = AppPrefs.fontFamily(prefs);
        if (AppPrefs.FONT_CINEMA.equals(family)) {
            tf = UiFonts.cinemaTypeface(this, bold);
        } else if (AppPrefs.FONT_SERIF.equals(family)) {
            tf = Typeface.create(Typeface.SERIF, bold ? Typeface.BOLD : Typeface.NORMAL);
        } else if (AppPrefs.FONT_SYSTEM.equals(family)) {
            tf = Typeface.create(Typeface.DEFAULT, bold ? Typeface.BOLD : Typeface.NORMAL);
        } else {
            tf = bold ? siFontSemi : siFont;
        }
        subView.setTypeface(tf);
        subView.setTextDirection(Langs.isRtl(activeLang)
            ? android.view.View.TEXT_DIRECTION_ANY_RTL : android.view.View.TEXT_DIRECTION_LTR);
    }

    // ── v3.1.0: the Subtitle Styling Studio application (Settings → Subtitles) ──
    // Color preset · pill/outline background + opacity · bold · bottom position
    // (4–28% of screen height) — every value pre-clamped by AppPrefs.

    /** (Re)apply every studio dimension to the live subtitle view.
     *  v3.2.0 — NEVER touches the typeface (applyLangStyle owns family+bold);
     *  re-calls applyLangStyle() so a studio BOLD flip lands immediately. */
    private void applyStudioStyle() {
        if (subView == null) return;
        // v3.4.6.j — the compact cinema size: 14 sp portrait / 15 sp landscape
        // base (fontSpFor), clamped into the 10..28 studio range.
        subView.setTextSize(AppPrefs.fontSpFor(prefs,
            getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE));
        // v3.4.6.j — the compact cinema width/lines contract (Dart parity:
        // compactSubWidthRatio 0.82 · maxLines 3): the line never covers more
        // than 82% of the width and never stacks past 3 lines above the dock.
        subView.setMaxWidth(Math.round(getResources().getDisplayMetrics().widthPixels * 0.82f));
        subView.setMaxLines(3);
        subView.setLineSpacing(dp(2), AppPrefs.subLineSpacing(prefs) / 100f);   // 100..150 % studio spacing
        subView.setTextColor(AppPrefs.subColorArgb(prefs));
        subView.setShadowLayer(dp(Math.max(1, AppPrefs.subOutline(prefs))), 0, 0, 0xFF000000);
        applyLangStyle();                                      // the ONE typeface setter
        if (AppPrefs.BG_OUTLINE.equals(AppPrefs.subBg(prefs))) {
            // crisp black edge/outline only — no pill background
            subView.setBackgroundColor(Color.TRANSPARENT);
            subView.setShadowLayer(dp(4), 0, 0, 0xFF000000);
        } else if (AppPrefs.BG_BOX.equals(AppPrefs.subBg(prefs))) {
            subView.setBackgroundColor(ThemeEngine.pillColor(Math.max(90, AppPrefs.subBgOpacity(prefs))));
            subView.setShadowLayer(dp(2), 0, 0, 0x99000000);
        } else {
            subView.setBackgroundColor(ThemeEngine.pillColor(AppPrefs.subBgOpacity(prefs)));
            subView.setShadowLayer(dp(2), 0, 0, 0x99000000);
        }
        subView.setPadding(dp(12), dp(4), dp(12), dp(4));
        subView.setVisibility(subView.getVisibility());
        FrameLayout.LayoutParams sl = subLayoutParams();
        subView.setLayoutParams(sl);
        lastSubBottomMargin = sl.bottomMargin;   // the v3.4.6.j glide base
    }

    /**
     * v3.4.2 — THE SUBTITLE GEOMETRY (screenshot 2).
     *
     * <p>THE FIELD BUG: the Sinhala line rendered DEAD-CENTRE, straight across the
     * actors' faces, because the view's own gravity and the layer padding fought each
     * other. It is now anchored strictly {@code Gravity.BOTTOM | CENTER_HORIZONTAL} with
     * a compact cinema margin: <b>5%</b> of the height in landscape and <b>8%</b> in
     * portrait (the studio's own slider still overrides it), and it is never allowed
     * above 20% so a subtitle can never climb into the picture.
     */
    private FrameLayout.LayoutParams subLayoutParams() {
        FrameLayout.LayoutParams sl = new FrameLayout.LayoutParams(-2, -2,
            Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        int h = Math.max(1, getResources().getDisplayMetrics().heightPixels);
        boolean land = getResources().getConfiguration().orientation
            == Configuration.ORIENTATION_LANDSCAPE;
        int stored = AppPrefs.subBottomPct(prefs);
        // ══ v3.4.6.j — THE SUBTITLE HUD-DOCK ANCHOR (video_2 00:50, the overlap
        // kill): while the bottom HUD is visible (seekbar + the fixed 5-icon
        // dock Subtitles|Tracks|Aspect|1.0×|Search) the line rides at
        // dp(136) portrait / dp(116) landscape — CLEANLY ABOVE it; when the HUD
        // hides it returns to the compact dp(28) cinema anchor. The studio's
        // custom position slider (stored != 10) keeps overriding the base, with
        // the same HUD lift stacked on top so it can never collide either.
        final int hiddenAnchor = dp(28);
        final int liftMargin = land ? dp(116) : dp(136);
        int base = stored == 10
            ? hiddenAnchor
            : Math.round(h * Math.min(20, stored) / 100f) + dp(6);
        sl.bottomMargin = hudVisible ? Math.max(base + dp(108), liftMargin) : base;
        sl.leftMargin = sl.rightMargin = dp(8);
        return sl;
    }

    /** v3.4.6.j — re-anchor the subtitle for the CURRENT HUD state with the
     *  smooth animated glide (the video_2 00:50 fix: the line lifts ABOVE the
     *  dock when the HUD shows and glides back down when it hides — never a
     *  hard jump, never a collision). */
    private void anchorSubToHud() {
        final TextView sv = subView;
        if (sv == null) return;
        // The previously applied anchor (tracked, never re-cast from
        // getLayoutParams — the container-provable contract the layout
        // auditor requires).
        final int before = lastSubBottomMargin;
        final FrameLayout.LayoutParams lp = subLayoutParams();
        sv.setLayoutParams(lp);
        lastSubBottomMargin = lp.bottomMargin;
        final int delta = lp.bottomMargin - before;
        if (delta == 0) return;
        // animate the visual ride from the old anchor to the new one (300 ms,
        // decelerate glide), then land exactly on the new margin
        try {
            sv.setTranslationY(-delta);
            sv.animate().translationY(0f)
                .setDuration(300)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.3f))
                .start();
        } catch (Throwable t) {
            sv.setTranslationY(0f);
        }
    }

    /** The last bottomMargin actually applied to subView (the glide's base). */
    private int lastSubBottomMargin;

    // ═══════════════════════════════════════════════════════════════════════════
    // v3.4.2 — HUD plates, immersive fullscreen, orientation, speed boost,
    //          watch history, midnight dimmer and the AI subtitle helpers
    // ═══════════════════════════════════════════════════════════════════════════

    /** A 44dp top-bar touch target with a 3dp gutter. */
    private LinearLayout.LayoutParams topIconParams() {
        LinearLayout.LayoutParams lp =
            new LinearLayout.LayoutParams(dp(ICON_BOX_DP), dp(ICON_BOX_DP));
        lp.leftMargin = lp.rightMargin = dp(1);
        return lp;
    }

    // ── TRUE IMMERSIVE FULLSCREEN (screenshot 2: the status bar and the gesture bar) ──

    /**
     * Hide BOTH system bars while the HUD is hidden (the only honest "fullscreen" on
     * Android 16), and bring them back the moment the HUD is tapped. A swipe from the
     * edge still reveals them transiently, so nothing is ever unreachable.
     */
    private void applyImmersive(boolean immersive) {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                android.view.WindowInsetsController c = getWindow().getInsetsController();
                if (c == null) return;
                if (immersive) {
                    c.setSystemBarsBehavior(
                        android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                    c.hide(android.view.WindowInsets.Type.statusBars()
                        | android.view.WindowInsets.Type.navigationBars());
                } else {
                    c.show(android.view.WindowInsets.Type.statusBars()
                        | android.view.WindowInsets.Type.navigationBars());
                }
            } else {
                int flags = immersive
                    ? (View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                       | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
                    : 0;
                getWindow().getDecorView().setSystemUiVisibility(flags);
            }
        } catch (Throwable t) {
            Diag.w("player", "immersive: " + t);
        }
    }

    // ── ORIENTATION: auto-rotate (sensor) vs locked ───────────────────────────

    /**
     * The 1-tap orientation sheet: Auto sensor / Lock landscape / Lock portrait.
     * "Auto" uses SCREEN_ORIENTATION_FULL_SENSOR so the phone genuinely turns with the
     * device even when the system rotation lock is on — a video player is the one place
     * that behaviour is wanted.
     */
    /**
     * v3.4.6.m — THE ORIENTATION SHEET (the old rectangular system dialog is dead):
     * CinemaSheets.orientation builds the dark-glass sheet; the selection
     * applies setRequestedOrientation + persists K_ORIENTATION + highlights
     * on the FIRST tap (the sheet stays open with the new row accented — no
     * second confirmation, no dismiss requirement).
     */
    private void showOrientationSheet() {
        if (orientationSheet != null) { orientationSheet.dismiss(); orientationSheet = null; return; }
        orientationSheet = CinemaSheets.orientation(this, prefs, sheetOps());
    }

    /** Apply the stored orientation mode to the window (never throws). */
    private void applyOrientation() {
        try {
            String o = AppPrefs.orientation(prefs);
            if (AppPrefs.ORIENT_LANDSCAPE.equals(o))
                setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            else if (AppPrefs.ORIENT_PORTRAIT.equals(o))
                setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
            else
                setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR);
        } catch (Throwable t) {
            Diag.w("player", "orientation: " + t);
        }
    }

    // ── HOLD SPEED (v3.4.6.l — CinemaGestures owns the hold lane now) ────────

;

    /** Release the boost and restore exactly the speed the user had. */


    /** One speed setter for the picker AND the chip cycle (0.5× … 2.5×). */
    private void setSpeed(float f) {
        try {
            if (player != null) player.setPlaybackSpeed(f);
        } catch (Throwable ignored) { }
        prefs.edit().putInt(AppPrefs.K_PLAY_SPEED, Math.round(f * 100)).apply();
        if (chrome != null && chrome.speedLabel != null)
            chrome.speedLabel.setText(String.format(Locale.US, "%.2gx", f));
        flash(String.format(Locale.US, "%.2g×", f));
    }

    // ── WATCH HISTORY ─────────────────────────────────────────────────────────

    /**
     * Persist the current position. Called on pause/stop/close, on every seek and when
     * the player goes to the background — the Continue-watching row on Home is always
     * accurate to the last second the user actually watched.
     */
    void saveHistory() {
        try {
            if (player == null) return;
            String u = url == null ? "" : url.trim();
            String tt = title == null ? "" : title.trim();
            if (u.isEmpty() && tt.isEmpty()) return;
            long pos = Math.max(0, player.getCurrentPosition());
            long dur = player.getDuration();
            if (dur == C.TIME_UNSET || dur < 0) dur = 0;
            if (pos < 3000) return;                       // 3 s of a title is not a watch
            if (dur > 0 && pos > dur - 5000) pos = dur;   // finished → the row drops away
            WatchHistory.record(prefs, new WatchHistory.Item(
                tt.isEmpty() ? u : tt, u, headersJson, testMode ? "test" : "player", pos, dur,
                System.currentTimeMillis()));
        } catch (Throwable t) {
            Diag.w("player", "history: " + t);
        }
    }

    // ── MIDNIGHT NIGHT DIMMER (in the player) ─────────────────────────────────

    private View dimView;

    /** The same dark-room veil the shell uses, laid over the video (taps still pass). */
    private void applyMidnightDimmer() {
        try {
            if (rootView == null) return;
            if (dimView != null) { rootView.removeView(dimView); dimView = null; }
            boolean on = AppPrefs.midnightDimmer(prefs);
            int pct = AppPrefs.midnightDimPct(prefs);
            if (!on) return;
            View v = new View(this);
            v.setBackgroundColor(Color.argb(Math.round(pct * 2.55f), 0, 0, 0));
            v.setClickable(false);
            v.setFocusable(false);
            rootView.addView(v, new FrameLayout.LayoutParams(-1, -1));
            if (hud != null) hud.bringToFront();
            dimView = v;
        } catch (Throwable t) {
            Diag.w("player", "dimmer: " + t);
        }
    }

    // ── the AI subtitle helpers ───────────────────────────────────────────────

    /** The 1-tap NewZone batch translator (opens in the app's own Chromium tab). */
    private void openNewZoneTranslator() {
        try {
            startActivity(new Intent(this, MainActivity.class)
                .putExtra("openWeb", true)
                .putExtra("webUrl", "https://tools.newzone.top/en/subtitle-translator"));
            flash("NewZone translator");
        } catch (Throwable t) {
            Diag.w("player", "newzone: " + t);
            flash("Could not open the translator");
        }
    }

    /**
     * THE AUDIO → SRT AI FALLBACK, as a 1-tap helper (never a 100 MB on-device model).
     *
     * <p>When no subtitle exists anywhere, the honest options are: (1) the user's own
     * Cloudflare Worker running {@code @cf/openai/whisper}, (2) the user's AI Studio / Gemini
     * workflow with the prompt pre-filled, or (3) a local file the user brings back. All
     * three end in the SAME place: a timestamped {@code .srt} attached live to this player.
     */
    private void showAudioToSrtHelper() {
        // v3.4.6.m — the old rectangular system dialog is DEAD: the same three
        // one-tap lanes, drawn as clean rows on a dark-glass UiSheet.
        ThemeEngine.Palette p = pal();
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setPadding(dp(20), dp(6), dp(20), dp(10));
        b.addView(UiSheet.header(this, p, "Audio → SRT (AI fallback)",
            Chrome.pick("හඬ උපසිරැසි සෑදීම · when no subtitle exists anywhere")),
            new LinearLayout.LayoutParams(-1, -2));
        UiSheet.Handle h = UiSheet.show(this, p, prefs, b, 40, null);
        b.setTag(h);
        b.addView(sheetRow("1 · Whisper via my Worker (auto)", v -> {
            dismissSheetOf(b);
            fetchGen++;
            fetching = false;
            fetchSinhala();          // the Worker path already speaks Whisper
            flash("Trying Whisper via the Worker");
        }), new LinearLayout.LayoutParams(-1, -2));
        b.addView(sheetRow("2 · Copy the AI Studio transcript prompt", v -> {
            dismissSheetOf(b);
            try {
                android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                String prompt = "Transcribe the attached audio into a timestamped SRT"
                    + " subtitle file. Keep the original timing, one cue per sentence,"
                    + " then translate each cue into Sinhala. Output ONLY the .srt file."
                    + " Movie: " + (title == null ? "" : title);
                cm.setPrimaryClip(android.content.ClipData.newPlainText("subtitle-prompt", prompt));
                flash("Prompt copied — paste it in AI Studio");
            } catch (Throwable t) { Diag.w("player", "prompt: " + t); }
        }), new LinearLayout.LayoutParams(-1, -2));
        b.addView(sheetRow("3 · Pick a finished .srt file", v -> {
            dismissSheetOf(b);
            pickLocal();
        }), new LinearLayout.LayoutParams(-1, -2));
    }

    /** v3.4.6.m — dismiss a sheet from a row click (the body carries its Handle as tag). */
    private void dismissSheetOf(View sheetBody) {
        try {
            if (sheetBody != null && sheetBody.getTag() instanceof UiSheet.Handle) {
                ((UiSheet.Handle) sheetBody.getTag()).dismiss();
            }
        } catch (Throwable ignored) { }
    }

    /**
     * v3.4.6.m — one clean full-width action row for the dark-glass sheets
     * (Audio → SRT, the SL finder): rounded, glass-tinted, vector-optional.
     */
    private Button sheetRow(String label, View.OnClickListener click) {
        Button r = new Button(this);
        r.setAllCaps(false);
        r.setText(label);
        r.setTextSize(12.5f);
        r.setTextColor(Color.WHITE);
        r.setPadding(dp(12), dp(11), dp(12), dp(11));
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x2431465F);
        g.setCornerRadius(dp(12));
        g.setStroke(dp(1), 0x2E4E6E8E);
        r.setBackground(g);
        r.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(6);
        r.setLayoutParams(lp);
        return r;
    }

    /** The panel's font-size steppers now clamp through the studio model (14–36). */
    private void fontSp(int d) {
        int sp = AppPrefs.normalizeFontSp(AppPrefs.fontSp(prefs) + d);
        prefs.edit().putInt(AppPrefs.K_FONT_SP, sp).apply();
        applyStudioStyle();
        flash("Aa " + sp + " sp");
    }

    /** The panel's background stepper drives the studio opacity (0–90%). */
    private void mask(int d) {
        int pct = AppPrefs.normalizeSubBgOpacity(AppPrefs.subBgOpacity(prefs) + d);
        prefs.edit().putInt(AppPrefs.K_SUB_BG_OPACITY, pct).apply();
        applyStudioStyle();
        flash("BG " + pct + "%");
    }

    /**
     * v2.2: 1-tap language switch — refetch in the new language (cached jobs
     * return instantly; the store keys per language).
     *
     * <p>v3.4.6.m — THE CHIP-TAP CONTRACT (Part_0.04 04:29–05:17):
     * <ul>
     *   <li>"off" actually turns the subtitles OFF (the old tap was DEAD —
     *       Langs.isKnown("off") is false, so it silently did nothing);</li>
     *   <li>the choice is PERSISTED (AppPrefs.K_DEFAULT_LANG) so the next open
     *       starts in the picked language;</li>
     *   <li>the live feedback line reads "… · Fetching Tamil subtitles…" —
     *       capital F, a real space before the language name (the audit's
     *       "fetchingTamil subtitles..." concatenation typo is dead), real
     *       ellipsis;</li>
     *   <li>the TEST PLAYER lane honors the switch too (applyTestCuesForLang).</li>
     * </ul>
     */
    void switchLang(String code) {
        if ("off".equals(code)) {
            // v3.4.6.m — subtitles off for THIS session (the sheet's Off chip).
            cues = new ArrayList<>();
            enFallbackOn = false;
            liveTranslateOn = false;
            if (player != null) {
                try {
                    player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build());
                } catch (Throwable t) { Diag.w("subs", "off track: " + t); }
            }
            if (subView != null) subView.setVisibility(View.GONE);
            setState("off", Chrome.pick("උපසිරැසි ක්‍රියා විරහිත · subtitles off"));
            armTicker();   // cues are gone → the HUD-hidden pump may park
            return;
        }
        if (!Langs.isKnown(code) || code.equals(activeLang)) return;
        activeLang = code;
        // v3.4.6.m — persist the pick (K_DEFAULT_LANG): the chip tap survives.
        try { prefs.edit().putString(AppPrefs.K_DEFAULT_LANG, code).apply(); } catch (Throwable ignored) { }
        applyLangStyle();                 // font + RTL direction follow the switch immediately
        polishWatchToken = null;
        polishHotSwapped = false;
        fetchGen++;
        fetching = false;
        cues = new ArrayList<>();
        setState("fetching", Langs.nativeOf(code) + " · Fetching " + Langs.englishOf(code) + " subtitles…");
        if (testMode) {
            applyTestCuesForLang(code);   // v3.4.6.m — the Test Player honors the switch
            return;
        }
        fetchSinhala();
        // v3.4.2 — the floating rows are gone; nothing to hide any more.
    }

    /**
     * v2.2: the full registry sheet (the "+ More" chip).
     * v3.4.6.m — the SEARCHABLE dark-glass sheet (the old rectangular system dialog
     * is dead): a filter field on top + the whole Langs registry as clean rows;
     * tapping a row behaves exactly like a language chip (instant highlight +
     * switchLang refetch — the Task-4 chip contract).
     */
    private void showLangSheet() {
        if (langSheet != null) { langSheet.dismiss(); langSheet = null; return; }
        langSheet = CinemaSheets.languages(this, prefs, sheetOps());
    }

    /** v2.2: Spoken ⇄ Formal override (null = auto by genre). */
    private void toggleRegister() {
        registerOverride = registerOverride == null ? "spoken" : ("spoken".equals(registerOverride) ? "formal" : null);
        String label = registerOverride == null ? "auto (genre)" : registerOverride;
        setState(state, "Register: " + label + Chrome.pick(" — refetching… · රටාව: ") + label);
        fetchGen++; fetching = false;
        fetchSinhala();
    }

    /**
     * v2.2 Option-C — the SAFE power-user bridge (zero automation, zero ToS
     * risk): build the cinema-grade prompt + a ≤40 KB chunk of the English
     * cues, copy it to the clipboard, and open the user's REAL browser on
     * AI Studio (a Custom-Tab-style ACTION_VIEW — NEVER a WebView). The user
     * pastes, gets the polished result, and imports it via the .srt loader.
     */
    private static final int AI_STUDIO_MAX_BYTES = 40 * 1024;   // Binder transaction-safe

    private void openAiStudioBridge() {
        StringBuilder prompt = new StringBuilder();
        int n = 0;
        try {
            String head = "You are a professional cinema subtitle localizer. Movie: "
                + (title == null ? "this movie" : title)
                + ". Polish the machine draft below into natural SPOKEN movie dialogue — "
                + "meaning, names and dashes kept, ≤42 chars/line.\n\n";
            prompt.append(head);
            for (Cue c : cues) {
                String en = c.en == null || c.en.isEmpty() ? c.si : c.en;
                if (en == null || en.isEmpty()) continue;
                String line = (n + 1) + "|EN: " + en + " | DRAFT: " + (c.si == null ? "" : c.si) + '\n';
                // measure the REAL payload, not the character count
                if (java.nio.charset.StandardCharsets.UTF_8.encode(prompt + line).remaining() > AI_STUDIO_MAX_BYTES) break;
                prompt.append(line);
                n++;
            }
        } catch (Throwable t) {
            Diag.w("subs", "ai studio prompt build: " + t);
        }
        try {
            String payload = prompt.toString();
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(android.content.ClipData.newPlainText("AI Studio prompt (" + n + " cues)", payload));
            }
            try {
                startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse("https://aistudio.google.com/")));
                setState(state, n + " cues copied — paste into AI Studio, then import a local .srt · "
                    + n + " පේළි පිටපත් — AI Studio එකට paste කරන්න");
            } catch (android.content.ActivityNotFoundException anf) {
                // no browser installed — the prompt is already on the clipboard, so the
                // user can still paste it anywhere; say exactly that instead of crashing
                Diag.w("subs", "ai studio bridge: no browser (" + anf + ")");
                setState(state, n + " cues copied — but this phone has no browser to open AI Studio · "
                    + n + " පේළි පිටපත් විය, නමුත් browser එකක් නැත");
            }
        } catch (Throwable e) {
            Diag.w("subs", "ai studio bridge: " + e);
            setState(state, "AI Studio bridge failed: " + e.getMessage());
        }
    }

    // ── gestures: tap = HUD, double-tap sides = ±seek-step, left/right edge swipe = brightness/volume ──
    // v3.1.0: the ±step and the swipe gestures come from the Playback settings
    // (Seek Step Duration 5/10/15/30 s · Swipe Gestures toggle).

    /**
     * v3.3.0 — THE VLC/YouTube GESTURE SET, with feedback that never covers the HUD.
     *
     *   · single tap        → toggle the HUD
     *   · double tap L/R    → −/+ the user's seek step, with a ⏪/⏩ ripple
     *   · vertical swipe L  → brightness pill (☀ 68%)
     *   · vertical swipe R  → media volume pill (🔊 75%)
     *   · horizontal swipe  → seek preview (01:14:22 (+15s)) then seek on release
     *   · pinch             → Fit ⇄ Fill
     * While LOCKED only the unlock pill is touchable (the overlay is GONE).
     */
    /** v3.4.6.l — the modular gesture engine (CinemaGestures.wire): the whole
     *  inline v3.3 blob is retired; the engine's Ops surface is implemented
     *  here, backed by the SAME AudioManager/WindowManager/seek lanes. */
    private void wireGestures(FrameLayout root) {
        CinemaGestures.wire(this, root, prefs, new CinemaGestures.Ops() {
            @Override public void toggleControls() { PlayActivity.this.toggleControls(); }
            @Override public long playerPositionMs() {
                try { return player == null ? 0 : player.getCurrentPosition(); }
                catch (Throwable t) { return 0; }
            }
            @Override public long playerDurationMs() {
                try {
                    long d = player == null ? 0 : player.getDuration();
                    return d == androidx.media3.common.C.TIME_UNSET ? 0 : d;
                } catch (Throwable t) { return 0; }
            }
            @Override public void seekBy(long ms) { skip(ms); }
            @Override public void ripple(boolean right, String label) { PlayActivity.this.ripple(right, label); }
            @Override public void brightnessBy(float dy) { brightness(dy); }
            @Override public void volumeBy(float dy) { volume(dy); }
            @Override public void brightnessPct(int pct) { }
            @Override public void volumePct(int pct) { }
            @Override public void scrubPreview(long targetMs, long deltaMs) {
                String line = ReceiverServer.clock(targetMs) + "  ("
                    + (deltaMs >= 0 ? "+" : "−") + (Math.abs(deltaMs) / 1000) + " s)";
                if (scrubPill != null) {
                    scrubPill.setText(line);
                    scrubPill.setVisibility(View.VISIBLE);
                }
                if (seek != null && player != null) seek.setPosition(targetMs);
            }
            @Override public void scrubCommit(long targetMs) {
                if (player != null) { player.seekTo(targetMs); updateSnapshot(); }
                if (scrubPill != null) scrubPill.setVisibility(View.GONE);
            }
            @Override public void hideGesturePills() { PlayActivity.this.hideGesturePills(); }
            @Override public boolean controlsAvailable() { return !locked; }   // v3.4.6.m — belt & braces for the lock
            // ══ v3.5.0.a — the Morphe hold-and-drag lane ════════════════════
            @Override public void holdSpeedSet(float speed, boolean stepped) {
                try { if (player != null) player.setPlaybackSpeed(speed); }
                catch (Throwable t) { Diag.w("player", "hold speed: " + t); }
            }
            @Override public void holdSpeedLock(float speed, boolean locked) {
                if (locked) {
                    speedLocked = true;
                    applySpeed(HoldGesture.clampToStops(speed));
                    if (lockedBadge != null) {
                        lockedBadge.setText(String.format(Locale.US, "%.2gx locked", speed));
                        lockedBadge.setVisibility(View.VISIBLE);
                    }
                } else {
                    speedLocked = false;
                    if (lockedBadge != null) lockedBadge.setVisibility(View.GONE);
                    // restore the persisted speed (1.0x unless the sheet set one)
                    float prev = Math.max(50, AppPrefs.safeGetInt(prefs, AppPrefs.K_PLAY_SPEED, 100)) / 100f;
                    applySpeed(prev);
                }
            }
            @Override public boolean speedLocked() { return speedLocked; }
            @Override public CinemaRadialMenu.Item[] radialItems() {
                return PlayActivity.this.radialItems();
            }
            @Override public void onRadialAction(String id, String label) {
                PlayActivity.this.onRadialAction(id, label);
            }
            @Override public void pinchZoom(boolean out) {
                setAspect(out ? VideoViewport.FILL : VideoViewport.FIT);
                if (aspectPill != null) {
                    aspectPill.setText(VideoViewport.modeLabel(out ? VideoViewport.FILL : VideoViewport.FIT));
                    aspectPill.setVisibility(View.VISIBLE);
                    main.removeCallbacks(hideAspectPill);
                    main.postDelayed(hideAspectPill, 900);
                }
            }
            @Override public void pinchLabel(String text) {
                if (aspectPill != null) aspectPill.setText(text);
            }
        });
    }

    private final Runnable hideAspectPill = () -> {
        if (aspectPill != null) aspectPill.setVisibility(View.GONE);
    };

    // ═══════════════════════════════════════════════════════════════════════
    // v3.5.0.a — THE MORPHE PLAYER LAYER (radial wheel · effects · ghost mode)
    // ═══════════════════════════════════════════════════════════════════════

    /** The radial wheel's live action set (loop state + fx availability aware). */
    private CinemaRadialMenu.Item[] radialItems() {
        boolean looping = false;
        try {
            looping = player != null
                    && player.getRepeatMode() == androidx.media3.common.Player.REPEAT_MODE_ONE;
        } catch (Throwable ignored) { }
        String abLabel = abLoopB > 0 ? "A-B Loop: clear"
                : (abLoopA >= 0 ? "A-B Loop: set B" : "A-B Loop");
        return new CinemaRadialMenu.Item[]{
            new CinemaRadialMenu.Item("loop", R.drawable.ic_loop,
                    looping ? "Loop video: On" : "Loop video"),
            new CinemaRadialMenu.Item("frame", R.drawable.ic_save_frame, "Save frame"),
            new CinemaRadialMenu.Item("effects", R.drawable.ic_palette, "Video Effects"),
            new CinemaRadialMenu.Item("ghost", R.drawable.ic_moon, "Ghost Mode"),
            new CinemaRadialMenu.Item("lock", R.drawable.ic_lock, "Lock screen"),
            new CinemaRadialMenu.Item("subs", R.drawable.ic_subtitles, "Subtitles"),
            new CinemaRadialMenu.Item("tracks", R.drawable.ic_audio_track, "Tracks / Quality"),
            // v3.5.0.a Phase 3 — the two new quick actions
            new CinemaRadialMenu.Item("abloop", R.drawable.ic_loop, abLabel),
            new CinemaRadialMenu.Item("replay", R.drawable.ic_replay_10, "Replay Slower"),
        };
    }

    /** A radial wheel action fired (main thread). */
    private void onRadialAction(String id, String label) {
        if (id == null) return;
        switch (id) {
            case "loop": {
                try {
                    boolean on = player != null
                            && player.getRepeatMode() == androidx.media3.common.Player.REPEAT_MODE_ONE;
                    if (player != null) player.setRepeatMode(on
                            ? androidx.media3.common.Player.REPEAT_MODE_OFF
                            : androidx.media3.common.Player.REPEAT_MODE_ONE);
                    flash(on ? "Loop off" : "Loop on");
                } catch (Throwable t) { Diag.w("radial", "loop: " + t); }
                break;
            }
            case "frame":
                saveFrame();
                break;
            case "effects":
                openVideoEffectsSheet();
                break;
            case "ghost":
                toggleGhostMode();
                break;
            case "lock":
                setLocked(true);
                break;
            case "subs":
                openSubtitlesSheet();
                break;
            case "tracks":
                openTrackSheet();
                break;
            // v3.5.0.a Phase 3 — the two new radial quick actions
            case "abloop":
                armAbLoop();
                break;
            case "replay":
                replaySlower();
                break;
            default:
                Diag.w("radial", "unknown action " + id);
        }
    }

    /** Set + persist + paint the playback speed (the one canonical lane). */
    private void applySpeed(float f) {
        try { if (player != null) player.setPlaybackSpeed(f); } catch (Throwable ignored) { }
        prefs.edit().putInt(AppPrefs.K_PLAY_SPEED, Math.round(f * 100)).apply();
        if (chrome != null && chrome.speedLabel != null)
            chrome.speedLabel.setText(String.format(Locale.US, "%.2gx", f));
        refreshStatusBadges();
    }

    // ═══════════════════════════════════════════════════════════════════
    // v3.5.0.a Phase 3 — A-B LOOP · REPLAY SLOWER · DRC · SHELL TOGGLES
    // ═════════════════════════════════════════════════════════════════

    /**
     * v3.5.0.a Phase 3 — THE A-B LOOP STATE MACHINE: press 1 sets A, press 2
     * sets B (playback loops A→B on the ticker), press 3 (or the A→B badge
     * tap) clears. Triggered from the radial wheel, the seekbar long-press and
     * the Player Settings sheet — all one lane.
     */
    private void armAbLoop() {
        try {
            long pos = 0;
            try { if (player != null) pos = player.getCurrentPosition(); } catch (Throwable ignored) { }
            if (abLoopA < 0) {
                abLoopA = pos;
                abLoopB = -1;
                flash("A set · " + ReceiverServer.clock(pos));
                Diag.i("abloop", "A armed at " + pos + " ms");
            } else if (abLoopB < 0) {
                abLoopB = Math.max(abLoopA + 500, pos);   // a sane ≥0.5 s span
                flash("B set · looping A→B");
                Diag.i("abloop", "B armed at " + abLoopB + " ms — looping");
            } else {
                clearAbLoop();
                return;
            }
            refreshStatusBadges();
            armTicker();                     // the loop duty keeps the ticker at 1 Hz
        } catch (Throwable t) {
            Diag.w("abloop", "arm: " + t);
        }
    }

    /** Clear the armed A-B loop (badge tap or 3rd press). */
    private void clearAbLoop() {
        abLoopA = -1;
        abLoopB = -1;
        flash("A-B loop cleared");
        Diag.i("abloop", "cleared");
        refreshStatusBadges();
    }

    /** The ticker's loop duty: when the playhead passes B, jump to A. */
    private void abLoopTick() {
        if (abLoopB <= 0 || player == null) return;
        try {
            long pos = player.getCurrentPosition();
            if (pos >= abLoopB) {
                player.seekTo(abLoopA);
            }
        } catch (Throwable ignored) { }
    }

    /**
     * v3.5.0.a Phase 3 — REPLAY SLOWER: seeks back 5 s and plays that span at
     * 0.75×, then restores the EXACT prior speed — a cancellable one-shot.
     */
    private void replaySlower() {
        try {
            if (player == null) return;
            if (replaySlowerToken != null) main.removeCallbacks(replaySlowerToken);
            long pos = player.getCurrentPosition();
            long target = Math.max(0, pos - 5000);
            float prior = 1f;
            try { prior = player.getPlaybackParameters().speed; } catch (Throwable ignored) { }
            replaySlowerRestore = prior;
            player.seekTo(target);
            applySpeedQuiet(0.75f);
            flash("Replay slower · 0.75×");
            Diag.i("replay", "slower: " + (pos / 1000) + "s → " + (target / 1000)
                    + "s @ 0.75x, restore " + prior + "x");
            // 5 s of wall-clock at 0.75x covers ~3.75 s of media… but the span
            // is exactly the 5 s media window: restore when the playhead passes
            // pos (the original now-point), max 8 s wall-clock guard.
            final long endsAt = pos;
            final long wallDeadline = SystemClock.elapsedRealtime() + 8000L;
            replaySlowerToken = new Runnable() {
                @Override public void run() {
                    try {
                        long now = player.getCurrentPosition();
                        boolean past = now >= endsAt - 250;
                        boolean timedOut = SystemClock.elapsedRealtime() >= wallDeadline;
                        if (past || timedOut) {
                            applySpeedQuiet(replaySlowerRestore);
                            replaySlowerToken = null;
                            flash(String.format(Locale.US, "%.2gx restored", replaySlowerRestore));
                            return;
                        }
                        main.postDelayed(this, 250);
                    } catch (Throwable t) {
                        replaySlowerToken = null;
                    }
                }
            };
            main.post(replaySlowerToken);
        } catch (Throwable t) {
            Diag.w("replay", "slower: " + t);
        }
    }

    /** Speed write without a flash (the replay-slower restore is quiet). */
    private void applySpeedQuiet(float f) {
        try { if (player != null) player.setPlaybackSpeed(f); } catch (Throwable ignored) { }
        if (chrome != null && chrome.speedLabel != null)
            chrome.speedLabel.setText(String.format(Locale.US, "%.2gx", f));
        refreshStatusBadges();
    }

    /**
     * v3.5.0.a Phase 3 — THE NIGHT-MODE DRC LANE (K_AUDIO_DRC_NIGHT):
     * API 28+ attaches a real {@link android.media.audiofx.DynamicsProcessing}
     * limiter (4:1 above −6 dB, 10 ms attack / 200 ms release) to the player's
     * audio session — genuine loudness normalization for late-night viewing;
     * API 26–27 uses the soft-cap fallback (the bus at 0.85). COORDINATION
     * (Guardrail #7): Ghost-Mode AudioOffload always wins — when the offload
     * engages the DRC detaches (offload bypasses the effects pipeline) and
     * re-attaches on exit; the LoudnessEnhancer boost stays untouched at its
     * own lane (boost > 100% auto-disables offload anyway).
     */
    private void applyDrcNight() {
        try {
            boolean want = AppPrefs.audioDrcNight(prefs) && !offloadEngaged;
            if (Build.VERSION.SDK_INT >= 28) {
                if (!want) {
                    if (drcFx != null) {
                        try { drcFx.setEnabled(false); } catch (Throwable ignored) { }
                        try { drcFx.release(); } catch (Throwable ignored) { }
                        drcFx = null;
                        Diag.i("drc", "night DRC detached");
                    }
                    return;
                }
                int session = audioSessionId;
                if (session == 0) return;
                if (drcFx == null) {
                    // the honest compressor chain: a single-channel limiter at
                    // −6 dB / 4:1 (10 ms attack, 200 ms release), no EQ/MBC.
                    android.media.audiofx.DynamicsProcessing.Config cfg =
                            new android.media.audiofx.DynamicsProcessing.Config.Builder(
                                    0, 1, false, 0, false, 0, false, 0, true)
                                    .setLimiterAllChannelsTo(
                                            new android.media.audiofx.DynamicsProcessing.Limiter(
                                                    true, true, 0, -6f, 10f, 200f, 4f, 0f))
                                    .build();
                    drcFx = new android.media.audiofx.DynamicsProcessing(
                            session, 1, cfg);
                }
                try { drcFx.setEnabled(true); } catch (Throwable ignored) { }
                Diag.i("drc", "night DRC engaged (DynamicsProcessing limiter, session "
                        + session + ")");
            } else {
                // API 26–27: the honest soft-cap fallback (no crash, no fake claim).
                if (want) {
                    try { if (player != null) player.setVolume(0.85f); } catch (Throwable ignored) { }
                    Diag.i("drc", "night DRC soft-cap fallback (API " + Build.VERSION.SDK_INT + ")");
                } else {
                    try { if (player != null) player.setVolume(1f); } catch (Throwable ignored) { }
                }
            }
        } catch (Throwable t) {
            drcFx = null;                    // degrade to the plain bus, never a crash
            Diag.w("drc", "apply: " + t);
        }
    }

    /** True while the Ghost-Mode audio offload owns the session (DRC yields). */
    private boolean offloadEngaged;

    /**
     * v3.5.0.a Phase 3 — the overlay opacity + immersive shell applier (the
     * K_OVERLAY_OPACITY scrims/chrome alpha + the K_HIDE_STATUS_BAR lane).
     */
    private void applyOverlayOpacityLive() {
        try {
            float alpha = AppPrefs.overlayOpacityPct(prefs) / 100f;
            if (chrome != null) {
                if (chrome.topScrim != null) chrome.topScrim.setAlpha(alpha);
                if (chrome.bottomScrim != null) chrome.bottomScrim.setAlpha(alpha);
            }
            if (lockedBadge != null) lockedBadge.setAlpha(Math.max(0.25f, alpha));
        } catch (Throwable t) {
            Diag.w("hud", "opacity: " + t);
        }
        applyPlayerShell();
    }

    /** The immersive/hide-status-bar lane (K_HIDE_STATUS_BAR). */
    private void applyPlayerShell() {
        try {
            applyImmersive(AppPrefs.hideStatusBar(prefs) && !hudVisible);
        } catch (Throwable t) {
            Diag.w("player", "shell: " + t);
        }
    }

    /** v3.5.0.a Phase 3 — the gesture guide, forced (replay from the sheet). */
    private void maybeShowGestureGuideForced() {
        main.post(() -> {
            if (isFinishing() || isDestroyed()) return;
            CinemaGuideOverlay.show(this, rootView, prefs, new CinemaGuideOverlay.Host() {
                @Override public void guideDemoEffects() { }
                @Override public void guideDemoGhost() { }
            });
        });
    }

    /**
     * v3.5.0.a — SAVE FRAME: capture the CURRENT hardware SurfaceView frame via
     * PixelCopy (API 26+) and store a crisp PNG into Pictures/AnantPlay through
     * MediaStore (no permission needed on API 29+; the legacy lane uses the
     * old pictures path). Instant feedback via flash().
     */
    private void saveFrame() {
        try {
            if (android.os.Build.VERSION.SDK_INT < 26 || surface == null) {
                flash("Save frame needs Android 8+");
                return;
            }
            final android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(
                    Math.max(2, surface.getWidth()), Math.max(2, surface.getHeight()),
                    android.graphics.Bitmap.Config.ARGB_8888);
            android.view.PixelCopy.request(surface, bmp, copyResult -> {
                try {
                    if (copyResult != android.view.PixelCopy.SUCCESS) {
                        flash("Save frame failed");
                        return;
                    }
                    if (android.os.Build.VERSION.SDK_INT >= 29) {
                        // API 29+: MediaStore scoped insert — RELATIVE_PATH is
                        // a real API (Pictures/AnantPlay), no permission needed.
                        android.content.ContentValues v = new android.content.ContentValues();
                        v.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME,
                                "AnantPlay-" + System.currentTimeMillis() + ".png");
                        v.put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png");
                        v.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH,
                                "Pictures/AnantPlay");
                        android.net.Uri uri = getContentResolver().insert(
                                android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
                        if (uri == null) { flash("Save frame failed"); return; }
                        try (java.io.OutputStream os = getContentResolver().openOutputStream(uri)) {
                            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, os);
                        }
                    } else {
                        // v3.5.0.a TRAP #5 — API 26–28: MediaStore insert needs
                        // WRITE_EXTERNAL_STORAGE (this app does NOT hold it →
                        // SecurityException). The app-scoped external pictures
                        // dir needs zero permission on every API: write there.
                        java.io.File dir = getExternalFilesDir(
                                android.os.Environment.DIRECTORY_PICTURES);
                        if (dir == null) dir = getFilesDir();
                        java.io.File out = new java.io.File(dir,
                                "AnantPlay-" + System.currentTimeMillis() + ".png");
                        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(out)) {
                            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, fos);
                        }
                        android.media.MediaScannerConnection.scanFile(this,
                                new String[]{out.getAbsolutePath()}, new String[]{"image/png"}, null);
                        flash("Frame saved to app Pictures");
                        UiCard.haptic(rootView, 0);
                        return;
                    }
                    flash("Frame saved to Pictures/AnantPlay");
                    UiCard.haptic(rootView, 0);
                } catch (Throwable t) {
                    Diag.w("frame", "save: " + t);
                    flash("Save frame failed");
                } finally {
                    bmp.recycle();
                }
            }, main);
        } catch (Throwable t) {
            Diag.w("frame", "request: " + t);
            flash("Save frame failed");
        }
    }

    /**
     * v3.5.0.a — GHOST MODE: the ultra-low-power screen-off / background audio
     * lane. The video surface is DETACHED (the DPU/compositor video plane
     * releases), the window goes pure AMOLED black, audio offload engages
     * (speed 1.0x + boost 100% only — Guardrail #7), and the session keeps
     * playing as the existing foreground activity (onPause never pauses).
     */
    private void toggleGhostMode() {
        if (ghostMode) exitGhostMode();
        else enterGhostMode();
    }

    private void enterGhostMode() {
        if (ghostMode) return;
        ghostMode = true;
        try {
            ghostSurfaceWasAttached = videoHost != null && videoHost.getVisibility() == View.VISIBLE;
            if (player != null) player.clearVideoSurface();      // release the video plane
            if (videoHost != null) videoHost.setVisibility(View.GONE);
            if (hud != null) hud.setVisibility(View.GONE);
            if (subLayer != null) subLayer.setVisibility(View.GONE);
            getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(Color.BLACK));
            applyAudioOffload(true);
            refreshStatusBadges();
            flash("Ghost Mode — screen-off audio");
            Diag.i("ghost", "entered (surface detached, offload armed)");
        } catch (Throwable t) {
            Diag.w("ghost", "enter: " + t);
        }
    }

    private void exitGhostMode() {
        if (!ghostMode) return;
        ghostMode = false;
        try {
            if (videoHost != null) videoHost.setVisibility(View.VISIBLE);
            if (subLayer != null) subLayer.setVisibility(View.VISIBLE);
            if (player != null && surface != null && surface.getHolder().getSurface() != null
                    && surface.getHolder().getSurface().isValid()) {
                player.setVideoSurface(surface.getHolder().getSurface());
            } else if (player != null && surface != null) {
                player.setVideoSurfaceView(surface);
            }
            applyAudioOffload(false);
            refreshStatusBadges();
            flash("Ghost Mode off");
            Diag.i("ghost", "exited (surface re-attached)");
        } catch (Throwable t) {
            Diag.w("ghost", "exit: " + t);
        }
    }

    /**
     * v3.5.0.a — THE AUDIO OFFLOAD LANE (Guardrail #7): ENABLED only while
     * Ghost Mode owns a 1.0x / boost-100% session; DISABLED otherwise (a
     * non-1.0x speed or an active boost always forces it off — the sink would
     * drop it anyway; the app-side law makes it deterministic + probe-able).
     */
    private void applyAudioOffload(boolean ghostSession) {
        try {
            if (player == null) return;
            float speed = 1f;
            try { speed = player.getPlaybackParameters().speed; } catch (Throwable ignored) { }
            boolean boostIdle = volumeBoostPct() <= 100;
            boolean engage = ghostSession && Math.abs(speed - 1f) < 0.01f && boostIdle;
            androidx.media3.common.TrackSelectionParameters tsp = player.getTrackSelectionParameters();
            androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences p =
                    tsp.audioOffloadPreferences;
            int now = p.audioOffloadMode;
            int want = engage
                    ? androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
                    : androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED;
            if (now == want) {
                // v3.5.0.a Phase 3 — still reconcile the DRC lane (the offload
                // state owns it — offload always wins, Guardrail #7).
                offloadEngaged = engage;
                applyDrcNight();
                return;
            }
            player.setTrackSelectionParameters(tsp.buildUpon().setAudioOffloadPreferences(
                    p.buildUpon().setAudioOffloadMode(want).build()).build());
            offloadEngaged = engage;
            // v3.5.0.a Phase 3 — the DRC compressor yields while offload owns the
            // session (offload bypasses the effects pipeline) and re-attaches
            // on exit — one lane, deterministic + probe-able.
            applyDrcNight();
            Diag.i("offload", "audio offload → " + (engage ? "ENABLED" : "DISABLED"));
        } catch (Throwable t) {
            Diag.w("offload", "apply: " + t);
        }
    }

    /** The live volume-boost percent (100 = off). */
    private int volumeBoostPct() {
        try {
            return Math.max(100, AppPrefs.safeGetInt(prefs, AppPrefs.K_VOLUME_BOOST, 100));
        } catch (Throwable t) { return 100; }
    }

    /** v3.5.0.a — apply the persisted video-effects preset to the live player. */
    private void applyVideoEffectsPreset() {
        try {
            CinemaVideoEffects.apply(player, this, CinemaVideoEffects.read(prefs),
                    CinemaVideoEffects.readStrength(prefs));
        } catch (Throwable t) {
            Diag.w("fx", "apply: " + t);
        }
        refreshStatusBadges();
    }

    /** v3.5.0.a Phase 3 — apply K_DEFAULT_SPEED once per playback start. */
    private void applyDefaultSpeedOnce() {
        try {
            if (defaultSpeedApplied) return;
            defaultSpeedApplied = true;
            int pm = AppPrefs.defaultSpeedPm(prefs);
            if (pm != 1000) {
                applySpeed(pm / 1000f);
                flash(String.format(Locale.US, "default %.2gx", pm / 1000f));
                Diag.i("player", "default speed " + (pm / 1000f) + "x applied (K_DEFAULT_SPEED)");
            }
        } catch (Throwable t) {
            Diag.w("player", "default speed: " + t);
        }
    }

    /** v3.5.0.a Phase 3 — refresh the HUD status badge strip (FX · GHOST · A→B · locked). */
    private void refreshStatusBadges() {
        try {
            if (chrome == null) return;
            String fx = CinemaVideoEffects.read(prefs);
            String ab = abLoopB > 0 ? "A→B"
                    : (abLoopA >= 0 ? "A…" : null);
            float live = 1f;
            try { if (player != null) live = player.getPlaybackParameters().speed; }
            catch (Throwable ignored) { }
            String speed = speedLocked || Math.abs(live - 1f) > 0.005f
                ? String.format(Locale.US, "%.2gx locked", live) : null;
            CinemaHud.paintStatusBadges(chrome, fx, ghostMode, ab, speed);
        } catch (Throwable t) {
            Diag.w("hud", "badges: " + t);
        }
    }

    /** v3.5.0.a — the live Video Effects sheet (the wheel's entry): the clean
     *  20dp CinemaSheets implementation (preset grid + strength tiers + live
     *  preview — the deep TRAP #2 fix; the old inline list is dead). */
    private void openVideoEffectsSheet() {
        try {
            if (fxSheet != null) { fxSheet.dismiss(); fxSheet = null; return; }
            fxSheet = CinemaSheets.videoEffects(this, prefs, sheetOps());
            applyStudioStyle();
        } catch (Throwable t) {
            Diag.w("fx", "sheet: " + t);
        }
    }

    /** v3.5.0.a — the first-launch gesture guide (replayable from Player Settings). */
    private void maybeShowGestureGuide() {
        if (AppPrefs.playerGuideSeen(prefs)) return;
        main.postDelayed(() -> {
            if (isFinishing() || isDestroyed()) return;
            CinemaGuideOverlay.show(this, rootView, prefs, new CinemaGuideOverlay.Host() {
                @Override public void guideDemoEffects() { }
                @Override public void guideDemoGhost() { }
            });
        }, 600);
    }

    // ═════════════════════════════════════════════════════════════════
    // v3.5.0.a Phase 5 — THE LIVE CAPTION LANE (LiveCaptionBridge wiring)
    // ═══════════════════════════════════════════════════════════════

    /** Create (once) + return the live caption bridge host. */
    private LiveCaptionBridge liveCaptionBridge() {
        if (liveCaptionBridge != null) return liveCaptionBridge;
        liveCaptionBridge = LiveCaptionBridge.create(new LiveCaptionBridge.Host() {
            @Override public void postOnMain(Runnable r) { main.post(r); }
            @Override public FrameLayout root() { return rootView; }
            @Override public String activeLang() { return PlayActivity.this.activeLang; }
            @Override public String geminiKey() { return AppPrefs.geminiApiKey(prefs); }
            @Override public SharedPreferences prefs() { return prefs; }
            @Override public java.io.File filesDir() { return getFilesDir(); }
            @Override public void bridgeDiag(String line) { Diag.i("lcap", line); }
        });
        return liveCaptionBridge;
    }

    /**
     * v3.5.0.a Phase 5 — THE LIVE ARM/DISARM SYNC: on a LIVE stream the bridge
     * arms AND the native text track lane is RE-ENABLED (the VOD contract
     * disables TRACK_TYPE_TEXT because our own cue engine owns subtitles — a
     * live stream's rolling captions NEED the native lane). On a VOD it
     * disarms + the text lane returns to the VOD contract (disabled).
     */
    private void syncLiveCaption() {
        try {
            LiveCaptionBridge bridge = liveCaptionBridge();
            if (live) {
                if (!bridge.armed()) {
                    bridge.arm();
                    if (player != null && !liveTextLaneOn) {
                        player.setTrackSelectionParameters(player.getTrackSelectionParameters()
                                .buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).build());
                        liveTextLaneOn = true;
                        Diag.i("lcap", "live stream: text track lane re-enabled for live captions");
                    }
                }
            } else {
                if (bridge.armed()) {
                    bridge.disarm();
                    if (player != null && liveTextLaneOn) {
                        player.setTrackSelectionParameters(player.getTrackSelectionParameters()
                                .buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build());
                        liveTextLaneOn = false;
                        Diag.i("lcap", "VOD: text track lane returned to the VOD contract");
                    }
                }
            }
        } catch (Throwable t) {
            Diag.w("lcap", "sync: " + t);
        }
    }

    /** v3.4.6.l — the double-tap curved ripple: a translucent pill on the tapped
     *  half, mounted on the ROOT FrameLayout (the v3.3.1 crash-prevention law:
     *  the ripple's LayoutParams describe its real parent). */
    private void ripple(boolean right, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(15);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x59FFFFFF);
        g.setCornerRadius(dp(40));
        t.setBackground(g);
        t.setPadding(dp(18), dp(12), dp(18), dp(12));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(120), dp(72),
            Gravity.CENTER_VERTICAL | (right ? Gravity.END : Gravity.START));
        lp.leftMargin = lp.rightMargin = dp(24);
        final FrameLayout parent = rootView;
        if (parent == null) return;
        parent.addView(t, lp);
        main.postDelayed(() -> { try { parent.removeView(t); } catch (Throwable ignored) { } }, 550);
    }

    private void setAspect(int mode) {
        aspectMode = mode;
        prefs.edit().putString(AppPrefs.K_ASPECT_MODE, VideoViewport.modeName(mode)).apply();
        if (chrome != null && chrome.aspectButton != null)
            chrome.aspectButton.setContentDescription("Aspect ratio: " + VideoViewport.modeLabel(mode));
        applyVideoSize();
        flash(VideoViewport.modeLabel(mode));
    }

    /** The centre gesture pill (brightness / volume / seek preview). */






    private void volume(float dy) {
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            int step = Math.round(-dy / dp(140));
            int v = Math.max(0, Math.min(max, cur + step));
            if (v != cur) am.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0);
            flash("Volume " + Math.round(v * 100f / max) + "%");
            if (volCapsule != null) {
                volCapsule.setValue(max <= 0 ? 0 : v / max);
                volCapsule.setVisibility(View.VISIBLE);
            }
        } catch (Throwable ignored) { }
    }

    private void brightness(float dy) {
        try {
            float cur = getWindow().getAttributes().screenBrightness;
            if (cur < 0) cur = 0.5f;
            float v = Math.max(0.02f, Math.min(1f, cur - dy / dp(900)));
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.screenBrightness = v;
            getWindow().setAttributes(lp);
            flash("Brightness " + Math.round(v * 100) + "%");
            if (brightCapsule != null) {
                brightCapsule.setValue(Math.max(0f, Math.min(1f, v / 255f)));
                brightCapsule.setVisibility(View.VISIBLE);
            }
        } catch (Throwable ignored) { }
    }

    private void flash(String s) {
        notice.setText(s);
        notice.setVisibility(View.VISIBLE);
        main.removeCallbacks(hideNotice);
        main.postDelayed(hideNotice, 700);
    }

    /** v3.5.0 — the Volume-boost readout: bright bold #FFFFFF pill on the
     *  main looper (the dim readout the 23:56 audit caught is dead). */
    private void flashBoost(int pct) {
        try {
            notice.setText("Volume boost " + pct + "%");
            notice.setTextColor(0xFFFFFFFF);
            notice.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            notice.setVisibility(View.VISIBLE);
            main.removeCallbacks(hideNotice);
            main.postDelayed(() -> notice.setVisibility(View.GONE), 900);
        } catch (Throwable ignored) { }
    }

    private final Runnable hideNotice = () -> notice.setVisibility(View.GONE);

    // ── controls ──

    void toggle() {
        if (player == null) return;
        player.setPlayWhenReady(!player.getPlayWhenReady());
        updateSnapshot();
        if (!player.getPlayWhenReady()) showControls();
    }

    void skip(long ms) {
        if (player == null) return;
        player.seekTo(Math.max(0, player.getCurrentPosition() + ms));
        flash((ms > 0 ? "+" : "") + ms / 1000 + " s");
        updateSnapshot();
    }

    void showControls() {
        hudVisible = true;
        // v3.4.6.l — the 220 ms cubic fade + subtle vertical slide (CinemaHud)
        CinemaHud.show(chrome);
        applyImmersive(false);          // v3.4.2 — bars come back with the HUD
        anchorSubToHud();               // v3.4.6.j — the line glides up above the dock
        scheduleHudHide();
        armTicker();                    // v3.4.6.m — HUD shows → the 4 Hz pump re-arms
    }

    void toggleControls() {
        if (hudVisible) {
            hudVisible = false;
            CinemaHud.hide(chrome);      // v3.4.6.l — the 220 ms cubic fade-out
            applyImmersive(true);        // v3.4.2 — TRUE fullscreen once the HUD is gone
            anchorSubToHud();            // v3.4.6.j — the line glides back to the compact anchor
            armTicker();                 // v3.4.6.m — HUD hidden → 1 Hz / park cadence
        } else showControls();
    }

    /** v3.4.0 - the Subtitles sheet: the video (and the live subtitle) stay visible above it. */


    /**
     * v3.4.6.l — THE TABULAR CLOCK (00:18 left, tap toggles −10:16 remaining,
     * 10:34 right): tnum digits never jitter; the remaining lane subtracts the
     * playhead from the real duration (never a negative 0:00).
     */
    private void paintClock() {
        if (player == null || timeNow == null) return;
        long pos = Math.max(0, player.getCurrentPosition());
        long dur = player.getDuration();
        boolean hasDur = dur != C.TIME_UNSET && dur > 0;
        if (chrome != null && chrome.remainingTime && hasDur) {
            long left = Math.max(0, dur - pos);
            timeNow.setText("−" + ReceiverServer.clock(left));
        } else {
            timeNow.setText(ReceiverServer.clock(pos));
        }
    }

    private void scheduleHudHide() {
        main.removeCallbacks(hudHide);
        main.postDelayed(hudHide, AppPrefs.hudHideMs(prefs));   // v3.1.0: 2/4/6/8 s from Playback settings
    }

    private final Runnable hudHide = new Runnable() {
        @Override public void run() {
            if (player != null && player.getPlayWhenReady() && !dragging) {
                hudVisible = false;
                CinemaHud.hide(chrome);   // v3.4.6.l — the 220 ms cubic fade-out
                applyImmersive(true);     // v3.4.2 — hide status + navigation bars too
                anchorSubToHud();         // v3.4.6.j — the auto-hide glides the line back down
                armTicker();              // v3.4.6.m — HUD hidden → the cadence drops to 1 Hz / park
            }
        }
    };

    private void nudge(long d) {
        subDelayMs -= d;   // +1s shows subs a second later, like AnantPlay's Timing
        flash((d > 0 ? "+" : "") + (d / 1000f) + " s · " + (subDelayMs == 0 ? "0" : String.format(Locale.US, "%+.1fs", -subDelayMs / 1000f)));
    }

    private void showError(String msg) {
        // v3.4.1 — every recovery attempt has genuinely finished: the hold is released,
        // so the remote finally sees the honest state instead of TRANSITIONING forever.
        holdUntil = 0;
        lastErrorMsg = msg == null ? "" : msg;
        if (errorBox != null) {
            errorBox.setText(lastErrorMsg);
            errorBox.setVisibility(View.VISIBLE);
        }
        if (errorCard != null) errorCard.setVisibility(View.VISIBLE);
        setState("error", lastErrorMsg);
    }

    // ── v2.3.0: stream-failure diagnostics (the WARP/ISP-block honest answer) ──

    /** Last known good position, for the retry button. */
    private volatile long retryAtMs = 0;

    /**
     * When playback fails, check whether the stream HOST is ISP-blocked: compare the
     * system resolver against DoH (Cloudflare 1.1.1.1 / AdGuard). AnantPlay would have
     * played this same URL through its phone-side WARP proxy (PlayerActivity.java:1079
     * + Warp.proxyFor) — we cannot ship WARP, so we give the honest diagnosis and a
     * one-tap retry that re-resolves through DoH-clean DNS where possible.
     * Runs on a background thread; updates the error box on the main thread.
     */
    private void diagnoseStreamFailure(PlaybackException e, long posMs) {
        retryAtMs = Math.max(0, posMs);
        if (!AppPrefs.dohDiag(prefs)) return;   // v3.1.0: DoH diagnostics toggle OFF
        final String host = hostOf(url);
        if (host == null || host.isEmpty()) return;
        final int code = e == null ? -1 : e.errorCode;
        // Only network-ish failures are worth a DNS diagnosis (403/404 = server-side)
        boolean networkish = code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
            || code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
            || code == PlaybackException.ERROR_CODE_IO_UNSPECIFIED
            || code == PlaybackException.ERROR_CODE_TIMEOUT;
        if (!networkish) return;
        new Thread(() -> {
            try {
                DohResolver.Verdict v = DohResolver.blocked(host);
                Diag.i("doh", "verdict for " + host + ": suspect=" + v.suspect
                    + " system=[" + v.systemIps + "] doh=[" + v.dohIps + "]");
                if (v.suspect) {
                    main.post(() -> {
                        if (isFinishing() || finished) return;
                        showError(errorBox.getText().toString()
                            + "\n\n" + v.summaryBilingual);
                    });
                }
            } catch (Throwable t) {
                Diag.w("doh", "diagnose: " + t);
            }
        }, "si-doh").start();
    }

    /** v3.1.0 — the Auto-Resume store key for the playing URL. */
    private String resumeKey() {
        return "resume:" + Integer.toHexString(url == null ? 0 : url.hashCode());
    }

    /** v3.1.0 — persist the last position (called from the ticker ~1 Hz; also
     *  on destroy). Skips the last 15 s so a finished movie restarts fresh. */
    private void saveResumePoint() {
        try {
            if (player == null || finished || live) return;
            long pos = player.getCurrentPosition(), dur = player.getDuration();
            if (pos < 10000 || dur <= 0) return;
            if (pos > dur - 15000) { prefs.edit().remove(resumeKey()).apply(); return; }
            prefs.edit().putLong(resumeKey(), pos).apply();
        } catch (Throwable ignored) { }
    }

    /** The one-tap retry: rebuild the player at the last known position (fresh
     *  DataSource, same URL/headers — survives expired HLS tokens when the CDN
     *  re-issues them, and picks up any DoH-clean route). */
    private void retryPlayback() {
        errorBox.setVisibility(View.GONE);
        if (player != null) {
            try { retryAtMs = Math.max(retryAtMs, player.getCurrentPosition()); } catch (Throwable ignored) { }
            try { player.release(); } catch (Throwable ignored) { }
            player = null;
        }
        long at = retryAtMs;
        startAt = at;                    // resume where it died
        flash("↻ retrying from " + ReceiverServer.clock(at));
        startPlayback();
    }

    /** The host part of the playing URL (null-safe, no throw). */
    static String hostOf(String u) {
        if (u == null) return null;
        try {
            java.net.URL parsed = new java.net.URL(u);
            return parsed.getHost();
        } catch (Throwable t) {
            return null;
        }
    }

    /** v3.0.0 — the first http(s) URL inside a shared text blob (ACTION_SEND),
     *  or null. Whitespace-delimited; a trailing ')' or '"' is trimmed. */
    static String firstUrlIn(String text) {
        if (text == null) return null;
        int at = -1;
        for (String scheme : new String[]{"http://", "https://"}) {
            int p = text.indexOf(scheme);
            if (p >= 0 && (at < 0 || p < at)) at = p;
        }
        if (at < 0) return null;
        int end = at;
        while (end < text.length() && !Character.isWhitespace(text.charAt(end))) end++;
        String u = text.substring(at, end);
        while (u.endsWith(")") || u.endsWith("\"") || u.endsWith("'") || u.endsWith(",")) {
            u = u.substring(0, u.length() - 1);
        }
        return u;
    }

    // ── the local .srt/.zip picker (SAF — our OWN activity, zero accessibility) ──

    private void pickLocal() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(Intent.createChooser(i, getString(R.string.pick_srt)), 41);
        } catch (Throwable t) {
            Diag.w("pick", t.toString());
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != 41 || res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri u = data.getData();
        new Thread(() -> {
            try (InputStream in = getContentResolver().openInputStream(u)) {
                java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) o.write(buf, 0, n);
                List<Cue> cues = SrtLoader.load(o.toByteArray(), u.getLastPathSegment());
                main.post(() -> onLocalCues(cues, String.valueOf(u.getLastPathSegment())));
            } catch (Exception e) {
                Diag.e("pick", "load: " + e);
                setState("error", "load failed: " + e.getMessage());
            }
        }, "si-pick").start();
    }

    // ── a tiny URL-fetch helper for the site's own subtitle files (subs extra) ──

    static byte[] httpGet(String url, Map<String, String> headers) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(10000);
            if (headers != null) for (Map.Entry<String, String> e : headers.entrySet()) c.setRequestProperty(e.getKey(), e.getValue());
            try (InputStream in = c.getInputStream()) {
                java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) {
                    o.write(buf, 0, n);
                    if (o.size() > 4 * 1024 * 1024) throw new Exception("subtitle too large");
                }
                return o.toByteArray();
            }
        } finally { c.disconnect(); }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // v3.3.0 — THE CINEMA EXTRAS: error card, track picker, external player, rebuild
    // ═══════════════════════════════════════════════════════════════════════════

    /** The exact HTTP status inside a Media3 error chain (0 when there is none). */
    static int httpStatusOf(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            if (c instanceof androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)
                return ((androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) c).responseCode;
        }
        return 0;
    }

    /** Rebuild the player at {@code pos} with the CURRENT httpHeaders (the retry leg). */
    private void rebuildAt(long pos) {
        hold();   // v3.4.1 — a rebuild is a TRANSITION, never a stop (defect #2)
        // v3.4.3 — BOUNDED recovery: the ladder may never hold the remote on
        // TRANSITIONING forever (Replit QA-0024). statusJson() reports idle once this
        // deadline passes, so a genuinely dead stream ends instead of hanging.
        recoveryDeadline = android.os.SystemClock.uptimeMillis() + RECOVERY_CAP_MS;
        try {
            if (player != null) { player.release(); player = null; }
        } catch (Throwable ignored) { }
        startAt = Math.max(0, pos);
        startPlayback();
    }

    /** The non-intrusive error card: exact error + 4 one-tap fixes. */
    private LinearLayout buildErrorCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF20E1424);
        bg.setCornerRadius(radiusCard());
        bg.setStroke(dp(1), 0x44FFFFFF);
        card.setBackground(bg);
        card.setPadding(dp(16), dp(14), dp(16), dp(12));

        TextView head = new TextView(this);
        head.setText(t2("Playback error"));
        UiIcons.setCompound(head, R.drawable.ic_alert, 0xFFFF6B6B, 15, Gravity.START);
        head.setTextColor(0xFFE2E8F0);
        head.setTextSize(14);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(head, new LinearLayout.LayoutParams(-1, -2));

        errorBox = new TextView(this);
        errorBox.setTextColor(0xFFFFB3B3);
        errorBox.setTextSize(12.5f);
        errorBox.setPadding(0, dp(6), 0, dp(8));
        card.addView(errorBox, new LinearLayout.LayoutParams(-1, -2));

        Button retry = btn(R.drawable.ic_refresh, t2("Retry"));
        retry.setOnClickListener(v -> {
            card.setVisibility(View.GONE);
            triedHeaderRecovery = false;
            relayStage = 0;            // v3.4.1 — a manual retry restarts the ladder
            httpHeaders = null;
            rebuildAt(retryAtMs);
        });
        card.addView(retry);

        Button alt = btn(R.drawable.ic_settings, t2("Retry with alternate headers"));
        alt.setOnClickListener(v -> {
            card.setVisibility(View.GONE);
            httpHeaders = StreamHttpConfig.recovery(url, httpHeaders);
            triedHeaderRecovery = true;
            rebuildAt(retryAtMs);
        });
        card.addView(alt);

        Button vlc = btn(R.drawable.ic_vlc_external, t2("Open in VLC"));
        vlc.setOnClickListener(v -> openExternalPlayer());
        card.addView(vlc);

        Button copy = btn(R.drawable.ic_copy, t2("Copy error"));
        copy.setOnClickListener(v -> {
            try {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(android.content.ClipData.newPlainText("error",
                    "v" + AppInfo.VERSION_NAME + " · " + title + "\n" + lastErrorMsg));
                flash("copied");
            } catch (Throwable ignored) { }
        });
        card.addView(copy);
        return card;
    }

    /** 🔊 Audio / Quality — the REAL Media3 track picker (audio languages + video qualities). */


    /** The palette for a sheet (the player is always dark, so this is cheap and safe). */
    private ThemeEngine.Palette pal() {
        return ThemeEngine.palette(AppPrefs.themeMode(prefs), 0, AppPrefs.accent(prefs),
            AppPrefs.accentHex(prefs), AppPrefs.cardRadius(prefs));
    }

    /** A human label for one Media3 track (language + quality + bitrate). */
    static String trackLabel(int type, Format f) {
        StringBuilder sb = new StringBuilder();
        if (type == C.TRACK_TYPE_AUDIO) {
            String lang = f.language == null || f.language.isEmpty() ? "" : languageName(f.language);
            if (!lang.isEmpty()) sb.append(lang);
            if (f.label != null && !f.label.isEmpty()) sb.append(sb.length() > 0 ? " · " : "").append(f.label);
            if (sb.length() == 0) sb.append("Audio");
            if (f.bitrate > 0) sb.append(" · ").append(f.bitrate / 1000).append(" kbps");
        } else {
            if (f.height > 0) sb.append(f.height).append("p");
            if (f.width > 0) sb.append(sb.length() > 0 ? " · " : "").append(f.width).append("×").append(f.height);
            if (sb.length() == 0) sb.append(f.label == null || f.label.isEmpty() ? "Video" : f.label);
            if (f.bitrate > 0) sb.append(" · ").append(f.bitrate / 1000).append(" kbps");
        }
        return sb.toString();
    }

    /** "ta" → "Tamil" for the four languages this player meets most. */
    static String languageName(String code) {
        String c = code == null ? "" : code.toLowerCase(Locale.US);
        if (c.startsWith("si")) return "සිංහල";
        if (c.startsWith("ta")) return "Tamil";
        if (c.startsWith("hi")) return "Hindi";
        if (c.startsWith("en")) return "English";
        if (c.startsWith("te")) return "Telugu";
        if (c.startsWith("ml")) return "Malayalam";
        return code;
    }

    /**
     * 📺 THE ULTIMATE ESCAPE HATCH: hand the stream (and the Sinhala .srt we already
     * hold) to VLC / MX / mpv at the exact current position. This is what makes the
     * app useful even on a codec Media3 cannot decode — and it is why the app never
     * needs libVLC's 50 MB of .so files to be "VLC-grade".
     */
    private void openExternalPlayer() {
        // v3.3.0 AUDIT — this whole hand-off is external-process code: a missing player,
        // a vendor ROM that refuses the Intent, a SecurityException from a work profile or
        // a malformed extra must NEVER crash the player. Everything is inside ONE
        // try/catch (Throwable) with a clean toast fallback.
        String subUrl = null;
        Map<String, String> extras = new LinkedHashMap<>();
        try {
            subUrl = publishSubsForExternal();
            extras = LkSubFinder.externalExtras(url, subUrl, title,
                player == null ? 0 : player.getCurrentPosition());
            Intent base = new Intent(Intent.ACTION_VIEW);
            base.setDataAndType(Uri.parse(url), "video/*");
            // harmless for an http(s) data URI, and required the day this becomes a
            // content:// FileProvider — never a file:// Uri (FileUriExposedException).
            base.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            for (Map.Entry<String, String> e : extras.entrySet()) base.putExtra(e.getKey(), e.getValue());
            // 1. the preferred player, if installed; 2. any of the others; 3. the chooser.
            java.util.List<String> order = new java.util.ArrayList<>();
            String pref = AppPrefs.externalPlayer(prefs);
            String want = AppPrefs.EXT_VLC.equals(pref) ? "org.videolan.vlc"
                : (AppPrefs.EXT_MX.equals(pref) ? "com.mxtech.videoplayer.ad"
                : (AppPrefs.EXT_MPV.equals(pref) ? "is.air.tv.mpv" : null));
            if (want != null) order.add(want);
            for (String pkg : LkSubFinder.EXTERNAL_PLAYERS) if (!order.contains(pkg)) order.add(pkg);
            for (String pkg : order) {
                try {
                    Intent i = new Intent(base);
                    i.setPackage(pkg);
                    if (getPackageManager().resolveActivity(i, 0) != null) {
                        startActivity(i);
                        flash(subUrl == null
                            ? pkg + " · subs off (receiver not running)"
                            : pkg + " · subs attached");
                        return;
                    }
                } catch (Throwable t) {
                    Diag.w("vlc", pkg + ": " + t);          // try the next player
                }
            }
            try {
                startActivity(Intent.createChooser(base, "Play with…"));
                if (subUrl == null) flash("no receiver — subtitles not attached");
            } catch (Throwable t) {
                Diag.w("vlc", "chooser: " + t);
                flash(Chrome.pick("No external player installed · බාහිර player එකක් නැත"));
            }
        } catch (Throwable t) {
            // the ONLY thing the user sees: an honest message, never a crash dialog
            Diag.e("vlc", "external launch failed: " + t);
            flash("Could not open an external player · " + t.getClass().getSimpleName());
        }
    }

    /**
     * v3.3.0 AUDIT FIX — the Sinhala .srt an EXTERNAL player can actually read.
     *
     * <p>NEVER a private file path and NEVER a {@code file:} Uri built by
     * {@code Uri.fromFile}:
     * <ul>
     *   <li>{@code file://} in an outgoing Intent = {@code FileUriExposedException} on
     *       Android 7–16 (a hard crash on the tap of {@code 📺 VLC});</li>
     *   <li>a raw {@code /data/user/0/…/cache/<name>.srt} path does not crash us
     *       but VLC gets {@code EACCES} — the user silently gets no subtitles.</li>
     * </ul>
     * Instead the cues are published to our already-running loopback receiver
     * ({@code GET http://127.0.0.1:<port>/subs/current.srt}, UTF-8 text/plain, gated by
     * LocalNet to this device) and THAT URL is handed over. When the receiver is not
     * running we return null and omit the extra entirely — a missing subtitle beats a
     * crash or a dead link.
     */
    private String publishSubsForExternal() {
        try {
            List<Cue> cur = cues;
            if (cur == null || cur.isEmpty()) { ReceiverService.setSubsSrt(null); return null; }
            String body = CueText.of(cur);
            if (body == null || body.trim().isEmpty()) { ReceiverService.setSubsSrt(null); return null; }
            ReceiverService.setSubsSrt(body);
            String u = ReceiverService.subsUrl();
            if (u == null) Diag.w("vlc", "receiver not running — external player gets no subtitle extra");
            else Diag.i("vlc", "subtitle route armed for the external player: " + u);
            return u;
        } catch (Throwable t) {
            Diag.w("vlc", "subs publish: " + t);
            return null;
        }
    }

    /** v3.3.0 — the 🇱🇰 mini web-picker (Baiscope / Zoom.lk / PirateLK / SubDL / OS). */
    private void openLkFinder() {
        // v3.4.6.m — the old rectangular system dialog is DEAD: the site picker is a
        // clean dark-glass UiSheet (one row per site, one for the web search).
        final String q = LkSubFinder.query(title);
        final List<LkSubFinder.Site> sites = LkSubFinder.sites();
        ThemeEngine.Palette p = pal();
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setPadding(dp(20), dp(6), dp(20), dp(10));
        b.addView(UiSheet.header(this, p, t2("Find Sinhala subtitles"),
            Chrome.pick("සොයන්න: ") + q), new LinearLayout.LayoutParams(-1, -2));
        UiSheet.Handle h = UiSheet.show(this, p, prefs, b, 52, null);
        b.setTag(h);
        for (final LkSubFinder.Site site : sites) {
            b.addView(sheetRow(site.name + (site.sriLankan ? "  (Sri Lanka)" : ""),
                v -> {
                    dismissSheetOf(b);
                    openInWebTab(site.urlFor(q));
                }), new LinearLayout.LayoutParams(-1, -2));
        }
        b.addView(sheetRow("DuckDuckGo — \"" + q + "\" sinhala subtitles", v -> {
            dismissSheetOf(b);
            openInWebTab("https://duckduckgo.com/?q=" + LkSubFinder.enc(q + " sinhala subtitles srt"));
        }), new LinearLayout.LayoutParams(-1, -2));
    }

    /** Open the app's Web tab on {@code target}; any .zip/.srt it downloads is captured. */
    private void openInWebTab(String target) {
        try {
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            i.putExtra("webUrl", target);
            i.putExtra("openWeb", true);
            startActivity(i);
            flash("opening " + StreamSniffer.hostOf(target));
        } catch (Throwable t) {
            Diag.w("web", "open tab: " + t);
        }
    }

    /** Called by WebBrowserView when a captured .srt/.zip arrived while we are playing. */
    void attachCapturedSubs(byte[] bytes, String name) {
        try {
            List<Cue> loaded = SrtLoader.load(bytes, name);
            if (loaded == null || loaded.isEmpty()) { flash("no cues in " + name); return; }
            onLocalCues(loaded, name);
            flash(loaded.size() + " cues attached");
        } catch (Throwable t) {
            flash("subtitle error: " + t.getMessage());
        }
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        applyStudioStyle();     // 18 sp portrait → 20 sp landscape
        main.postDelayed(this::applyVideoSize, 60);
    }

    /** The English text of a cue list, as one .srt-shaped body (the subs-direct input). */
    static final class CueText {
        static String of(List<Cue> cues) {
            StringBuilder sb = new StringBuilder(cues.size() * 48);
            for (Cue c : cues) {
                sb.append(c.i + 1).append('\n')
                  .append(FreeSubTranslator.srtTs(c.t0)).append(" --> ").append(FreeSubTranslator.srtTs(c.t1)).append('\n')
                  .append(c.en == null || c.en.isEmpty() ? (c.si == null ? "" : c.si) : c.en).append('\n').append('\n');
            }
            return sb.toString();
        }
    }
}
