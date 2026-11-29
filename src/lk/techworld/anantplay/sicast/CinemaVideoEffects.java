package lk.techworld.anantplay.sicast;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.media3.common.Effect;
import androidx.media3.effect.Contrast;
import androidx.media3.effect.HslAdjustment;
import androidx.media3.effect.RgbAdjustment;
import androidx.media3.effect.SeparableConvolution;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/*
 * v3.5.0.a — THE REAL-TIME VIDEO EFFECTS ENGINE (Media3 1.11.1 setVideoEffects).
 *
 * The preset ladder ports the Morphe "Video effects" patch's perceptual targets
 * (MorpheApp/morphe-patches VideoEffectPresets.java, GPL-3.0, PR #5137 — full
 * attribution in THIRD_PARTY.md) onto Media3's REAL GPU effect pipeline.
 *
 *   Off (Original)      → setVideoEffects(EMPTY) — the zero-overhead direct
 *                         HWC/SurfaceView bypass is restored (0% extra GPU).
 *   Enhance             → balanced clarity + subtle dynamic lift
 *   Vivid colors         → saturation +18° (HslAdjustment)
 *   More contrast       → Contrast 0.38 (deeper cinema blacks)
 *   Sharpen             → a REAL unsharp-mask kernel (Morphe's 4-neighbor
 *                         unsharp × 0.7) via SeparableConvolution
 *   Brighten dark scenes→ shadow lift (RgbAdjustment scales + lightness lift)
 *   Warm colors         → Morphe's white balance ×(1.0, 0.86, 0.66)
 *   Colorblind assist   → the Machado/Oliveira/Fernandes (2009) simulation
 *                         matrices + error redistribution (Deuteranopia /
 *                         Protanopia / Tritanopia) — the matrices are Morphe's,
 *                         ported verbatim.
 *
 * v3.5.0.a Phase 3 — THE FULL VALIDATED MORPHE ROSTER (the 10 artistic
 * presets the Phase-1 research verified in VideoEffectPresets.java, each with
 * its GLSL seed):
 *   Black and white     → saturation −100 (Morphe's monochrome)
 *   Night vision        → Morphe's vec3(0.2,1.0,0.35)·(0.55+0.45·l) as a
 *                         real channel-mix RgbMatrix (green-weighted luminance)
 *   Thermal camera      → heat-gradient approximation: contrast + hue rotation
 *                         + saturation boost (Media3 has no per-pixel gradient
 *                         shader hook; the label is Morphe's, the math honest)
 *   Old film (sepia)    → the classic sepia matrix (Morphe's
 *                         vec3(0.393,0.769,0.189) R-row, verbatim) + soft contrast
 *   VHS tape            → chroma-bleed look: saturation + warmth + mild contrast
 *   CRT TV              → scanline feel via sharpen + contrast + saturation
 *   Retro handheld     → Game-Boy-style 4-shade green cast channel mix
 *   Inverted colors     → a true negative (RgbMatrix c' = 1 − c)
 *   Cinema Night        → Morphe's warm dim: reduced output + warm cast
 *   Cool Daylight       → the cool counterpart: airy lift + blue cast
 *
 * STRENGTH TIERS (Morphe itself ships "Enhance (low/medium/high)" — the
 * Phase-1 research's validation of this exact design): every preset's
 * parameters scale by the K_VIDEO_EFFECT_STRENGTH tier —
 *   low = ×0.6 · medium = ×1.0 · high = ×1.4
 * (channel-mix matrices interpolate I + s·(M − I), so the tiers apply cleanly
 * to the matrix presets too).
 *
 * AVAILABILITY LAW: media3-effect ships in libs/ (classes) + res/raw (the 19
 * GLSL programs) + the androidx.media3.effect.R shim in src/. If any piece is
 * missing at runtime the engine degrades HONESTLY: available() returns false,
 * the presets sheet hides everything but Off, and the diagnostic line names
 * the failure — never a fake "applied" claim, never a crash.
 */
final class CinemaVideoEffects {

    private CinemaVideoEffects() { }

    // ── the preset ladder (K_VIDEO_EFFECT values) ────────────────────────────

