package lk.techworld.anantplay.sicast;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;

/*
 * v3.5.0.a — THE MORPHE-STYLE FLOATING RADIAL QUICK-ACTION WHEEL.
 *
 * The fan geometry and the angle-hysteresis selection are adapted (with full
 * attribution, GPL-3.0-only) from MorpheApp/morphe-patches
 * extensions/youtube/.../holdgesture/RadialLayout.java (PR #5134), widened
 * from 5 to 7 arc slots for AnantPlay's action set:
 *
 *   Loop video · Save frame · Video Effects · Ghost Mode ·
 *   Lock screen · Subtitles · Tracks / Quality
 *
 * The wheel is a PASSIVE full-screen overlay: the finger never leaves the
 * video surface (CinemaGestures owns the touch stream and pumps finger(x, y)
 * into this view), so the drag that OPENED the wheel is the same drag that
 * points at an action — release runs it. Zero blur, zero RenderEffect
 * backdrop sampling (Guardrail #5): the discs are cheap gradient fills, the
 * glow is a two-stop RadialGradient, and the whole view is GONE the moment
 * the gesture ends (0% GPU at rest).
 */
final class CinemaRadialMenu extends View {

    /** One action in the wheel. */
    static final class Item {
        final String id;
        final int glyph;
        final String label;
        Item(String id, int glyph, String label) {
            this.id = id; this.glyph = glyph; this.label = label;
        }
    }

    interface Listener {
        /** Runs on release when an item is hovered (main thread). */
        void onRadialAction(String id, String label);
    }

    // ── the fan geometry (dp; Morphe's RadialLayout constants, widened) ──────
    // v3.5.0.a Phase 3 — extended for the 9-item roster (A-B Loop + Replay
    // Slower joined the wheel): index 8 = 196° keeps the fan inside the upper
    // arc while the widest roster still fits.
    private static final float[] SPREAD_DEGREES = {0, 0, 70, 115, 145, 170, 182, 190, 196};
    private static final float RADIUS_FAR = 104;
    private static final float RADIUS = 72;
    private static final float RADIUS_STEP = 8;
    private static final float RADIUS_OF_HEIGHT = 0.34f;
    private static final float MIN_SCALE = 0.75f;
    private static final float ITEM_RADIUS = 22;
    private static final float ITEM_RADIUS_SELECTED = 27;
    private static final float EDGE_MARGIN = 6;
    private static final float CENTER_EDGE_MARGIN = 28;
    private static final float SELECT_ENTER = 44;
    private static final float SELECT_LEAVE = 36;
    private static final float SELECT_MOVE = 14;
    private static final float SELECT_BEYOND_FAN = (float) Math.toRadians(35);
    private static final float SELECT_KEEP = (float) Math.toRadians(6);
    private static final float TILT_STEP = (float) Math.toRadians(5);
    private static final int TILT_STEPS = 18;
    private static final int TILT_STEPS_FAR = 6;
    private static final int FULL_TURN_STEPS = 72;
    private static final float UP = (float) -Math.PI / 2;
    private static final float DOWN = (float) Math.PI / 2;
    private static final long REVEAL_MS = 140;

    private final Item[] items;
    private final Listener listener;
    private final float[] itemX, itemY, itemAngle;
    private final float centerX, centerY, scale;
    private final float openX, openY;
    private final Drawable[] glyphs;
    private final Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF tmp = new RectF();
    private int selected = -1;
    private float reveal = 0f;
    private ValueAnimator animator;

