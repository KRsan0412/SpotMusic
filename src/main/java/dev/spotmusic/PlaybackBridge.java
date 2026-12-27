package dev.spotmusic;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.json.simple.parser.JSONParser;
import org.json.simple.parser.ParseException;

final class PlaybackBridge implements AutoCloseable {
    private static final String PREFIX = "/spotmusic/v1/";
    static final String PAIR_PATH = PREFIX + "pair";
    static final String PLAYBACK_PATH = PREFIX + "playback";
    private static final int MAX_BODY = 4096;
    private static final int MAX_TIME = 7_200_000;
    private static final long CODE_LIFETIME = Duration.ofMinutes(3).toNanos();
    private static final long SAMPLE_LIFETIME = Duration.ofSeconds(7).toNanos();
    private static final long UPDATE_INTERVAL = Duration.ofMillis(200).toNanos();

    private final SecureRandom random = new SecureRandom();
    private final Map<String, Invitation> invitations = new HashMap<>();
    private final Map<UUID, Connection> players = new HashMap<>();
    private final Map<String, Connection> tokens = new HashMap<>();
    private final HttpServer server;
    private final ThreadPoolExecutor executor;
    private URI publicUrl;

    record Sample(String title, String artist, String album, long positionMs, long durationMs,
                  boolean playing, boolean timed, long receivedNanos) {
        long positionAt(long now) {
            long position = positionMs + (playing && timed ? TimeUnit.NANOSECONDS.toMillis(Math.max(0, now - receivedNanos)) : 0);
            return Math.min(clockEndMs(), position);
        }

        long clockEndMs() { return durationMs > 0 ? durationMs : MAX_TIME; }
    }

    record State(Sample sample) {}
    private record Invitation(UUID player, long expiresNanos) {}

    private static final class Connection {
        final String token;
        Sample sample;

        Connection(String token) {
            this.token = token;
        }
    }

