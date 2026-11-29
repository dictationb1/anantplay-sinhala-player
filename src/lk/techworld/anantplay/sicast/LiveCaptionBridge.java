package lk.techworld.anantplay.sicast;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/*
 * v3.5.0.a Phase 5 — LiveCaptionBridge.java — LIVE STREAM CAPTIONS.
 *
 * Hooks Media3's Player.Listener.onCues(CueGroup) for LIVE HLS/DASH/YouTube
 * streams, deduplicates the rolling cue chunks, translates EN→SI
 * incrementally through the Tier-6 4-engine failover (A translate.googleapis
 * → B clients5 → C MyMemory → D the user's Gemini BYOK key), and renders the
 * translated line cleanly on PlayActivity via main.post(...) — all on ONE
 * bounded background ExecutorService (a single-thread pool with a hard
 * shutdown — ZERO thread storm), and ZERO animators off the main looper.
 *
 * ENGAGEMENT LAW: the bridge arms ONLY when the media item is LIVE
 * (duration unset / isCurrentMediaItemLive) — a VOD title's captions keep
 * flowing through the ordinary 6-tier ladder (the embedded-track leg is the
 * VOD path). While armed, the text track lane is re-enabled so native cues
 * flow; on disarm it is disabled again exactly as the VOD contract requires.
 *
 * FUTURE (documented for the final report): on-demand OFFLINE STT via
 * sherpa-onnx — the model .onnx + tokens would be downloaded into
 * filesDir/sherpa/ at first use (never bundled — the APK stays < 100 MiB),
 * and this bridge's render lane (main.post + the bounded executor) is the
 * exact surface the offline decoder would feed. Nothing of it ships in this
 * build — the caption pipeline above is the delivered, working lane.
 */
final class LiveCaptionBridge {

    /** The host surface the bridge needs (PlayActivity implements it). */
    interface Host {
        /** The activity's main-thread handler post target. */
        void postOnMain(Runnable r);
        /** The root the live caption strip mounts on. */
        FrameLayout root();
        /** The active subtitle language ("si" | "en" | "off" | other). */
        String activeLang();
        /** The BYOK Gemini key ("" when unset — engine D stays off). */
        String geminiKey();
        /** The prefs (strength of the translate lane reads what it needs). */
        SharedPreferences prefs();
        /** The app filesDir (the translation disk cache lives under it). */
        java.io.File filesDir();
        /** Diag lane for the bridge (never shown to the user). */
        void bridgeDiag(String line);
    }

    // ── the bounded executor: ONE thread, named, hard-shutdown-able ──────────

