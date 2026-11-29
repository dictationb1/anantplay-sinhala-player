package androidx.media3.effect;

/*
 * v3.5.0.a — THE media3-effect RESOURCE-ID SHIM (the vendoring half of the
 * real Video Effects engine).
 *
 * WHY THIS EXISTS: the effects pipeline ships as a plain classes jar in
 * libs/media3-effect-1.11.1.jar (the repository's provider-of-record law —
 * the same lane every other media3 module uses), and its shader programs load
 * their GLSL through `androidx.media3.effect.R.raw.<shader>`. In an AAR build
 * AGP generates that R class; in this repo's dual aapt2/javac/d8 + Gradle
 * build the 19 shader files ship as THIS APP's res/raw assets, so the R class
 * the dexed bytecode expects must resolve those names against the app package
 * at runtime.
 *
 * HOW: every field is initialized through Resources.getIdentifier(name…) at
 * first class use (never a compile-time constant — javac only inlines literal
 * initializers, so the getstatic the AAR bytecode emits lands here). The host
 * pins the application context (R.context) before any effect can engage
 * (CinemaVideoEffects.apply does it on every call); the ActivityThread
 * fallback covers any other entry order. A failed lookup returns 0, the
 * shader loader then throws VideoFrameProcessingException, and
 * CinemaVideoEffects degrades honestly to the Off preset — never a crash.
 */
public final class R {

    /** Pinned by the host (application context) before effects engage. */
    public static volatile android.content.Context context;

    private R() { }

    public static final class raw {
        public static final int fragment_shader_alpha_scale_es2 = id("fragment_shader_alpha_scale_es2");
        public static final int fragment_shader_copy_es2 = id("fragment_shader_copy_es2");
        public static final int fragment_shader_hdr_to_ultra_hdr_es3 = id("fragment_shader_hdr_to_ultra_hdr_es3");
        public static final int fragment_shader_hsl_es2 = id("fragment_shader_hsl_es2");
        public static final int fragment_shader_lut_es2 = id("fragment_shader_lut_es2");
        public static final int fragment_shader_oetf_es3 = id("fragment_shader_oetf_es3");
        public static final int fragment_shader_separable_convolution_es2 = id("fragment_shader_separable_convolution_es2");
        public static final int fragment_shader_transformation_es2 = id("fragment_shader_transformation_es2");
        public static final int fragment_shader_transformation_external_yuv_es3 = id("fragment_shader_transformation_external_yuv_es3");
        public static final int fragment_shader_transformation_hdr_internal_es3 = id("fragment_shader_transformation_hdr_internal_es3");
        public static final int fragment_shader_transformation_sdr_external_es2 = id("fragment_shader_transformation_sdr_external_es2");
        public static final int fragment_shader_transformation_sdr_internal_es2 = id("fragment_shader_transformation_sdr_internal_es2");
        public static final int fragment_shader_transformation_sdr_oetf_es2 = id("fragment_shader_transformation_sdr_oetf_es2");
        public static final int fragment_shader_transformation_ultra_hdr_es3 = id("fragment_shader_transformation_ultra_hdr_es3");
        public static final int insert_overlay_fragment_shader_methods = id("insert_overlay_fragment_shader_methods");
        public static final int insert_ultra_hdr = id("insert_ultra_hdr");
        public static final int vertex_shader_thumbnail_strip_es2 = id("vertex_shader_thumbnail_strip_es2");
        public static final int vertex_shader_transformation_es2 = id("vertex_shader_transformation_es2");
        public static final int vertex_shader_transformation_es3 = id("vertex_shader_transformation_es3");

        private raw() { }
    }

    /** Never throws; 0 = not found (the caller degrades to Off honestly). */
    private static int id(String name) {
        try {
            android.content.Context c = context;
            if (c == null) {
                Object at = Class.forName("android.app.ActivityThread")
                        .getMethod("currentApplication").invoke(null);
                c = (android.content.Context) at;
            }
            if (c == null) return 0;
            return c.getResources().getIdentifier(name, "raw", c.getPackageName());
        } catch (Throwable t) {
            return 0;
        }
    }
}
