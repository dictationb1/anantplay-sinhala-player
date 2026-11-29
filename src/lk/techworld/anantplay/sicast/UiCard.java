package lk.techworld.anantplay.sicast;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.LinearLayout;

/**
 * v3.4.0 - ONE card surface for the whole app (the Mornye {@code AppContentCard} idea
 * translated to pure framework Java).
 *
 * <p>Every group, panel and sheet paints through here, so the Card-corner-radius,
 * Surface-style (flat / glass) and Border-alpha preferences reach EVERY surface at
 * once - the v3.2.0 bug where the radius setting changed nothing happened precisely
 * because each screen painted its own {@code dp(16)}.
 */
final class UiCard {

    private UiCard() { }

    /** A vertical card: the user's radius, surface style and hairline alpha. */
    static LinearLayout make(Context c, ThemeEngine.Palette p, SharedPreferences prefs) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        int[] radii = ThemeEngine.radii(AppPrefs.cardRadius(prefs));
        GlassSurface.apply(box, prefs, ThemeEngine.cardFill(p, AppPrefs.glass(prefs)), radii[0]);
        box.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14));
        return box;
    }

    /** The card background itself (also used by panels and sheets). */
    static GradientDrawable drawable(Context c, ThemeEngine.Palette p, SharedPreferences prefs) {
        GradientDrawable g = new GradientDrawable();
        boolean glass = AppPrefs.glass(prefs);
        g.setColor(ThemeEngine.cardFill(p, glass));
        int[] radii = ThemeEngine.radii(AppPrefs.cardRadius(prefs));
        g.setCornerRadius(dp(c, radii[0]));
        if (glass) g.setStroke(dp(c, 1), ThemeEngine.hairline(p, AppPrefs.borderAlpha(prefs)));
        else g.setStroke(0, 0);
        return g;
    }

    /** A sheet surface that follows the selected flat/glass surface style. */
    static GradientDrawable sheetDrawable(Context c, ThemeEngine.Palette p, SharedPreferences prefs) {
        GradientDrawable g = new GradientDrawable();
        boolean glass = AppPrefs.glass(prefs);
        g.setColor(ThemeEngine.cardFill(p, glass));
        g.setCornerRadii(new float[]{dp(c, 28), dp(c, 28), dp(c, 28), dp(c, 28), 0, 0, 0, 0});
        if (glass) g.setStroke(dp(c, 1), ThemeEngine.hairline(p, AppPrefs.borderAlpha(prefs)));
        else g.setStroke(0, 0);
        return g;
    }

    /**
     * The expressive press: a 0.985 scale that returns on release. Honours the Motion
     * toggle, so a battery- or accessibility-minded user gets an instant, still state.
     */
    static void press(View v, SharedPreferences prefs) {
        if (v == null || !AppPrefs.motionEnabled(prefs)) return;
        v.setOnTouchListener((view, e) -> {
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    view.animate().scaleX(0.985f).scaleY(0.985f)
                        .setDuration(UiTokens.MOTION_FAST).start();
                    break;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    view.animate().scaleX(1f).scaleY(1f)
                        .setDuration(UiTokens.MOTION_FAST).start();
                    break;
                default:
                    break;
            }
            return false;      // never consume: the click must still fire
        });
    }

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static float sp(Context c, float v) {
        return v * c.getResources().getDisplayMetrics().scaledDensity;
    }

    /**
     * v3.5.0.a — the haptic detents of the speed ruler / radial wheel / lock
     * zone. kind: 0 = CLOCK_TICK (one ruler stop), 1 = the soft radial item
     * tick, 2 = LONG_PRESS (the lock ARMED). Never throws, never needs the
     * VIBRATE permission (view haptics ride the input pipeline).
     */
    static void haptic(Context c, int kind) {
        try {
            View host = new View(c);   // a bare view is enough to perform feedback
            int constant = kind == 2
                    ? android.view.HapticFeedbackConstants.LONG_PRESS
                    : android.view.HapticFeedbackConstants.CLOCK_TICK;
            host.performHapticFeedback(constant);
        } catch (Throwable ignored) { }
    }

    /** v3.5.0.a — haptics against a REAL view when the host has one (cheaper). */
    static void haptic(View v, int kind) {
        try {
            if (v == null) { return; }
            int constant = kind == 2
                    ? android.view.HapticFeedbackConstants.LONG_PRESS
                    : android.view.HapticFeedbackConstants.CLOCK_TICK;
            v.performHapticFeedback(constant);
        } catch (Throwable ignored) { }
    }
}
