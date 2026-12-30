package dev.spotmusic;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.json.simple.parser.JSONParser;

final class VersionCheck {
    private final JavaPlugin plugin;
    private final Source main = new Source("SpotMusic", "SpotMusic");
    private final Source addon = new Source("ivLyrics", "SpotMusic-ivLyricsAddon");

    VersionCheck(JavaPlugin plugin) { this.plugin = plugin; }

    String addonVersion() {
        var installed = plugin.getServer().getPluginManager().getPlugin("SpotMusicIvLyrics");
        return installed != null && installed.isEnabled() ? installed.getPluginMeta().getVersion() : "";
    }

    void show(CommandSender sender) {
        main.check(sender, plugin.getPluginMeta().getVersion());
        String version = addonVersion();
        if (version.isEmpty()) sender.sendMessage(Component.text("ivLyrics 애드온 · 미설치 또는 비활성화", NamedTextColor.GRAY));
        else addon.check(sender, version);
    }

    static String parse(String body) {
        try {
            Object json = new JSONParser().parse(body);
            if (json instanceof Map<?,?> map && !Boolean.TRUE.equals(map.get("draft"))
                    && !Boolean.TRUE.equals(map.get("prerelease")) && map.get("tag_name") instanceof String tag
                    && tag.matches("v?[0-9]{1,9}\\.[0-9]{1,9}\\.[0-9]{1,9}")) return tag.replaceFirst("^v", "");
        } catch (Exception ignored) { }
        return "";
    }

    static int compare(String current, String latest) {
        var a = current.split("\\.");
        var b = latest.split("\\.");
        for (int i = 0; i < 3; i++) {
            int diff = Integer.compare(Integer.parseInt(a[i]), Integer.parseInt(b[i]));
            if (diff != 0) return diff;
        }
        return 0;
    }

    // State and messages are confined to the server thread. One lookup per repository.
    private final class Source {
        final String name, repo;
        final Set<CommandSender> waiting = new HashSet<>();
        long expires;
        String latest = "";
        Source(String name, String slug) {
            this.name = name;
            repo = "KRsan0412/" + slug;
        }

        void check(CommandSender sender, String current) {
            if (System.currentTimeMillis() < expires) {
                report(sender, current);
                return;
            }
            if (!waiting.add(sender)) return;
            sender.sendMessage(Component.text(name + " v" + current + " · GitHub 확인 중…", NamedTextColor.GRAY));
            if (waiting.size() > 1) return;
            plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
                String result = lookup(this == addon
                    ? "https://raw.githubusercontent.com/KRsan0412/SpotMusic/main/ivlyrics-version.json"
                    : "https://api.github.com/repos/" + repo + "/releases/latest");
                if (!plugin.isEnabled()) return;
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    latest = result;
                    expires = System.currentTimeMillis() + (result.isEmpty() ? 60_000 : 600_000);
                    for (var target : waiting) {
                        if (!(target instanceof Player p) || p.isOnline()) report(target, current);
                    }
                    waiting.clear();
                });
            });
        }

        void report(CommandSender sender, String current) {
            String prefix = name + " v" + current + " · ";
            String status = "GitHub 확인 실패";
            var color = NamedTextColor.YELLOW;
            if (!latest.isEmpty() && current.matches("[0-9]{1,9}\\.[0-9]{1,9}\\.[0-9]{1,9}")) {
                int order = compare(current, latest);
                status = order < 0 ? "새 버전 v" + latest + (this == addon ? " [저장소 접근 권한 필요]" : " [다운로드]") :
                    order == 0 ? "최신 버전" : "공개 버전 v" + latest + "보다 높음";
                color = order < 0 ? NamedTextColor.AQUA : NamedTextColor.GREEN;
            }
            sender.sendMessage(Component.text(prefix + status, color)
                .clickEvent(ClickEvent.openUrl("https://github.com/" + repo + "/releases/latest")));
        }
    }

    static String lookup(String url) {
        var request = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(8)).header("User-Agent", "SpotMusic-VersionCheck")
            .header("Accept", "application/vnd.github+json").build();
        try (var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build()) {
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            return response.statusCode() == 200 ? parse(response.body()) : "";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) { }
        return "";
    }
}