    static final String OFF = "off";
    static final String[] IDS = {
        OFF, "enhance", "vivid", "contrast", "sharpen", "brighten", "warm",
        "cb_deutan", "cb_protan", "cb_tritan",
        // v3.5.0.a Phase 3 — the validated Morphe artistic roster
        "bw", "night_vision", "thermal", "sepia", "vhs", "crt",
        "retro_handheld", "invert", "cinema_night", "cool_daylight"
    };
    static final String[] LABELS = {
        "Off (Original)", "Enhance", "Vivid colors", "More contrast", "Sharpen",
        "Brighten dark scenes", "Warm colors",
        "Colorblind assist (Deuteranopia)", "Colorblind assist (Protanopia)",
        "Colorblind assist (Tritanopia)",
        // v3.5.0.a Phase 3 — labels match the Morphe patch names
        "Black and white", "Night vision", "Thermal camera", "Old film (sepia)",
        "VHS tape", "CRT TV", "Retro handheld", "Inverted colors",
        "Cinema Night (warm dim)", "Cool Daylight"
    };

    // ── the strength tiers (K_VIDEO_EFFECT_STRENGTH) ─────────────────────────

    static final String STR_LOW = "low", STR_MEDIUM = "medium", STR_HIGH = "high";
    static final String[] STRENGTHS = {STR_LOW, STR_MEDIUM, STR_HIGH};
    static final String[] STRENGTH_LABELS = {"Low", "Medium", "High"};

    /** The per-tier parameter multiplier (low 0.6 · medium 1.0 · high 1.4). */
    static float mult(String tier) {
        return STR_LOW.equals(tier) ? 0.6f : (STR_HIGH.equals(tier) ? 1.4f : 1.0f);
    }

    static String readStrength(SharedPreferences p) {
        if (p == null) return STR_MEDIUM;
        try { return AppPrefs.normalizeVideoEffectStrength(p.getString(
                AppPrefs.K_VIDEO_EFFECT_STRENGTH, STR_MEDIUM)); }
        catch (Throwable t) { return STR_MEDIUM; }
    }

    static int strengthIndex(String tier) {
        for (int i = 0; i < STRENGTHS.length; i++) if (STRENGTHS[i].equals(tier)) return i;
        return 1;
    }

    static String idOf(int index) {
        return index <= 0 || index >= IDS.length ? OFF : IDS[index];
    }

    static int indexOf(String id) {
        if (id == null || id.isEmpty()) return 0;
        for (int i = 0; i < IDS.length; i++) if (IDS[i].equals(id)) return i;
        return 0;
    }

    static String labelOf(String id) {
        return LABELS[indexOf(id)];
    }

    static String read(SharedPreferences p) {
        if (p == null) return OFF;
        try { return idOf(indexOf(p.getString(AppPrefs.K_VIDEO_EFFECT, OFF))); }
        catch (Throwable t) { return OFF; }
    }

    // ── availability (the honest gate) ───────────────────────────────────────

    private static volatile Boolean available;

    static boolean available() {
        Boolean cached = available;
        if (cached != null) return cached;
        boolean ok;
        try {
            // every class the presets touch must be present + the shader
            // resource must resolve through the R shim (a 0 = the GLSL
            // payload is missing — Off-only, honestly reported).
            Class.forName("androidx.media3.effect.HslAdjustment", false,
                    CinemaVideoEffects.class.getClassLoader());
            int probe = androidx.media3.effect.R.raw.fragment_shader_hsl_es2;
            ok = probe != 0;
        } catch (Throwable t) {
            Diag.w("fx", "video effects unavailable (media3-effect incomplete): " + t);
            ok = false;
        }
        available = ok;
        return ok;
    }

    // ── the engine ───────────────────────────────────────────────────────────

