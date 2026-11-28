package lk.techworld.anantplay.sicast;

import android.content.Context;
import android.os.Build;
import android.os.PowerManager;

/**
 * v3.5.0 — THERMAL GUARD (Blueprint §10 + GUARDRAIL #7).
 *
 * The honest PowerManager thermal lane, degraded FIRST on the cosmetic/GPU
 * surfaces and NEVER on the video resolution (unless the user explicitly
 * opts into Thermal Auto-Protect — {@code AppPrefs.K_THERMAL_AUTO_PROTECT},
 * default false):
 * <ul>
 *   <li>API 29+: {@code PowerManager.addThermalStatusListener} +
 *       {@code getCurrentThermalStatus()} — the event-driven state changes
 *       (NONE/LIGHT/MODERATE/SEVERE/CRITICAL/EMERGENCY) map to a perf level;</li>
 *   <li>API 30+: {@code getThermalHeadroom(30)} polled on the EXISTING 1 Hz
 *       player ticker (zero extra wakeups) — a headroom &lt; 0.40 pre-empts a
 *       MODERATE degrade before the OS escalates (the Mpv-infinity pattern);</li>
 *   <li>API 26–28: a clean no-op — minSdk preserved, every probe honestly
 *       reports {@code env_fail} on those devices.</li>
 * </ul>
 * The consumer contract: PlayActivity's ticker polls {@link #level()} once
 * per tick (the existing 1000 ms cadence) and the shell events hub carries
 * the level to Flutter's runtime-profile provider (MODERATE → frosted,
 * SEVERE → flat). Video resolution NEVER changes unless the user opted in.
 */
final class ThermalGuard {

    private ThermalGuard() { }

    /** The honest perf ladder the consumer degrades through. */
    enum Level { NORMAL, STEPDOWN_1, STEPDOWN_2, AUDIO_SURVIVAL }

    /** The last observed OS thermal status (PowerManager constants). */
    private static volatile int lastStatus = Integer.MIN_VALUE;   // unknown yet

    /** The smoothed perf level (hysteresis lives in the consumer cadence). */
    private static volatile Level thermalLevel = Level.NORMAL;   // field renamed:
    // a field named `level` may not coexist with `static Level level(Context)`

    /** True once the status listener registered (API 29+). */
    private static volatile boolean listening;

    /** Register the event listener (idempotent; API 29+ only). */
    static void start(Context c) {
        if (listening || Build.VERSION.SDK_INT < 29) return;
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            if (pm == null) return;
            android.os.PowerManager.OnThermalStatusChangedListener l = new android.os.PowerManager.OnThermalStatusChangedListener() {
                @Override public void onThermalStatusChanged(int s) {
                    lastStatus = s;
                    thermalLevel = levelFor(s, headroom(c));
                    Diag.i("thermal", "status=" + thermalName(s) + " → level=" + thermalLevel);
                }
            };
            pm.addThermalStatusListener(Runnable::run, l);
            pm.getCurrentThermalStatus();
            listening = true;
            Diag.i("thermal", "listener registered (API " + Build.VERSION.SDK_INT + ")");
        } catch (Throwable t) {
            Diag.w("thermal", "listener: " + t);
        }
    }

    /**
     * The 1 Hz poll the existing player ticker makes (zero extra wakeups):
     * refresh the headroom pre-empt (API 30+) and return the live level.
     */
    static Level level(Context c) {
        if (Build.VERSION.SDK_INT < 29) return Level.NORMAL;   // clean no-op (26–28)
        // the headroom pre-empt: < 0.40 degrades BEFORE the OS escalates
        float hr = headroom(c);
        if (hr >= 0f && hr < 0.40f && thermalLevel == Level.NORMAL) {
            thermalLevel = Level.STEPDOWN_1;
            Diag.i("thermal", "headroom " + hr + " pre-empts STEPDOWN_1");
        }
        return thermalLevel;
    }

    /** The API 30+ headroom read (-1 when unavailable → uncounted). */
    static float headroom(Context c) {
        if (Build.VERSION.SDK_INT < 30) return -1f;
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            return pm == null ? -1f : pm.getThermalHeadroom(30);
        } catch (Throwable t) {
            return -1f;
        }
    }

    /** True while the OS reports any elevated thermal status. */
    static boolean elevated() {
        return lastStatus != Integer.MIN_VALUE && lastStatus > PowerManager.THERMAL_STATUS_LIGHT;
    }

    /** The status → level map (Guardrail #7: resolution NEVER touched here). */
    private static Level levelFor(int status, float headroom) {
        if (status == PowerManager.THERMAL_STATUS_MODERATE) return Level.STEPDOWN_1;
        if (status == PowerManager.THERMAL_STATUS_SEVERE) return Level.STEPDOWN_2;
        if (status == PowerManager.THERMAL_STATUS_CRITICAL
                || status == PowerManager.THERMAL_STATUS_EMERGENCY) return Level.AUDIO_SURVIVAL;
        return Level.NORMAL;
    }

    /** The honest name for the probe/detail lines. */
    static String thermalName(int status) {
        if (status == PowerManager.THERMAL_STATUS_NONE) return "NONE";
        if (status == PowerManager.THERMAL_STATUS_LIGHT) return "LIGHT";
        if (status == PowerManager.THERMAL_STATUS_MODERATE) return "MODERATE";
        if (status == PowerManager.THERMAL_STATUS_SEVERE) return "SEVERE";
        if (status == PowerManager.THERMAL_STATUS_CRITICAL) return "CRITICAL";
        if (status == PowerManager.THERMAL_STATUS_EMERGENCY) return "EMERGENCY";
        return status == Integer.MIN_VALUE ? "UNKNOWN" : String.valueOf(status);
    }

    /** The probe surface: the exact live state, for DeepProbe's honest check. */
    static String stateLine(Context c) {
        return "api=" + Build.VERSION.SDK_INT
                + " listening=" + listening
                + " status=" + thermalName(lastStatus)
                + " headroom=" + String.format(java.util.Locale.US, "%.2f", headroom(c))
                + " level=" + thermalLevel
                + " (resolution untouched unless K_THERMAL_AUTO_PROTECT)";
    }
}
