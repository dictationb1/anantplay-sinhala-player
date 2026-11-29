package lk.techworld.anantplay.sicast;

import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.SubtitlesStream;
import org.schabi.newpipe.extractor.stream.VideoStream;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/*
 * v3.5.0.a — THE REAL NEWPIPEEXTRACTOR TIER (the extractor router's Tier 1;
 * TeamNewPipe/NewPipeExtractor, GPL-3.0 — attribution in THIRD_PARTY.md).
 *
 * NewPipeExtractor v0.27.1 ships in libs/ together with its exact JitPack
 * runtime set (nanojson · jsoup · protobuf-javalite · rhino) — the repo's
 * provider-of-record law, the same lane as media3/Guava — so both build paths
 * (plain aapt2/javac/d8 AND the Gradle host) dex the real extractor. This
 * adapter compiles DIRECTLY against those shipped jars (type-safe, zero
 * reflection bugs) and still degrades HONESTLY:
 *
 *   · available() gates the whole tier (NewPipe.init once per process);
 *   · every failure returns null → the caller falls back to the hardened
 *     zero-WebView InnerTube YouTubeExtractor.java (the builtin lane), so a
 *     YouTube-side change can never leave the user with a dead video;
 *   · a videoId-keyed LRU (64 entries · 30 min TTL) caches resolutions — the
 *     per-navigation re-extract storm (the v3.4.6 audit's B6) cannot happen
 *     on this tier either;
 *   · the Downloader bridge is pure java.net (the app's UA + 6 s/12 s
 *     budgets + a 4 MB cap), so NO OkHttp enters the dependency graph.
 */
final class ExtractorRouter {

    private ExtractorRouter() { }

    /** What the router resolved (mirrors YouTubeExtractor's Result shape). */
    static final class Resolved {
        String streamUrl = "";
        String hlsUrl = "";
        String title = "";
        String uploader = "";
        long durationMs;
        List<String[]> subtitles = new ArrayList<>();   // {url, langTag, name}
        String engine = "newpipe";
        long tookMs;
    }

    // ── availability + the one-time init ─────────────────────────────────────

    private static volatile Boolean available;
    private static volatile boolean initialized;

    static boolean available() {
        Boolean cached = available;
        if (cached != null) return cached;
        boolean ok;
        try {
            Class.forName("org.schabi.newpipe.extractor.ServiceList", false,
                    ExtractorRouter.class.getClassLoader());
            ok = true;
        } catch (Throwable t) {
            ok = false;
        }
        available = ok;
        return ok;
    }

    private static void ensureInit() {
        if (initialized) return;
        synchronized (ExtractorRouter.class) {
            if (initialized) return;
            NewPipe.init(new StreamDownloader());
            initialized = true;
        }
    }

    // ── the videoId LRU (64 entries · 30 min TTL) ────────────────────────────

    private static final class CacheEntry {
        final Resolved value;
        final long at = System.currentTimeMillis();
        CacheEntry(Resolved v) { value = v; }
    }

    private static final int MAX = 64;
    private static final long TTL = 30 * 60 * 1000L;
    private static final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();
    private static final ArrayDeque<String> order = new ArrayDeque<>();

    static int cacheSize() { return cache.size(); }

    // ── the resolve lane (background thread ONLY) ────────────────────────────

    /**
     * Resolve a YouTube URL/videoId through NewPipeExtractor. null (or a
     * result with empty urls) means "use the builtin YouTubeExtractor lane".
     */
    static Resolved resolve(String pageUrlOrId) {
        if (!available() || pageUrlOrId == null || pageUrlOrId.isEmpty()) return null;
        final String videoId = YouTubeExtractor.videoIdOf(pageUrlOrId);
        if (videoId == null || videoId.isEmpty()) return null;
        synchronized (ExtractorRouter.class) {
            CacheEntry hit = cache.get(videoId);
            if (hit != null) {
                if (System.currentTimeMillis() - hit.at < TTL) {
                    hit.value.tookMs = 0;
                    return hit.value;
                }
                cache.remove(videoId);
            }
        }
        long t0 = System.currentTimeMillis();
        try {
            ensureInit();
            Resolved r = extract(videoId);
            if (r != null && (!r.streamUrl.isEmpty() || !r.hlsUrl.isEmpty())) {
                r.tookMs = System.currentTimeMillis() - t0;
                synchronized (ExtractorRouter.class) {
                    cache.put(videoId, new CacheEntry(r));
                    order.addLast(videoId);
                    while (order.size() > MAX) {
                        String drop = order.pollFirst();
                        if (drop != null) cache.remove(drop);
                    }
                }
                Diag.i("router", "NewPipeExtractor tier: " + videoId + " → "
                        + (r.hlsUrl.isEmpty() ? "progressive" : "hls")
                        + " · " + r.tookMs + " ms · " + r.subtitles.size() + " sub tracks");
                return r;
            }
            return null;
        } catch (Throwable t) {
            Diag.w("router", "NewPipeExtractor tier failed for " + videoId + ": " + t);
            return null;
        }
    }

    private static Resolved extract(String videoId) throws Exception {
        final String watchUrl = "https://www.youtube.com/watch?v=" + videoId;
        StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, watchUrl);

        Resolved out = new Resolved();
        out.title = nz(info.getName());
        out.uploader = nz(info.getUploaderName());
        out.durationMs = Math.max(0, info.getDuration()) * 1000L;
        out.hlsUrl = nz(info.getHlsUrl());