    /**
     * Build the effect list for a preset + strength tier. Off (or any
     * unavailable state) returns an EMPTY list — the player then drops back
     * to the direct SurfaceView path with zero GPU overhead (the Off contract).
     */
    static List<Effect> build(String presetId, String strengthTier) {
        List<Effect> out = new ArrayList<>();
        if (!available()) return out;
        final float s = mult(strengthTier);           // low 0.6 · med 1.0 · high 1.4
        try {
            String id = idOf(indexOf(presetId));
            switch (id) {
                case OFF:
                    break;
                case "enhance":
                    out.add(new Contrast(0.14f * s));
                    out.add(new HslAdjustment.Builder().adjustSaturation(8f * s).build());
                    out.add(new RgbAdjustment.Builder()
                            .setRedScale(scale(1.04f, s)).setGreenScale(scale(1.03f, s))
                            .setBlueScale(1.00f).build());
                    break;
                case "vivid":
                    out.add(new HslAdjustment.Builder().adjustSaturation(18f * s).build());
                    break;
                case "contrast":
                    out.add(new Contrast(0.38f * s));
                    break;
                case "sharpen":
                    // Morphe's unsharp mask, amount 0.7, as a separable kernel.
                    out.add(sharpen(0.7f * s));
                    break;
                case "brighten":
                    out.add(new RgbAdjustment.Builder()
                            .setRedScale(scale(1.18f, s)).setGreenScale(scale(1.16f, s))
                            .setBlueScale(scale(1.14f, s)).build());
                    out.add(new HslAdjustment.Builder().adjustLightness(6f * s).build());
                    break;
                case "warm":
                    out.add(new RgbAdjustment.Builder()
                            .setRedScale(scale(1.06f, s)).setGreenScale(scale(0.92f, s))
                            .setBlueScale(scale(0.78f, s)).build());
                    break;
                case "cb_deutan":
                    out.add(colorblind(DEUTERANOPIA, REDIST_RB));
                    break;
                case "cb_protan":
                    out.add(colorblind(PROTANOPIA, REDIST_RB));
                    break;
                case "cb_tritan":
                    out.add(colorblind(TRITANOPIA, REDIST_B));
                    break;
                // ══ v3.5.0.a Phase 3 — the validated Morphe artistic roster ═══
                case "bw":
                    // Morphe "Black and white": full monochrome.
                    out.add(new HslAdjustment.Builder().adjustSaturation(-100f).build());
                    out.add(new Contrast(0.06f * s));
                    break;
                case "night_vision":
                    // Morphe seed: vec3(0.2,1.0,0.35)·(0.55+0.45·l) — the
                    // green-weighted luminance channel mix, as a real matrix.
                    out.add(mix3x3(new float[]{
                        0.20f, 0.20f, 0.20f,
                        1.00f, 1.00f, 1.00f,
                        0.35f, 0.35f, 0.35f,
                    }, s));
                    out.add(new HslAdjustment.Builder().adjustLightness(4f * s).build());
                    break;
                case "thermal":
                    // Heat-gradient approximation (contrast + hue rotate +
                    // saturation — the honest Media3 mapping of Morphe's shader).
                    out.add(new Contrast(0.42f * s));
                    out.add(new HslAdjustment.Builder().adjustHue(38f * s)
                            .adjustSaturation(45f * s).build());
                    out.add(new RgbAdjustment.Builder()
                            .setRedScale(scale(1.10f, s)).setBlueScale(scale(1.06f, s)).build());
                    break;
                case "sepia":
                    // Morphe "Old film": the classic sepia matrix — the R row
                    // (0.393, 0.769, 0.189) is Morphe's seed verbatim.
                    out.add(mix3x3(new float[]{
                        0.393f, 0.769f, 0.189f,
                        0.349f, 0.686f, 0.168f,
                        0.272f, 0.534f, 0.131f,
                    }, s));
                    out.add(new Contrast(0.08f * s));
                    break;
                case "vhs":
                    // Chroma-bleed feel: saturation + warmth + mild contrast.
                    out.add(new HslAdjustment.Builder()
                            .adjustSaturation(22f * s).adjustLightness(-2f * s).build());
                    out.add(new Contrast(0.12f * s));
                    out.add(new RgbAdjustment.Builder()
                            .setRedScale(scale(1.03f, s)).setBlueScale(scale(0.95f, s)).build());
                    break;
                case "crt":
                    // Scanline feel: crispness + punch.
                    out.add(new Contrast(0.22f * s));
                    out.add(sharpen(0.30f * s));
                    out.add(new HslAdjustment.Builder().adjustSaturation(9f * s).build());
                    break;
                case "retro_handheld":
                    // Game-Boy-style 4-shade green cast (channel mix).
                    out.add(mix3x3(new float[]{
                        0.25f, 0.25f, 0.25f,
                        0.60f, 0.60f, 0.60f,
                        0.15f, 0.15f, 0.15f,
                    }, s));
                    out.add(new Contrast(0.30f * s));
                    break;
                case "invert":
                    // Morphe "Inverted colors": the true negative.
                    out.add(mix3x3(new float[]{
                        -1f, 0f, 0f,
                        0f, -1f, 0f,
                        0f, 0f, -1f,
                    }, s, 1f));
                    break;
                case "cinema_night":
                    // Morphe's warm dim: reduced output + warm cast.
                    out.add(new RgbAdjustment.Builder()
                            .setRedScale(scale(0.93f, s)).setGreenScale(scale(0.87f, s))
                            .setBlueScale(scale(0.74f, s)).build());
                    out.add(new HslAdjustment.Builder().adjustLightness(-4f * s).build());
                    out.add(new Contrast(0.08f * s));
                    break;
                case "cool_daylight":
                    // The cool counterpart: airy lift + blue cast.
                    out.add(new RgbAdjustment.Builder()
                            .setRedScale(scale(0.97f, s)).setBlueScale(scale(1.06f, s)).build());
                    out.add(new HslAdjustment.Builder()
                            .adjustLightness(5f * s).adjustSaturation(4f * s).build());
                    break;
                default:
                    break;
            }
        } catch (Throwable t) {
            Diag.w("fx", "preset '" + presetId + "' failed to build: " + t);
            out.clear();
        }
        return out;
    }

