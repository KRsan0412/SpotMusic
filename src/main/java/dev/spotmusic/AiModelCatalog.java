package dev.spotmusic;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;
import org.json.simple.parser.JSONParser;
import org.json.simple.parser.ParseException;

final class AiModelCatalog implements AutoCloseable {
    private static final Pattern OPENAI_TEXT = Pattern.compile(
        "(?:gpt-4o(?:-mini)?|gpt-4\\.1(?:-mini|-nano)?|gpt-5(?:\\.\\d+)?(?:-(?:mini|nano|pro))?|"
            + "gpt-6(?:\\.\\d+)?(?:-(?:astra|sol|terra|luna))?|o1(?:-pro)?|o3(?:-mini|-pro)?|o4-mini)"
            + "(?:-\\d{4}-\\d{2}-\\d{2})?");
    private static final Pattern GEMINI_TEXT = Pattern.compile(
        "gemini-(?:\\d+(?:\\.\\d+)?-(?:pro|flash(?:-lite)?|hydrogen|helium|carbon|neon)|"
            + "hydrogen|helium|carbon|neon|(?:pro|flash|flash-lite)-latest)"
            + "(?:-(?:preview|exp))?(?:-(?:\\d{3}|\\d{2}-\\d{2}|\\d{4}-\\d{2}-\\d{2}))?");
    record Model(String id, String name, boolean generateContent) {}
    record Choice(String id, boolean generateContent) {}
    private record Page(List<Model> models, String next) {}

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final URI openaiList;
    private final URI geminiList;

    AiModelCatalog() {
        this(URI.create("https://api.openai.com/v1/models"), URI.create("https://generativelanguage.googleapis.com/v1beta/models"));
    }

    AiModelCatalog(URI openaiList, URI geminiList) {
        this.openaiList = openaiList;
        this.geminiList = geminiList;
    }

    CompletableFuture<List<Model>> fetch(AiLyrics.Engine engine, String key) {
        if (key.isBlank()) return CompletableFuture.failedFuture(new AiLyrics.Failure(engine.label + " API 키를 먼저 설정하세요.", false));
        return fetchPage(engine, key, "", new LinkedHashMap<>(), new HashSet<>());
    }

    CompletableFuture<List<Model>> fetchLocal(PlaybackBridge bridge, java.util.UUID player, AiLyrics.Engine engine) {
        return bridge.localAi(player, engine, Map.of("kind", "models", "engine", engine.id())).thenCompose(reply -> {
            try {
                return CompletableFuture.completedFuture(readPage(engine, AiLyrics.localResult(reply)).models());
            } catch (ParseException | AiLyrics.Failure error) {
                return CompletableFuture.failedFuture(error);
            }
        });
    }

    private CompletableFuture<List<Model>> fetchPage(AiLyrics.Engine engine, String key, String cursor,
                                                      Map<String, Model> models, Set<String> visited) {
        if (!visited.add(cursor)) return CompletableFuture.failedFuture(new AiLyrics.Failure("모델 API가 동일한 페이지를 반복해서 반환했습니다.", false));
        boolean openai = engine == AiLyrics.Engine.OPENAI;
        String encoded = URLEncoder.encode(cursor, StandardCharsets.UTF_8);
        URI uri = URI.create(openai
            ? openaiList + "?limit=100" + (cursor.isEmpty() ? "" : "&after=" + encoded)
            : geminiList + "?pageSize=100" + (cursor.isEmpty() ? "" : "&pageToken=" + encoded));
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(12)).header("Accept", "application/json")
            .header(openai ? "Authorization" : "x-goog-api-key", openai ? "Bearer " + key : key).GET().build();
        var handler = HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8), 1_000_000);
        return client.sendAsync(request, handler).thenCompose(response -> {
            if (response.statusCode() != 200) {
                long delay = AiLyrics.retryAfterMillis(response.headers().firstValue("Retry-After").orElse(""), Instant.now());
                return CompletableFuture.failedFuture(AiLyrics.responseFailure(response.statusCode(), "", delay));
            }
            try {
                Page page = readPage(engine, response.body());
                for (Model model : page.models()) models.putIfAbsent(model.id(), model);
                if (page.next().isEmpty()) return CompletableFuture.completedFuture(List.copyOf(models.values()));
                return fetchPage(engine, key, page.next(), models, visited);
            } catch (ParseException | AiLyrics.Failure malformed) {
                return CompletableFuture.failedFuture(new AiLyrics.Failure("모델 목록 응답을 읽을 수 없습니다.", false));
            }
        });
    }

    private static Page readPage(AiLyrics.Engine engine, String json) throws ParseException, AiLyrics.Failure {
        boolean openai = engine == AiLyrics.Engine.OPENAI;
        Object parsed = new JSONParser().parse(json);
        if (!(parsed instanceof Map<?, ?> page)) {
            throw new AiLyrics.Failure("모델 목록 형식이 올바르지 않습니다.", false);
        }
        Object catalog = openai ? page.get("data") : page.containsKey("models") ? page.get("models") : List.of();
        if (!(catalog instanceof List<?> entries)) throw new AiLyrics.Failure("모델 목록 형식이 올바르지 않습니다.", false);
        var models = new ArrayList<Model>();
        for (Object entry : entries) {
            if (!(entry instanceof Map<?, ?> model)) continue;
            String id = LyricsTrack.string(model.get(openai ? "id" : "name"));
            if (!openai && id.startsWith("models/")) id = id.substring("models/".length());
            if (!supportsText(engine, id)) continue;
            String label = openai ? "" : LyricsTrack.clean(LyricsTrack.string(model.get("displayName")), 80).strip();
            boolean generate = !openai && model.get("supportedGenerationMethods") instanceof List<?> methods && methods.contains("generateContent");
            if (!openai && !generate) continue;
            models.add(new Model(id, label.isEmpty() ? id : label, generate));
        }
        String next;
        if (openai) {
            next = Boolean.TRUE.equals(page.get("has_more")) ? LyricsTrack.string(page.get("last_id")) : "";
            if (Boolean.TRUE.equals(page.get("has_more")) && next.isBlank()) {
                throw new AiLyrics.Failure("다음 OpenAI 모델 페이지를 찾을 수 없습니다.", false);
            }
        } else next = LyricsTrack.string(page.get("nextPageToken"));
        return new Page(List.copyOf(models), next);
    }

    static boolean validId(AiLyrics.Engine engine, String id) {
        return id.matches(engine == AiLyrics.Engine.OPENAI ? "[A-Za-z0-9_.:-]{1,256}" : "[A-Za-z0-9_.-]{1,256}");
    }

    static boolean supportsText(AiLyrics.Engine engine, String id) {
        if (!validId(engine, id)) return false;
        String base = id;
        if (engine == AiLyrics.Engine.OPENAI && id.startsWith("ft:")) {
            String[] components = id.split(":", 3);
            if (components.length < 3) return false;
            base = components[1];
        }
        return (engine == AiLyrics.Engine.OPENAI ? OPENAI_TEXT : GEMINI_TEXT).matcher(base).matches();
    }

    @Override public void close() { client.shutdownNow(); }
}
