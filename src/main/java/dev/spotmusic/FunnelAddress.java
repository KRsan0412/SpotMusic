package dev.spotmusic;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import org.json.simple.parser.JSONParser;
import org.json.simple.parser.ParseException;

final class FunnelAddress {
    private static final int MAX_STATUS_BYTES = 128 * 1024;
    private static final long CACHE_NANOS = Duration.ofSeconds(10).toNanos();
    private final int bridgePort;
    private CompletableFuture<URI> cached;
    private long checkedAt;

    FunnelAddress(int bridgePort) {
        this.bridgePort = bridgePort;
    }

    synchronized CompletableFuture<URI> resolve(Executor executor) {
        long now = System.nanoTime();
        if (cached != null && (!cached.isDone() || now - checkedAt < CACHE_NANOS)) return cached;
        checkedAt = now;
        cached = CompletableFuture.supplyAsync(() -> {
            try {
                return query();
            } catch (IOException error) {
                throw new CompletionException(error);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new CompletionException(new IOException("Funnel 주소 조회가 중단됐습니다."));
            }
        }, executor);
        return cached;
    }

    private URI query() throws IOException, InterruptedException {
        Process status;
        try {
            status = new ProcessBuilder(executable(), "funnel", "status", "--json")
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        } catch (IOException unavailable) {
            throw new IOException("서버에서 Tailscale CLI를 실행할 수 없습니다. Tailscale 설치와 서버 프로세스의 PATH를 확인하세요.", unavailable);
        }
        status.onExit().completeOnTimeout(null, 5, TimeUnit.SECONDS)
            .thenAccept(exited -> { if (exited == null) status.destroyForcibly(); });
        try (var output = status.getInputStream()) {
            byte[] json = output.readNBytes(MAX_STATUS_BYTES + 1);
            if (json.length > MAX_STATUS_BYTES || !status.waitFor(5, TimeUnit.SECONDS) || status.exitValue() != 0) {
                throw new IOException("Tailscale Funnel 상태를 확인하지 못했습니다. 서버에서 tailscale funnel status를 실행해 보세요.");
            }
            return find(new String(json, StandardCharsets.UTF_8), bridgePort);
        } finally {
            if (status.isAlive()) status.destroyForcibly();
        }
    }

    private static String executable() {
        String programFiles = System.getenv("ProgramFiles");
        if (programFiles != null && System.getProperty("os.name", "").startsWith("Windows")) {
            Path installed = Path.of(programFiles, "Tailscale", "tailscale.exe");
            if (Files.isRegularFile(installed)) return installed.toString();
        }
        return "tailscale";
    }

    static URI find(String json, int bridgePort) throws IOException {
        Object parsed;
        try {
            parsed = new JSONParser().parse(json);
        } catch (ParseException invalid) {
            throw new IOException("Tailscale Funnel 상태를 읽을 수 없습니다.", invalid);
        }
        if (parsed instanceof Map<?, ?> config && config.get("AllowFunnel") instanceof Map<?, ?> allowed
            && config.get("Web") instanceof Map<?, ?> web) {
            for (int port : new int[] {8443, 443, 10000}) {
                for (var entry : allowed.entrySet()) {
                    if (!Boolean.TRUE.equals(entry.getValue()) || !(entry.getKey() instanceof String host)
                        || !host.matches("(?i)[a-z0-9-]+(?:\\.[a-z0-9-]+)+\\.ts\\.net:" + port)
                        || !forwardsBridge(web.get(host), bridgePort)) continue;
                    return URI.create("https://" + (port == 443 ? host.substring(0, host.lastIndexOf(':')) : host));
                }
            }
        }
        throw new IOException("SpotMusic 포트 " + bridgePort + "에 연결된 공개 Funnel을 찾지 못했습니다.");
    }

    private static boolean forwardsBridge(Object site, int port) {
        if (!(site instanceof Map<?, ?> config) || !(config.get("Handlers") instanceof Map<?, ?> handlers)
            || !(handlers.get("/") instanceof Map<?, ?> root) || !(root.get("Proxy") instanceof String proxy)) return false;
        if (!proxy.matches("http://(?:127\\.0\\.0\\.1|localhost):" + port + "/?")) return false;
        return handlers.keySet().stream().noneMatch(path -> path instanceof String mount && !mount.equals("/")
            && (matchesMount(mount, PlaybackBridge.PAIR_PATH) || matchesMount(mount, PlaybackBridge.PLAYBACK_PATH)));
    }

    private static boolean matchesMount(String mount, String path) {
        return path.equals(mount) || path.startsWith(mount.endsWith("/") ? mount : mount + "/");
    }
}
