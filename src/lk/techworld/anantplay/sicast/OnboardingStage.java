package lk.techworld.anantplay.sicast;

/**
 * v3.5.0 — THE ONBOARDING STAGE AUTHORITY (TRAP #1).
 *
 * <p>The Slide-1 reset had two independent causes, and this class is the single
 * answer to both:
 *
 * <ol>
 *   <li>the Flutter shell's post-frame bootstrap acted on PRE-HYDRATION
 *       defaults and rewrote {@code K_ONBOARDING_STAGE} to 0 whenever it saw
 *       {@code onboardingVersion == 1} — a state that is exactly "a wizard is
 *       mounted right now", because completion stamps version 2 WHILE the
 *       wizard is still on screen;</li>
 *   <li>nothing re-asserted the persisted slide on resume, so a rebuilt
 *       {@code _page} fell back to 0.</li>
 * </ol>
 *
 * <p>Both are killed by one rule, stated here once and executed by the lab:
 * the LIVE wizard report beats the persisted snapshot, the persisted snapshot
 * beats a zero, and a null/absent snapshot is the ONLY road to 0. A stage is
 * always clamped into the six-slide range, so no caller can ever park the
 * wizard off the end of the deck.
 *
 * <p>Pure Java, zero {@code android.*} types: {@code lab/ReceiverLab.java}
 * compiles and DRIVES this class on the JVM, so the resume contract is
 * executable proof rather than a comment. {@code MainActivity} keeps only the
 * android-facing plumbing (the persisted read and the channel reply).
 */
final class OnboardingStage {

    /** The number of slides the wizard renders (indices 0..5). */
    static final int SLIDES = 6;

    private static volatile int live = 0;
    private static volatile boolean known = false;

    private OnboardingStage() { }

    /** Clamp a caller-supplied stage into the six-slide range. */
    static int clamp(int stage) {
        return stage < 0 ? 0 : (stage >= SLIDES ? SLIDES - 1 : stage);
    }

    /**
     * Record the slide the wizard is showing — the ONE in-memory authority the
     * resume lanes read. Returns the clamped value that was recorded.
     */
    static int note(int stage) {
        live = clamp(stage);
        known = true;
        return live;
    }

    /** True once this process's wizard mirrored a slide. */
    static boolean known() { return known; }

    /** The last slide the live wizard reported (clamped), 0 when unknown. */
    static int live() { return clamp(live); }

    /**
     * The slide the shell must resume on. Precedence: the wizard's live report
     * (same process — always the freshest), then the persisted
     * {@code K_ONBOARDING_STAGE} (cold start), then 0 (a genuine fresh install
     * with nothing persisted yet). Never a blind zero.
     */
    static int resume(Integer persisted) {
        if (known) return clamp(live);
        return persisted == null ? 0 : clamp(persisted);
    }

    /** Test-only reset so the lab can drive cold-start and warm-resume lanes. */
    static void resetForTest() {
        live = 0;
        known = false;
    }
}