    private CinemaRadialMenu(Activity a, Item[] items, Listener listener,
                             float pressX, float pressY, float fingerX, float fingerY,
                             float left, float top, float right, float bottom) {
        super(a);
        this.items = items;
        this.listener = listener;
        this.glyphs = new Drawable[items.length];
        for (int i = 0; i < items.length; i++) {
            glyphs[i] = UiIcons.tinted(a, items[i].glyph, Color.WHITE, 22);
        }
        final int count = items.length;
        float[] x = new float[count], y = new float[count];
        this.scale = Math.max(MIN_SCALE, Math.min(1f,
                (bottom - top) * RADIUS_OF_HEIGHT / RADIUS));
        final float spread = (float) Math.toRadians(
                SPREAD_DEGREES[Math.min(count, SPREAD_DEGREES.length - 1)]);
        final float inset = (ITEM_RADIUS_SELECTED + EDGE_MARGIN) * scale;
        final Fit fit = new Fit(left + inset, top + inset, right - inset, bottom - inset,
                spread, count);

        final float pressCenterX = clampCenter(pressX, left, right);
        final float pressCenterY = clampCenter(pressY, top, bottom);
        boolean upward = false;
        for (float radius = RADIUS_FAR; radius >= RADIUS && !upward; radius -= RADIUS_STEP) {
            fit.radius = radius * scale;
            upward = fit.find(pressCenterX, pressCenterY, true,
                    radius > RADIUS ? TILT_STEPS_FAR : TILT_STEPS);
        }
        if (!upward) {
            final float fingerCenterX = clampCenter(fingerX, left, right);
            final float fingerCenterY = clampCenter(fingerY, top, bottom);
            if (!fit.find(fingerCenterX, fingerCenterY, false, TILT_STEPS)) {
                fit.best(pressCenterX, pressCenterY);
            }
        }
        fit.orderFromTheLeft();
        this.centerX = fit.centerX;
        this.centerY = fit.centerY;
        this.itemX = fit.x;
        this.itemY = fit.y;
        this.openX = fingerX;
        this.openY = fingerY;
        this.itemAngle = new float[count];
        for (int i = 0; i < count; i++) {
            itemAngle[i] = (float) Math.atan2(itemY[i] - centerY, itemX[i] - centerX);
        }
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        setClickable(false);
        setFocusable(false);
    }

    // ── lifecycle ─────────────────────────────────────────────────────────────

    /** Mount + reveal the wheel around the press point. Returns the mounted view. */
    static CinemaRadialMenu open(Activity a, FrameLayout root, Item[] items, Listener listener,
                                 float pressX, float pressY, float fingerX, float fingerY) {
        CinemaRadialMenu m = new CinemaRadialMenu(a, items, listener, pressX, pressY,
                fingerX, fingerY, 0, 0, root.getWidth(), root.getHeight());
        root.addView(m, new FrameLayout.LayoutParams(-1, -1, Gravity.TOP | Gravity.START));
        m.setAlpha(0f);
        m.animate().alpha(1f).setDuration(REVEAL_MS).start();
        m.animator = ValueAnimator.ofFloat(0f, 1f);
        m.animator.setDuration(REVEAL_MS);
        m.animator.addUpdateListener(an -> { m.reveal = (float) an.getAnimatedValue(); m.invalidate(); });
        m.animator.start();
        return m;
    }

    /** Finger moved while the wheel is open (the gesture engine pumps this). */
    void finger(float x, float y) {
        final int next = select(x, y, selected);
        if (next != selected) {
            selected = next;
            if (next >= 0) UiCard.haptic(getContext(), 1);   // a soft tick per item entry
            invalidate();
        }
    }

    /** The finger left the screen: run the hovered action (if any) and unmount. */
    void release() {
        final int run = selected;
        final Item it = run >= 0 && run < items.length ? items[run] : null;
        dismiss();
        if (it != null && listener != null) {
            try { listener.onRadialAction(it.id, it.label); } catch (Throwable t) {
                Diag.w("radial", "action " + it.id + ": " + t);
            }
        }
    }

    /** Cancel (touch stolen / lock engaged) — never runs an action. */
    void cancel() { dismiss(); }

    private void dismiss() {
        if (animator != null) { animator.cancel(); animator = null; }
        animate().cancel();
        animate().alpha(0f).setDuration(90)
                .withEndAction(() -> {
                    try {
                        FrameLayout p = (FrameLayout) getParent();
                        if (p != null) p.removeView(this);
                    } catch (Throwable ignored) { }
                }).start();
    }

    // ── the Morphe selection math (angle hysteresis, verbatim-adapted) ───────