        // 1) the best muxed (progressive) stream — the native player plays ONE url
        long best = -1;
        for (VideoStream v : info.getVideoStreams()) {
            long h = v.getHeight() > 0 ? v.getHeight() : 0;
            if (v.getUrl() != null && !v.getUrl().isEmpty() && h >= best) {
                best = h;
                out.streamUrl = v.getUrl();
            }
        }
        // 2) else the best video-only (the builtin lane arbitrates audio anyway)
        if (out.streamUrl.isEmpty()) {
            for (VideoStream v : info.getVideoOnlyStreams()) {
                long h = v.getHeight() > 0 ? v.getHeight() : 0;
                if (v.getUrl() != null && !v.getUrl().isEmpty() && h >= best) {
                    best = h;
                    out.streamUrl = v.getUrl();
                }
            }
        }

        // 3) the subtitle tracks (VTT/TTML) for the caption ladder
        try {
            for (SubtitlesStream s : ServiceList.YouTube
                    .getStreamExtractor(watchUrl).getSubtitles(null)) {
                String url = s.getUrl();
                if (url == null || url.isEmpty()) continue;
                String fmt = String.valueOf(s.getFormat());
                if (fmt != null && !fmt.contains("VTT") && !fmt.contains("TTML")
                        && !url.contains("vtt") && !url.contains("ttml")) continue;
                out.subtitles.add(new String[]{
                        url, nz(s.getLanguageTag()), nz(s.getName())});
            }
        } catch (Throwable subFail) {
            Diag.w("router", "subtitles tier: " + subFail);
        }
        return out;
    }

    private static String nz(String s) { return s == null ? "" : s; }

    /**
     * v3.5.0.a F-7 — the Result adapter: converts this tier's Resolved into
     * the hardened lane's YouTubeExtractor.Result shape so EVERY consumer
     * (WebBrowserView's ad-free dock lane, PlayActivity's 403 recovery,
     * shellPayload's Dart JSON contract) works unchanged. The best stream
     * maps to the always-present lowData lane (ok() == true); captions pick
     * the best language (si preferred, then en, then first). Null-unsafe
     * fields are sanitized here, never downstream.
     */
    static YouTubeExtractor.Result toResult(Resolved r, String videoId) {
        YouTubeExtractor.Result out = new YouTubeExtractor.Result();
        out.videoId = nz(videoId);
        out.title = nz(r.title);
        String url = !r.streamUrl.isEmpty() ? r.streamUrl : r.hlsUrl;
        if (!url.isEmpty()) {
            out.lowData = new YouTubeExtractor.Format(url, -1, 0,
                    r.streamUrl.isEmpty() ? "HLS (NewPipe)" : "Muxed (NewPipe)");
        }
        YouTubeExtractor.CaptionTrack best = null;
        int bestScore = -1;
        for (String[] s : r.subtitles) {
            if (s == null || s.length < 3 || s[0] == null || s[0].isEmpty()) continue;
            String tag = nz(s[1]).toLowerCase(java.util.Locale.ROOT);
            int score = tag.startsWith("si") ? 2 : (tag.startsWith("en") ? 1 : 0);
            if (score > bestScore) {
                bestScore = score;
                best = new YouTubeExtractor.CaptionTrack(s[0], nz(s[1]), nz(s[2]), false);
            }
        }
        out.caption = best;
        return out;
    }

    // ── the Downloader bridge (pure java.net — no OkHttp in the graph) ───────

    /** The NPE Downloader: HttpURLConnection, the app UA, hard budgets. */
    static final class StreamDownloader extends Downloader {

        @Override
        public Response execute(Request request) throws IOException {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(request.url()).openConnection(Proxy.NO_PROXY);
                c.setConnectTimeout(6000);
                c.setReadTimeout(12000);
                c.setRequestMethod(request.httpMethod());
                c.setInstanceFollowRedirects(true);
                for (Map.Entry<String, List<String>> e : request.headers().entrySet()) {
                    if (e.getKey() == null || e.getValue().isEmpty()) continue;
                    c.setRequestProperty(e.getKey(), e.getValue().get(0));
                }
                byte[] body = request.dataToSend();
                if (body != null && body.length > 0) {
                    c.setDoOutput(true);
                    c.getOutputStream().write(body);
                    c.getOutputStream().flush();
                }
                int code = c.getResponseCode();
                InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
                byte[] data = readAll(in, 4 * 1024 * 1024);
                String latest = c.getURL().toString();
                Map<String, List<String>> heads = new HashMap<>();
                try {
                    for (Map.Entry<String, List<String>> e : c.getHeaderFields().entrySet()) {
                        if (e.getKey() != null) heads.put(e.getKey(), e.getValue());
                    }
                } catch (Throwable ignored) { }
                return new Response(code, latest, heads,
                        new String(data, StandardCharsets.UTF_8), null);
            } catch (IOException e) {
                throw e;
            } catch (Throwable t) {
                throw new IOException("downloader: " + t);
            } finally {
                if (c != null) try { c.disconnect(); } catch (Throwable ignored) { }
            }
        }

        private static byte[] readAll(InputStream in, int max) throws IOException {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (in == null) return new byte[0];
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) {
                if (out.size() + n > max) throw new IOException("response too large");
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }
}
