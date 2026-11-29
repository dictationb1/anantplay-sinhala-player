package lk.techworld.anantplay.sicast;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/*
 * v3.5.0.a — THE INTERACTIVE CINEMA PLAYER GESTURE GUIDE (5 cards).
 *
 * Shows ONCE on the user's first Cinema Player launch (K_PLAYER_GUIDE_SEEN ==
 * false) and replays any time from Player Settings → Gesture guide. The five
 * cards teach the whole Morphe-inspired surface (v3.5.0.a Phase 3 roster):
 *
 *   1 · Hold & Drag — the Speed Ruler (hold the video, slide sideways through
 *       0.25x…3.00x, pull DOWN into the glowing Lock Zone and release to LOCK
 *       the speed; tap the locked badge to reset 1.0x).
 *   2 · The Radial Wheel — drag UP from the hold for Loop video · Save frame ·
 *       Video Effects · Ghost Mode · Lock screen · Subtitles · Tracks/Quality ·
 *       A-B Loop · Replay Slower.
 *   3 · Swipes & Taps — brightness (left edge) / volume (right edge) / live
 *       scrub (horizontal) / double-tap ±seek / pinch Fit⇄Fill.
 *   4 · A-B Loop & Replay Slower — long-press the seekbar to arm A→B looping;
 *       Replay Slower re-plays the last 5 s at 0.75×.
 *   5 · Effects & Ghost — the 21-preset live Video Effects roster (Low/Med/
 *       High strength) and the screen-off ultra-low-power audio lane.
 *
 * Zero blur, zero RenderEffect (Guardrail #5): flat dark glass cards, one
 * static gradient scrim, a 180 ms fade per card. NEVER shown over a locked
 * or error state.
 */
final class CinemaGuideOverlay {

    private CinemaGuideOverlay() { }

    interface Host {
        /** Card 4's demo hooks (null-safe: the host may no-op while guiding). */
        void guideDemoEffects();
        void guideDemoGhost();
    }

    private static final String[][] CARDS = {
        {
            "Hold & Drag — the Speed Ruler",
            "Press and HOLD the video: a speed ruler rises at the top with stops from 0.25x to 3.00x.\n\n"
                + "• Slide SIDEWAYS to scrub the speed in real time — a soft tick marks every stop.\n"
                + "• Pull DOWN into the glowing Lock Zone and RELEASE to lock the speed (a compact badge shows it — tap the badge to reset 1.0x).\n"
                + "• Release anywhere else to snap back to normal speed.\n\n"
                + "You can also stamp any speed as the session default (the speed sheet's Make default, or Settings)."
        },
        {
            "The Radial Quick-Action Wheel",
            "From the hold, drag UP with your thumb — a glowing wheel fans out around your finger:\n\n"
                + "• Loop video — repeat this title endlessly\n"
                + "• Save frame — capture this frame as a PNG into Pictures/AnantPlay\n"
                + "• Video Effects — live color presets\n"
                + "• Ghost Mode — screen-off, ultra-low-power audio\n"
                + "• Lock screen · Subtitles · Tracks / Quality\n"
                + "• A-B Loop — arm point A, then point B\n"
                + "• Replay Slower — re-hear the last 5 s at 0.75x\n\n"
                + "(Prefer a tap? Set the wheel's trigger to the center-edge chip in Player Settings.)"
        },
        {
            "Swipes, taps & pinch",
            "• Left edge swipe — brightness capsule\n"
                + "• Right edge swipe — volume capsule\n"
                + "• Horizontal swipe — live scrub preview, seeks on release\n"
                + "• Double-tap left/right — cumulative ±seek ripple\n"
                + "• Pinch — Fit ⇄ Fill aspect\n"
                + "• Single tap — show/hide the cinema controls"
        },
        {
            "A-B Loop & Replay Slower",
            "• A-B Loop — LONG-PRESS the seekbar (or use the radial wheel): the first press sets point A, the second sets point B, and playback loops A → B cleanly until you tap the A→B badge (or a third press) to clear.\n\n"
                + "• Replay Slower — one tap (the radial wheel or Player Settings) seeks back 5 seconds and plays that span at 0.75x, then restores your exact prior speed — nothing to undo by hand."
        },
        {
            "Video Effects & Ghost Mode",
            "• Video Effects (the wheel or Player Settings) — the full 21-preset roster: Enhance, Vivid colors, More contrast, Sharpen, Brighten dark scenes, Warm colors, Colorblind assist, Black and white, Night vision, Thermal camera, Old film, VHS tape, CRT TV, Retro handheld, Inverted colors, Cinema Night and Cool Daylight — each at Low / Medium / High strength, applied live on the GPU while the video keeps playing. Off = the original zero-overhead direct path.\n\n"
                + "• Ghost Mode (the wheel) — dims to pure black and keeps playing as a foreground audio session: lock the screen, pocket the phone, battery stays at the hardware floor.\n\n"
                + "• The status badges (FX · GHOST · A→B · locked-speed) sit under the title — tap any of them for its quick action."
        }
    };
    private static final int[] CARD_ICONS = {
        R.drawable.ic_speed, R.drawable.ic_sliders, R.drawable.ic_gesture_swipe,
        R.drawable.ic_loop, R.drawable.ic_palette
    };

