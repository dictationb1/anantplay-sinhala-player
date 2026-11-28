package android.net;

/* Lab-only compile stub (never shipped, never dexed): the transport bit the
 * NetworkProfiles probe distinguishes (Wi-Fi vs Cellular vs Ethernet).
 */
public class NetworkCapabilities {
    public static final int TRANSPORT_WIFI = 1;
    public static final int TRANSPORT_CELLULAR = 0;
    public static final int TRANSPORT_ETHERNET = 3;
    public static final int TRANSPORT_VPN = 4;
    public static final int NET_CAPABILITY_NOT_METERED = 11;
    public boolean hasTransport(int transport) { return false; }
    public boolean hasCapability(int capability) { return false; }
}