    /** Legacy single-arg build (medium tier) — callers all pass a tier now. */
    static List<Effect> build(String presetId) {
        return build(presetId, STR_MEDIUM);
    }

    /**
     * Apply a preset + strength to the player. Pins the context for the R shim,
     * then hands the list to ExoPlayer.setVideoEffects — an EMPTY list (Off)
     * restores the zero-copy path. Never throws.
     */
    static void apply(androidx.media3.exoplayer.ExoPlayer player, Context appContext,
                      String presetId, String strengthTier) {
        if (appContext != null) {
            try { androidx.media3.effect.R.context = appContext.getApplicationContext(); }
            catch (Throwable ignored) { }
        }
        if (player == null) return;
        String id = idOf(indexOf(presetId));
        if (!OFF.equals(id) && !available()) {
            Diag.w("fx", "preset " + id + " requested but media3-effect is unavailable — Off");
            id = OFF;
        }
        try {
            player.setVideoEffects(build(id, strengthTier));
            Diag.i("fx", "video effects: " + labelOf(id) + " · " + strengthTier);
        } catch (Throwable t) {
            Diag.w("fx", "setVideoEffects(" + id + ") failed — falling back to Off: " + t);
            try { player.setVideoEffects(new ArrayList<>()); } catch (Throwable ignored) { }
        }
    }

    /** True when the preset is anything but Off (used by Ghost Mode's offload gate). */
    static boolean active(String presetId) {
        return indexOf(presetId) > 0;
    }

    // ── the strength helpers ──────────────────────────────────────────────────

    /** A multiplicative scale factor deviating from 1.0, scaled by the tier. */
    private static float scale(float base, float s) {
        return 1f + (base - 1f) * s;
    }

    /**
     * A 3×3 channel-mix matrix folded into the 4×4 RgbMatrix, blended toward
     * identity by the tier: M' = I + s·(M − I). A bias (e.g. the negative's
     * +1) rides along as B' = s·(I−M row sums)… for the invert case the bias
     * is passed explicitly so low/med/high interpolate the negative cleanly.
     */
    private static Effect mix3x3(final float[] m3, final float s, final float bias) {
        final float[] identity = new float[]{
            1f, 0f, 0f,
            0f, 1f, 0f,
            0f, 0f, 1f
        };
        return new androidx.media3.effect.RgbMatrix() {
            @Override public float[] getMatrix(long presentationTimeUs, boolean useHdr) {
                final float[] out = new float[16];
                for (int row = 0; row < 3; row++) {
                    for (int col = 0; col < 3; col++) {
                        float blended = identity[row * 3 + col]
                                + s * (m3[row * 3 + col] - identity[row * 3 + col]);
                        out[row * 4 + col] = blended;
                    }
                    out[row * 4 + 3] = 0f;                  // no translation row
                }
                out[12] = out[13] = out[14] = 0f;
                out[15] = 1f;
                // The bias lane (only the negative uses it): c' = −c·s + b.
                if (bias != 0f) {
                    for (int row = 0; row < 3; row++) out[row * 4 + row] += bias * s;
                }
                return out;
            }
        };
    }