    private static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "live-caption");
        t.setDaemon(true);
        return t;
    });

    // ── the live instance state ─────────────────────────────────────────────

    private final Host host;
    private final AtomicBoolean armed = new AtomicBoolean(false);
    private final ArrayDeque<String> recent = new ArrayDeque<>();   // the dedup ring
    private static final int DEDUP_CAP = 24;
    private volatile String rendering;                             // the last rendered line
    private LinearLayout strip;                                    // the mounted live strip
    private final List<String> pending = new ArrayList<>();        // batching window
    private static final int BATCH_LINES = 6;                      // translate 6 lines at a time
    private long lastBatchAt;
    /** The throwaway cache dir for live chunks (purged on disarm — live
     *  caption batches must never pollute the VOD translation cache). */
    private java.io.File liveCacheDir;

    private LiveCaptionBridge(Host host) {
        this.host = host;
    }

    static LiveCaptionBridge create(Host host) {
        return new LiveCaptionBridge(host);
    }

    boolean armed() { return armed.get(); }

    // ── engagement (called from the playback-state listener on the main thread)

    /** Arm: a LIVE stream owns the screen — mount the strip, enable text cues. */
    void arm() {
        if (armed.get()) return;
        armed.set(true);
        host.postOnMain(() -> mountStrip());
        host.bridgeDiag("live caption bridge ARMED (live stream detected)");
    }

    /** Disarm: back to VOD/normal — unmount the strip, stop the batch loop. */
    void disarm() {
        if (!armed.get()) return;
        armed.set(false);
        host.postOnMain(() -> unmountStrip());
        synchronized (recent) { recent.clear(); }
        synchronized (pending) { pending.clear(); }
        purgeLiveCache();
        host.bridgeDiag("live caption bridge disarmed");
    }

    /** The throwaway live-chunk cache ("filesDir/livecap" — never the VOD cache). */
    private java.io.File liveCacheDir() {
        if (liveCacheDir == null) {
            liveCacheDir = new java.io.File(host.filesDir(), "livecap");
        }
        try {
            if (!liveCacheDir.exists()) liveCacheDir.mkdirs();
        } catch (Throwable ignored) { }
        return liveCacheDir;
    }

    /** Live chunks are transient: the throwaway cache dir is emptied on disarm. */
    private void purgeLiveCache() {
        try {
            java.io.File dir = liveCacheDir;
            if (dir == null || !dir.isDirectory()) return;
            java.io.File[] children = dir.listFiles();
            if (children == null) return;
            int n = 0;
            for (java.io.File c : children) { if (c.delete()) n++; }
            java.io.File sub = new java.io.File(dir, "subcache");
            if (sub.isDirectory()) {
                java.io.File[] s = sub.listFiles();
                if (s != null) for (java.io.File c : s) { if (c.delete()) n++; }
                sub.delete();
            }
            if (n > 0) Diag.i("lcap", "purged " + n + " throwaway live-chunk caches");
        } catch (Throwable t) {
            Diag.w("lcap", "purge: " + t);
        }
    }

    private void mountStrip() {
        try {
            if (strip != null || host.root() == null) return;
            strip = new LinearLayout(host.root().getContext());
            strip.setOrientation(LinearLayout.VERTICAL);
            strip.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
            lp.bottomMargin = UiCard.dp(host.root().getContext(), 18);
            strip.setPadding(0, 0, 0, 0);
            strip.setVisibility(View.VISIBLE);
            host.root().addView(strip, lp);
            Diag.i("lcap", "live strip mounted");
        } catch (Throwable t) {
            Diag.w("lcap", "mount: " + t);
        }
    }

    private void unmountStrip() {
        try {
            if (strip != null && strip.getParent() == host.root()) {
                host.root().removeView(strip);
            }
            strip = null;
            rendering = null;
        } catch (Throwable t) {
            Diag.w("lcap", "unmount: " + t);
        }
    }

    // ── the cue intake (called from Player.Listener.onCues — MAIN thread) ────

    /**
     * One CueGroup from the player: extract the cue texts, drop what the
     * dedup ring already saw, and queue the FRESH lines for translation.
     * The heavy work never runs here — this method only appends to the
     * pending list and schedules ONE drain task on the bounded executor.
     */
    void onCues(androidx.media3.common.text.CueGroup group) {
        if (!armed.get() || group == null || group.cues.isEmpty()) return;
        try {
            for (androidx.media3.common.text.Cue cue : group.cues) {
                CharSequence cs = cue == null ? null : cue.text;
                if (cs == null) continue;
                String text = cs.toString().trim();
                if (text.isEmpty()) continue;
                if (seen(text)) continue;               // the rolling dedup ring
                synchronized (pending) { pending.add(text); }
            }
            long now = System.currentTimeMillis();
            int waiting;
            synchronized (pending) { waiting = pending.size(); }
            if (waiting == 0) return;
            if (waiting >= BATCH_LINES || now - lastBatchAt > 1200) {
                lastBatchAt = now;
                submitBatch();
            }
        } catch (Throwable t) {
            Diag.w("lcap", "onCues: " + t);
        }
    }

    /** True (and remembers) when the line was already seen in the ring. */
    private boolean seen(String text) {
        synchronized (recent) {
            for (String s : recent) if (s.equals(text)) return true;
            recent.addLast(text);
            while (recent.size() > DEDUP_CAP) recent.pollFirst();
        }
        return false;
    }

    // ── the bounded background lane (the ONLY off-main work) ──────────────────

    /** Drain the pending lines through the Tier-6 4-engine failover. */
    private void submitBatch() {
        final List<String> batch = new ArrayList<>();
        synchronized (pending) {
            if (pending.isEmpty()) return;
            int take = Math.min(BATCH_LINES, pending.size());
            for (int i = 0; i < take; i++) batch.add(pending.remove(0));
        }
        final String lang = host.activeLang();
        final String key = host.geminiKey();
        try {
            POOL.submit(() -> {
                try {
                    if (!armed.get()) return;
                    // "en" or "off": show the live line as-is (no translation).
                    boolean translate = "si".equals(lang);
                    List<String> out = new ArrayList<>(batch.size());
                    if (translate) {
                        // Build a tiny cue-like batch: numbered lines, one request.
                        StringBuilder joined = new StringBuilder();
                        for (int i = 0; i < batch.size(); i++) {
                            joined.append(i + 1).append(' ').append(batch.get(i)).append('\n');
                        }
                        List<Cue> seed = new ArrayList<>(batch.size());
                        for (int i = 0; i < batch.size(); i++) {
                            seed.add(new Cue(i, 0L, 0L, null, batch.get(i), null, null));
                        }
                        FreeSubTranslator.Result r = FreeSubTranslator.translate(
                                liveCacheDir(), seed, "si", key, null);
                        if (r != null && r.cues != null) {
                            for (Cue c : r.cues) {
                                String t = c.si == null || c.si.isEmpty() ? c.en : c.si;
                                if (t != null && !t.isEmpty()) out.add(t);
                            }
                        }
                    }
                    if (out.isEmpty()) out.addAll(batch);   // honest fallback: raw line
                    if (out.isEmpty()) return;
                    final StringBuilder show = new StringBuilder();
                    for (String s : out) show.append(s.trim()).append('\n');
                    final String text = show.toString().trim();
                    host.postOnMain(() -> render(text));
                } catch (Throwable t) {
                    Diag.w("lcap", "batch: " + t);
                }
            });
        } catch (Throwable t) {
            Diag.w("lcap", "submit: " + t);   // a rejected (shutdown) executor is a no-op
        }
    }

    /** Render one translated live-caption line (MAIN thread only). */
    private void render(String text) {
        try {
            if (strip == null || text == null || text.isEmpty()) return;
            if (text.equals(rendering)) return;             // no churn on repeats
            rendering = text;
            strip.removeAllViews();
            TextView line = new TextView(strip.getContext());
            line.setText(text);
            line.setTextColor(Color.WHITE);
            line.setTextSize(15.5f);
            line.setTypeface(Typeface.create("serif", Typeface.NORMAL));
            line.setGravity(Gravity.CENTER);
            int pad = UiCard.dp(strip.getContext(), 14);
            line.setPadding(pad, UiCard.dp(strip.getContext(), 8), pad, UiCard.dp(strip.getContext(), 8));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xB3000000);
            bg.setCornerRadius(UiCard.dp(strip.getContext(), 12));
            line.setBackground(bg);
            strip.addView(line, new LinearLayout.LayoutParams(-2, -2));
            Diag.i("lcap", "rendered " + text.length() + " chars");
        } catch (Throwable t) {
            Diag.w("lcap", "render: " + t);
        }
    }

    // ── the hard shutdown (PlayActivity.onDestroy) ────────────────────────────

    static void shutdownPool() {
        try {
            POOL.shutdown();
            if (!POOL.awaitTermination(2, TimeUnit.SECONDS)) POOL.shutdownNow();
        } catch (InterruptedException e) {
            POOL.shutdownNow();
            Thread.currentThread().interrupt();
        } catch (Throwable t) {
            Diag.w("lcap", "shutdown: " + t);
        }
    }
}
