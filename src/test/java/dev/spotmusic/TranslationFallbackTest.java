package dev.spotmusic;

import com.sun.net.httpserver.*;
import java.net.*;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public final class TranslationFallbackTest {
    private static void send(HttpExchange e, int status, String data) throws java.io.IOException {
        var bytes = data.getBytes(StandardCharsets.UTF_8);
        e.sendResponseHeaders(status, bytes.length);
        try (var out = e.getResponseBody()) { out.write(bytes); }
    }
    public static void main(String[] args) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var first = new AtomicInteger();
        var web = new AtomicInteger();
        server.createContext("/limit", e -> {
            first.incrementAndGet();
            send(e, 429, "{}");
        });
        server.createContext("/web", e -> {
            var body = new String(e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (e.getRequestHeaders().containsKey("X-Goog-Api-Key") || !body.contains("tl=ja")) send(e, 400, "{}");
            else if (web.incrementAndGet() == 1) send(e, 200, "[[[\"白\"],[\"月\"]]]");
            else send(e, 503, "{}");
        });
        server.createContext("/google", e -> send(e, "g".equals(e.getRequestHeaders().getFirst("X-Goog-Api-Key")) ? 200 : 401,
            "{\"data\":{\"translations\":[{\"translatedText\":\"夜\"}]}}"));
        server.createContext("/azure", e -> send(e, "a".equals(e.getRequestHeaders().getFirst("Ocp-Apim-Subscription-Key"))
            && "east".equals(e.getRequestHeaders().getFirst("Ocp-Apim-Subscription-Region")) ? 200 : 401,
            "[{\"translations\":[{\"text\":\"星\"}]}]"));
        server.start();
        try {
            URI root = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
            var client = HttpClient.newHttpClient();
            var fallback = new TranslationFallback(client, root.resolve("/web"), root.resolve("/google"),
                root.resolve("/azure"), "", "a", "east");
            var service = new VideoTranslation(client, root.resolve("/limit"), fallback);
            for (String title : List.of("Moon", "Moon", "Star")) {
                var result = service.expand(List.of(new LyricsLibrary.Query(title, "123", "", 200, true)));
                if (result.stream().noneMatch(q -> q.title().equals(title.equals("Moon") ? "白月" : "星")))
                    throw new AssertionError(result);
            }
            if (first.get() != 1 || web.get() != 2) throw new AssertionError("cooldown/cache");
            var cloud = new TranslationFallback(client, root.resolve("/web"), root.resolve("/google"),
                root.resolve("/azure"), "g", "", "");
            if (!cloud.translate("Night", "en", "ja").get().equals("夜")) throw new AssertionError("cloud");
        } finally { server.stop(0); }
    }
}
