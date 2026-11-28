package lk.techworld.anantplay.sicast;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

/**
 * v3.5.0 — NETWORK-CLASS ADAPTIVE LOAD CONTROL (Blueprint §11.1).
 *
 * The single fixed {@code setBufferDurationsMs(30_000, 60_000, 2_500, 5_000)}
 * profile is replaced by a live network-class pick, exactly the reference
 * values the research kit measured from jellyfin-androidtv's BufferLength
 * profiles:
 * <pre>
 *   Wi-Fi unmetered  30 s / 60 s · 2.5 s / 5 s rebuffer
 *   5G   unmetered  20 s / 45 s · 2 s / 4 s
 *   4G   metered    15 s / 30 s · 1.5 s / 4 s
 *   Low-data mode    10 s / 20 s · 1 s / 3 s   (+ max 720p video size)
 * </pre>
 * The profile is re-derived on every playback start (a session that began on
 * Wi-Fi and fell to metered data gets the metered profile on its next
 * rebuild), and the parse is fully guarded — an unknown class answers the
 * Wi-Fi profile, never a crash.
 */
final class NetProfiles {

    private NetProfiles() { }

    /** One buffer profile (min/max buffered ms + playback/rebuffer ms). */
    static final class Profile {
        final String name;
        final int minBufferMs, maxBufferMs, playbackBufferMs, rebufferMs;
        Profile(String name, int min, int max, int pb, int rb) {
            this.name = name; minBufferMs = min; maxBufferMs = max;
            playbackBufferMs = pb; rebufferMs = rb;
        }
        @Override public String toString() {
            return name + " (" + minBufferMs + "/" + maxBufferMs + " · "
                + playbackBufferMs + "/" + rebufferMs + " ms)";
        }
    }

    static final Profile WIFI  = new Profile("wifi-unmetered",  30_000, 60_000, 2_500, 5_000);
    static final Profile NR5G  = new Profile("5g-unmetered",   20_000, 45_000, 2_000, 4_000);
    static final Profile CELL  = new Profile("cellular-4g",    15_000, 30_000, 1_500, 4_000);
    static final Profile LOW   = new Profile("low-data",       10_000, 20_000, 1_000, 3_000);

    /** The live network-class profile (Wi-Fi on any unknown/failed read). */
    static Profile current(Context c) {
        try {
            ConnectivityManager cm =
                (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return WIFI;
            Network n = cm.getActiveNetwork();
            if (n == null) return WIFI;
            NetworkCapabilities caps = cm.getNetworkCapabilities(n);
            if (caps == null) return WIFI;
            boolean metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !metered) return WIFI;
            if (metered && AppPrefs.lowDataMode(c.getSharedPreferences(
                    "sicast", Context.MODE_PRIVATE))) return LOW;
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                if (!metered && caps.hasCapability(10 /* NET_CAPABILITY_NR in 30+ */)) return NR5G;
                return CELL;
            }
            return WIFI;
        } catch (Throwable t) {
            return WIFI;
        }
    }

    /** The probe line: the live class + the exact buffer numbers. */
    static String stateLine(Context c) {
        return "class=" + current(c);
    }
}