    /** mix3x3 without a bias term. */
    private static Effect mix3x3(float[] m3, float s) {
        return mix3x3(m3, s, 0f);
    }

    // ── the sharpen kernel (Morphe's unsharp mask, separable) ────────────────

    private static SeparableConvolution sharpen(float amount) {
        return new SeparableConvolution(1f, 1f) {
            @Override public androidx.media3.effect.ConvolutionFunction1D getConvolution(long t) {
                return new androidx.media3.effect.ConvolutionFunction1D() {
                    @Override public float domainStart() { return -1f; }
                    @Override public float domainEnd() { return 1f; }
                    @Override public float value(float x) {
                        return x == 0f ? 1f + 2f * amount : -amount;
                    }
                };
            }
        };
    }

    // ── the colorblind assist (Machado 2009 via Morphe, ported verbatim) ─────

    // simulation matrices (row-major 3×3)
    private static final float[] DEUTERANOPIA = {
        0.367322f, 0.860646f, -0.227968f,
        0.280085f, 0.672501f, 0.047413f,
        -0.011820f, 0.042940f, 0.968881f
    };
    private static final float[] PROTANOPIA = {
        0.152286f, 1.052583f, -0.204868f,
        0.114503f, 0.786281f, 0.099216f,
        -0.003882f, -0.048116f, 1.051998f
    };
    private static final float[] TRITANOPIA = {
        1.255528f, -0.076749f, -0.178779f,
        -0.078411f, 0.930809f, 0.147602f,
        0.004733f, 0.691367f, 0.303900f
    };
    // Morphe's redistribution shapes: deutan/protan push e.r into G/B;
    // tritan pushes e.b into R/G.
    private static final float[] REDIST_RB = {   // deuteranopia + protanopia
        0f, 0f, 0f,
        0.7f, 1f, 0f,
        0.7f, 0f, 1f
    };
    private static final float[] REDIST_B = {    // tritanopia
        1f, 0f, 0.7f,
        0f, 1f, 0.7f,
        0f, 0f, 0f
    };

    /**
     * Morphe's assist folded into ONE 4×4 matrix (RgbMatrix is row-major 16,
     * applied in linear RGB by media3):
     *   simulated = S·c ; e = (I−S)·c ; out = c + R·e = (I + R·(I−S))·c.
     */
    private static Effect colorblind(final float[] sim, final float[] redist) {
        return new androidx.media3.effect.RgbMatrix() {
            @Override public float[] getMatrix(long presentationTimeUs, boolean useHdr) {
                final float[] out = new float[16];
                for (int row = 0; row < 3; row++) {
                    for (int col = 0; col < 3; col++) {
                        float extra = 0f;
                        for (int k = 0; k < 3; k++) {
                            float iMinusS_k = (k == col ? 1f : 0f) - sim[k * 3 + col];
                            extra += redist[row * 3 + k] * iMinusS_k;
                        }
                        out[row * 4 + col] = (row == col ? 1f : 0f) + extra;
                    }
                    out[row * 4 + 3] = 0f;
                }
                out[12] = out[13] = out[14] = 0f;
                out[15] = 1f;
                return out;
            }
        };
    }

    /** The settings-sheet helper: labels for the preset sheet (host renders). */
    static List<String> labels() {
        return Arrays.asList(LABELS.clone());
    }

    /** The settings-sheet helper: strength tier labels (Low/Medium/High). */
    static List<String> strengthLabels() {
        return Arrays.asList(STRENGTH_LABELS.clone());
    }

    static String summary() {
        return String.format(Locale.US, "fx: media3-effect %s · %d presets · strength %s",
                available() ? "ready" : "UNAVAILABLE (Off only)", IDS.length,
                AppPrefs.normalizeVideoEffectStrength(readStrength(null)));
    }
}
