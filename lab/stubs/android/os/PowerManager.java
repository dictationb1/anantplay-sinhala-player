package android.os;

/* Lab-only compile stub (never shipped, never dexed): Media3/thermal surfaces
 * the shipped sources actually touch. The constants carry the real API-29+
 * values (NONE=0 … EMERGENCY=6) so a mis-wired comparison is visible.
 */
public class PowerManager {
    public static final int THERMAL_STATUS_NONE = 0;
    public static final int THERMAL_STATUS_LIGHT = 1;
    public static final int THERMAL_STATUS_MODERATE = 2;
    public static final int THERMAL_STATUS_SEVERE = 3;
    public static final int THERMAL_STATUS_CRITICAL = 4;
    public static final int THERMAL_STATUS_EMERGENCY = 5;

    public interface OnThermalStatusChangedListener {
        void onThermalStatusChanged(int status);
    }

    public void addThermalStatusListener(java.util.concurrent.Executor e,
                                         OnThermalStatusChangedListener l) { }
    public int getCurrentThermalStatus() { return THERMAL_STATUS_NONE; }
    public float getThermalHeadroom(int forecastSeconds) { return 1f; }
}
