package lk.techworld.anantplay.sicast;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * v3.5.0 — THE REAL ADBLOCK ENGINE (Blueprint §13.2, option B: the pure-Java
 * domain engine — zero native code, zero .so, pure JVM so the verification
 * lab compiles it directly).
 *
 * A fast pure-Java domain-suffix set consuming BOTH the bundled EasyList-style
 * hosts ruleset ({@code assets/adblock_rules.txt}) AND the OTA-synced
 * {@code OtaConfigSync.adRules()} lane (the OTA consumer the shipped app never
 * had). The match contract:
 * <ul>
 *   <li>host EXACT match against a rule domain → block;</li>
 *   <li>host ENDS WITH {@code .domain} → block (EasyList {@code ||domain^}
 *       domain-suffix semantics);</li>
 *   <li>an empty ruleset degrades to the legacy {@link StreamSniffer#isAdOrTracker}
 *       lane — never a crash, never a false block.</li>
 * </ul>
 * COSMETIC rules are deliberately NOT injected as raw CSS (Guardrail #2): the
 * cosmetic lane rides the existing sanitized JS hooks only.
 */
public final class AdBlockEngine {

    private AdBlockEngine() { }

    /** The bundled ruleset asset name (one domain per line, # comments allowed). */
    public static final String ASSET_RULES = "adblock_rules.txt";

    private static volatile Set<String> domains = new HashSet<>(0);
    private static final AtomicBoolean loaded = new AtomicBoolean(false);

    /** Load/refresh the ruleset from the asset stream + the OTA adRules list. */
    public static synchronized void load(InputStream assetRules, List<String> otaRules) {
        Set<String> d = new HashSet<>(2048);
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                assetRules, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) addRule(d, line);
        } catch (Throwable t) {
            Diag.w("adblock", "asset rules load: " + t);
        }
        if (otaRules != null) {
            for (String line : otaRules) addRule(d, line);
        }
        domains = d;
        loaded.set(true);
        Diag.i("adblock", "ruleset loaded: " + d.size() + " domains (asset + OTA)");
    }

    /** True once any ruleset loaded (the lazy-lane gate). */
    public static boolean isLoaded() { return loaded.get(); }

    /** The loaded domain count (the probe line's number). */
    public static int domainCount() { return domains.size(); }

    /** Normalize one rule line into the set (empty/comment lines ignored). */
    private static void addRule(Set<String> d, String raw) {
        if (raw == null) return;
        String s = raw.trim().toLowerCase(java.util.Locale.ROOT);
        if (s.isEmpty() || s.startsWith("#") || s.startsWith("!")) return;
        if (s.startsWith("||")) s = s.substring(2);
        int cut = s.indexOf('^');
        if (cut > 0) s = s.substring(0, cut);
        if (s.startsWith("http")) {
            try { s = java.net.URI.create(s).getHost(); } catch (Throwable ignored) { return; }
        }
        if (s == null) return;
        s = s.trim();
        if (s.isEmpty() || s.contains("/") || s.contains("*")) return;
        d.add(s);
    }

    /** True when the URL's host is blocked by the loaded ruleset. */
    public static boolean blocked(String url) {
        String host = StreamSniffer.hostOf(url == null ? "" : url);
        if (host.isEmpty()) return false;
        Set<String> d = domains;
        if (d.isEmpty()) {
            // no ruleset loaded yet: the legacy heuristic lane ONLY (never
            // isAdOrTracker — that calls THIS method and would recurse).
            return legacyHeuristic(host);
        }
        if (d.contains(host)) return true;
        int i = host.indexOf('.');
        while (i >= 0 && i < host.length() - 1) {
            if (d.contains(host.substring(i + 1))) return true;
            i = host.indexOf('.', i + 1);
        }
        return false;
    }

    /** The pre-ruleset heuristic (StreamSniffer's own prefix rules, inlined
     *  to avoid the mutual-recursion trap). */
    private static boolean legacyHeuristic(String host) {
        return host.startsWith("ads.") || host.startsWith("ad.")
            || host.startsWith("tracker.") || host.startsWith("tracking.")
            || host.startsWith("analytics.") || host.startsWith("telemetry.");
    }

    /** The lab/test surface: load a ruleset from raw lines (asset + OTA). */
    public static void loadLines(List<String> lines) {
        Set<String> d = new HashSet<>(64);
        for (String line : lines) addRule(d, line);
        domains = d;
        loaded.set(true);
    }

    /**
     * v3.5.0 — the LIVE self-test surface (DeepProbe N3). Adds the given rule
     * domains into the CURRENT set (so a probe can prove real matching without
     * touching the asset loader or the user's OTA lane) and answers how many
     * were newly added. Never throws.
     */
    public static int addForTest(String[] rules) {
        if (rules == null || rules.length == 0) return 0;
        Set<String> next = new HashSet<>(domains);
        int before = next.size();
        for (String r : rules) addRule(next, r);
        domains = next;
        loaded.set(true);
        return next.size() - before;
    }

    /** v3.5.0 — the live ruleset size (the probe's honest number). */
    public static int size() { return domains.size(); }

    /** The probe line: ruleset size + a known-blocked / known-allowed pair. */
    public static String stateLine() {
        boolean doubleclick = blocked("https://ad.doubleclick.net/dd?fl=1");
        boolean github = !blocked("https://github.com/anantplay");
        return "domains=" + domains.size() + " loaded=" + loaded
            + " probe: doubleclick.net blocked=" + doubleclick
            + " · github.com allowed=" + github;
    }

}
