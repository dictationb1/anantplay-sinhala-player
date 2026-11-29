package lk.techworld.anantplay.sicast;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * v3.5.0.a — THE NEXT-LEVEL MORPHE GESTURE ENGINE.
 *
 * <p>Everything v3.4.6 shipped (single tap · double-tap ±seek · brightness /
 * volume vertical swipes · live scrub · pinch Fit⇄Fill) plus the full
 * Morphe-inspired hold-and-drag layer ({@link HoldGesture} — adapted from
 * MorpheApp/morphe-patches PR #5099, GPL-3.0, attribution in THIRD_PARTY.md):
 *
 * <ul>
 *   <li><b>press &amp; hold (550 ms)</b> — the top frosted Speed Ruler capsule
 *       rises with the 10 stops (0.25x … 3.00x); playback jumps to the
 *       configured hold speed ({@link AppPrefs#K_LONG_PRESS_SPEED});</li>
 *   <li><b>slide sideways</b> — real-time speed scrub across the ruler with a
 *       haptic detent at every stop (PRECISE near the neutral point, THROTTLE
 *       paces further out, COASTING back);</li>
 *   <li><b>pull down</b> — the glowing bottom Lock Zone fills; releasing when
 *       ARMED locks the speed (a compact top badge shows it — tap to reset
 *       1.0x);</li>
 *   <li><b>drag up</b> — the {@link CinemaRadialMenu} fans out around the
 *       thumb (Loop · Save frame · Video Effects · Ghost Mode · Lock screen ·
 *       Subtitles · Tracks/Quality); release runs the hovered action. When
 *       K_RADIAL_TRIGGER == "tap" a center-edge trigger chip opens it
 *       instead.</li>
 * </ul>
 *
 * <p>Every gesture while LOCKED is swallowed except the unlock affordance
 * (the host owns the lock overlay; canTap() gates it).
 */
final class CinemaGestures {

    private CinemaGestures() { }

    /** The one surface the gesture engine drives. */
    interface Ops {
        void toggleControls();
        long playerPositionMs();                   // the live playhead
        long playerDurationMs();                   // 0 while metadata resolves
        void seekBy(long ms);                       // the double-tap cumulative lane
        void ripple(boolean right, String label);   // the curved double-tap overlay
        void brightnessBy(float dy);                // left vertical swipe
        void volumeBy(float dy);                    // right vertical swipe
        void brightnessPct(int pct);                // capsule repaint
        void volumePct(int pct);                    // capsule repaint
        void scrubPreview(long targetMs, long deltaMs);  // the live pill text
        void scrubCommit(long targetMs);            // release → seek
        void hideGesturePills();                    // capsules/pills fade
        void pinchZoom(boolean out);                // true = spread = Fill
        void pinchLabel(String text);               // the floating aspect pill
        /** v3.4.6.m — REAL LOCK belt & braces. */
        boolean controlsAvailable();

        // ── v3.5.0.a — the Morphe hold-and-drag lane ────────────────────────
        /** Live player speed during the hold; `stepped` = a ruler stop crossed (detent haptic). */
        void holdSpeedSet(float speed, boolean stepped);
        /** The gesture finished: locked=true persists `speed` (K_PLAY_SPEED) and shows
         *  the locked badge; locked=false restores the pre-press speed. */
        void holdSpeedLock(float speed, boolean locked);
        /** True while the locked-speed badge is showing (a plain hold+release unlocks). */
        boolean speedLocked();
        /** The radial wheel's actions (built by the host from live player state). */
        CinemaRadialMenu.Item[] radialItems();
        /** A radial wheel action fired (main thread). */
        void onRadialAction(String id, String label);
    }

    // ── BUILD & WIRE ────────────────────────────────────────────────────────

    static void wire(final Activity a, final FrameLayout root,
                     final SharedPreferences prefs, final Ops ops) {
        final ScaleGestureDetector pinch = new ScaleGestureDetector(a,
            new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                private boolean fired;
                @Override public boolean onScale(ScaleGestureDetector d) {
                    if (!AppPrefs.pinchZoom(prefs)) return false;
                    if (d.getScaleFactor() > 1.15f && !fired) {
                        fired = true;
                        ops.pinchZoom(true);
                        return true;
                    }
                    if (d.getScaleFactor() < 0.87f && !fired) {
                        fired = false;
                        ops.pinchZoom(false);
                        return true;
                    }
                    return false;
                }
                @Override public void onScaleEnd(ScaleGestureDetector d) { fired = false; }
            });

        // the double-tap cumulative lane (−10s, −20s, −30s … within 900 ms)
        final long[] lastTapAt = {0L};
        final int[] tapStreak = {0};
        final long[] tapDelta = {0L};

        final GestureDetector gd = new GestureDetector(a, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                ops.toggleControls();
                return true;
            }
            @Override public boolean onDoubleTap(MotionEvent e) {
                if (!AppPrefs.doubleTapSeek(prefs)) { ops.toggleControls(); return true; }
                long stepMs = AppPrefs.doubleTapSec(prefs) * 1000L;
                long now = android.os.SystemClock.uptimeMillis();
                if (now - lastTapAt[0] > 900L) { tapStreak[0] = 0; tapDelta[0] = 0L; }
                lastTapAt[0] = now;
                boolean right = e.getX() > root.getWidth() / 2f;
                tapStreak[0]++;
                tapDelta[0] += right ? stepMs : -stepMs;
                ops.seekBy(tapDelta[0]);
                ops.ripple(right, (right ? "+" : "−") + (Math.abs(tapDelta[0]) / 1000) + " s");
                return true;
            }
            @Override public boolean onDown(MotionEvent e) { return true; }
        });

        // the swipe state machine
        final float[] startY = {0f}, startX = {0f};
        final long[] startPos = {0L}, previewTo = {-1L};
        final int[] mode = {0};   // 0 none · 1 brightness · 2 volume · 3 scrub · 4 HOLD lane

        // ══ v3.5.0.a — THE MORPHE HOLD LANE ═════════════════════════════════
        final SpeedRuler ruler = new SpeedRuler(a);
        final LockZone lockZone = new LockZone(a);
        final float[] holdStartX = {0f}, holdStartY = {0f};
        final float[] lastHoldX = {0f}, lastHoldY = {0f};
        final CinemaRadialMenu[] radial = {null};
        final HoldGesture[] hold = {null};
        final Runnable holdTick = new Runnable() {
            @Override public void run() {
                if (hold[0] == null) return;
                hold[0].tick(System.currentTimeMillis());
                if (hold[0].state() == HoldGesture.State.SPEED_ADJUST) {
                    root.postDelayed(this, 33);   // ~30 Hz while throttling
                }
            }
        };
        final HoldGesture.Listener holdListener = new HoldGesture.Listener() {
            @Override public void onStateChanged(HoldGesture.State prev, HoldGesture.State cur) {
                if (cur == HoldGesture.State.HOLD_SPEED) {
                    ruler.show(hold[0].speed());
                } else if (cur == HoldGesture.State.LOCK_TARGET) {
                    lockZone.show(hold[0].speed());
                } else if (cur == HoldGesture.State.LAUNCHER) {
                    ruler.hide();
                    lockZone.hide();
                    openRadial(a, root, ops, holdStartX[0], holdStartY[0], lastHoldX[0], lastHoldY[0]);
                } else if (cur == HoldGesture.State.IDLE) {
                    ruler.hide();
                    lockZone.hide();
                }
            }
            @Override public void onSpeedChanged(float speed, boolean stepped) {
                ruler.setSpeed(speed, stepped);
                ops.holdSpeedSet(speed, stepped);
                lockZone.setSpeed(speed);
                if (stepped) UiCard.haptic(root, 0);   // the ruler detent
            }
            @Override public void onAdjustChanged(HoldGesture.Adjust adjust, int direction) {
                ruler.setAdjust(adjust, direction);
            }
            @Override public void onNeutralMoved() { }
            @Override public void onLockProgress(float progress, boolean armed) {
                lockZone.setProgress(progress, armed);
                if (armed && !lockZone.wasArmed()) UiCard.haptic(root, 2);   // the ARM detent
            }
            @Override public void onLauncherMoved(float x, float y) {
                lastHoldX[0] = x; lastHoldY[0] = y;
                if (radial[0] != null) radial[0].finger(x, y);
            }
            @Override public void onFinished(HoldGesture.Outcome outcome, float speed) {
                root.removeCallbacks(holdTick);
                if (radial[0] != null) {
                    if (outcome == HoldGesture.Outcome.LAUNCHER) radial[0].release();
                    else radial[0].cancel();
                    radial[0] = null;
                }
                switch (outcome) {
                    case LOCK:
                        ops.holdSpeedLock(speed, true);
                        break;
                    case UNLOCK:
                        ops.holdSpeedLock(speed, false);
                        break;
                    default:
                        ops.holdSpeedLock(speed, false);
                        break;
                }
            }
        };
        hold[0] = new HoldGesture(holdListener);

        final Runnable holdStart = () -> {
            if (mode[0] != 0 && mode[0] != 4) return;
            mode[0] = 4;
            holdStartX[0] = startX[0];
            holdStartY[0] = startY[0];
            lastHoldX[0] = startX[0];
            lastHoldY[0] = startY[0];
            float holdSpeed = AppPrefs.longPressSpeedPerMille(prefs) / 1000f;
            float roomLeft = Math.max(0, startX[0]);
            float roomRight = Math.max(0, root.getWidth() - startX[0]);
            float roomBelow = Math.max(0, root.getHeight() - startY[0]);
            hold[0].begin(startX[0], startY[0],
                    new HoldGesture.Room(roomLeft, roomRight, roomBelow),
                    holdSpeed, ops.speedLocked());
            root.postDelayed(holdTick, 33);
        };

        root.setOnTouchListener((v, e) -> {
            // v3.4.6.m — REAL LOCK: while the host is locked every gesture is
            // swallowed by the host's top-level interceptor; this guard keeps
            // the engine itself dead too (no callbacks, no hold timers).
            if (!ops.controlsAvailable()) return false;
            pinch.onTouchEvent(e);
            gd.onTouchEvent(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startX[0] = e.getX();
                    startY[0] = e.getY();
                    startPos[0] = ops.playerPositionMs();
                    previewTo[0] = -1;
                    mode[0] = 0;
                    v.postDelayed(holdStart, 550);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    // ══ the HOLD lane owns the stream once armed ══
                    if (mode[0] == 4) {
                        hold[0].move(e.getX(), e.getY(), System.currentTimeMillis());
                        return true;
                    }
                    float dx = e.getX() - startX[0], dy = e.getY() - startY[0];
                    if (mode[0] == 0) {
                        if (Math.abs(dy) > UiCard.dp(v.getContext(), 18) && Math.abs(dy) > Math.abs(dx) * 1.4f) {
                            boolean right = startX[0] > root.getWidth() / 2f;
                            if (right && AppPrefs.swipeVolume(prefs)) mode[0] = 2;
                            else if (!right && AppPrefs.swipeBrightness(prefs)) mode[0] = 1;
                            else if (AppPrefs.gestures(prefs)) mode[0] = right ? 2 : 1;
                        } else if (Math.abs(dx) > UiCard.dp(v.getContext(), 24) && Math.abs(dx) > Math.abs(dy) * 1.4f) {
                            if (AppPrefs.swipeSeek(prefs)) mode[0] = 3;
                        }
                    }
                    // any real movement means the user is swiping, not holding
                    if (Math.abs(dx) > UiCard.dp(v.getContext(), 16) || Math.abs(dy) > UiCard.dp(v.getContext(), 16)) {
                        v.removeCallbacks(holdStart);
                    }
                    if (mode[0] == 1) {
                        ops.brightnessBy(dy - UiCard.dp(v.getContext(), 40));
                    } else if (mode[0] == 2) {
                        ops.volumeBy(dy - UiCard.dp(v.getContext(), 40));
                    } else if (mode[0] == 3) {
                        long dur = ops.playerDurationMs();
                        long delta = (long) ((dx / Math.max(1f, root.getWidth())) * 120000L);
                        long to = Math.max(0, Math.min(dur > 0 ? dur : Long.MAX_VALUE, startPos[0] + delta));
                        previewTo[0] = to;
                        ops.scrubPreview(to, delta);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.removeCallbacks(holdStart);
                    if (mode[0] == 4) {
                        if (e.getActionMasked() == MotionEvent.ACTION_UP) hold[0].release();
                        else hold[0].cancel();
                        mode[0] = 0;
                        return true;
                    }
                    if (mode[0] == 3 && previewTo[0] >= 0) ops.scrubCommit(previewTo[0]);
                    if (mode[0] != 0) ops.hideGesturePills();
                    mode[0] = 0;
                    return true;
                default:
                    return false;
            }
        });
    }

    /** Open (or re-center) the radial wheel on the player root. */
    private static void openRadial(Activity a, FrameLayout root, Ops ops,
                                   float pressX, float pressY, float fingerX, float fingerY) {
        try {
            CinemaRadialMenu.Item[] items = ops == null ? null : ops.radialItems();
            if (items == null || items.length == 0) return;
            root.post(() -> {
                try {
                    CinemaRadialMenu.open(a, root, items, (id, label) -> {
                        try { ops.onRadialAction(id, label); } catch (Throwable t) {
                            Diag.w("radial", "action: " + t);
                        }
                    }, pressX, pressY, fingerX, fingerY);
                } catch (Throwable t) {
                    Diag.w("radial", "open: " + t);
                }
            });
        } catch (Throwable t) {
            Diag.w("radial", "open: " + t);
        }
    }

    // ── the gesture feedback views (built once by the host) ───────────────────

    /**
     * The live scrub pill: "01:24 / 10:34 (+00:15)" — the centre-top floating
     * text nextplayer renders, with the delta signed and tabular.
     */
    static TextView scrubPill(Activity a) {
        TextView t = pill(a, 13f);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL), Typeface.BOLD);
        return t;
    }

    /** The pinch aspect pill: "Fit" / "Fill (Zoom)". */
    static TextView aspectPill(Activity a) {
        return pill(a, 13f);
    }

    private static TextView pill(Activity a, float sp) {
        TextView t = new TextView(a);
        t.setTextColor(Color.WHITE);
        t.setTextSize(sp);
        t.setGravity(Gravity.CENTER);
        t.setPadding(UiCard.dp(a, 16), UiCard.dp(a, 9), UiCard.dp(a, 16), UiCard.dp(a, 9));
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xD91B2432);
        g.setCornerRadius(UiCard.dp(a, 16));
        g.setStroke(UiCard.dp(a, 1), 0x33FFFFFF);
        t.setBackground(g);
        t.setVisibility(View.GONE);
        t.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return t;
    }

    // ═══════════════════════════════════════════════════════════════════════
    // v3.5.0.a — THE SPEED RULER CAPSULE (the top frosted ruler: the 10 stops,
    // tick marks, the live speed, the detent flash; zero blur — Guardrail #5).
    // ═══════════════════════════════════════════════════════════════════════
    static final class SpeedRuler extends android.view.View {
        private float speed = 1f;
        private float detent;                 // 1 → 0 flash on each stepped change
        private int direction;
        private boolean throttling;
        private final Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint big = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF cap = new RectF();

        SpeedRuler(Activity a) {
            super(a);
            setVisibility(View.GONE);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            big.setColor(Color.WHITE);
            big.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            big.setTextSize(UiCard.sp(a, 21f));
            dim.setColor(0x66FFFFFF);
            dim.setTextSize(UiCard.sp(a, 10.5f));
        }

        void show(float s) {
            speed = s;
            setVisibility(View.VISIBLE);
            setAlpha(0f);
            animate().cancel();
            animate().alpha(1f).setDuration(130)
                    .setInterpolator(new DecelerateInterpolator(1.4f)).start();
            invalidate();
        }

        void hide() {
            animate().cancel();
            animate().alpha(0f).setDuration(120)
                    .withEndAction(() -> setVisibility(View.GONE)).start();
        }

        void setSpeed(float s, boolean stepped) {
            speed = s;
            if (stepped) detent = 1f;
            invalidate();
        }

        void setAdjust(HoldGesture.Adjust adjust, int dir) {
            throttling = adjust == HoldGesture.Adjust.THROTTLE;
            direction = dir;
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            try {
                if (detent > 0) {
                    detent = Math.max(0, detent - 0.16f);
                    postInvalidateOnAnimation();
                }
                final int w = getWidth(), h = getHeight();
                // the frosted capsule (flat dark glass, hairline rim)
                tick.setStyle(Paint.Style.FILL);
                tick.setColor(0xE60E1622);
                cap.set(0, 0, w, h);
                c.drawRoundRect(cap, h * 0.34f, h * 0.34f, tick);
                tick.setStyle(Paint.Style.STROKE);
                tick.setStrokeWidth(1);
                tick.setColor(0x2EFFFFFF);
                c.drawRoundRect(cap, h * 0.34f, h * 0.34f, tick);

                // the 10 stops
                float padX = h * 0.9f;
                float usable = w - padX * 2;
                float cy = h * 0.62f;
                int cur = HoldGesture.stopIndex(speed);
                for (int i = 0; i < HoldGesture.SPEED_STOPS.length; i++) {
                    float x = padX + usable * i / (HoldGesture.SPEED_STOPS.length - 1f);
                    boolean on = i == cur;
                    float th = on ? h * 0.26f : h * 0.13f;
                    float tw = on ? UiCard.dp(getContext(), 3.2f) : UiCard.dp(getContext(), 1.6f);
                    tick.setStyle(Paint.Style.FILL);
                    // the detent flash: the tick just crossed blazes bright
                    int color = on ? 0xFF7DD3FC : 0x59FFFFFF;
                    if (on && detent > 0) color = 0xFFFFFFFF;
                    tick.setColor(color);
                    c.drawRoundRect(x - tw / 2, cy - th, x + tw / 2, cy + th,
                            tw / 2, tw / 2, tick);
                    // the neighbouring labels
                    if (i == 0 || i == HoldGesture.SPEED_STOPS.length - 1 || on
                            || Math.abs(i - cur) == 1) {
                        dim.setColor(on ? 0xFFFFFFFF : 0x66FFFFFF);
                        String lbl = String.format(java.util.Locale.US,
                                "%.2g", HoldGesture.SPEED_STOPS[i]);
                        float lw = dim.measureText(lbl);
                        c.drawText(lbl, x - lw / 2, h * 0.92f, dim);
                    }
                }
                // the live speed above the ticks
                String s = String.format(java.util.Locale.US, "%.2gx", speed);
                float sw = big.measureText(s);
                float bx = padX + usable * cur / (HoldGesture.SPEED_STOPS.length - 1f);
                bx = Math.max(sw / 2 + 6, Math.min(w - sw / 2 - 6, bx));
                big.setColor(Color.WHITE);
                c.drawText(s, bx - sw / 2, h * 0.40f, big);
                // the hint line (HOLD state vs throttle)
                dim.setColor(0x80FFFFFF);
                String hint = throttling
                        ? (direction < 0 ? "◀ slower" : "faster ▶")
                        : "slide to change speed · pull down to lock · up for actions";
                float hw = dim.measureText(hint);
                c.drawText(hint, w / 2f - hw / 2, h * 0.085f + UiCard.sp(getContext(), 8f), dim);
            } catch (Throwable ignored) { }
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // v3.5.0.a — THE LOCK ZONE (the glowing bottom circle that fills as the
    // finger pulls down; ARMED at the full pull).
    // ═══════════════════════════════════════════════════════════════════════
    static final class LockZone extends android.view.View {
        private float progress;
        private boolean armed, wasArmed;
        private float speed = 1f;
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();

        LockZone(Activity a) {
            super(a);
            setVisibility(View.GONE);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            text.setColor(Color.WHITE);
            text.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            text.setTextSize(UiCard.sp(a, 13f));
        }

        boolean wasArmed() { boolean v = wasArmed; wasArmed = armed; return v; }

        void show(float s) {
            speed = s;
            progress = 0;
            armed = false;
            wasArmed = false;
            setVisibility(View.VISIBLE);
            setAlpha(0f);
            animate().cancel();
            animate().alpha(1f).setDuration(120).start();
            invalidate();
        }

        void hide() {
            animate().cancel();
            animate().alpha(0f).setDuration(100)
                    .withEndAction(() -> setVisibility(View.GONE)).start();
        }

        void setSpeed(float s) { speed = s; invalidate(); }

        void setProgress(float p, boolean a) {
            progress = p;
            armed = a;
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            try {
                final int w = getWidth(), h = getHeight();
                float cx = w / 2f, cy = h * 0.62f;
                float r = Math.min(w, h) * 0.30f;
                // the plate
                fill.setStyle(Paint.Style.FILL);
                fill.setColor(armed ? 0x2E7DD3FC : 0xE60E1622);
                c.drawCircle(cx, cy, r, fill);
                // the progress ring
                ring.setStyle(Paint.Style.STROKE);
                ring.setStrokeWidth(UiCard.dp(getContext(), armed ? 4 : 3));
                ring.setStrokeCap(Paint.Cap.ROUND);
                ring.setColor(0x30FFFFFF);
                box.set(cx - r * 0.72f, cy - r * 0.72f, cx + r * 0.72f, cy + r * 0.72f);
                c.drawArc(box, 0, 360, false, ring);
                ring.setColor(armed ? 0xFF7DD3FC : 0xB37DD3FC);
                c.drawArc(box, -90, 360 * Math.max(0.02f, progress), false, ring);
                // the label
                String lbl = armed
                        ? String.format(java.util.Locale.US, "Release to lock %.2gx", speed)
                        : "Pull down to lock";
                float tw = text.measureText(lbl);
                text.setColor(armed ? 0xFF7DD3FC : Color.WHITE);
                c.drawText(lbl, cx - tw / 2, cy + r * 1.55f, text);
            } catch (Throwable ignored) { }
        }
    }
}