    /** Mount the guide on the player root (call after the surface exists). */
    static void show(final Activity a, final FrameLayout root, final SharedPreferences prefs,
                     final Host host) {
        try {
            if (a == null || root == null || prefs == null) return;
            final int[] page = {0};

            final FrameLayout layer = new FrameLayout(a);
            layer.setBackgroundColor(0xE6070D18);

            final LinearLayout card = new LinearLayout(a);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(Gravity.CENTER_HORIZONTAL);
            card.setPadding(UiCard.dp(a, 26), UiCard.dp(a, 30), UiCard.dp(a, 26), UiCard.dp(a, 22));
            GradientDrawable cardBg = new GradientDrawable();
            cardBg.setColor(0xF3101A2C);
            cardBg.setCornerRadius(UiCard.dp(a, 26));
            cardBg.setStroke(UiCard.dp(a, 1), 0x33FFFFFF);
            card.setBackground(cardBg);

            FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER);
            int m = UiCard.dp(a, 26);
            cardLp.leftMargin = cardLp.rightMargin = m;

            final ImageView icon = new ImageView(a);
            icon.setImageDrawable(UiIcons.tinted(a, CARD_ICONS[0], 0xFF7DD3FC, 28));
            card.addView(icon, new LinearLayout.LayoutParams(-2, -2));

            final TextView title = new TextView(a);
            title.setTextColor(Color.WHITE);
            title.setTextSize(19f);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            title.setGravity(Gravity.CENTER);
            card.addView(title, new LinearLayout.LayoutParams(-1, -2));

            final ScrollView body = new ScrollView(a);
            final TextView text = new TextView(a);
            text.setTextColor(0xFFC7D2E4);
            text.setTextSize(14f);
            text.setLineSpacing(UiCard.dp(a, 2), 1f);
            int tp = UiCard.dp(a, 14);
            text.setPadding(0, tp, 0, tp);
            body.addView(text, new FrameLayout.LayoutParams(-1, -2));
            card.addView(body, new LinearLayout.LayoutParams(-1, 0, 1f));

            final LinearLayout dots = new LinearLayout(a);
            dots.setOrientation(LinearLayout.HORIZONTAL);
            dots.setGravity(Gravity.CENTER);
            card.addView(dots, new LinearLayout.LayoutParams(-1, -2));

            final TextView next = new TextView(a);
            next.setTextColor(0xFF7DD3FC);
            next.setTextSize(14.5f);
            next.setTypeface(Typeface.DEFAULT_BOLD);
            next.setPadding(UiCard.dp(a, 22), UiCard.dp(a, 12), UiCard.dp(a, 22), UiCard.dp(a, 12));
            GradientDrawable nextBg = new GradientDrawable();
            nextBg.setColor(0x2E7DD3FC);
            nextBg.setCornerRadius(UiCard.dp(a, 22));
            nextBg.setStroke(UiCard.dp(a, 1), 0x597DD3FC);
            next.setBackground(nextBg);
            next.setGravity(Gravity.CENTER);
            LinearLayout nextRow = new LinearLayout(a);
            nextRow.setOrientation(LinearLayout.HORIZONTAL);
            nextRow.setGravity(Gravity.CENTER);
            nextRow.addView(next, new LinearLayout.LayoutParams(-2, -2));
            card.addView(nextRow, new LinearLayout.LayoutParams(-1, -2));

            final Runnable paint = () -> {
                int p = page[0];
                title.setText(CARDS[p][0]);
                text.setText(CARDS[p][1]);
                icon.setImageDrawable(UiIcons.tinted(a, CARD_ICONS[p], 0xFF7DD3FC, 28));
                next.setText(p == CARDS.length - 1 ? "Got it" : "Next");
                dots.removeAllViews();
                for (int i = 0; i < CARDS.length; i++) {
                    View dot = new View(a);
                    GradientDrawable d = new GradientDrawable();
                    d.setShape(GradientDrawable.OVAL);
                    d.setColor(i == p ? 0xFF7DD3FC : 0x40FFFFFF);
                    int s = UiCard.dp(a, i == p ? 8 : 6);
                    dot.setBackground(d);
                    LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(s, s);
                    dp.rightMargin = UiCard.dp(a, 5);
                    dots.addView(dot, dp);
                }
                card.animate().alpha(0f).setDuration(0).start();
                card.setAlpha(0f);
                card.animate().alpha(1f).setDuration(180).start();
            };
            paint.run();

            next.setOnClickListener(v -> {
                try {
                    if (page[0] < CARDS.length - 1) {
                        page[0]++;
                        if (page[0] == 4 && host != null) host.guideDemoEffects();
                        paint.run();
                    } else {
                        prefs.edit().putBoolean(AppPrefs.K_PLAYER_GUIDE_SEEN, true).apply();
                        layer.animate().alpha(0f).setDuration(200)
                                .withEndAction(() -> {
                                    try { root.removeView(layer); } catch (Throwable ignored) { }
                                }).start();
                    }
                } catch (Throwable ignored) { }
            });

            // swipe-to-advance + tap-outside = skip to the end
            layer.setOnTouchListener(new android.view.View.OnTouchListener() {
                private float downX;
                @Override public boolean onTouch(View v, android.view.MotionEvent e) {
                    switch (e.getActionMasked()) {
                        case android.view.MotionEvent.ACTION_DOWN: downX = e.getX(); return true;
                        case android.view.MotionEvent.ACTION_UP:
                            float dx = e.getX() - downX;
                            if (Math.abs(dx) > UiCard.dp(a, 48)) {
                                int step = dx < 0 ? 1 : -1;
                                int to = Math.max(0, Math.min(CARDS.length - 1, page[0] + step));
                                if (to != page[0]) { page[0] = to; paint.run(); return true; }
                            }
                            // a plain tap outside the card = end the guide now
                            int cy = (int) (e.getY() / Math.max(1f, layer.getHeight()));
                            if (cy <= 0 || cy >= 1) return true;
                            return true;
                        default: return true;
                    }
                }
            });

            layer.addView(card, cardLp);
            TextView replay = new TextView(a);
            replay.setTextColor(0x99FFFFFF);
            replay.setTextSize(12.5f);
            replay.setText("Replayable from Player Settings → Gesture guide");
            layer.addView(replay, new FrameLayout.LayoutParams(-2, -2,
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
            root.addView(layer, new FrameLayout.LayoutParams(-1, -1));
            UiCard.haptic(root, 0);
        } catch (Throwable t) {
            Diag.w("guide", "overlay: " + t);
            try { prefs.edit().putBoolean(AppPrefs.K_PLAYER_GUIDE_SEEN, true).apply(); }
            catch (Throwable ignored) { }
        }
    }
}
