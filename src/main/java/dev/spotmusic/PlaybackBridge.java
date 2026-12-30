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
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.json.simple.JSONValue;
import org.json.simple.parser.JSONParser;
import org.json.simple.parser.ParseException;

final class PlaybackBridge implements AutoCloseable {
    private static final String PREFIX = "/spotmusic/v1/";
    static final String PAIR_PATH = PREFIX + "pair";
    static final String PLAYBACK_PATH = PREFIX + "playback";
    private static final String ANDROID_SHARE_QUERY = "open=android";
    private static final int MAX_BODY = 128_000;
    private static final int MAX_AI_JOBS = 6;
    private static final int MAX_TIME = 7_200_000;
    private static final long CODE_LIFETIME = Duration.ofMinutes(3).toNanos();
    private static final long SAMPLE_LIFETIME = Duration.ofSeconds(7).toNanos();
    private static final long UPDATE_INTERVAL = Duration.ofMillis(200).toNanos();

    private final SecureRandom random = new SecureRandom();
    private final Map<String, Invitation> invitations = new HashMap<>();
    private final Map<UUID, Connection> players = new HashMap<>();
    private final Map<String, Connection> tokens = new HashMap<>();
    private final Map<String, MobilePair> mobilePairs = new HashMap<>();
    private final Map<UUID, String> online = new HashMap<>();
    private final CompanionRegistrations registrations;
    private final HttpServer server;
    private final ThreadPoolExecutor executor;
    private URI publicUrl;
    private URI discoveredUrl;
    private long connectionSequence;

    record Sample(String title, String artist, String album, long positionMs, long durationMs,
                  boolean playing, boolean timed, long receivedNanos) {
        long positionAt(long now) {
            long position = positionMs + (playing && timed ? TimeUnit.NANOSECONDS.toMillis(Math.max(0, now - receivedNanos)) : 0);
            return Math.min(clockEndMs(), position);
        }

        long clockEndMs() { return durationMs > 0 ? durationMs : MAX_TIME; }
    }

    record State(Sample sample, long sequence, boolean companion) {}
    record Control(String action, String engine, String model) {}
    private record Invitation(UUID player, String nickname, URI origin, long expiresNanos) {}
    private static final class MobilePair {
        final String requestToken;
        final URI origin;
        final long expires;
        String connectionToken;

        MobilePair(String requestToken, URI origin, long expires) {
            this.requestToken = requestToken;
            this.origin = origin;
            this.expires = expires;
        }
    }
    private record AiJob(String id, Map<String, Object> request, CompletableFuture<Map<?, ?>> result) {}

    private static final class Connection {
        final String token;
        final URI origin;
        final long sequence;
        final ArrayDeque<AiJob> jobs = new ArrayDeque<>();
        Map<?, ?> localAi = Map.of();
        Map<String, Object> settings = Map.of();
        boolean companion;
        Control control;
        Sample sample;

        Connection(String token, URI origin, long sequence) {
            this.token = token;
            this.origin = origin;
            this.sequence = sequence;
        }
    }

