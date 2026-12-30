package dev.spotmusic;

import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

public final class VideoTranslationTest {
    public static void main(String[] args) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var count = new AtomicInteger();
        server.createContext("/translate", e -> {
            count.incrementAndGet();
            var params = URLDecoder.decode(e.getRequestURI().getQuery(), StandardCharsets.UTF_8);
            var artist = params.endsWith("가수");
            var english = params.contains("|en");
            var result = artist ? (english ? "Singer" : "歌手") : (english ? "Moon" : "月");
            var bytes = ("{\"responseStatus\":200,\"responseData\":{\"translatedText\":\"" + result + "\"}}").getBytes(StandardCharsets.UTF_8);
            e.sendResponseHeaders(params.contains("장애") ? 503 : 200, bytes.length);
            try (var out = e.getResponseBody()) { out.write(bytes); }
        });
        server.createContext("/api/search", e -> {
            var params = URLDecoder.decode(e.getRequestURI().getRawQuery(), StandardCharsets.UTF_8);
            String hit = params.equals("track_name=Moon&artist_name=歌手") ? "Moon" :
                params.startsWith("track_name=[MV] 가수 - 장애&artist_name=Channel") ? "[MV] 가수 - 장애" : "";
            String artist = hit.equals("Moon") ? "歌手" : "Channel";
            String json = hit.isEmpty() ? "[]" : "[{\"artistName\":\""+artist+"\",\"trackName\":\""+hit+"\",\"syncedLyrics\":\"[00:01.00]test\"}]";
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            e.sendResponseHeaders(200,bytes.length);
            try (var out = e.getResponseBody()) { out.write(bytes); }
        });
        server.start();
        URI base = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        try (var library = new LyricsLibrary(null, "test", Logger.getAnonymousLogger(), base, base.resolve("/translate"))) {
            library.setContact("test@example.com");
            for (String song : List.of("달", "달", "장애")) {
                library.resetLookups();
                var result = library.findAutomatic(new LyricsLibrary.Query("[MV] 가수 - " + song, "Channel", "", 0),
                    List.of(LyricProvider.LRCLIB)).get();
                if (result == null || !result.title().equals(song.equals("달") ? "Moon" : "[MV] 가수 - 장애"))
                    throw new AssertionError(song);
            }
            if (count.get() != 6) throw new AssertionError(count);
        } finally { server.stop(0); }
    }
}
