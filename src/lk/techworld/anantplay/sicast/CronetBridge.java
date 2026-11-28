package lk.techworld.anantplay.sicast;

/**
 * v3.5.0 — THE REFLECTIVE CRONET LANE (Blueprint §11.2, Guardrail #8).
 *
 * <p>WHY REFLECTIVE: this backend compiles TWICE — once by the Gradle host
 * (which resolves {@code com.google.android.gms:play-services-cronet} and
 * {@code androidx.media3:media3-datasource-cronet} from Maven) and once by the
 * pure-JVM gates ({@code scripts/compile_check.sh} / {@code lab/run_lab.sh}),
 * which only ever see {@code libs/*.jar}. Importing {@code androidx.media3.
 * datasource.cronet.*} directly would break the lab's javac run; a reflective
 * seam keeps ONE source tree compiling in both worlds, and an absent class is
 * an honest {@code false} — never a NoClassDefFoundError at startup.
 *
 * <p>WHAT IT PROVES: {@code K_NET_ENGINE} is a REAL setting.
 * <ul>
 *   <li>{@code "auto"} → {@link #engine()} is resolved ONCE per process: the
 *       GMS Cronet provider is installed asynchronously
 *       ({@code CronetProviderInstaller.installProvider}), and when it lands
 *       the Media3 {@code CronetDataSource} factory is handed to
 *       {@code PlayActivity} so every progressive/HLS request rides Chromium's
 *       HTTP/3-capable stack (per-host cookies + the 403 relay ladder intact);</li>
 *   <li>{@code "classic"} → the caller keeps the stock
 *       {@code DefaultHttpDataSource}, and this bridge answers
 *       {@link #available()} {@code false} without ever touching the network.</li>
 * </ul>
 *
 * <p>Every entry point is guarded: an OEM image without Play Services, a
 * provider that refuses to install, or a media3 version without the Cronet
 * module all degrade to the classic lane with a diagnostic line — the player
 * NEVER blocks on the engine.
 */
public final class CronetBridge {

    private CronetBridge() { }

    private static final String GMS_PROVIDER =
            "com.google.android.gms.net.CronetProviderInstaller";
    private static final String M3_CRONET_FACTORY =
            "androidx.media3.datasource.cronet.CronetDataSource$Factory";
    private static final String M3_CRONET_DS =
            "androidx.media3.datasource.cronet.CronetDataSource";

    /** 0 = untouched, 1 = install in flight, 2 = ready, -1 = unavailable. */
    private static volatile int state = 0;
    private static volatile Object engine;              // org.chromium.net.CronetEngine
    private static volatile Object dataSourceFactory;   // CronetDataSource.Factory
    private static volatile String detail = "not attempted";

    /** The engine lane the player should use for THIS process. */
    public static boolean available() { return state == 2 && dataSourceFactory != null; }

    /** An honest one-line status for the Settings row + the probes. */
    public static String status() {
        switch (state) {
            case 2:  return "cronet: ready (GMS provider, HTTP/3-capable)";
            case 1:  return "cronet: installing GMS provider…";
            case -1: return "cronet: unavailable — classic lane (" + detail + ")";
            default: return "cronet: idle — classic lane until requested";
        }
    }

    /** The reflective detail behind an unavailable lane ("" when ready). */
    public static String detail() { return detail == null ? "" : detail; }

    /**
     * Resolve the engine once, off the main thread. {@code auto} starts the
     * async provider install; {@code classic} marks the lane unavailable and
     * returns immediately (zero reflection, zero work).
     *
     * @param auto  the K_NET_ENGINE preference resolved to "auto"
     * @return true when the classic lane must be used for THIS call (the
     *         install may still complete later — {@link #available()} flips)
     */
    public static boolean prepare(boolean auto) {
        if (!auto) {
            state = -1;
            detail = "K_NET_ENGINE=classic (user choice)";
            return true;
        }
        if (state == 2) return false;
        if (state == 1) return true;                 // still installing: classic for now
        state = 1;
        Thread t = new Thread(CronetBridge::install, "cronet-install");
        t.setDaemon(true);
        t.start();
        return true;
    }