    private int select(float x, float y, int current) {
        final float dx = x - centerX;
        final float dy = y - centerY;
        final float reach = (current >= 0 ? SELECT_LEAVE : SELECT_ENTER) * scale;
        if (dx * dx + dy * dy < reach * reach) return -1;
        if (current < 0) {
            final float moved = SELECT_MOVE * scale;
            if ((x - openX) * (x - openX) + (y - openY) * (y - openY) < moved * moved) return -1;
        }
        final float angle = (float) Math.atan2(dy, dx);
        int best = -1;
        float bestOff = SELECT_BEYOND_FAN;
        for (int i = 0; i < itemAngle.length; i++) {
            final float off = angleBetween(angle, itemAngle[i]);
            if (off <= bestOff) { best = i; bestOff = off; }
        }
        if (current >= 0 && current < itemAngle.length && best != current) {
            final float currentOff = angleBetween(angle, itemAngle[current]);
            if (currentOff <= SELECT_BEYOND_FAN + SELECT_KEEP
                    && (best < 0 || currentOff - bestOff < SELECT_KEEP)) return current;
        }
        return best;
    }

    private static float angleBetween(float a, float b) {
        float difference = Math.abs(a - b) % (float) (2 * Math.PI);
        if (difference > Math.PI) difference = (float) (2 * Math.PI) - difference;
        return difference;
    }

    private static float clampCenter(float value, float from, float to) {
        if (to - from < 2 * CENTER_EDGE_MARGIN) return (from + to) / 2;
        return Math.max(from + CENTER_EDGE_MARGIN, Math.min(to - CENTER_EDGE_MARGIN, value));
    }

    // ── drawing (gradient discs + glow + pill tooltip; zero blur passes) ─────

    @Override protected void onDraw(Canvas canvas) {
        try {
            final float s = scale * (0.7f + 0.3f * reveal);
            for (int i = 0; i < items.length; i++) {
                final boolean on = i == selected;
                final float r = (on ? ITEM_RADIUS_SELECTED : ITEM_RADIUS) * s;
                final float cx = centerX + (itemX[i] - centerX) * (0.55f + 0.45f * reveal);
                final float cy = centerY + (itemY[i] - centerY) * (0.55f + 0.45f * reveal);

                // the soft outer glow (two-stop radial gradient — no blur pass)
                glow.setShader(new RadialGradient(cx, cy, r * 2.1f,
                        new int[]{0x467DD3FC, 0x00000000}, new float[]{0.55f, 1f},
                        Shader.TileMode.CLAMP));
                canvas.drawCircle(cx, cy, r * 2.1f, glow);

                // the frosted disc (zero-overdraw dark glass, Guardrail #5)
                disc.setShader(new RadialGradient(cx - r * 0.3f, cy - r * 0.4f, r * 1.6f,
                        on ? new int[]{0xFF24405E, 0xFF101A2C}
                           : new int[]{0xFF1B2432, 0xFF0E1622},
                        new float[]{0f, 1f}, Shader.TileMode.CLAMP));
                tmp.set(cx - r, cy - r, cx + r, cy + r);
                canvas.drawOval(tmp, disc);

                // the rim: hairline + the active accent ring
                ring.setStyle(Paint.Style.STROKE);
                ring.setStrokeWidth(UiCard.dp(getContext(), on ? 2 : 1));
                ring.setColor(on ? 0xFF7DD3FC : 0x3DFFFFFF);
                canvas.drawOval(tmp, ring);

                // the glyph
                Drawable g = glyphs[i];
                if (g != null) {
                    int gs = UiCard.dp(getContext(), on ? 23 : 20);
                    g.setBounds((int) (cx - gs / 2f), (int) (cy - gs / 2f),
                            (int) (cx + gs / 2f), (int) (cy + gs / 2f));
                    g.setAlpha((int) (255 * Math.min(1f, reveal + 0.25f)));
                    g.draw(canvas);
                }

                // the dynamic pill tooltip over the hovered item
                if (on) {
                    String label = items[i].label;
                    labelText.setTextSize(UiCard.sp(getContext(), 12.5f));
                    float textW = labelText.measureText(label);
                    float padH = UiCard.dp(getContext(), 12);
                    float pillW = textW + padH * 2;
                    float pillH = UiCard.dp(getContext(), 30);
                    float px = Math.max(pillW / 2 + 4, Math.min(getWidth() - pillW / 2 - 4, cx));
                    float py = Math.max(pillH + 4, cy - r - pillH * 0.75f);
                    labelBg.setColor(0xE6101A2C);
                    tmp.set(px - pillW / 2, py - pillH / 2, px + pillW / 2, py + pillH / 2);
                    canvas.drawRoundRect(tmp, pillH / 2, pillH / 2, labelBg);
                    ring.setStrokeWidth(UiCard.dp(getContext(), 1));
                    ring.setColor(0x337DD3FC);
                    canvas.drawRoundRect(tmp, pillH / 2, pillH / 2, ring);
                    labelText.setColor(Color.WHITE);
                    canvas.drawText(label, px - textW / 2,
                            py + labelText.getTextSize() * 0.35f, labelText);
                }
            }
        } catch (Throwable ignored) { }
    }

