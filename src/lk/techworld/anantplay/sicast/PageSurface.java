package lk.techworld.anantplay.sicast;

/**
 * v3.5.0 — THE SEARCH / PORTAL SURFACE TEST (TRAP #3), as a PURE-Java class.
 *
 * <p>WHY A SEPARATE CLASS: the floating-▶ rail lives in {@link WebBrowserView}
 * (an Android class the pure-JVM lab cannot compile), but the decision that
 * killed the stray red ▶ on google.com/search MUST be executable in both
 * worlds — in the APK and in the lab/emulator probe. It lives here, with zero
 * android.* imports, and {@code WebBrowserView} delegates to it.
 *
 * <p>CONTRACT: true only for a SEARCH / PORTAL surface where a &lt;video&gt;
 * element is never a real playable stream. A genuine watch page
 * ({@code youtube.com/watch}, {@code /shorts}, {@code /embed}, {@code /live},
 * {@code youtu.be}) is NEVER caught — it is recognised by
 * {@link YouTubeExtractor#videoIdOf(String)} first.
 */
public final class PageSurface {

    private PageSurface() { }

    /** True when the URL is a search / portal surface (never playable). */
    public static boolean isSearchOrPortal(String u) {
        if (u == null || u.isEmpty()) return false;
        String url = u.toLowerCase(java.util.Locale.ROOT);
        // a real playable YouTube surface is never a search page
        if (YouTubeExtractor.videoIdOf(url) != null) return false;
        if (url.contains("google.com/search") || url.contains("/search?")
                || url.contains("video.google.com") || url.contains("google.com/videohp")
                || url.contains("images.google.") || url.contains("news.google.")) return true;
        if (url.contains("youtube.com/results") || url.contains("m.youtube.com/results")
                || url.contains("youtube.com/feed/") || url.contains("youtube.com/@")) return true;
        if (url.contains("bing.com/search") || url.contains("duckduckgo.com/?q=")
                || url.contains("search.yahoo.")) return true;
        if (url.contains("facebook.com/search") || url.contains("twitter.com/search")
                || url.contains("x.com/search") || url.contains("instagram.com/explore")) return true;
        return false;
    }
}
