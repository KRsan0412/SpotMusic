package dev.spotmusic;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import org.json.simple.JSONValue;
import org.json.simple.parser.JSONParser;

/** Server-only credentials. Never send keys to a lyric provider or to MyMemory. */
final class TranslationFallback {
    private final HttpClient client;
    private final URI google, azure, web;
    private final String googleKey, azureKey, region;
    private volatile long googleRetry, azureRetry;

    TranslationFallback(HttpClient client) {
        this(client, URI.create("https://translate.googleapis.com/translate_a/single"),
            URI.create("https://translation.googleapis.com/language/translate/v2"),
            URI.create("https://api.cognitive.microsofttranslator.com/translate"),
            System.getenv("SPOTMUSIC_GOOGLE_TRANSLATE_KEY"), System.getenv("SPOTMUSIC_AZURE_TRANSLATOR_KEY"),
            System.getenv("SPOTMUSIC_AZURE_TRANSLATOR_REGION"));
    }

    TranslationFallback(HttpClient client, URI web, URI google, URI azure, String googleKey, String azureKey, String region) {
        this.client = client;
        this.web = web;
        this.google = google;
        this.azure = azure;
        this.googleKey = header(googleKey);
        this.azureKey = header(azureKey);
        this.region = header(region);
    }

    private static String header(String value) {
        return value != null && value.strip().matches("[!-~]{1,512}") ? value.strip() : "";
    }

    CompletableFuture<String> translate(String text, String source, String target) {
        return call(true, text, source, target).thenCompose(result -> result.isEmpty()
            ? call(false, text, source, target) : CompletableFuture.completedFuture(result));
    }

    private CompletableFuture<String> call(boolean isGoogle, String text, String source, String target) {
        String key = isGoogle ? googleKey : azureKey;
        long retry = isGoogle ? googleRetry : azureRetry;
        boolean browser = isGoogle && key.isEmpty() && web != null;
        if ((!browser && key.isEmpty()) || retry != 0 && System.nanoTime() < retry)
            return CompletableFuture.completedFuture("");
        URI uri = browser ? web : isGoogle ? google : URI.create(azure + "?api-version=3.0&from=" + source + "&to=" + target);
        String body = browser ? "client=gtx&sl=auto&dt=t&tl=" + target + "&q=" + URLEncoder.encode(text, StandardCharsets.UTF_8)
            : JSONValue.toJSONString(isGoogle
            ? Map.of("q", text, "format", "text", "source", source, "target", target)
            : List.of(Map.of("Text", text)));
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(4))
            .header("Content-Type", browser ? "application/x-www-form-urlencoded;charset=UTF-8" : "application/json; charset=UTF-8")
            .POST(HttpRequest.BodyPublishers.ofString(body));
        if (!browser) request.header(isGoogle ? "X-Goog-Api-Key" : "Ocp-Apim-Subscription-Key", key);
        if (!isGoogle && !region.isEmpty()) request.header("Ocp-Apim-Subscription-Region", region);
        return client.sendAsync(request.build(), HttpResponse.BodyHandlers.limiting(
            HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8), 65536)).thenApply(response -> {
                int status = response.statusCode();
                if (status == 429 || status == 403 || status == 401) {
                    long seconds = response.headers().firstValue("Retry-After").filter(s -> s.matches("[0-9]{1,6}"))
                        .map(Long::parseLong).orElse(900L);
                    long until = System.nanoTime() + Duration.ofSeconds(Math.max(1, seconds)).toNanos();
                    if (isGoogle) googleRetry = until;
                    else azureRetry = until;
                }
                if (status != 200) return "";
                try {
                    Object root = new JSONParser().parse(response.body());
                    if (browser) {
                        if (!(root instanceof List<?> outer) || outer.isEmpty()
                                || !(outer.getFirst() instanceof List<?> parts)) return "";
                        var joined = new StringBuilder();
                        for (var part : parts) {
                            if (part instanceof List<?> fields && !fields.isEmpty() && fields.getFirst() instanceof String translated)
                                joined.append(translated);
                        }
                        return clean(joined.toString());
                    }
                    Object container = isGoogle && root instanceof Map<?,?> map ? map.get("data")
                        : !isGoogle && root instanceof List<?> list && !list.isEmpty() ? list.getFirst() : null;
                    if (container instanceof Map<?,?> data && data.get("translations") instanceof List<?> translations
                            && !translations.isEmpty() && translations.getFirst() instanceof Map<?,?> entry
                            && entry.get(isGoogle ? "translatedText" : "text") instanceof String result) return clean(result);
                } catch (org.json.simple.parser.ParseException ignored) {}
                return "";
            }).exceptionally(error -> "");
    }

    private static String clean(String text) {
        return text.length() > 150 || text.matches("(?is).*(?:https?://|@|\\p{Cntrl}).*")
            || LyricsLibrary.comparisonKey(text).isEmpty() ? "" : text.strip();
    }
}
