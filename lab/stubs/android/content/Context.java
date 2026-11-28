package android.content;

/* Lab-only compile stub (never shipped, never dexed): lets the verification
 * lab compile OtaConfigSync's apply/sync surface (which takes a real
 * android.content.Context on device) without the Android SDK. Only the
 * members OtaConfigSync touches are declared; the device build compiles the
 * same source against android.jar's full Context.
 */
public interface Context {
    int MODE_PRIVATE = 0;

    /* v3.5.0 — the service keys the Android-typed sources pass to
     * getSystemService (values are the real android.jar constants). */
    String POWER_SERVICE = "power";
    String CONNECTIVITY_SERVICE = "connectivity";

    Object getSystemService(String name);

    /* On device this returns the platform's android.content.SharedPreferences;
     * in this lane the lab stub of the same FQN IS that type (the stub is the
     * only provider of the name on the classpath), so AppPrefs passes it to
     * NetProfiles without a cast and both compile against one declaration. */
    SharedPreferences getSharedPreferences(String name, int mode);

    java.io.File getFilesDir();

    Context getApplicationContext();
}