    PlaybackBridge(int port, String address) throws IOException {
        URI configured = validatePublicUrl(address);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 32);
        publicUrl = configured == null ? loopbackUrl() : configured;
        executor = new ThreadPoolExecutor(2, 4, 20, TimeUnit.SECONDS, new ArrayBlockingQueue<>(24),
            Thread.ofPlatform().daemon().name("SpotMusic media bridge-", 0).factory(), new ThreadPoolExecutor.AbortPolicy());
        server.setExecutor(executor);
        server.createContext(PAIR_PATH, this::pair);
        server.createContext(PLAYBACK_PATH, this::playback);
        server.start();
    }

    int port() { return server.getAddress().getPort(); }

    private URI loopbackUrl() { return URI.create("http://127.0.0.1:" + port()); }

    synchronized void setPublicUrl(String address) {
        URI configured = validatePublicUrl(address);
        publicUrl = configured == null ? loopbackUrl() : configured;
    }

    private static URI validatePublicUrl(String address) {
        URI configured = address.isBlank() ? null : URI.create(address.strip());
        if (configured != null && (!"https".equalsIgnoreCase(configured.getScheme()) || configured.getHost() == null
            || configured.getRawUserInfo() != null || configured.getRawQuery() != null || configured.getRawFragment() != null
            || !configured.getRawPath().matches("/?"))) {
            throw new IllegalArgumentException("playback-bridge.public-url must be an HTTPS origin");
        }
        return configured;
    }

    synchronized String invitation(UUID player, URI discoveredAddress) {
        long now = System.nanoTime();
        invitations.values().removeIf(invite -> invite.player().equals(player) || now - invite.expiresNanos() >= 0);
        String code = token(24);
        invitations.put(code, new Invitation(player, now + CODE_LIFETIME));
        URI address = discoveredAddress == null ? publicUrl : discoveredAddress;
        return address.toASCIIString().replaceFirst("/$", "") + "|" + code;
    }

    synchronized State state(UUID player, long now) {
        Connection connection = players.get(player);
        if (connection == null) return null;
        Sample sample = connection.sample;
        if (sample != null && now - sample.receivedNanos() >= SAMPLE_LIFETIME) {
            connection.sample = null;
            sample = null;
        }
        return new State(sample);
    }

    synchronized void disconnect(UUID player) {
        invitations.values().removeIf(invite -> invite.player().equals(player));
        Connection old = players.remove(player);
        if (old != null) tokens.remove(old.token);
    }

    private void pair(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!accept(exchange, "pair")) return;
            String code = bearer(exchange);
            if (code == null) {
                send(exchange, 401, "{}");
                return;
            }
            String token = redeem(code);
            if (token == null) send(exchange, 401, "{}");
            else send(exchange, 200, "{\"token\":\"" + token + "\"}");
        }
    }

    private synchronized String redeem(String code) {
        Invitation invite = invitations.remove(code);
        if (invite == null || System.nanoTime() - invite.expiresNanos() >= 0) return null;
        disconnect(invite.player());
        Connection connection = new Connection(token(32));
        players.put(invite.player(), connection);
        tokens.put(connection.token, connection);
        return connection.token;
    }

    private void playback(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!accept(exchange, "playback")) return;
            String token = bearer(exchange);
            int status = permitted(token, System.nanoTime());
            if (status != 204) {
                send(exchange, status, "{}");
                return;
            }
            byte[] input = exchange.getRequestBody().readNBytes(MAX_BODY + 1);
            if (input.length > MAX_BODY) {
                send(exchange, 413, "{}");
                return;
            }
            try {
                Sample sample = parse(input);
                send(exchange, update(token, sample), "{}");
            } catch (ParseException | IllegalArgumentException error) {
                send(exchange, 400, "{}");
            }
        }
    }

    private synchronized int permitted(String token, long now) {
        Connection connection = tokens.get(token);
        if (connection == null) return 401;
        Sample sample = connection.sample;
        return sample != null && now - sample.receivedNanos() < UPDATE_INTERVAL ? 429 : 204;
    }

    private synchronized int update(String token, Sample sample) {
        int status = permitted(token, sample.receivedNanos());
        if (status == 204) tokens.get(token).sample = sample;
        return status;
    }

    private static Sample parse(byte[] input) throws ParseException {
        Object parsed = new JSONParser().parse(new String(input, StandardCharsets.UTF_8));
        if (!(parsed instanceof Map<?, ?> data)) throw new IllegalArgumentException("Expected a JSON object");
        String title = LyricsTrack.clean(LyricsTrack.string(data.get("title")), 140).strip();
        String artist = LyricsTrack.clean(LyricsTrack.string(data.get("artist")), 90).strip();
        String album = LyricsTrack.clean(LyricsTrack.string(data.get("album")), 140).strip();
        long duration = Math.max(0, LyricsTrack.time(data.get("durationMs")));
        long position = LyricsTrack.time(data.get("positionMs"));
        boolean playing = !title.isEmpty() && Boolean.TRUE.equals(data.get("playing"));
        boolean timed = position >= 0 && Boolean.TRUE.equals(data.get("timed"));
        return new Sample(title, artist, album, Math.max(0, position), duration, playing, timed, System.nanoTime());
    }

    private static boolean accept(HttpExchange exchange, String route) throws IOException {
        if (!(PREFIX + route).equals(exchange.getRequestURI().getRawPath())) {
            send(exchange, 404, "{}");
            return false;
        }
        if (!"POST".equals(exchange.getRequestMethod())) {
            exchange.getResponseHeaders().set("Allow", "POST");
            send(exchange, 405, "{}");
            return false;
        }
        return true;
    }

    private static String bearer(HttpExchange exchange) {
        String value = exchange.getRequestHeaders().getFirst("Authorization");
        if (value == null || !value.startsWith("Bearer ") || value.length() > 55) return null;
        String token = value.substring(7);
        return token.matches("[A-Za-z0-9_-]{32,43}") ? token : null;
    }

    private static void send(HttpExchange exchange, int status, String json) throws IOException {
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        if (status == 204) {
            exchange.sendResponseHeaders(204, -1);
            return;
        }
        byte[] output = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, output.length);
        exchange.getResponseBody().write(output);
    }

    private String token(int length) {
        byte[] bytes = new byte[length];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
        synchronized (this) {
            invitations.clear();
            players.clear();
            tokens.clear();
        }
    }
}