    @Override protected void onDetachedFromWindow() {
        if (animator != null) animator.cancel();
        super.onDetachedFromWindow();
    }

    // ── the fan fitter (Morphe's Fit, adapted) ───────────────────────────────

    private static final class Fit {
        final float left, top, right, bottom, spread;
        final float[] x, y;
        float radius, centerX, centerY;

        Fit(float left, float top, float right, float bottom, float spread, int count) {
            this.left = left; this.top = top; this.right = right; this.bottom = bottom;
            this.spread = spread;
            x = new float[count]; y = new float[count];
        }

        boolean find(float centerX, float centerY, boolean upward, int tiltSteps) {
            this.centerX = centerX; this.centerY = centerY;
            final float direction = upward ? UP : DOWN;
            final int inward = (centerX < (left + right) / 2) == upward ? 1 : -1;
            for (int step = 0; step <= tiltSteps; step++) {
                if (place(direction + inward * step * TILT_STEP) == 0) return true;
                if (step > 0 && place(direction - inward * step * TILT_STEP) == 0) return true;
            }
            return false;
        }

        void best(float centerX, float centerY) {
            this.centerX = centerX; this.centerY = centerY;
            float bestDirection = UP, bestMoveX = 0, bestMoveY = 0, least = Float.MAX_VALUE;
            for (int step = 0; step < FULL_TURN_STEPS; step++) {
                final float direction = UP + step * TILT_STEP;
                place(direction);
                final float moveX = moveInside(x, left, right);
                final float moveY = moveInside(y, top, bottom);
                final float distance = (float) Math.hypot(moveX, moveY);
                if (distance < least) {
                    least = distance; bestDirection = direction; bestMoveX = moveX; bestMoveY = moveY;
                }
            }
            place(bestDirection);
            centerX += bestMoveX;
            centerY += bestMoveY;
            this.centerX = centerX; this.centerY = centerY;
            for (int i = 0; i < x.length; i++) {
                x[i] = left > right ? (left + right) / 2
                        : Math.max(left, Math.min(right, x[i] + bestMoveX));
                y[i] = top > bottom ? (top + bottom) / 2
                        : Math.max(top, Math.min(bottom, y[i] + bestMoveY));
            }
        }

        private static float moveInside(float[] positions, float from, float to) {
            float lowest = Float.MAX_VALUE, highest = -Float.MAX_VALUE;
            for (float p : positions) { lowest = Math.min(lowest, p); highest = Math.max(highest, p); }
            if (highest - lowest > to - from) return 10 * (highest - lowest);
            return lowest < from ? from - lowest : highest > to ? to - highest : 0;
        }

        void orderFromTheLeft() {
            final int last = x.length - 1;
            final boolean sideways = Math.abs(x[0] - x[last]) < 1;
            if (sideways ? y[0] <= y[last] : x[0] < x[last]) return;
            for (int i = 0; i < last - i; i++) {
                final float sx = x[i]; x[i] = x[last - i]; x[last - i] = sx;
                final float sy = y[i]; y[i] = y[last - i]; y[last - i] = sy;
            }
        }

        private float place(float direction) {
            final int count = x.length;
            float outside = 0;
            for (int i = 0; i < count; i++) {
                final float angle = count == 1 ? direction
                        : direction + spread * (i / (float) (count - 1) - 0.5f);
                x[i] = centerX + radius * (float) Math.cos(angle);
                y[i] = centerY + radius * (float) Math.sin(angle);
                outside += Math.max(0, left - x[i]) + Math.max(0, x[i] - right)
                        + Math.max(0, top - y[i]) + Math.max(0, y[i] - bottom);
            }
            return outside;
        }
    }
}
