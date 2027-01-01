package dev.spotmusic;

import dev.spotmusic.LyricsLibrary.Query;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.json.simple.parser.JSONParser;

/** Owned by the library's single lookup worker. Only parsed metadata is sent. */
final class VideoTranslation {
    private record Term(String text, String target) {}
    private record Cached(String value, long until) {}
    private final Map<Term, Cached> cache = new LinkedHashMap<>();
    private final URI endpoint;
    private final HttpClient client;
    private final TranslationFallback fallback;
    private volatile long retryAt;

    VideoTranslation(HttpClient client, URI endpoint) {
        this(client, endpoint, endpoint.getHost().equals("api.mymemory.translated.net")
            ? new TranslationFallback(client) : new TranslationFallback(client, null, endpoint, endpoint, "", "", ""));
    }

    VideoTranslation(HttpClient client, URI endpoint, TranslationFallback fallback) {
        this.fallback = fallback;
        this.client = client;
        this.endpoint = endpoint;
    }

    private static String language(String text) {
        if (text.matches(".*\\p{IsHangul}.*")) return "ko";
        if (text.matches(".*[\\p{IsHiragana}\\p{IsKatakana}\\p{IsHan}].*")) return "ja";
        if (text.matches(".*\\p{IsLatin}.*")) return "en";
        return "";
    }

    private CompletableFuture<String> request(Term term) {
        var hit = cache.get(term);
        if (hit != null && hit.until > System.nanoTime()) return CompletableFuture.completedFuture(hit.value);
        var source = language(term.text);
        if (source.isEmpty() || source.equals(term.target) || term.text.length() > 120
                || term.text.matches("(?is).*(?:https?://|@|\\p{Cntrl}).*"))
            return CompletableFuture.completedFuture("");
        if (retryAt != 0 && System.nanoTime() < retryAt)
            return fallback.translate(term.text, source, term.target);
        var uri = URI.create(endpoint + "?langpair=" + source + "%7C" + term.target + "&q="
            + URLEncoder.encode(term.text, StandardCharsets.UTF_8));
        var req = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(4))
            .header("Accept", "application/json").build();
        return client.sendAsync(req, HttpResponse.BodyHandlers.limiting(
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8), 65536))
            .thenApply(res -> {
                if (res.statusCode() == 429) return null;
                try {
                    if (res.statusCode() == 200 && new JSONParser().parse(res.body()) instanceof Map<?,?> json) {
                        if ("429".equals(String.valueOf(json.get("responseStatus"))) || Boolean.TRUE.equals(json.get("quotaFinished"))) return null;
                        if ("200".equals(String.valueOf(json.get("responseStatus")))
                                && json.get("responseData") instanceof Map<?,?> data
                                && data.get("translatedText") instanceof String text
                                && text.length() <= 150 && !text.matches("(?is).*(?:https?://|@|\\p{Cntrl}).*"))
                            return text.strip().replace("&#39;", "'").replace("&quot;", "\"").replace("&amp;", "&");
                    }
                } catch (org.json.simple.parser.ParseException ignored) {}
                return "";
            }).exceptionally(e -> "").thenCompose(value -> {
                if (value == null) retryAt = System.nanoTime() + Duration.ofMinutes(15).toNanos();
                if (value == null || LyricsLibrary.comparisonKey(value).isEmpty())
                    return fallback.translate(term.text, source, term.target);
                return CompletableFuture.completedFuture(value);
            });
    }

    List<Query> expand(List<Query> input) throws InterruptedException {
        if (input.isEmpty() || !input.getFirst().video()) return List.of();
        Query first = input.getFirst();
        var titles = new LinkedHashSet<String>();
        var artists = new LinkedHashSet<String>();
        var seen = new HashSet<String>();
        for (Query q : input) if (q.video()) {
            seen.add(key(q));
            // Reversed searches are independent guesses, not translations of each field.
            if (!q.equals(first) && q.artist().equals(first.title()) && q.title().equals(first.artist())) continue;
            titles.add(q.title());
            artists.add(q.artist());
        }
        var jobs = new LinkedHashMap<Term, CompletableFuture<String>>();
        for (var target : List.of("en", "ja")) {
            for (var values : List.of(titles, artists)) {
                if (values.stream().noneMatch(v -> language(v).equals(target))) {
                    var term = new Term(values.getFirst(), target);
                    jobs.computeIfAbsent(term, this::request);
                }
            }
        }
        var extra = new ArrayList<Query>();
        for (var entry : jobs.entrySet()) {
            String value;
            try { value = entry.getValue().get(); }
            catch (ExecutionException ignored) { continue; }
            if (LyricsLibrary.comparisonKey(value).isEmpty()) continue;
            var term = entry.getKey();
            cache.put(term, new Cached(value, System.nanoTime() + Duration.ofHours(12).toNanos()));
            if (cache.size() > 512) cache.remove(cache.keySet().iterator().next());
            if (term.text.equals(first.title())) titles.add(value);
            if (term.text.equals(first.artist())) artists.add(value);
        }
        for (var title : titles) for (var artist : artists) {
            var q = new Query(title, artist, "", first.duration(), true);
            if (seen.add(key(q))) extra.add(q);
        }
        extra.sort(Comparator.comparing(q -> !language(q.title()).equals(language(q.artist()))));
        return extra.stream().limit(6).toList();
    }

    private static String key(Query q) {
        return LyricsLibrary.comparisonKey(q.artist()) + ":" + LyricsLibrary.comparisonKey(q.title());
    }
}