    PlaybackBridge(int port, String address, CompanionRegistrations registrations) throws IOException {
        this.registrations = registrations;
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

    synchronized void useDiscoveredUrl(URI address) { discoveredUrl = address; }

    synchronized void joined(UUID player, String nickname) { online.put(player, nickname); }

    synchronized void left(UUID player) {
        online.remove(player);
        closeConnection(player);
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

    synchronized String invitation(UUID player, String nickname, URI discoveredAddress) {
        long now = System.nanoTime();
        invitations.values().removeIf(invite -> invite.player().equals(player) || now - invite.expiresNanos() >= 0);
        // Keep the existing 32-character wire format and omit easily confused glyphs.
        String alphabet = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
        StringBuilder characters = new StringBuilder(32);
        for (int index = 0; index < 32; index++) {
            characters.append(alphabet.charAt(random.nextInt(alphabet.length())));
        }
        String code = characters.toString();
        URI address = discoveredAddress == null ? publicUrl : discoveredAddress;
        invitations.put(code, new Invitation(player, nickname, address, now + CODE_LIFETIME));
        return address.toASCIIString().replaceFirst("/$", "") + "|" + code;
    }

    synchronized URI androidShareLink(URI discoveredAddress) {
        URI address = discoveredAddress == null ? publicUrl : discoveredAddress;
        return "https".equalsIgnoreCase(address.getScheme()) ? address.resolve(PAIR_PATH + "?" + ANDROID_SHARE_QUERY) : null;
    }

    synchronized State state(UUID player, long now) {
        Connection connection = players.get(player);
        if (connection == null) return null;
        Sample sample = connection.sample;
        if (sample != null && now - sample.receivedNanos() >= SAMPLE_LIFETIME) {
            connection.sample = null;
            sample = null;
        }
        return new State(sample, connection.sequence, connection.companion);
    }

    synchronized Control takeControl(UUID player, long sequence) {
        Connection connection = players.get(player);
        if (connection == null || connection.sequence != sequence) return null;
        Control control = connection.control;
        connection.control = null;
        return control;
    }

    synchronized void companionSettings(UUID player, long sequence, Map<String, Object> settings) {
        Connection connection = players.get(player);
        if (connection != null && connection.sequence == sequence) connection.settings = settings;
    }

    synchronized void disconnect(UUID player) {
        invitations.values().removeIf(invite -> invite.player().equals(player));
        closeConnection(player);
    }

    synchronized void revokeRegistrations(UUID player) throws IOException {
        registrations.revoke(player);
        disconnect(player);
    }

    private void closeConnection(UUID player) {
        Connection old = players.remove(player);
        if (old != null) {
            tokens.remove(old.token);
            cancelJobs(old);
        }
    }

    synchronized URI origin(UUID player) {
        Connection connection = players.get(player);
        return connection == null ? null : connection.origin;
    }

    synchronized boolean supportsLocalAi(UUID player, AiLyrics.Engine engine) {
        return localAiConnection(player, engine) != 0;
    }

    synchronized long localAiConnection(UUID player, AiLyrics.Engine engine) {
        Connection connection = players.get(player);
        return connection != null && "https".equalsIgnoreCase(connection.origin.getScheme())
            && connection.sample != null && System.nanoTime() - connection.sample.receivedNanos() < SAMPLE_LIFETIME
            && Boolean.TRUE.equals(connection.localAi.get(engine.id())) ? connection.sequence : 0;
    }

    synchronized CompletableFuture<Map<?, ?>> localAi(UUID player, AiLyrics.Engine engine, Map<String, Object> request) {
        if (!supportsLocalAi(player, engine)) {
            return CompletableFuture.failedFuture(new AiLyrics.Failure("HTTPS로 연결된 Windows 도우미에 " + engine.label + " 개인 키를 설정하세요.", false));
        }
        Connection connection = players.get(player);
        connection.jobs.removeIf(job -> job.result().isDone());
        for (AiJob job : connection.jobs) {
            if (job.request().equals(request)) return job.result();
        }
        if (connection.jobs.size() >= MAX_AI_JOBS) {
            return CompletableFuture.failedFuture(new AiLyrics.Failure("Windows 도우미의 AI 요청 대기열이 가득 찼습니다.", true));
        }
        var result = new CompletableFuture<Map<?, ?>>();
        connection.jobs.add(new AiJob(token(24), request, result));
        return result.orTimeout(90, TimeUnit.SECONDS);
    }

    synchronized void cancelLocalAi() {
        players.values().forEach(PlaybackBridge::cancelJobs);
    }

    private static void cancelJobs(Connection connection) {
        var error = new AiLyrics.Failure("Windows 도우미의 개인 AI 요청이 취소됐습니다.", true);
        while (!connection.jobs.isEmpty()) connection.jobs.removeFirst().result().completeExceptionally(error);
    }

    private void pair(HttpExchange exchange) throws IOException {
        try (exchange) {
            if ("GET".equals(exchange.getRequestMethod()) && PAIR_PATH.equals(exchange.getRequestURI().getRawPath())
                && ANDROID_SHARE_QUERY.equals(exchange.getRequestURI().getRawQuery())) {
                sendAndroidSharePage(exchange);
                return;
            }
            if (!accept(exchange, "pair")) return;
            String code = bearer(exchange);
            byte[] body = exchange.getRequestBody().readNBytes(1025);
            if (body.length > 1024) { send(exchange, 413, "{}"); return; }
            try {
                Object value = body.length == 0 ? Map.of() : new JSONParser().parse(new String(body, StandardCharsets.UTF_8));
                if (value instanceof Map<?, ?> data) {
                    if ("register".equals(data.get("flow")) || "connect".equals(data.get("flow"))) {
                        String nickname = LyricsTrack.string(data.get("nickname"));
                        var response = "register".equals(data.get("flow")) ? register(code, nickname) : reconnect(code, nickname);
                        send(exchange, response.status(), response.body());
                        return;
                    }
                    if ("mobile-start".equals(data.get("flow"))) {
                        var response = startMobilePair(LyricsTrack.string(data.get("origin")));
                        send(exchange, response.status(), response.body());
                        return;
                    }
                    if ("mobile-poll".equals(data.get("flow"))) {
                        var response = pollMobilePair(code);
                        send(exchange, response.status(), response.body());
                        return;
                    }
                    if ("mobile-cancel".equals(data.get("flow"))) {
                        cancelMobilePair(code);
                        send(exchange, 204, "{}");
                        return;
                    }
                }
            } catch (ParseException | IllegalArgumentException error) {
                send(exchange, 400, "{}");
                return;
            }
            if (code == null) { send(exchange, 401, "{}"); return; }
            String token = redeem(code);
            if (token == null) send(exchange, 401, "{}");
            else send(exchange, 200, "{\"token\":\"" + token + "\"}");
        }
    }

    private static void sendAndroidSharePage(HttpExchange exchange) throws IOException {
        try (var page = PlaybackBridge.class.getResourceAsStream("/android-connect.html")) {
            if (page == null) { send(exchange, 404, "{}"); return; }
            byte[] html = page.readAllBytes();
            var headers = exchange.getResponseHeaders();
            headers.set("Cache-Control", "no-store");
            headers.set("Content-Type", "text/html; charset=UTF-8");
            headers.set("Referrer-Policy", "no-referrer");
            headers.set("X-Content-Type-Options", "nosniff");
            headers.set("Content-Security-Policy", "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; base-uri 'none'; frame-ancestors 'none'");
            exchange.sendResponseHeaders(200, html.length);
            exchange.getResponseBody().write(html);
        }
    }

    private synchronized Update startMobilePair(String address) {
        URI origin = validatePublicUrl(address);
        if (origin == null) return new Update(400, "{}");
        long now = System.nanoTime();
        mobilePairs.values().removeIf(pair -> now - pair.expires >= 0);
        if (mobilePairs.size() >= 128) return new Update(429, "{}");
        String pin;
        do pin = String.format(Locale.ROOT, "%08d", random.nextInt(100_000_000));
        while (mobilePairs.containsKey(pin));
        String secret = token(32);
        mobilePairs.put(pin, new MobilePair(secret, origin, now + CODE_LIFETIME));
        return new Update(200, JSONValue.toJSONString(Map.of("pin", pin, "requestToken", secret)));
    }

    synchronized boolean claimMobilePair(UUID player, String pin) {
        MobilePair pending = mobilePairs.get(pin);
        if (pending == null || pending.connectionToken != null || System.nanoTime() - pending.expires >= 0) return false;
        pending.connectionToken = connect(player, pending.origin);
        return true;
    }

    private synchronized Update pollMobilePair(String secret) {
        if (secret == null) return new Update(401, "{}");
        for (var pair : mobilePairs.values()) {
            if (!pair.requestToken.equals(secret)) continue;
            if (System.nanoTime() - pair.expires >= 0) return new Update(410, "{}");
            if (pair.connectionToken == null) return new Update(204, "{}");
            return tokens.containsKey(pair.connectionToken)
                ? new Update(200, JSONValue.toJSONString(Map.of("token", pair.connectionToken))) : new Update(410, "{}");
        }
        return new Update(410, "{}");
    }

    private synchronized void cancelMobilePair(String secret) {
        if (secret == null) return;
        mobilePairs.values().removeIf(pair -> pair.requestToken.equals(secret));
    }

    private synchronized String redeem(String code) {
        Invitation invite = invitations.remove(code);
        if (invite == null || System.nanoTime() - invite.expiresNanos() >= 0) return null;
        return connect(invite.player(), invite.origin());
    }

    private synchronized Update register(String code, String nickname) {
        Invitation invite = invitations.get(code);
        if (invite == null || System.nanoTime() - invite.expiresNanos() >= 0) return new Update(401, "{}");
        if (!invite.nickname().equalsIgnoreCase(nickname)) return new Update(403, "{}");
        String credential = token(32);
        try {
            if (!registrations.add(credential, invite.player())) return new Update(429, "{}");
        } catch (IOException error) {
            return new Update(500, "{}");
        }
        invitations.remove(code);
        return new Update(200, JSONValue.toJSONString(Map.of("registration", credential)));
    }

    private synchronized Update reconnect(String credential, String nickname) {
        UUID player = registrations.find(credential);
        if (player == null) return new Update(401, "{}");
        String actual = online.get(player);
        if (actual == null) return new Update(409, "{}");
        if (!actual.equalsIgnoreCase(nickname)) return new Update(403, "{}");
        URI origin = discoveredUrl == null ? publicUrl : discoveredUrl;
        return new Update(200, JSONValue.toJSONString(Map.of("token", connect(player, origin))));
    }

    private String connect(UUID player, URI origin) {
        closeConnection(player);
        Connection connection = new Connection(token(32), origin, ++connectionSequence);
        players.put(player, connection);
        tokens.put(connection.token, connection);
        return connection.token;
    }

    private void playback(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!accept(exchange, "playback")) return;
            String token = bearer(exchange);
            int status = permitted(token, System.nanoTime());
            if (status == 401) {
                send(exchange, status, "{}");
                return;
            }
            byte[] input = exchange.getRequestBody().readNBytes(MAX_BODY + 1);
            if (input.length > MAX_BODY) {
                send(exchange, 413, "{}");
                return;
            }
            try {
                Object parsed = new JSONParser().parse(new String(input, StandardCharsets.UTF_8));
                if (!(parsed instanceof Map<?, ?> data)) throw new IllegalArgumentException("Expected a JSON object");
                var response = update(token, parse(data), data);
                send(exchange, response.status(), response.body());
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

    private record Update(int status, String body) {}

    private synchronized Update update(String token, Sample sample, Map<?, ?> data) {
        Connection connection = tokens.get(token);
        if (connection == null) return new Update(401, "{}");
        if (Boolean.TRUE.equals(data.get("disconnect"))) {
            tokens.remove(token);
            players.values().remove(connection);
            cancelJobs(connection);
            return new Update(204, "{}");
        }
        int status = permitted(token, sample.receivedNanos());
        if (status != 204) return new Update(status, "{}");
        connection.sample = sample;
        connection.companion = Boolean.TRUE.equals(data.get("companion"));
        if (connection.companion && data.get("control") instanceof Map<?, ?> control) {
            String action = LyricsTrack.string(control.get("action"));
            String engine = LyricsTrack.string(control.get("engine"));
            String model = LyricsTrack.string(control.get("model"));
            if (action.matches("models|select|test") && engine.matches("openai|gemini") && model.length() <= 256) {
                connection.control = new Control(action, engine, model);
            }
        }
        var response = new HashMap<String, Object>();
        if (connection.companion) response.put("settings", connection.settings);
        if (!"https".equalsIgnoreCase(connection.origin.getScheme()) || !(data.get("localAi") instanceof Map<?, ?> capabilities)) {
            connection.localAi = Map.of();
            cancelJobs(connection);
        } else {
            connection.localAi = capabilities;
            connection.jobs.removeIf(job -> job.result().isDone());
            AiJob job = connection.jobs.peekFirst();
            if (job != null && data.get("aiReply") instanceof Map<?, ?> reply && job.id().equals(reply.get("id"))) {
                connection.jobs.removeFirst();
                job.result().complete(reply);
                job = connection.jobs.peekFirst();
            }
            if (job != null) response.put("aiJob", Map.of("id", job.id(), "request", job.request()));
        }
        return response.isEmpty() ? new Update(204, "{}") : new Update(200, JSONValue.toJSONString(response));
    }

    private static Sample parse(Map<?, ?> data) {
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
            mobilePairs.clear();
            players.values().forEach(PlaybackBridge::cancelJobs);
            players.clear();
            tokens.clear();
        }
    }
}