    /** The provider-install + factory-construction lane (background thread). */
    private static void install() {
        try {
            // 1 — the GMS provider loader (CronetProviderInstaller.installProvider
            //     returns a Task; the provider is usable once it completes).
            Class<?> provider = Class.forName(GMS_PROVIDER);
            Object task = provider.getMethod("installProvider", contextClass())
                    .invoke(null, appContext());
            waitForTask(task);
            // 2 — the engine itself (CronetProvider.createCronetEngine()).
            Class<?> providers = Class.forName("org.chromium.net.CronetProvider");
            Object list = providers.getMethod("getAllProviders", contextClass())
                    .invoke(null, appContext());
            Object best = null;
            if (list instanceof java.util.List) {
                for (Object p : (java.util.List<?>) list) {
                    if (p == null) continue;
                    Object name = p.getClass().getMethod("getName").invoke(p);
                    if (best == null || "Google-Play-Services-Cronet-Provider".equals(name)) best = p;
                }
            }
            if (best == null) throw new IllegalStateException("no Cronet provider installed");
            engine = best.getClass().getMethod("createCronetEngine").invoke(best);
            // 3 — the Media3 DataSource factory bound to that engine.
            Class<?> factory = Class.forName(M3_CRONET_FACTORY);
            Object f = factory.getConstructor(Class.forName("org.chromium.net.CronetEngine"))
                    .newInstance(engine);
            dataSourceFactory = f;
            state = 2;
            detail = "ready";
            Diag.i("net", "Cronet engine installed (" + engine.getClass().getName()
                    + ") — K_NET_ENGINE=auto rides HTTP/3");
        } catch (Throwable t) {
            state = -1;
            detail = t.getClass().getSimpleName()
                    + (t.getMessage() == null ? "" : ": " + t.getMessage());
            Diag.w("net", "Cronet unavailable — classic DefaultHttpDataSource lane: " + t);
        }
    }

    /** Await a GMS Task reflective (bounded: 8 s — the player never waits). */
    private static void waitForTask(Object task) throws Exception {
        if (task == null) return;
        Class<?> taskCls = Class.forName("com.google.android.gms.tasks.Task");
        // `Tasks` is reached reflectively — the Java compiler cannot know a
        // `Class` has getMethod, so the handle stays a plain Object.
        Object tasks = Class.forName("com.google.android.gms.tasks.Tasks");
        tasks.getClass()
                .getMethod("await", taskCls, long.class, java.util.concurrent.TimeUnit.class)
                .invoke(tasks, task, 8L, java.util.concurrent.TimeUnit.SECONDS);
    }

    /**
     * The lab compile gate has NO Android SDK on its classpath (that is the
     * whole point of the pure-engine javac lane), so this class may never spell
     * an `android.*` type in the shipped source either — hence the reflective
     * `Context` class handle and the widening `Object` local. On device this is
     * byte-identical to `getMethod("installProvider", Context.class)`.
     */
    private static Class<?> contextClass() {
        // MUST be the exact declared parameter type (Context), never the
        // runtime class of the app object (Application) — getMethod matches
        // parameters exactly.
        try {
            return Class.forName("android.content.Context");
        } catch (Throwable t) {
            throw new IllegalStateException("no android.content.Context", t);
        }
    }

    private static Object appContext() {
        try {
            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            Object app = activityThread.getMethod("currentApplication").invoke(null);
            if (app != null) return app;
        } catch (Throwable ignored) { }
        throw new IllegalStateException("no application context");
    }

    /**
     * The DataSource factory the player installs when {@link #available()}.
     * Reflection only at the call site, so PlayActivity never imports media3's
     * cronet module.
     */
    public static Object dataSourceFactory() { return available() ? dataSourceFactory : null; }

    /** True when the classpath really carries the Cronet extension (a probe). */
    public static boolean classpathHasCronet() {
        try {
            Class.forName(M3_CRONET_DS);
            Class.forName(GMS_PROVIDER);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
