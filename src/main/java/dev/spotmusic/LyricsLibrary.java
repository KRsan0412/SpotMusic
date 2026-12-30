package dev.spotmusic;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.text.Normalizer;
import java.util.List;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.UUID;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import org.json.simple.parser.JSONParser;
import org.yaml.snakeyaml.error.YAMLException;

final class LyricsLibrary implements AutoCloseable {
    private static final int MAX_FILE_BYTES = 512_000;
    private static final int MAX_RESPONSE_BYTES = 1_000_000;
    private static final int MAX_CACHE_ENTRIES = 128;
    private static final Pattern VIDEO_LABEL = Pattern.compile("(?iu)[\\[(]\\s*(?:(?:official\\s+)?(?:music\\s+)?(?:video|audio|m/?v|lyric(?:s| video)?)|가사|뮤직비디오)\\s*[\\])]\\s*$");
    private static final Pattern NON_LETTER = Pattern.compile("[^\\p{L}\\p{N}]+");

    private final Path directory;
    private final String clientName;
    private final Logger logger;
    private final URI baseUri;
    private volatile String userAgent = "";
    private volatile String redAgent = "";
    volatile boolean translateVideos = true;
    private final VideoTranslation translator;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private final ThreadPoolExecutor io = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(24), Thread.ofPlatform().daemon().name("SpotMusic lyrics").factory());
    private final LinkedHashMap<Search, Cached> cache = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<Search, CompletableFuture<LyricsTrack>> pending = new LinkedHashMap<>();
    private final Map<LyricProvider, Long> requestAllowedAt = new EnumMap<>(LyricProvider.class);

    record Query(String title, String artist, String album, int duration, boolean video) {
        Query(String title, String artist, String album, int duration) { this(title, artist, album, duration, false); }
    }
    private record Search(List<Query> queries, List<LyricProvider> order) {}
    private record RedHit(String isrc, String title, String artist, long duration, int score) {}
    private record Cached(LyricsTrack track, long expiresAt) {}

    static final class LookupException extends Exception {
        LookupException(String message) { super(message); }
    }

    LyricsLibrary(Path directory, String version, Logger logger) {
        this(directory, version, logger, URI.create("https://lrclib.net"));
    }

    LyricsLibrary(Path directory, String version, Logger logger, URI baseUri) {
        this(directory, version, logger, baseUri, URI.create("https://api.mymemory.translated.net/get"));
    }

    LyricsLibrary(Path directory, String version, Logger logger, URI baseUri, URI translationUri) {
        translator = new VideoTranslation(client, translationUri);
        this.directory = directory;
        clientName = "SpotMusic/" + version;
        this.logger = logger;
        this.baseUri = baseUri;
    }

    synchronized boolean setContact(String contact) {
        String next = validContact(contact) ? clientName + " (" + contact + ")" : "";
        if (userAgent.equals(next)) return false;
        userAgent = next;
        cache.clear();
        return true;
    }

    static boolean validContact(String contact) {
        if (!contact.matches("[!-~]{4,180}") || contact.contains("(") || contact.contains(")")) return false;
        if (contact.matches("[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+")) return true;
        try {
            URI uri = URI.create(contact);
            return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                && uri.getHost() != null && uri.getRawUserInfo() == null && uri.getRawQuery() == null && uri.getRawFragment() == null;
        } catch (IllegalArgumentException error) {
            return false;
        }
    }

    boolean lrclibAvailable() {
        return !userAgent.isEmpty();
    }

    boolean redAvailable() { return !redAgent.isEmpty(); }

    synchronized void setRedContact(String website, String email) {
        String next = validContact(website) && website.startsWith("https://") && validContact(email) && !email.contains(":")
            ? clientName + " (" + website + "; " + email + ")" : "";
        if (!next.equals(redAgent)) {
            redAgent = next;
            cache.clear();
        }
    }

    synchronized void resetLookups() {
        cache.clear();
        pending.clear();
    }

    synchronized CompletableFuture<LyricsTrack> find(Query query, List<LyricProvider> order, boolean retryMiss) {
        return find(List.of(query), order, retryMiss);
    }

    CompletableFuture<LyricsTrack> findAutomatic(Query query, List<LyricProvider> order) {
        var queries = VideoTitles.candidates(query);
        if (queries.size() > 1) logger.info("Video title search: " + queries.getFirst().artist() + " - " + queries.getFirst().title());
        return find(queries, order, false);
    }

    private synchronized CompletableFuture<LyricsTrack> find(List<Query> queries, List<LyricProvider> order, boolean retryMiss) {
        var search = new Search(queries, List.copyOf(order));
        Cached entry = cache.get(search);
        if (entry != null && entry.expiresAt() - System.nanoTime() > 0 && (entry.track() != null || !retryMiss)) {
            logger.info(() -> "Lyrics cache: " + (entry.track() == null ? "no timed lyrics" : entry.track().provider().label));
            return CompletableFuture.completedFuture(entry.track());
        }
        CompletableFuture<LyricsTrack> underway = pending.get(search);
        if (underway != null) return underway;
        CompletableFuture<LyricsTrack> request = submit(() -> fetch(search));
        pending.put(search, request);
        request.whenComplete((track, error) -> {
            synchronized (this) {
                if (pending.remove(search, request) && error == null) {
                    cache.put(search, new Cached(track, System.nanoTime() + Duration.ofMinutes(track == null ? 5 : 30).toNanos()));
                    while (cache.size() > MAX_CACHE_ENTRIES) cache.pollFirstEntry();
                }
            }
        });
        return request;
    }

    CompletableFuture<LyricsTrack> local(String fileId) {
        if (!fileId.matches("[a-zA-Z0-9_-]{1,80}")) {
            return CompletableFuture.failedFuture(new LookupException("파일 ID에는 영문, 숫자, 밑줄, 하이픈을 사용할 수 있습니다."));
        }
        return submit(() -> readLocal(fileId));
    }

    private LyricsTrack fetch(Search search) throws Exception {
        Exception failure = null;
        boolean answered = false;
        List<Query> translated = null;
        for (var provider : search.order()) {
            if (provider == LyricProvider.LRCLIB && !lrclibAvailable() || provider == LyricProvider.LRC_RED && !redAvailable()) {
                logger.info(() -> provider.label + " skipped: contact not configured");
                continue;
            }
            try {
                for (var query : search.queries()) {
                    // The untouched media session is always last. Translate once, only after
                    // exhausting the spellings supplied in the video, and reuse across providers.
                    if (!query.video() && translateVideos && search.queries().getFirst().video()) {
                        if (translated == null) {
                            translated = translator.expand(search.queries());
                            logger.info("Video search: " + translated.size() + " additional multilingual queries");
                        }
                        for (var alternative : translated) {
                            var match = lookup(provider, alternative);
                            if (match != null && match.hasLyrics()) return match;
                        }
                    }
                    LyricsTrack track = lookup(provider, query);
                    if (track != null && track.hasLyrics()) return track;
                    answered = true;
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw interrupted;
            } catch (Exception error) {
                logger.warning(provider.label + " lookup failed: " + (error instanceof LookupException ? error.getMessage() : error.getClass().getSimpleName()));
                failure = error;
            }
        }
        if (!answered && failure != null) throw failure;
        return null;
    }

    private LyricsTrack lookup(LyricProvider provider, Query query) throws Exception {
        return switch (provider) {
            case LRCLIB -> fetchLrclib(query);
            case OPEN_LYRICS -> fetchOpenLyrics(query);
            case LRC_RED -> fetchRed(query);
        };
    }

    private LyricsTrack fetchLrclib(Query query) throws Exception {
        String title = cleanTitle(query.title());
        String signature = "track_name=" + encode(title);
        if (query.video()) {
            var hit = rankedMatch(query, candidates(retrieve("search", signature + "&artist_name=" + encode(query.artist()))));
            // A channel may publish under its full name and put the abbreviation in the title.
            if (hit == null && query.artist().matches("[A-Z]{2,5}") && title.length() >= 5)
                return rankedMatch(query, candidates(retrieve("search", signature)));
            return hit;
        }
        if (!query.artist().isBlank()) {
            signature += "&artist_name=" + encode(query.artist());
            String exact = signature;
            if (!query.album().isBlank()) exact += "&album_name=" + encode(query.album());
            if (query.duration() > 0) exact += "&duration=" + query.duration();
            if (retrieve("get", exact) instanceof Map<?, ?> record) {
                LyricsTrack track = fromRecord(record, query);
                if (track != null) return track;
                logger.info("LRCLIB exact match did not include usable timing. Searching other releases.");
            }
        }

        Object structured = retrieve("search", signature);
        LyricsTrack track = rankedMatch(query, candidates(structured));
        if (track != null) return track;
        String keywords = query.artist().isBlank() ? title : title + " " + query.artist();
        return rankedMatch(query, candidates(retrieve("search", "q=" + encode(keywords))));
    }

    private LyricsTrack fetchOpenLyrics(Query query) throws Exception {
        String params = "format=lyricsfile&level=word&title=" + encode(cleanTitle(query.title()));
        if (!query.artist().isBlank()) params += "&artist=" + encode(query.artist());
        if (!query.album().isBlank()) params += "&album=" + encode(query.album());
        if (query.duration() > 0 && !query.video()) params += "&duration=" + query.duration();
        String yaml = download(LyricProvider.OPEN_LYRICS, URI.create("https://api.lrcmux.dev/get?" + params), "text/yaml",
            lrclibAvailable() ? userAgent : clientName);
        if (yaml == null) return null;
        var track = LyricsTrack.fromYaml("open-lyrics-" + UUID.nameUUIDFromBytes((query.artist() + '\n' + query.title() + '\n' + query.duration())
            .getBytes(StandardCharsets.UTF_8)), query.video() ? "" : query.artist(), query.video() ? "" : query.title(),
            query.duration() * 1000L, yaml, false);
        if (query.video()) {
            var artist = track.artist().isBlank() ? query.artist() : track.artist();
            var title = track.title().isBlank() ? query.title() : track.title();
            if (matchScore(query, title, artist, "", track.durationMs() / 1000.0, false) < 0) return null;
            track = new LyricsTrack(track.key(), artist, title, track.durationMs(), track.lines(), false);
        }
        return track.withSource(LyricProvider.OPEN_LYRICS, LyricProvider.OPEN_LYRICS.url);
    }

    private LyricsTrack fetchRed(Query query) throws Exception {
        String keywords = (cleanTitle(query.title()) + " " + query.artist()).strip();
        String json = download(LyricProvider.LRC_RED, URI.create("https://lrc.red/search.json?q=" + encode(keywords)), "application/json", redAgent);
        if (json == null || !(new JSONParser().parse(json) instanceof Map<?, ?> response) || !(response.get("hits") instanceof List<?> hits)) return null;
        var matches = new ArrayList<RedHit>();
        for (Object hit : hits) {
            if (!(hit instanceof Map<?, ?> record)) continue;
            String isrc = LyricsTrack.string(record.get("isrc"));
            if (!isrc.matches("[A-Z0-9]{12}")) continue;
            String title = LyricsTrack.string(record.get("title"));
            String artist = LyricsTrack.string(record.get("artist"));
            String album = LyricsTrack.string(record.get("album"));
            double seconds = record.get("duration") instanceof Number number ? number.doubleValue() : 0;
            int score = matchScore(query, title, artist, album, seconds, false);
            if (score >= 0) matches.add(new RedHit(isrc, title, artist, Math.round(seconds * 1000), score));
        }
        for (RedHit hit : matches.stream().sorted(Comparator.comparingInt(RedHit::score).reversed()).limit(3).toList()) {
            String ttml = download(LyricProvider.LRC_RED, URI.create("https://lrc.red/s/" + hit.isrc() + ".ttml"), "application/ttml+xml, text/xml, */*", redAgent);
            if (ttml == null) continue;
            LyricsTrack track = TtmlLyrics.parse(hit.isrc(), hit.artist(), hit.title(), hit.duration(), ttml);
            if (track.hasLyrics()) return track;
        }
        return null;
    }

    private List<?> candidates(Object result) throws LookupException {
        if (result == null) return List.of();
        if (!(result instanceof List<?> entries)) throw new LookupException("LRCLIB 검색 응답 형식을 읽을 수 없습니다.");
        logger.info(() -> "LRCLIB search returned " + entries.size() + " candidate(s).");
        return entries;
    }

    private Object retrieve(String route, String parameters) throws Exception {
        if (!lrclibAvailable()) throw missingContact();
        String body = download(LyricProvider.LRCLIB, baseUri.resolve("/api/" + route + "?" + parameters), "application/json", userAgent);
        return body == null ? null : new JSONParser().parse(body);
    }

    private String download(LyricProvider provider, URI uri, String accept, String identification) throws Exception {
        long now = System.nanoTime();
        long wait = requestAllowedAt.getOrDefault(provider, now) - now;
        if (wait > Duration.ofMillis(500).toNanos()) {
            throw new LookupException(provider.label + " 요청이 제한되었습니다. 잠시 후 다시 시도하세요.");
        }
        if (wait > 0) TimeUnit.NANOSECONDS.sleep(wait);
        if (identification.isEmpty()) throw missingContact();
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(8))
            .header("User-Agent", identification).header("Accept", accept).GET().build();
        var bodyHandler = HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8), MAX_RESPONSE_BYTES);
        HttpResponse<String> response;
        try {
            response = client.send(request, bodyHandler);
        } finally {
            requestAllowedAt.put(provider, System.nanoTime() + Duration.ofMillis(300).toNanos());
        }
        logger.info(() -> provider.label + " " + uri.getPath() + ": HTTP " + response.statusCode());
        if (response.statusCode() == 429 || response.statusCode() == 503) {
            long seconds = response.headers().firstValue("Retry-After").filter(value -> value.matches("\\d{1,6}"))
                .map(Long::parseLong).orElse(30L);
            requestAllowedAt.put(provider, System.nanoTime() + Duration.ofSeconds(Math.max(seconds, 1)).toNanos());
            throw new LookupException(provider.label + " 요청이 제한되었습니다. 잠시 후 다시 시도하세요.");
        }
        if (response.statusCode() == 404) return null;
        if (response.statusCode() == 204 || response.statusCode() == 400 && provider == LyricProvider.OPEN_LYRICS) return null;
        if (response.statusCode() != 200) throw new LookupException(provider.label + " 응답 오류 (HTTP " + response.statusCode() + ").");
        return response.body();
    }

    static LyricsTrack rankedMatch(Query query, List<?> entries) {
        int highest = -1;
        LyricsTrack best = null;
        for (Object entry : entries) {
            if (!(entry instanceof Map<?, ?> record)) continue;
            double duration = record.get("duration") instanceof Number seconds ? seconds.doubleValue() : 0;
            int score = matchScore(query, recordTitle(record), LyricsTrack.string(record.get("artistName")),
                LyricsTrack.string(record.get("albumName")), duration, Boolean.TRUE.equals(record.get("hasWordSync")));
            if (score <= highest) continue;
            LyricsTrack timed = fromRecord(record, query);
            if (timed == null) continue;
            best = timed;
            highest = score;
        }
        return best;
    }

    private static int matchScore(Query query, String name, String performer, String release, double duration, boolean words) {
        String title = comparisonKey(cleanTitle(query.title()));
        String artist = comparisonKey(query.artist());
        String album = comparisonKey(query.album());
        String candidate = comparisonKey(cleanTitle(name));
        boolean exact = title.equals(candidate) || query.video()
            && title.equals(comparisonKey(VideoTitles.withoutFeature(cleanTitle(name))));
        boolean artistMatches = artist.isEmpty() || artist.equals(comparisonKey(performer))
                || query.video() && artist.equals(comparisonKey(VideoTitles.withoutFeature(performer.split("[,、]", 2)[0])));
        if (!artistMatches && !(query.video() && query.artist().matches("[A-Z]{2,5}") && name.contains(query.artist()))) return -1;
        if ((!exact || !artistMatches) && query.video()) {
            exact = VideoTitles.candidates(new Query(name, performer, "", 0)).stream()
                .anyMatch(q -> q.video() && comparisonKey(q.title()).equals(title) && comparisonKey(q.artist()).equals(artist));
            if (!exact && !artistMatches) return -1;
        }
        if (title.isEmpty() || !exact && (!artist.isEmpty() || title.length() < 3 || !candidate.contains(title))) return -1;
        int delta = query.duration() > 0 ? (int) Math.abs(Math.round(duration) - query.duration()) : 0;
        if (query.duration() > 0 && (duration <= 0 || delta > (query.video() ? 20 : 6))) return -1;
        return (exact ? 24 : 0) + (!album.isEmpty() && album.equals(comparisonKey(release)) ? 8 : 0) + (6 - delta) + (words ? 2 : 0);
    }

    private static String cleanTitle(String title) {
        String cleaned = VIDEO_LABEL.matcher(title).replaceFirst("").strip();
        return cleaned.isEmpty() ? title : cleaned;
    }

    static String comparisonKey(String text) {
        return NON_LETTER.matcher(Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)).replaceAll("");
    }

    private static String recordTitle(Map<?, ?> record) {
        String title = LyricsTrack.string(record.get("trackName"));
        return title.isBlank() ? LyricsTrack.string(record.get("name")) : title;
    }

    private static LookupException missingContact() {
        return new LookupException("서버 관리자가 /lyrics contact로 LRCLIB 연락처를 설정해야 합니다.");
    }

    static LyricsTrack fromRecord(Map<?, ?> record, Query query) {
        if (Boolean.TRUE.equals(record.get("instrumental"))) return null;
        String artist = LyricsTrack.string(record.get("artistName"));
        String title = recordTitle(record);
        if (artist.isBlank()) artist = query.artist();
        if (title.isBlank()) title = query.title();
        long duration = record.get("duration") instanceof Number seconds ? Math.round(seconds.doubleValue() * 1000) : query.duration() * 1000L;
        String key = "lrclib-" + (record.get("id") instanceof Number id ? Long.toString(id.longValue()) :
            Integer.toUnsignedString((artist + '\n' + title + '\n' + duration).toLowerCase(Locale.ROOT).hashCode(), 36));
        String yaml = LyricsTrack.string(record.get("lyricsfile"));
        if (!yaml.isBlank()) {
            try {
                LyricsTrack timed = LyricsTrack.fromYaml(key, artist, title, duration, yaml, true);
                if (timed.hasLyrics()) return timed;
            } catch (YAMLException ignored) {
                // Older records may still have usable LRC when the Lyricsfile is unreadable.
            }
        }
        LyricsTrack timed = LyricsTrack.fromLrc(key, artist, title, duration, LyricsTrack.string(record.get("syncedLyrics")), true);
        return timed.hasLyrics() ? timed : null;
    }

    private LyricsTrack readLocal(String fileId) throws IOException, LookupException {
        String key = "local-" + fileId.toLowerCase(Locale.ROOT);
        for (String extension : new String[] {".lyricsfile.yaml", ".lrc"}) {
            Path path = directory.resolve(fileId + extension);
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) continue;
            byte[] bytes;
            try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
                bytes = input.readNBytes(MAX_FILE_BYTES + 1);
            }
            if (bytes.length > MAX_FILE_BYTES) throw new LookupException("가사 파일이 너무 큽니다.");
            String lyrics = new String(bytes, StandardCharsets.UTF_8);
            LyricsTrack track;
            if (extension.endsWith(".yaml")) {
                track = LyricsTrack.fromYaml(key, "", "", 0, lyrics, false);
                if (track.title().isBlank()) track = new LyricsTrack(key, track.artist(), fileId, track.durationMs(), track.lines(), false);
            } else {
                String artist = tag(lyrics, "ar", "");
                track = LyricsTrack.fromLrc(key, artist, tag(lyrics, "ti", fileId), 0, lyrics, false);
            }
            return track.hasLyrics() ? track : null;
        }
        throw new LookupException("서버 가사 폴더에서 해당 파일을 찾지 못했습니다.");
    }

    private static String tag(String lrc, String name, String fallback) {
        String prefix = "[" + name + ":";
        for (String row : lrc.split("\\R")) {
            String line = row.replace("\ufeff", "").strip();
            if (line.regionMatches(true, 0, prefix, 0, prefix.length()) && line.endsWith("]")) {
                return line.substring(prefix.length(), line.length() - 1).strip();
            }
        }
        return fallback;
    }

    private <T> CompletableFuture<T> submit(Callable<T> work) {
        CompletableFuture<T> result = new CompletableFuture<>();
        try {
            io.execute(() -> {
                try {
                    result.complete(work.call());
                } catch (Exception error) {
                    result.completeExceptionally(error);
                }
            });
        } catch (RejectedExecutionException error) {
            result.completeExceptionally(new LookupException("가사 요청이 많습니다. 잠시 후 다시 시도하세요."));
        }
        return result;
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    @Override
    public void close() {
        io.shutdownNow();
        client.shutdownNow();
    }
}
