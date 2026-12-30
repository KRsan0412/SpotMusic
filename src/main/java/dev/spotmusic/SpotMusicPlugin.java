package dev.spotmusic;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import java.io.IOException;
import java.net.URI;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.ServerLinks;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

public final class SpotMusicPlugin extends JavaPlugin implements Listener {
    private static final List<String> ACTIONS = List.of("first", "version", "link", "unlink", "revoke", "find", "local", "demo", "start", "pause", "seek", "stop", "help", "contact", "reload");
    private final VersionCheck versions = new VersionCheck(this);
    private static final String GUIDE_PERMISSION = "spotmusic.setup";
    private static final String RELOAD_PERMISSION = "spotmusic.reload";
    private static final String GUIDE_PENDING = "first-run-guide-pending";
    private static final String CONTACT_PERMISSION = "spotmusic.contact";
    private static final String CONTACT_SETTING = "lrclib.contact";
    private static final String AI_KEY_PERMISSION = "spotmusic.ai-key";
    private static final String DEMO = """
        version: '1.0'
        metadata:
          artist: SpotMusic
          title: 별빛 산책
          duration_ms: 12500
        lines:
          - text: '밤하늘에 작은 불빛'
            start_ms: 500
            end_ms: 4000
            words:
              - {text: '밤하늘에 ', start_ms: 500, end_ms: 1500}
              - {text: '작은 ', start_ms: 1500, end_ms: 2400}
              - {text: '불빛', start_ms: 2400, end_ms: 4000}
          - text: '발걸음마다 별이 피어나'
            start_ms: 4500
            end_ms: 8100
          - text: '우리 앞에 펼쳐진 길'
            start_ms: 8400
            end_ms: 11900
        """;

    static final class Session {
        PlayerPreferences preferences;
        final FloatingLyrics displays;
        Playback playback;
        Automatic automatic;
        long request;
        long linkRequest;
        LyricsTrack captionTrack;
        AiLyrics.Options captionOptions;
        long captionRevision;
        long captionAiConnection;
        long captionRun;
        List<String> captionOriginals = List.of();
        CaptionWork captionWork;
        final LinkedHashMap<String, List<List<String>>> captionLayouts = new LinkedHashMap<>();
        List<List<String>> usedCaptionLayout;
        boolean captionPending;
        boolean captionFresh;
        boolean keyNotice;
        boolean translationReady;
        boolean pronunciationReady;
        boolean aiTestPending;
        long companionConnection;
        long companionCatalogRequest;
        long lastCompanionCatalog;
        AiLyrics.Engine companionCatalogEngine;
        List<AiModelCatalog.Model> companionModels = List.of();
        String companionStatus = "";
        String busyGeminiModel = "";
        long geminiFallbackUntil;
        long geminiRetryAt;
        final Set<String> captionNotices = new HashSet<>();
        final Map<String, AiLyrics.Caption> captions = new HashMap<>();

        Session(PlayerPreferences preferences, FloatingLyrics displays) {
            this.preferences = preferences;
            this.displays = displays;
        }
    }

    private static final class Automatic {
        LyricsLibrary.Query query;
        PlaybackBridge.Sample sample;
        LyricsTrack pendingLyrics;
        boolean pendingLookup;
        boolean matched;
        boolean failureReported;
        long lookupAfter;
        long lookupGeneration;
    }

    private final Map<UUID, Session> sessions = new HashMap<>();
    private YamlConfiguration settings;
    private YamlConfiguration preferences;
    private AiKeyStore aiKeys;
    private final Set<String> pendingPreferences = new HashSet<>();
    private Path settingsFile;
    private Path preferencesFile;
    private BukkitTask saveTask;
    private LyricsLibrary library;
    private PlaybackBridge bridge;
    private CompanionRegistrations registrations;
    private FunnelAddress funnel;
    private AiLyrics ai;
    private AiModelCatalog modelCatalog;
    private long aiRevision;

    @Override
    public void onEnable() {
        Path dataDirectory = getDataFolder().toPath();
        Path localDirectory = dataDirectory.resolve("lyrics");
        settingsFile = dataDirectory.resolve("config.yml");
        preferencesFile = dataDirectory.resolve("preferences.yml");
        boolean firstInstall = Files.notExists(settingsFile) && Files.notExists(preferencesFile);
        saveDefaultConfig();
        if (Files.notExists(dataDirectory.resolve("video-aliases.txt"))) saveResource("video-aliases.txt", false);
        VideoTitles.reload(dataDirectory.resolve("video-aliases.txt"));
        try {
            Files.createDirectories(localDirectory);
            settings = readYaml(settingsFile);
            preferences = readYaml(preferencesFile);
        } catch (IOException | InvalidConfigurationException error) {
            getLogger().log(Level.SEVERE, "Could not open the SpotMusic data directory or settings.", error);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        if (firstInstall) {
            preferences.set(GUIDE_PENDING, true);
            pendingPreferences.add(GUIDE_PENDING);
            flushPreferences();
        }
        library = new LyricsLibrary(localDirectory, getPluginMeta().getVersion(), getLogger());
        ai = new AiLyrics(getLogger());
        modelCatalog = new AiModelCatalog();
        try {
            aiKeys = AiKeyStore.load(dataDirectory);
        } catch (IOException | InvalidConfigurationException error) {
            getLogger().warning("Could not open the AI key store. Check ai-keys.yml and its master key, then reload.");
        }
        refreshLibraryContact();
        try {
            applyBridgeSettings(settings);
        } catch (IOException | IllegalArgumentException error) {
            getLogger().warning("Could not start the Windows playback bridge. Check playback-bridge in config.yml.");
        }
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::tick, 1L, 2L);
        getServer().getScheduler().runTaskTimer(this, this::refreshLibraryContact, 1L, 100L);
        if (preferences.getBoolean(GUIDE_PENDING)) {
            getLogger().info("SpotMusic 시작 가이드 · 콘솔에서 lyrics first, 게임에서 /lyrics first");
            Bukkit.getOnlinePlayers().forEach(this::offerFirstRunGuide);
        }
    }

    @Override
    public void onDisable() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            var holder = player.getOpenInventory().getTopInventory().getHolder();
            if (holder instanceof LyricsMenu || holder instanceof LyricsOptions || holder instanceof AiModelMenu || holder instanceof LyricColorMenu) {
                player.closeInventory();
            }
        }
        sessions.forEach((id, session) -> {
            Player player = Bukkit.getPlayer(id);
            if (player == null) session.displays.clear();
            else session.displays.clear(player);
        });
        sessions.clear();
        if (saveTask != null) saveTask.cancel();
        flushPreferences();
        if (bridge != null) bridge.close();
        if (library != null) library.close();
        if (ai != null) ai.close();
        if (modelCatalog != null) modelCatalog.close();
    }

    Session session(Player player) {
        return sessions.computeIfAbsent(player.getUniqueId(), id -> new Session(
            new PlayerPreferences(preferences.getConfigurationSection(id.toString())), new FloatingLyrics(this)));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length > 0 && "version".equalsIgnoreCase(args[0])) {
            versions.show(sender);
            return true;
        }
        if (args.length > 0 && "reload".equalsIgnoreCase(args[0])) {
            if (sender.hasPermission(RELOAD_PERMISSION)) reloadFiles(sender);
            else message(sender, "서버 관리자만 SpotMusic 설정을 다시 불러올 수 있습니다.", NamedTextColor.RED);
            return true;
        }
        if (args.length > 0 && "first".equalsIgnoreCase(args[0])) {
            int port = settings.getInt("playback-bridge.port", 8765);
            boolean windows = System.getProperty("os.name", "").startsWith("Windows");
            FirstRunGuide.send(sender, port >= 1 && port <= 65535 ? port : 8765, windows);
            return true;
        }
        if (args.length > 0 && "contact".equalsIgnoreCase(args[0])) {
            configureContact(sender, args);
            return true;
        }
        if (args.length > 0 && "lrcred".equalsIgnoreCase(args[0])) {
            configureRedContact(sender, args);
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("이 명령은 플레이어가 사용할 수 있습니다.", NamedTextColor.RED));
            return true;
        }
        Session session = session(player);
        if (args.length == 0) {
            showMainMenu(player);
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "link" -> link(player);
            case "unlink" -> unlink(player, session);
            case "revoke" -> revokeCompanions(player, session);
            case "find" -> find(player, session, String.join(" ", Arrays.copyOfRange(args, 1, args.length)));
            case "local" -> {
                if (args.length != 2) message(player, "/lyrics local <파일ID>", NamedTextColor.YELLOW);
                else requestLocal(player, session, args[1]);
            }
            case "demo" -> {
                session.request++;
                leaveAutomatic(player, session);
                selectManualClock(player, session, LyricsTrack.fromYaml("demo", "", "", 0, DEMO, false));
                toggle(player, session);
            }
            case "start" -> start(player, session, args);
            case "pause" -> {
                if (manualControls(player, session)) pause(player, session);
            }
            case "seek" -> seek(player, session, args);
            case "stop" -> stop(player, session);
            default -> help(player);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return ACTIONS.stream().filter(action -> action.startsWith(prefix))
                .filter(action -> !action.equals("contact") || sender.hasPermission(CONTACT_PERMISSION))
                .filter(action -> !action.equals("reload") || sender.hasPermission(RELOAD_PERMISSION)).toList();
        }
        if (args.length == 2 && sender.hasPermission(CONTACT_PERMISSION) && "contact".equalsIgnoreCase(args[0])
            && "auto".startsWith(args[1].toLowerCase(Locale.ROOT))) return List.of("auto");
        return List.of();
    }

    private void reloadFiles(CommandSender sender) {
        String step = "config.yml";
        boolean bridgeReplaced;
        YamlConfiguration loadedSettings;
        YamlConfiguration loadedPreferences;
        AiKeyStore loadedKeys;
        try {
            saveDefaultConfig();
            loadedSettings = readYaml(settingsFile);
            step = "preferences.yml";
            loadedPreferences = readYaml(preferencesFile);
            for (String key : pendingPreferences) {
                var pending = preferences.getConfigurationSection(key);
                if (pending == null) loadedPreferences.set(key, preferences.get(key));
                else {
                    loadedPreferences.set(key, null);
                    new PlayerPreferences(pending).write(loadedPreferences.createSection(key));
                }
            }
            step = "ai-keys.yml 및 암호화 키";
            loadedKeys = AiKeyStore.load(getDataFolder().toPath());
            step = "config.yml의 playback-bridge";
            bridgeReplaced = applyBridgeSettings(loadedSettings);
        } catch (IOException | InvalidConfigurationException | IllegalArgumentException error) {
            getLogger().warning("SpotMusic reload failed at " + step + " (" + error.getClass().getSimpleName() + ")");
            message(sender, step + " 설정을 불러오지 못했습니다. 파일 형식과 브리지 포트 사용 여부를 확인하세요.", NamedTextColor.RED);
            return;
        }

        settings = loadedSettings;
        preferences = loadedPreferences;
        aiKeys = loadedKeys;
        aiRevision++;
        if (bridge != null) bridge.cancelLocalAi();
        VideoTitles.reload(getDataFolder().toPath().resolve("video-aliases.txt"));
        library.resetLookups();
        refreshLibraryContact();
        for (var entry : sessions.entrySet()) {
            UUID id = entry.getKey();
            Session session = entry.getValue();
            session.preferences = new PlayerPreferences(preferences.getConfigurationSection(id.toString()));
            session.request++;
            session.linkRequest++;
            Player player = Bukkit.getPlayer(id);
            if (session.automatic != null) {
                if (bridgeReplaced) {
                    session.automatic = null;
                    session.playback = null;
                    if (player == null) session.displays.clear();
                    else {
                        session.displays.clear(player);
                        message(player, "도우미 연결 설정이 바뀌었습니다. 도우미에서 서버에 다시 연결하세요.", NamedTextColor.YELLOW);
                    }
                } else {
                    session.automatic.lookupGeneration++;
                    session.automatic.pendingLookup = false;
                    session.automatic.failureReported = false;
                    session.automatic.lookupAfter = 0;
                }
            }
            if (player != null) {
                var holder = player.getOpenInventory().getTopInventory().getHolder();
                if (holder instanceof LyricsOptions || holder instanceof AiModelMenu || holder instanceof LyricColorMenu) player.closeInventory();
                else refreshMenu(player, session);
            }
        }
        message(sender, "SpotMusic 설정을 다시 불러왔습니다.", NamedTextColor.GREEN);
    }

    private boolean applyBridgeSettings(FileConfiguration config) throws IOException {
        int port = config.getInt("playback-bridge.port", 8765);
        PlaybackBridge previous = bridge;
        PlaybackBridge next = null;
        FunnelAddress nextFunnel = null;
        if (config.getBoolean("playback-bridge.enabled", true)) {
            if (port < 1 || port > 65535) throw new IllegalArgumentException("Invalid playback bridge port");
            String url = config.getString("playback-bridge.public-url", "").strip();
            boolean useFunnel = url.equalsIgnoreCase("tailscale");
            String address = useFunnel ? "" : url;
            if (previous != null && previous.port() == port) {
                previous.setPublicUrl(address);
                next = previous;
            } else {
                if (registrations == null) registrations = new CompanionRegistrations(getDataFolder().toPath().resolve("companion-registrations.properties"));
                next = new PlaybackBridge(port, address, registrations);
                for (Player player : Bukkit.getOnlinePlayers()) next.joined(player.getUniqueId(), player.getName());
            }
            if (useFunnel) nextFunnel = new FunnelAddress(port);
            else next.useDiscoveredUrl(null);
        }
        bridge = next;
        funnel = nextFunnel;
        if (nextFunnel != null) {
            PlaybackBridge active = next;
            FunnelAddress discovery = nextFunnel;
            discovery.resolve(task -> getServer().getScheduler().runTaskAsynchronously(this, task))
                .thenAccept(address -> onServer(() -> {
                    if (bridge == active && funnel == discovery) active.useDiscoveredUrl(address);
                }));
        }
        if (previous == null || previous == next) return false;
        previous.close();
        return true;
    }

    private void configureContact(CommandSender sender, String[] args) {
        if (!sender.hasPermission(CONTACT_PERMISSION)) {
            message(sender, "서버 관리자만 LRCLIB 연락처를 설정할 수 있습니다.", NamedTextColor.RED);
            return;
        }
        if (args.length == 1) {
            String source = refreshLibraryContact();
            if (library.lrclibAvailable()) message(sender, "LRCLIB 조회 사용 중 · " + source, NamedTextColor.GREEN);
            else message(sender, "LRCLIB 연락처가 비어 있습니다. /lyrics contact <이메일 또는 웹사이트 주소>", NamedTextColor.YELLOW);
            return;
        }
        boolean automatic = args.length == 2 && "auto".equalsIgnoreCase(args[1]);
        if (args.length != 2 || (!automatic && !LyricsLibrary.validContact(args[1]))) {
            message(sender, "/lyrics contact <이메일 또는 웹사이트 주소> · /lyrics contact auto", NamedTextColor.YELLOW);
            return;
        }

        FileConfiguration config = settings;
        Object previous = config.get(CONTACT_SETTING);
        config.set(CONTACT_SETTING, automatic ? "" : args[1]);
        try {
            saveYaml(config, getDataFolder().toPath().resolve("config.yml"));
        } catch (IOException error) {
            config.set(CONTACT_SETTING, previous);
            getLogger().log(Level.WARNING, "Could not save the LRCLIB contact.", error);
            message(sender, "LRCLIB 설정을 저장하지 못했습니다.", NamedTextColor.RED);
            return;
        }

        String source = refreshLibraryContact();
        if (library.lrclibAvailable()) message(sender, "LRCLIB 조회에 즉시 적용했습니다 · " + source, NamedTextColor.GREEN);
        else message(sender, "자동 감지를 켰습니다. 서버 링크에 웹사이트를 추가하면 적용됩니다.", NamedTextColor.YELLOW);
    }

    private String refreshLibraryContact() {
        String manual = settings.getString(CONTACT_SETTING, "").strip();
        boolean configured = LyricsLibrary.validContact(manual);
        ServerLinks.ServerLink website = getServer().getServerLinks().getLink(ServerLinks.Type.WEBSITE);
        String serverWebsite = website == null ? "" : website.getUrl().toASCIIString();
        String contact = configured ? manual : serverWebsite;
        String redWebsite = settings.getString("lyric-providers.lrc-red.website", "").strip();
        String redEmail = settings.getString("lyric-providers.lrc-red.email", "").strip();
        if (redWebsite.isEmpty()) redWebsite = manual.startsWith("https://") ? manual : serverWebsite;
        if (redEmail.isEmpty() && manual.contains("@") && !manual.contains(":")) redEmail = manual;
        library.setRedContact(redWebsite, redEmail);
        if (library.setContact(contact)) {
            for (Session session : sessions.values()) {
                if (session.automatic != null) session.automatic.lookupAfter = 0;
            }
        }
        return configured ? "직접 설정" : "서버 웹사이트 자동 감지";
    }

    private void configureRedContact(CommandSender sender, String[] args) {
        if (!sender.hasPermission(CONTACT_PERMISSION)) {
            message(sender, "서버 관리자만 lrc.red 연락처를 설정할 수 있습니다.", NamedTextColor.RED);
            return;
        }
        if (args.length != 3 || !args[1].startsWith("https://") || !LyricsLibrary.validContact(args[1])
            || args[2].contains(":") || !LyricsLibrary.validContact(args[2])) {
            message(sender, "/lyrics lrcred <HTTPS 웹사이트 주소> <이메일>", NamedTextColor.YELLOW);
            return;
        }
        String websiteKey = "lyric-providers.lrc-red.website";
        String emailKey = "lyric-providers.lrc-red.email";
        FileConfiguration config = settings;
        Object oldWebsite = config.get(websiteKey);
        Object oldEmail = config.get(emailKey);
        config.set(websiteKey, args[1]);
        config.set(emailKey, args[2]);
        try {
            saveYaml(config, getDataFolder().toPath().resolve("config.yml"));
        } catch (IOException error) {
            config.set(websiteKey, oldWebsite);
            config.set(emailKey, oldEmail);
            getLogger().warning("Could not save the lrc.red contact.");
            message(sender, "lrc.red 연락처를 저장하지 못했습니다.", NamedTextColor.RED);
            return;
        }
        refreshLibraryContact();
        for (Session session : sessions.values()) {
            if (session.automatic != null) session.automatic.lookupAfter = 0;
        }
        message(sender, "lrc.red 연락처를 저장했습니다. 가사를 다시 찾거나 제공자 순서를 바꿔 적용할 수 있습니다.", NamedTextColor.GREEN);
    }

    private void find(Player player, Session session, String signature) {
        String[] parts = signature.split("\\|", -1);
        if (parts.length > 4 || parts[0].isBlank()) {
            message(player, "/lyrics find <곡 제목> [| 가수] [| 앨범] [| 길이(초)]", NamedTextColor.YELLOW);
            return;
        }
        String album = parts.length >= 3 ? LyricsTrack.clean(parts[2].strip(), 140) : "";
        int duration = 0;
        if (parts.length == 4) {
            String seconds = parts[3].strip();
            if (!seconds.matches("[0-9]{1,4}") || (duration = Integer.parseInt(seconds)) < 1 || duration > 3600) {
                message(player, "곡 길이는 1~3600초 사이의 정수로 입력하세요.", NamedTextColor.YELLOW);
                return;
            }
        }
        String title = LyricsTrack.clean(parts[0].strip(), 140);
        String artist = parts.length >= 2 ? LyricsTrack.clean(parts[1].strip(), 140) : "";
        var query = new LyricsLibrary.Query(title, artist, album, duration);
        Automatic current = beginManualSelection(player, session);
        if (parts.length == 1 && current != null && current.query != null && refersToCurrent(title, current.query)) {
            query = current.query;
        }
        message(player, "설정한 제공자에서 싱크 가사를 찾는 중…", NamedTextColor.GRAY);
        UUID id = player.getUniqueId();
        long request = ++session.request;
        logLookup("manual", query, current == null ? "manual clock" : sampleDescription(current.sample));
        var search = query;
        library.find(search, session.preferences.providers, true).whenComplete((track, error) -> {
            logOutcome("manual", search, track, error);
            onServer(() -> {
                Player online = Bukkit.getPlayer(id);
                if (online == null || sessions.get(id) != session || session.request != request) return;
                if (error != null || track == null) {
                    notifyLookupFailure(online, search, error);
                    return;
                }
                applyManualSelection(online, session, current, track);
            });
        });
    }

    private static boolean refersToCurrent(String title, LyricsLibrary.Query current) {
        String key = LyricsLibrary.comparisonKey(title);
        return !key.isEmpty() && (key.equals(LyricsLibrary.comparisonKey(current.title()))
            || key.equals(LyricsLibrary.comparisonKey(current.artist() + current.title())));
    }

    private void requestLocal(Player player, Session session, String fileId) {
        Automatic current = beginManualSelection(player, session);
        UUID id = player.getUniqueId();
        long request = ++session.request;
        library.local(fileId).whenComplete((track, error) -> onServer(() -> {
            Player online = Bukkit.getPlayer(id);
            if (online == null || sessions.get(id) != session || session.request != request) return;
            if (error != null) {
                Throwable cause = error instanceof CompletionException ? error.getCause() : error;
                if (cause instanceof LyricsLibrary.LookupException) message(online, cause.getMessage(), NamedTextColor.YELLOW);
                else {
                    getLogger().log(Level.WARNING, "Could not load timed lyrics: " + cause.getClass().getSimpleName());
                    message(online, "가사를 불러오지 못했습니다. 잠시 후 다시 시도하세요.", NamedTextColor.RED);
                }
            } else if (track == null) message(online, "표시할 싱크 가사를 찾지 못했습니다.", NamedTextColor.YELLOW);
            else applyManualSelection(online, session, current, track);
        }));
    }

    private Automatic beginManualSelection(Player player, Session session) {
        observeWindows(player, session, System.nanoTime());
        Automatic automatic = session.automatic;
        if (automatic != null) automatic.pendingLyrics = null;
        return automatic;
    }

    private void applyManualSelection(Player player, Session session, Automatic expected, LyricsTrack track) {
        long now = System.nanoTime();
        observeWindows(player, session, now);
        Automatic current = session.automatic;
        if (expected != null && expected.query != null && expected != current) {
            message(player, "검색하는 동안 Windows에서 곡이 바뀌었습니다. 현재 곡의 가사를 검색하세요.", NamedTextColor.YELLOW);
        } else if (current == null) {
            selectManualClock(player, session, track);
        } else if (current.query == null) {
            current.pendingLyrics = track;
            message(player, "싱크 가사를 찾았습니다. Windows에서 곡 정보가 오면 현재 재생 위치에 맞춰 표시합니다.", NamedTextColor.GREEN);
        } else {
            applyAutomaticTrack(player, session, current, track);
        }
    }

    private void selectManualClock(Player player, Session session, LyricsTrack track) {
        session.playback = new Playback(track);
        session.displays.clear(player);
        refreshMenu(player, session);
        var selection = Component.text("싱크 가사를 찾았습니다 · " + track.label() + "  ", NamedTextColor.WHITE)
            .append(Component.text("[가사 시작]", NamedTextColor.LIGHT_PURPLE).clickEvent(ClickEvent.runCommand("/lyrics start")));
        if (track.remote()) selection = selection.append(sourceLink(track));
        player.sendMessage(selection);
    }

    private void start(Player player, Session session, String[] args) {
        if (!manualControls(player, session) || !hasTrack(player, session)) return;
        long now = System.nanoTime();
        if (args.length > 1) {
            Long milliseconds = parsePosition(player, args);
            if (milliseconds == null) return;
            if (milliseconds >= session.playback.track.durationMs()) {
                message(player, "곡 길이보다 짧은 시작 위치를 입력하세요.", NamedTextColor.YELLOW);
                return;
            }
            session.playback.seek(milliseconds, now);
        }
        session.playback.resume(now);
        refreshMenu(player, session);
    }

    private void seek(Player player, Session session, String[] args) {
        if (!manualControls(player, session) || !hasTrack(player, session)) return;
        Long milliseconds = parsePosition(player, args);
        if (milliseconds != null) session.playback.seek(milliseconds, System.nanoTime());
    }

    private Long parsePosition(Player player, String[] args) {
        if (args.length == 2 && args[1].matches("[0-9]{1,4}(?:\\.[0-9]{1,3})?")) {
            return Math.round(Double.parseDouble(args[1]) * 1000);
        }
        message(player, "시간을 초 단위로 입력하세요. 예: /lyrics seek 42.5", NamedTextColor.YELLOW);
        return null;
    }

    private boolean hasTrack(Player player, Session session) {
        if (session.playback != null) return true;
        message(player, "먼저 /lyrics find, /lyrics local 또는 /lyrics demo를 사용하세요.", NamedTextColor.YELLOW);
        return false;
    }

    void toggle(Player player, Session session) {
        if (!manualControls(player, session) || !hasTrack(player, session)) return;
        if (session.playback.playing()) pause(player, session);
        else {
            session.playback.resume(System.nanoTime());
            refreshMenu(player, session);
        }
    }

    private void pause(Player player, Session session) {
        if (!hasTrack(player, session)) return;
        session.playback.pause(System.nanoTime());
        session.displays.clear(player);
        refreshMenu(player, session);
    }

    void stop(Player player, Session session) {
        session.request++;
        leaveAutomatic(player, session);
        if (session.playback != null) {
            long now = System.nanoTime();
            session.playback.pause(now);
            session.playback.seek(0, now);
        }
        session.displays.clear(player);
        refreshMenu(player, session);
    }

    private void tick() {
        long now = System.nanoTime();
        for (var entry : sessions.entrySet()) {
            Session session = entry.getValue();
            if (session.playback == null && bridge == null) continue;
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null) continue;
            observeWindows(player, session, now);
            Automatic automatic = session.automatic;
            if (automatic != null && automatic.sample != null && automatic.sample.playing() && !automatic.pendingLookup
                && !automatic.matched && (automatic.lookupAfter == 0 || now - automatic.lookupAfter >= 0)) {
                lookupAutomatic(entry.getKey(), session, automatic, automatic.query);
            }
            if (session.playback == null) continue;
            updateAi(player, session, now);
            if (!session.playback.playing()) continue;
            if (session.automatic == null && session.playback.position(now) >= session.playback.track.durationMs()) {
                pause(player, session);
            } else {
                boolean renderLyrics = session.automatic == null || session.automatic.sample != null && session.automatic.sample.timed();
                session.displays.render(player, session.preferences, session.playback, now, renderLyrics, session.captions);
            }
        }
    }

    void link(Player player) {
        resolveLink(player);
    }

    void linkFromMenu(Player player, LyricsMenu menu) {
        onServer(() -> {
            if (!player.isOnline() || player.getOpenInventory().getTopInventory().getHolder() != menu) return;
            player.closeInventory();
            link(player);
        });
    }

    private void resolveLink(Player player) {
        if (bridge == null) {
            message(player, "이 서버에서 도우미 자동 싱크를 사용할 수 없습니다.", NamedTextColor.YELLOW);
            return;
        }
        if (funnel == null) {
            sendInvitation(player, null);
            return;
        }
        UUID id = player.getUniqueId();
        Session session = session(player);
        long request = ++session.linkRequest;
        funnel.resolve(task -> getServer().getScheduler().runTaskAsynchronously(this, task))
            .whenComplete((address, error) -> onServer(() -> {
                Player online = Bukkit.getPlayer(id);
                if (online == null || sessions.get(id) != session || session.linkRequest != request) return;
                if (error == null) {
                    bridge.useDiscoveredUrl(address);
                    sendInvitation(online, address);
                }
                else {
                    Throwable cause = lookupCause(error);
                    String detail = cause instanceof IOException ? cause.getMessage() : "Tailscale Funnel 주소를 확인하지 못했습니다.";
                    message(online, detail + " 서버 관리자에게 문의하세요.", NamedTextColor.YELLOW);
                }
            }));
    }

    private void sendInvitation(Player player, URI address) {
        String code = bridge.invitation(player.getUniqueId(), player.getName(), address);
        player.sendMessage(Component.text("[서버 등록 링크 복사]", NamedTextColor.LIGHT_PURPLE)
            .clickEvent(ClickEvent.copyToClipboard(code))
            .append(Component.text(" 아래 링크를 3분 안에 도우미의 서버 등록 칸에 입력하세요.", NamedTextColor.GRAY)));
        int separator = code.lastIndexOf('|');
        player.sendMessage(Component.text(code.substring(0, separator), NamedTextColor.AQUA)
            .append(Component.text("|", NamedTextColor.WHITE))
            .append(Component.text(code.substring(separator + 1), NamedTextColor.GOLD)));
        message(player, "도우미에 저장할 Minecraft 닉네임: " + player.getName(), NamedTextColor.AQUA);
        message(player, "등록 후에는 도우미에서 저장한 서버를 선택하고 연결을 누르면 됩니다.", NamedTextColor.GRAY);
    }

    void unlink(Player player, Session session) {
        session.request++;
        leaveAutomatic(player, session);
        refreshMenu(player, session);
        message(player, "도우미 연결을 해제했습니다. 등록한 기기는 다시 연결할 수 있습니다.", NamedTextColor.GRAY);
    }

    private void revokeCompanions(Player player, Session session) {
        try {
            if (bridge != null) bridge.revokeRegistrations(player.getUniqueId());
            else {
                if (registrations == null) registrations = new CompanionRegistrations(getDataFolder().toPath().resolve("companion-registrations.properties"));
                registrations.revoke(player.getUniqueId());
            }
            leaveAutomatic(player, session);
            refreshMenu(player, session);
            message(player, "모든 도우미의 서버 등록을 해제했습니다.", NamedTextColor.GREEN);
        } catch (IOException error) {
            getLogger().log(Level.WARNING, "Could not revoke companion registrations.", error);
            message(player, "도우미 등록을 해제하지 못했습니다.", NamedTextColor.RED);
        }
    }

    private void leaveAutomatic(Player player, Session session) {
        session.linkRequest++;
        if (bridge != null) bridge.disconnect(player.getUniqueId());
        if (session.automatic == null) return;
        session.automatic = null;
        session.playback = null;
        session.displays.clear(player);
    }

    private boolean manualControls(Player player, Session session) {
        observeWindows(player, session, System.nanoTime());
        if (session.automatic == null) return true;
        message(player, "Windows 자동 싱크 중입니다. 재생과 이동은 음악 앱에서 조작하세요.", NamedTextColor.GRAY);
        return false;
    }

    private void observeWindows(Player player, Session session, long now) {
        if (bridge == null) return;
        PlaybackBridge.State state = bridge.state(player.getUniqueId(), now);
        if (state == null) {
            if (session.automatic != null) {
                session.automatic = null;
                session.playback = null;
                session.displays.clear(player);
                refreshMenu(player, session);
                message(player, "SpotMusic 도우미 연결이 해제되었습니다.", NamedTextColor.GRAY);
            }
            return;
        }
        if (state.companion()) syncCompanion(player, session, state);
        if (session.automatic == null) {
            session.automatic = new Automatic();
            session.playback = null;
            session.displays.clear(player);
            refreshMenu(player, session);
            message(player, "Windows 자동 싱크가 연결되었습니다.", NamedTextColor.LIGHT_PURPLE);
        }
        Automatic automatic = session.automatic;
        PlaybackBridge.Sample sample = state.sample();
        if (sample == null || sample.title().isBlank()) {
            automatic.sample = null;
            if (session.playback != null && session.playback.playing()) pause(player, session);
            return;
        }

        int seconds = (int) Math.round(sample.durationMs() / 1000.0);
        var query = new LyricsLibrary.Query(sample.title(), sample.artist(), sample.album(), seconds <= 3600 ? seconds : 0);
        LyricsTrack pendingLyrics = automatic.pendingLyrics;
        if (automatic.query == null || !sameTrack(automatic.query, query)) {
            automatic = new Automatic();
            session.automatic = automatic;
            String identity = sample.artist() + '\n' + sample.title() + '\n' + sample.album();
            String key = "windows-" + UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8));
            session.playback = new Playback(new LyricsTrack(key, sample.artist(), sample.title(), sample.clockEndMs(), List.of(), false));
            session.displays.clear();
            refreshMenu(player, session);
        }
        LyricsLibrary.Query previousQuery = automatic.query;
        automatic.query = previousQuery == null ? query : new LyricsLibrary.Query(query.title(),
            preferKnown(query.artist(), previousQuery.artist()), preferKnown(query.album(), previousQuery.album()),
            query.duration() == 0 ? previousQuery.duration() : query.duration());

        if (automatic.sample != sample) {
            boolean wasPlaying = session.playback.playing();
            automatic.sample = sample;
            session.playback.synchronize(sample, now);
            if (!sample.playing()) session.displays.clear(player);
            if (wasPlaying != sample.playing()) refreshMenu(player, session);
        }
        if (pendingLyrics != null) {
            automatic.pendingLyrics = null;
            applyAutomaticTrack(player, session, automatic, pendingLyrics);
        }
    }

    private void syncCompanion(Player player, Session session, PlaybackBridge.State state) {
        UUID playerId = player.getUniqueId();
        long sequence = state.sequence();
        if (session.companionConnection != sequence) {
            session.companionConnection = sequence;
            session.companionCatalogRequest++;
            session.companionCatalogEngine = null;
            session.companionModels = List.of();
            session.companionStatus = "";
        }
        var control = bridge.takeControl(playerId, sequence);
        if (control != null) {
            var engine = "gemini".equals(control.engine()) ? AiLyrics.Engine.GEMINI : AiLyrics.Engine.OPENAI;
            switch (control.action()) {
                case "models" -> loadCompanionModels(player, session, engine);
                case "test" -> {
                    if (session.preferences.engine == engine) testAiConnection(player);
                    else session.companionStatus = "선택한 AI 제공자를 먼저 적용하세요.";
                }
                case "select" -> {
                    var model = session.companionCatalogEngine == engine ? session.companionModels.stream()
                        .filter(entry -> entry.id().equals(control.model())).findFirst().orElse(null) : null;
                    if (model != null || control.model().isEmpty() || "default".equals(control.model())) {
                        session.preferences.engine = engine;
                        if (!control.model().isEmpty()) session.preferences.setAiModel(engine, model);
                        savePreferences(player, session.preferences);
                        aiSettingsChanged(player);
                        session.companionStatus = "AI 설정을 저장했습니다.";
                        if (player.getOpenInventory().getTopInventory().getHolder() instanceof LyricsOptions menu) menu.refresh(this, player);
                    }
                }
                default -> {}
            }
        }
        var options = aiOptions(session.preferences);
        bridge.companionSettings(playerId, sequence, Map.of("mode", personalAiKeys() ? "personal" : "shared",
            "ivLyricsVersion", versions.addonVersion(),
            "engine", options.engine().id(), "model", options.model(), "hasKey", hasAiKey(player, options.engine()),
            "modelsEngine", session.companionCatalogEngine == null ? "" : session.companionCatalogEngine.id(),
            "models", session.companionModels.stream().limit(200).map(AiModelCatalog.Model::id).toList(), "status", session.companionStatus));
    }

    private void loadCompanionModels(Player player, Session session, AiLyrics.Engine engine) {
        long now = System.nanoTime();
        if (session.lastCompanionCatalog != 0 && now - session.lastCompanionCatalog < Duration.ofSeconds(2).toNanos()) return;
        session.lastCompanionCatalog = now;
        session.companionCatalogEngine = engine;
        session.companionModels = List.of();
        long request = ++session.companionCatalogRequest;
        if (!hasAiKey(player, engine)) {
            session.companionStatus = aiKeyHint(engine);
            return;
        }
        session.companionStatus = "텍스트 모델 목록을 불러오는 중입니다.";
        UUID id = player.getUniqueId();
        long revision = aiRevision;
        var result = personalAiKeys() ? modelCatalog.fetchLocal(bridge, id, engine) : modelCatalog.fetch(engine, sharedAiKey(engine));
        result.whenComplete((models, error) -> onServer(() -> {
            if (sessions.get(id) != session || request != session.companionCatalogRequest || revision != aiRevision) return;
            if (error != null) {
                var cause = lookupCause(error);
                session.companionStatus = cause instanceof AiLyrics.Failure ? cause.getMessage() : "모델 목록을 불러오지 못했습니다.";
                return;
            }
            session.companionModels = models.stream().limit(200).toList();
            session.companionStatus = "텍스트 모델 " + session.companionModels.size() + "개를 불러왔습니다.";
        }));
    }

    private static boolean sameTrack(LyricsLibrary.Query first, LyricsLibrary.Query next) {
        return first.title().equalsIgnoreCase(next.title())
            && matchesWhenKnown(first.artist(), next.artist()) && matchesWhenKnown(first.album(), next.album());
    }

    private static boolean matchesWhenKnown(String first, String next) {
        return first.isBlank() || next.isBlank() || first.equalsIgnoreCase(next);
    }

    private static String preferKnown(String current, String previous) {
        return current.isBlank() ? previous : current;
    }

    private void lookupAutomatic(UUID id, Session session, Automatic automatic, LyricsLibrary.Query query) {
        automatic.pendingLookup = true;
        long generation = ++automatic.lookupGeneration;
        logLookup("automatic", query, sampleDescription(automatic.sample));
        library.findAutomatic(query, session.preferences.providers).whenComplete((track, error) -> {
            logOutcome("automatic", query, track, error);
            onServer(() -> {
                Player player = Bukkit.getPlayer(id);
                if (player == null || sessions.get(id) != session || session.automatic != automatic || automatic.lookupGeneration != generation) return;
                automatic.pendingLookup = false;
                if (automatic.matched) return;
                if (track == null || error != null) {
                    automatic.lookupAfter = System.nanoTime() + Duration.ofMinutes(error == null ? 5 : 1).toNanos();
                    if (!automatic.failureReported) {
                        automatic.failureReported = true;
                        notifyLookupFailure(player, query, error);
                    }
                    return;
                }
                applyAutomaticTrack(player, session, automatic, track);
            });
        });
    }

    private void applyAutomaticTrack(Player player, Session session, Automatic automatic, LyricsTrack track) {
        automatic.matched = true;
        long now = System.nanoTime();
        PlaybackBridge.Sample sample = automatic.sample;
        session.playback.replaceLyrics(track);
        if (sample != null) session.playback.synchronize(sample, now);
        refreshMenu(player, session);
        var message = Component.text("싱크 가사를 찾았습니다 · " + track.label(), NamedTextColor.GREEN)
            .append(sourceLink(track));
        if (sample == null || !sample.timed()) {
            message = message.append(Component.text(" · Windows 재생 위치를 받으면 표시합니다.", NamedTextColor.YELLOW));
        } else if (!session.preferences.showLyrics) {
            message = message.append(Component.text(" · /lyrics에서 내 가사 표시를 켜세요.", NamedTextColor.YELLOW));
        } else {
            message = message.append(Component.text(" · 현재 Windows 재생 위치에 맞췄습니다.", NamedTextColor.GRAY));
        }
        player.sendMessage(message);
    }

    private static Component sourceLink(LyricsTrack track) {
        return track.remote() ? Component.text("  [" + track.provider().label + "]", NamedTextColor.GRAY)
            .clickEvent(ClickEvent.openUrl(track.sourceUrl())) : Component.empty();
    }

    private void logLookup(String mode, LyricsLibrary.Query query, String clock) {
        getLogger().info(() -> "Lyrics lookup started (" + mode + "): " + lookupLabel(query)
            + (query.duration() > 0 ? " [" + query.duration() + " s]" : "") + "; " + clock);
    }

    private void logOutcome(String mode, LyricsLibrary.Query query, LyricsTrack track, Throwable error) {
        String prefix = "Lyrics lookup (" + mode + ") for " + lookupLabel(query) + ": ";
        if (error != null) {
            Throwable cause = lookupCause(error);
            String detail = cause instanceof LyricsLibrary.LookupException ? cause.getMessage() : cause.getClass().getSimpleName();
            getLogger().warning(prefix + detail);
        } else if (track == null) getLogger().info(prefix + "no usable timed lyrics in the configured providers");
        else {
            long wordLines = track.lines().stream().filter(line -> !line.words().isEmpty()).count();
            getLogger().info(prefix + "matched " + track.label() + " via " + track.provider().label + " (" + track.lines().size() + " lines, " + wordLines + " word-timed)");
        }
    }

    private static String sampleDescription(PlaybackBridge.Sample sample) {
        if (sample == null) return "no Windows playback sample";
        return sample.timed() ? "Windows playback position available" : "Windows did not provide a playback position";
    }

    private static String lookupLabel(LyricsLibrary.Query query) {
        return query.artist().isBlank() ? query.title() : query.artist() + " - " + query.title();
    }

    private static Throwable lookupCause(Throwable error) {
        return error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
    }

    private static void notifyLookupFailure(Player player, LyricsLibrary.Query query, Throwable error) {
        if (error == null) {
            message(player, "설정한 제공자에서 싱크 가사를 찾지 못했습니다 · " + lookupLabel(query), NamedTextColor.YELLOW);
            return;
        }
        Throwable cause = lookupCause(error);
        if (cause instanceof LyricsLibrary.LookupException) message(player, cause.getMessage(), NamedTextColor.YELLOW);
        else message(player, "가사 조회 중 오류가 발생했습니다. 서버 로그를 확인하세요.", NamedTextColor.RED);
    }

    private void onServer(Runnable task) {
        if (!isEnabled()) return;
        try {
            getServer().getScheduler().runTask(this, task);
        } catch (IllegalPluginAccessException ignored) {
            // The server disabled the plugin while the lookup was completing.
        }
    }

    private void refreshMenu(Player player, Session session) {
        if (player.getOpenInventory().getTopInventory().getHolder() instanceof LyricsMenu menu) {
            menu.refresh(session.preferences, session.playback, session.automatic != null);
        }
    }

    private void showMainMenu(Player player) {
        Session session = session(player);
        LyricsMenu menu = new LyricsMenu();
        menu.refresh(session.preferences, session.playback, session.automatic != null);
        player.openInventory(menu.getInventory());
    }

    void openMainMenu(Player player) {
        onServer(() -> showMainMenu(player));
    }

    void openOptions(Player player, LyricsOptions.Screen screen) {
        onServer(() -> showOptions(player, screen));
    }

    void openLyricColors(Player player, LyricColor role) {
        onServer(() -> {
            if (player.isOnline()) player.openInventory(new LyricColorMenu(role, session(player).preferences).getInventory());
        });
    }

    void setLyricColor(Player player, LyricColor role, TextColor color) {
        var preferences = session(player).preferences;
        preferences.setColor(role, color);
        savePreferences(player, preferences);
        openLyricColors(player, role);
    }

    void openLyricColorDialog(Player player, LyricColor role) {
        onServer(() -> {
            if (!player.isOnline()) return;
            Session current = session(player);
            player.closeInventory();
            var save = ActionButton.builder(Component.text("적용")).action(DialogAction.customClick((view, audience) -> {
                if (!(audience instanceof Player sender) || !sender.getUniqueId().equals(player.getUniqueId())) return;
                String hex = view.getText("color");
                onServer(() -> {
                    if (!sender.isOnline() || sessions.get(sender.getUniqueId()) != current) return;
                    TextColor color = hex != null && hex.matches("#[0-9a-fA-F]{6}") ? TextColor.fromHexString(hex) : null;
                    if (color == null) {
                        message(sender, "#FFAA33처럼 RGB 색상을 입력하세요.", NamedTextColor.YELLOW);
                        openLyricColors(sender, role);
                    } else setLyricColor(sender, role, color);
                });
            }, ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(5)).build())).build();
            var dialog = Dialog.create(factory -> factory.empty()
                .base(DialogBase.builder(Component.text(role.label + " 색상"))
                    .afterAction(DialogBase.DialogAfterAction.CLOSE)
                    .inputs(List.of(DialogInput.text("color", Component.text("RGB 색상 (#RRGGBB)"))
                        .initial(current.preferences.color(role).asHexString()).width(170).maxLength(7).build())).build())
                .type(DialogType.confirmation(save, ActionButton.builder(Component.text("취소")).build())));
            player.showDialog(dialog);
        });
    }

    private void showOptions(Player player, LyricsOptions.Screen screen) {
        if (!player.isOnline()) return;
        var menu = new LyricsOptions(screen);
        menu.refresh(this, player);
        player.openInventory(menu.getInventory());
    }

    String providerStatus(LyricProvider provider) {
        return switch (provider) {
            case LRCLIB -> library.lrclibAvailable() ? "연락처 설정됨" : "/lyrics contact 필요";
            case OPEN_LYRICS -> "공개 LRCMux API";
            case LRC_RED -> library.redAvailable() ? "연락처 설정됨" : "서버 설정에 웹사이트와 이메일 필요";
        };
    }

    void providerOrderChanged(Player player) {
        Session session = session(player);
        session.request++;
        Automatic automatic = session.automatic;
        if (automatic != null) {
            automatic.lookupGeneration++;
            automatic.pendingLookup = false;
            automatic.matched = false;
            automatic.failureReported = false;
            automatic.lookupAfter = 0;
        }
        message(player, "가사 제공자 순서를 저장했습니다.", NamedTextColor.GREEN);
    }

    boolean personalAiKeys() {
        return "personal".equalsIgnoreCase(settings.getString("ai.key-mode", "shared"));
    }

    boolean canEditAiKey(Player player) {
        return personalAiKeys() || player.hasPermission(AI_KEY_PERMISSION);
    }

    boolean canManageAiKeys(Player player) { return player.hasPermission(AI_KEY_PERMISSION); }

    private long localAiConnection(Player player, AiLyrics.Engine engine) {
        return personalAiKeys() && bridge != null ? bridge.localAiConnection(player.getUniqueId(), engine) : 0;
    }

    private String sharedAiKey(AiLyrics.Engine engine) {
        String entered = aiKeys == null ? "" : aiKeys.get(engine);
        if (!entered.isEmpty()) return entered;
        String environment = System.getenv(engine.environment);
        return environment == null ? "" : environment.strip();
    }

    boolean hasAiKey(Player player, AiLyrics.Engine engine) {
        return personalAiKeys() ? localAiConnection(player, engine) != 0 : !sharedAiKey(engine).isEmpty();
    }

    private String aiKeyHint(AiLyrics.Engine engine) {
        return personalAiKeys() ? "HTTPS로 연결한 SpotMusic 도우미에 " + engine.label + " 개인 키를 설정하세요."
            : engine.label + " 공용 API 키를 먼저 설정하세요.";
    }

    void toggleAiKeyMode(Player player) {
        if (!player.hasPermission(AI_KEY_PERMISSION)) return;
        Object previous = settings.get("ai.key-mode");
        settings.set("ai.key-mode", personalAiKeys() ? "shared" : "personal");
        try {
            saveYaml(settings, settingsFile);
        } catch (IOException error) {
            settings.set("ai.key-mode", previous);
            message(player, "AI 키 사용 방식을 저장하지 못했습니다.", NamedTextColor.RED);
            return;
        }
        aiRevision++;
        if (bridge != null) bridge.cancelLocalAi();
        message(player, personalAiKeys() ? "플레이어별 API 키를 사용합니다." : "운영자 공용 API 키를 사용합니다.", NamedTextColor.GREEN);
        openOptions(player, LyricsOptions.Screen.AI);
    }

    String activeAiModel(Player player) {
        return aiOptions(session(player).preferences).model();
    }

    boolean hasModelOverride(Player player) {
        var preferences = session(player).preferences;
        var choice = preferences.aiModel(preferences.engine);
        return choice != null && AiModelCatalog.supportsText(preferences.engine, choice.id());
    }

    void openAiModels(Player player) {
        onServer(() -> {
            if (!player.isOnline()) return;
            var menu = new AiModelMenu(session(player).preferences.engine);
            player.openInventory(menu.getInventory());
            refreshAiModels(player, menu);
        });
    }

    void refreshAiModels(Player player, AiModelMenu menu) {
        long revision = aiRevision;
        long connection = localAiConnection(player, menu.engine);
        if (!menu.begin(revision)) return;
        if (!hasAiKey(player, menu.engine)) {
            menu.finish(List.of(), aiKeyHint(menu.engine));
            menu.refresh(activeAiModel(player), hasModelOverride(player));
            return;
        }
        menu.refresh(activeAiModel(player), hasModelOverride(player));
        UUID id = player.getUniqueId();
        var modelsRequest = personalAiKeys() ? modelCatalog.fetchLocal(bridge, id, menu.engine)
            : modelCatalog.fetch(menu.engine, sharedAiKey(menu.engine));
        modelsRequest.whenComplete((models, error) -> onServer(() -> {
            Player online = Bukkit.getPlayer(id);
            if (online == null || online.getOpenInventory().getTopInventory().getHolder() != menu) return;
            if (revision != aiRevision || connection != localAiConnection(online, menu.engine) || session(online).preferences.engine != menu.engine) {
                menu.finish(List.of(), "AI 설정이 바뀌었습니다 · 새로고침하세요");
            } else if (error != null) {
                Throwable cause = lookupCause(error);
                String detail = cause instanceof AiLyrics.Failure ? cause.getMessage() : "모델 목록을 불러오지 못했습니다.";
                menu.finish(List.of(), "모델 목록 조회 실패");
                message(online, detail, NamedTextColor.YELLOW);
            } else menu.finish(models, null);
            menu.refresh(activeAiModel(online), hasModelOverride(online));
        }));
    }

    void selectAiModel(Player player, AiLyrics.Engine engine, AiModelCatalog.Model model, long revision) {
        var preferences = session(player).preferences;
        if (preferences.engine != engine || model != null && aiRevision != revision) {
            message(player, "AI 설정이 바뀌었습니다. 모델 목록을 다시 불러오세요.", NamedTextColor.YELLOW);
            return;
        }
        preferences.setAiModel(engine, model);
        savePreferences(player, preferences);
        aiSettingsChanged(player);
        message(player, engine.label + " 모델 선택 · " + activeAiModel(player), NamedTextColor.GREEN);
        openOptions(player, LyricsOptions.Screen.AI);
    }

    void openKeyDialog(Player player, AiLyrics.Engine engine) {
        if (personalAiKeys()) {
            URI origin = bridge == null ? null : bridge.origin(player.getUniqueId());
            if (origin == null || !"https".equalsIgnoreCase(origin.getScheme())) {
                message(player, "먼저 HTTPS 주소로 /lyrics link를 연결한 뒤 도우미의 AI 설정에서 개인 키를 저장하세요.", NamedTextColor.YELLOW);
            } else {
                message(player, "Windows 또는 Android 도우미의 AI 설정에서 " + engine.label + "을 선택하고 개인 키를 저장하세요.", NamedTextColor.GRAY);
            }
            return;
        }
        if (!canEditAiKey(player)) {
            message(player, "서버 관리자만 API 키를 설정할 수 있습니다.", NamedTextColor.RED);
            return;
        }
        if (aiKeys == null) {
            message(player, "API 키 저장소를 열 수 없습니다. 서버 관리자에게 문의하세요.", NamedTextColor.RED);
            return;
        }
        onServer(() -> {
            if (!player.isOnline() || personalAiKeys()) return;
            Session current = session(player);
            long revision = aiRevision;
            player.closeInventory();
            var save = ActionButton.builder(Component.text("저장")).action(DialogAction.customClick((view, audience) -> {
                if (!(audience instanceof Player sender) || !sender.getUniqueId().equals(player.getUniqueId())) return;
                String value = view.getText("api_key");
                if (value != null) onServer(() -> {
                    if (!sender.isOnline() || sessions.get(sender.getUniqueId()) != current || !sender.hasPermission(AI_KEY_PERMISSION)
                        || personalAiKeys() || revision != aiRevision) {
                        message(sender, "AI 설정이 바뀌었습니다. 입력 화면을 다시 열어 주세요.", NamedTextColor.YELLOW);
                        return;
                    }
                    saveAiKey(sender, engine, value.strip());
                });
            }, ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(5)).build())).build();
            var cancel = ActionButton.builder(Component.text("취소")).build();
            var dialog = Dialog.create(factory -> factory.empty()
                .base(DialogBase.builder(Component.text(engine.label + " 공용 API 키"))
                    .afterAction(DialogBase.DialogAfterAction.CLOSE)
                    .inputs(List.of(DialogInput.text("api_key", Component.text("API 키 · 비워서 저장하면 입력 키 삭제"))
                        .width(300).maxLength(300).build())).build())
                .type(DialogType.confirmation(save, cancel)));
            player.showDialog(dialog);
        });
    }

    private void saveAiKey(Player player, AiLyrics.Engine engine, String key) {
        if (!key.isEmpty() && !key.matches("[!-~]{8,300}")) {
            message(player, "API 키를 다시 확인하세요.", NamedTextColor.YELLOW);
            showOptions(player, LyricsOptions.Screen.AI);
            return;
        }
        try {
            aiKeys.set(engine, key);
        } catch (IOException error) {
            getLogger().warning("Could not save the AI API key file.");
            message(player, "API 키를 저장하지 못했습니다.", NamedTextColor.RED);
            return;
        }
        aiRevision++;
        if (!key.isEmpty()) {
            var preferences = session(player).preferences;
            preferences.engine = engine;
            if (!preferences.pronunciation && !preferences.translation) {
                preferences.pronunciation = true;
                preferences.translation = true;
            }
            savePreferences(player, preferences);
        }
        message(player, key.isEmpty() ? "입력한 API 키를 삭제했습니다." : "API 키를 암호화해 저장했습니다.", NamedTextColor.GREEN);
        aiSettingsChanged(player);
        showOptions(player, LyricsOptions.Screen.AI);
    }

    void aiSettingsChanged(Player player) {
        Session session = session(player);
        session.captionTrack = null;
        session.captionWork = null;
        session.captionFresh = false;
        session.captionRun++;
        session.captions.clear();
        if (!session.preferences.translation && !session.preferences.pronunciation) return;
        if (session.playback == null || session.playback.track.lines().isEmpty()) {
            message(player, "싱크 가사를 불러오면 AI 번역·발음을 요청합니다.", NamedTextColor.GRAY);
        }
    }

    void retryAi(Player player) {
        Session session = session(player);
        if (!session.preferences.translation && !session.preferences.pronunciation) {
            message(player, "먼저 번역 또는 발음을 켜세요.", NamedTextColor.YELLOW);
            return;
        }
        if (session.playback == null || session.playback.track.lines().isEmpty()) {
            message(player, "싱크 가사를 불러오면 AI 번역·발음을 요청합니다.", NamedTextColor.GRAY);
            return;
        }
        if (session.captionPending || session.captionWork != null
                && session.captionWork.started && !session.captionWork.batches.isEmpty()) {
            aiNotice(player, session, "현재 곡의 AI 요청이 이미 진행 중입니다.", NamedTextColor.GRAY);
            return;
        }
        session.captionWork = null;
        session.captionNotices.clear();
        session.captionFresh = true;
        session.translationReady = false;
        session.pronunciationReady = false;
    }

    void testAiConnection(Player player) {
        Session session = session(player);
        if (!canEditAiKey(player)) {
            aiTestStatus(player, session, "서버 관리자만 공용 AI 연결을 테스트할 수 있습니다.", NamedTextColor.RED);
            return;
        }
        if (session.aiTestPending) return;
        AiLyrics.Options options = aiOptions(session.preferences);
        if (!hasAiKey(player, options.engine())) {
            aiTestStatus(player, session, aiKeyHint(options.engine()), NamedTextColor.YELLOW);
            return;
        }
        session.aiTestPending = true;
        UUID id = player.getUniqueId();
        long revision = aiRevision;
        long connection = localAiConnection(player, options.engine());
        aiTestStatus(player, session, "AI 연결 확인 중 · " + options.engine().label + " · " + options.model(), NamedTextColor.GRAY);
        var test = personalAiKeys() ? AiLyrics.localRequest(bridge, id, AiLyrics.probeOptions(options), AiLyrics.probeRows(options))
            : ai.check(options, revision, null, sharedAiKey(options.engine()));
        test.whenComplete((result, error) -> onServer(() -> {
            session.aiTestPending = false;
            Player online = Bukkit.getPlayer(id);
            if (online == null || sessions.get(id) != session || aiRevision != revision
                || connection != localAiConnection(online, options.engine())) return;
            if (error != null) {
                Throwable cause = lookupCause(error);
                String detail = cause instanceof AiLyrics.Failure ? cause.getMessage() : "요청을 완료하지 못했습니다.";
                aiTestStatus(online, session, "AI 연결 실패 · " + detail, NamedTextColor.YELLOW);
            } else if (result.captions().values().stream().noneMatch(caption -> !caption.translation().isBlank())) {
                aiTestStatus(online, session, "AI 연결은 성공했지만 테스트 문장의 번역이 비어 있습니다.", NamedTextColor.YELLOW);
            } else {
                aiTestStatus(online, session, "AI 연결·번역 성공 · " + result.model(), NamedTextColor.GREEN);
            }
        }));
    }

    private static void aiTestStatus(Player player, Session session, String text, NamedTextColor color) {
        session.companionStatus = text;
        message(player, text, color);
    }

    private AiLyrics.Options aiOptions(PlayerPreferences preferences) {
        var engine = preferences.engine;
        var choice = preferences.aiModel(engine);
        if (choice != null && !AiModelCatalog.supportsText(engine, choice.id())) choice = null;
        String model = choice == null ? settings.getString("ai." + engine.id() + "-model", engine.model).strip() : choice.id();
        if (!AiModelCatalog.validId(engine, model)) model = engine.model;
        String fallback = engine == AiLyrics.Engine.GEMINI ? settings.getString("ai.gemini-fallback-model", "gemini-3.8-flash").strip() : "";
        if (!AiModelCatalog.validId(AiLyrics.Engine.GEMINI, fallback)) fallback = "";
        if (engine == AiLyrics.Engine.GEMINI && choice != null && fallback.equals(model)) {
            String primary = settings.getString("ai.gemini-model", engine.model).strip();
            if (AiModelCatalog.supportsText(engine, primary)) fallback = primary;
        }
        return new AiLyrics.Options(engine, model, fallback, engine == AiLyrics.Engine.GEMINI && choice != null && choice.generateContent(),
            preferences.sourceLanguage, preferences.targetLanguage,
            preferences.pronunciation, preferences.translation);
    }

    private record CaptionRetry(int attempts, long readyAt, boolean fallback) {}

    private static final class CaptionWork {
        final LyricCaptionPlan plan;
        final ArrayDeque<List<LyricCaptionPlan.Request>> batches;
        final Map<String, AiLyrics.Caption> fragments = new HashMap<>();
        final boolean fresh;
        CaptionRetry retry;
        boolean started;

        CaptionWork(AiLyrics.Options options, List<String> originals, boolean fresh) {
            plan = LyricCaptionPlan.create(options, originals);
            batches = new ArrayDeque<>(plan.batches());
            this.fresh = fresh;
        }
    }

    public void setLyricCaptionLayout(UUID player, String trackKey, List<List<String>> rows) {
        Session session = sessions.get(player);
        if (session == null) return;
        if (rows.isEmpty()) session.captionLayouts.remove(trackKey);
        else if (!rows.equals(session.captionLayouts.get(trackKey))) {
            session.captionLayouts.putLast(trackKey, rows.stream().map(List::copyOf).toList());
            while (session.captionLayouts.size() > 4) session.captionLayouts.pollFirstEntry();
        }
    }

    public List<Component> lyricCaptionComponents(UUID player, List<String> rows) {
        Session session = sessions.get(player);
        if (session == null) return List.of();
        return rows.stream().map(row -> FloatingLyrics.withCaption(
            Component.empty(), session.captions.get(row), session.preferences)).toList();
    }

    private static List<String> captionOriginals(LyricsTrack track, List<List<String>> layout) {
        boolean multi = layout != null && layout.size() == track.lines().size();
        var originals = new java.util.LinkedHashSet<String>();
        for (int i = 0; i < track.lines().size(); i++) {
            var line = track.lines().get(i);
            if (LyricsTrack.isInstrumental(line.text())) continue;
            if (multi && !layout.get(i).isEmpty()) {
                for (String fragment : layout.get(i)) {
                    if (!LyricsTrack.isInstrumental(fragment)) originals.add(fragment);
                }
            } else originals.add(line.text());
        }
        return List.copyOf(originals);
    }

    private void updateAi(Player player, Session session, long now) {
        var preferences = session.preferences;
        if ((!preferences.pronunciation && !preferences.translation) || session.playback.track.lines().isEmpty()) return;
        LyricsTrack track = session.playback.track;
        var options = aiOptions(preferences);
        long revision = aiRevision;
        long connection = localAiConnection(player, options.engine());
        boolean optionsChanged = !options.equals(session.captionOptions) || revision != session.captionRevision
            || connection != session.captionAiConnection;
        var layout = session.captionLayouts.get(track.key());
        if (track != session.captionTrack || layout != session.usedCaptionLayout || optionsChanged) {
            List<String> originals = captionOriginals(track, layout);
            if (optionsChanged || session.captionTrack == null || !track.key().equals(session.captionTrack.key())
                    || !originals.equals(session.captionOriginals)) {
                session.captions.clear();
                session.captionWork = null;
                session.captionNotices.clear();
                session.captionRun++;
                session.keyNotice = false;
                session.translationReady = false;
                session.pronunciationReady = false;
            }
            session.captionTrack = track;
            session.usedCaptionLayout = layout;
            session.captionOriginals = originals;
            session.captionOptions = options;
            session.captionRevision = revision;
            session.captionAiConnection = connection;
        }
        if (session.captionPending) return;
        if (session.captionWork == null) {
            session.captionWork = new CaptionWork(options, session.captionOriginals, session.captionFresh);
            session.captionFresh = false;
            if (session.captionWork.batches.isEmpty()) {
                if (session.captionOriginals.stream().anyMatch(LyricCaptionPlan::hasHangul)) {
                    if (options.translation() && options.target() == LyricLanguage.KO) {
                        aiNotice(player, session, "한국어로 된 가사 구간은 번역을 생략했습니다.", NamedTextColor.GRAY);
                    }
                    if (options.pronunciation()) {
                        aiNotice(player, session, "한글로 된 가사 구간은 발음 표기를 생략했습니다.", NamedTextColor.GRAY);
                    }
                }
                return;
            }
        }
        CaptionWork work = session.captionWork;
        if (work.batches.isEmpty() || work.retry != null && now - work.retry.readyAt() < 0) return;
        if (personalAiKeys() && options.engine() == AiLyrics.Engine.GEMINI && session.geminiRetryAt != 0
                && session.geminiRetryAt - now > 0 && options.model().equals(session.busyGeminiModel)) return;
        if (!hasAiKey(player, options.engine())) {
            if (!session.keyNotice) message(player, options.task() + " 실패 · " + aiKeyHint(options.engine()), NamedTextColor.YELLOW);
            session.keyNotice = true;
            return;
        }
        requestAi(player, session, options, work);
    }

    private void requestAi(Player owner, Session session, AiLyrics.Options options, CaptionWork work) {
        long revision = session.captionRevision;
        long connection = session.captionAiConnection;
        long run = session.captionRun;
        UUID id = owner.getUniqueId();
        if (!work.started) {
            work.started = true;
            message(owner, "곡 전체 " + options.task() + " 요청 중 · " + options.engine().label + " · " + session.captionTrack.label(),
                NamedTextColor.GRAY);
        }
        CaptionRetry previousRetry = work.retry;
        boolean local = personalAiKeys();
        boolean preferFallback = previousRetry != null ? previousRetry.fallback()
            : options.model().equals(session.busyGeminiModel) && session.geminiFallbackUntil - System.nanoTime() > 0;
        var requestedOptions = local && preferFallback ? options.localFallback() : options;
        var rows = work.batches.getFirst();
        session.captionPending = true;
        var request = local ? AiLyrics.localRequest(bridge, id, requestedOptions, rows)
            : ai.request(new AiLyrics.Batch(options, revision, null, rows), sharedAiKey(options.engine()), work.fresh);
        request.whenComplete((result, error) -> onServer(() -> {
            session.captionPending = false;
            Player player = Bukkit.getPlayer(id);
            if (player == null || sessions.get(id) != session || session.playback == null
                || session.playback.track != session.captionTrack || session.captionWork != work
                || session.captionRun != run || aiRevision != revision || connection != localAiConnection(player, options.engine())) return;
            if (error == null) {
                work.retry = null;
                work.batches.removeFirst();
                work.fragments.putAll(result.captions());
                var assembled = new AiLyrics.Result(work.plan.detectedLanguage(result.language(), options.target()),
                    work.plan.assemble(work.fragments), result.model(), result.missingParts());
                acceptAiResult(player, session, options, assembled);
                return;
            }
            Throwable cause = lookupCause(error);
            String detail = cause instanceof AiLyrics.Failure ? cause.getMessage() : "번역 응답을 처리하지 못했습니다.";
            AiLyrics.Failure failure = cause instanceof AiLyrics.Failure issue ? issue : null;
            if (cause instanceof java.util.concurrent.TimeoutException) {
                detail = "도우미의 번역 응답 대기 시간이 초과됐습니다.";
                failure = new AiLyrics.Failure(detail, true, 408, 0);
            }
            int attempts = previousRetry == null ? 0 : previousRetry.attempts();
            boolean rejectedFallback = local && requestedOptions != options && failure != null
                && (failure.status == 400 || failure.status == 404);
            boolean busy = failure != null && (failure.status == 503 || failure.status == 502 || failure.status == 504 || failure.status == 408);
            int limit = busy || rejectedFallback ? 2 : 1;
            boolean retry = failure != null && (failure.retryable || rejectedFallback) && attempts < limit;
            long delay = 0;
            boolean fallback = local && busy && options.localFallback() != options;
            if (local && options.engine() == AiLyrics.Engine.GEMINI && failure != null) {
                session.busyGeminiModel = options.model();
                session.geminiRetryAt = System.nanoTime() + Duration.ofMillis(failure.delayMs).toNanos();
                if (rejectedFallback) session.geminiFallbackUntil = 0;
                else if (fallback && requestedOptions == options)
                    session.geminiFallbackUntil = session.geminiRetryAt + Duration.ofMinutes(2).toNanos();
            }
            if (retry) {
                long backoff = attempts == 0 && fallback ? 2_000 : 7_000L << attempts;
                delay = Math.max(backoff + java.util.concurrent.ThreadLocalRandom.current().nextLong(600), failure.delayMs);
                // Only reduce a large batch after a real timeout. HTTP 503 alone must not multiply requests.
                if (failure.status == 408 && rows.size() > 24 && attempts == 0) {
                    work.batches.removeFirst();
                    work.batches.addFirst(rows.subList(rows.size()/2, rows.size()));
                    work.batches.addFirst(rows.subList(0, rows.size()/2));
                }
                work.retry = new CaptionRetry(attempts + 1, System.nanoTime() + Duration.ofMillis(delay).toNanos(), fallback);
            } else {
                work.retry = null;
                work.batches.clear();
            }
            String next = retry ? " " + ((delay + 999) / 1000) + "초 후 "
                + (fallback ? options.fallbackModel() + " 모델로 " : "") + "다시 시도합니다." : "";
            getLogger().log(retry ? Level.INFO : Level.WARNING,
                options.engine().label + " lyric translation (" + requestedOptions.model() + ", " + rows.size() + " rows): " + detail + next);
            aiNotice(player, session, options.task() + (retry ? " 대기 · " : " 실패 · ") + detail + next, NamedTextColor.YELLOW);
        }));
    }
    private void acceptAiResult(Player player, Session session, AiLyrics.Options options, AiLyrics.Result result) {
        session.captions.putAll(result.captions());
        boolean translated = options.translation() && result.captions().values().stream().anyMatch(caption -> !caption.translation().isBlank());
        boolean pronounced = options.pronunciation() && result.captions().values().stream().anyMatch(caption -> !caption.pronunciation().isBlank());
        boolean newTranslation = translated && !session.translationReady;
        boolean newPronunciation = pronounced && !session.pronunciationReady;
        String source = result.language();
        if (newTranslation || newPronunciation) {
            String task = newTranslation && newPronunciation ? "발음·번역" : newTranslation ? "번역" : "발음";
            String sourceLabel = newTranslation && options.target().matches(source) ? "다른 언어 구간" : LyricLanguage.describe(source);
            String languages = sourceLabel + (newTranslation ? " → " + options.target().label : "");
            String model = result.model().equals(options.model()) ? "" : " · 대체 모델 " + result.model();
            message(player, task + " 성공 · " + languages + " · " + session.captionTrack.label() + model, NamedTextColor.GREEN);
        }
        session.translationReady |= translated;
        session.pronunciationReady |= pronounced;
        if (result.missingParts() > 0) {
            aiNotice(player, session, "AI가 일부 가사 구간의 응답을 반환하지 않았습니다. 받은 구간은 표시합니다.", NamedTextColor.YELLOW);
        }
        if (!session.captionWork.batches.isEmpty()) return;
        if (options.translation() && !translated && !session.translationReady) {
            boolean same = options.target().matches(source);
            aiNotice(player, session, same ? "원문이 이미 " + options.target().label + "라 번역을 생략했습니다."
                : "이 구간의 번역을 표시할 수 없습니다 · AI가 번역문을 반환하지 않았습니다.", same ? NamedTextColor.GRAY : NamedTextColor.YELLOW);
        }
        if (options.pronunciation() && !pronounced && !session.pronunciationReady) {
            boolean korean = LyricLanguage.KO.matches(source);
            aiNotice(player, session, korean ? "원문이 이미 한글이라 발음 표기를 생략했습니다."
                : "이 구간의 발음을 표시할 수 없습니다 · AI가 발음을 반환하지 않았습니다.", korean ? NamedTextColor.GRAY : NamedTextColor.YELLOW);
        }
    }

    private static void aiNotice(Player player, Session session, String detail, NamedTextColor color) {
        if (session.captionNotices.add(detail)) message(player, detail, color);
    }

    void savePreferences(Player player, PlayerPreferences updated) {
        String key = player.getUniqueId().toString();
        preferences.set(key, null);
        updated.write(preferences.createSection(key));
        queuePreferencesSave(key);
    }

    private void queuePreferencesSave(String key) {
        pendingPreferences.add(key);
        if (saveTask == null) saveTask = getServer().getScheduler().runTaskLater(this, this::flushPreferences, 20L);
    }

    private void flushPreferences() {
        saveTask = null;
        if (pendingPreferences.isEmpty()) return;
        try {
            saveYaml(preferences, preferencesFile);
            pendingPreferences.clear();
        } catch (IOException error) {
            getLogger().log(Level.WARNING, "Could not save SpotMusic settings.", error);
        }
    }

    static void saveYaml(FileConfiguration configuration, Path target) throws IOException {
        Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
        configuration.save(temporary.toFile());
        try {
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException unsupported) {
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static YamlConfiguration readYaml(Path file) throws IOException, InvalidConfigurationException {
        var configuration = new YamlConfiguration();
        if (!Files.notExists(file)) configuration.load(file.toFile());
        return configuration;
    }

    @EventHandler
    public void onMenuClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        var holder = event.getView().getTopInventory().getHolder();
        if (holder instanceof LyricsMenu menu) menu.click(event, this, player);
        else if (holder instanceof LyricsOptions options) options.click(event, this, player);
        else if (holder instanceof AiModelMenu models) models.click(event, this, player);
        else if (holder instanceof LyricColorMenu colors) colors.click(event, this, player);
    }

    @EventHandler
    public void onMenuDrag(InventoryDragEvent event) {
        var top = event.getView().getTopInventory();
        if (top.getHolder() instanceof LyricsMenu menu) menu.drag(event);
        else if ((top.getHolder() instanceof LyricsOptions || top.getHolder() instanceof AiModelMenu || top.getHolder() instanceof LyricColorMenu)
            && event.getRawSlots().stream().anyMatch(slot -> slot < top.getSize())) event.setCancelled(true);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (bridge != null) bridge.joined(player.getUniqueId(), player.getName());
        offerFirstRunGuide(player);
    }

    private void offerFirstRunGuide(Player player) {
        if (!preferences.getBoolean(GUIDE_PENDING) || !player.hasPermission(GUIDE_PERMISSION)
            || !player.hasPermission("spotmusic.lyrics")) return;
        player.sendMessage(FirstRunGuide.invitation());
        preferences.set(GUIDE_PENDING, false);
        queuePreferencesSave(GUIDE_PENDING);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID player = event.getPlayer().getUniqueId();
        if (bridge != null) bridge.left(player);
        Session session = sessions.remove(player);
        if (session != null) session.displays.clear(event.getPlayer());
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        clearDisplays(event.getPlayer());
    }

    @EventHandler(ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (event.getFrom().getWorld() != event.getTo().getWorld() || event.getFrom().distanceSquared(event.getTo()) > 64) {
            clearDisplays(event.getPlayer());
        }
    }

    private void clearDisplays(Player player) {
        Session session = sessions.get(player.getUniqueId());
        if (session != null) session.displays.clear();
    }

    void help(Player player) {
        message(player, "/lyrics — 가사 표시 설정", NamedTextColor.LIGHT_PURPLE);
        message(player, "/lyrics first — SpotMusic 시작 가이드", NamedTextColor.GRAY);
        message(player, "/lyrics version — 플러그인과 ivLyrics 버전 및 업데이트 확인", NamedTextColor.GRAY);
        if (player.hasPermission(RELOAD_PERMISSION)) message(player, "/lyrics reload — SpotMusic 설정 다시 불러오기", NamedTextColor.GRAY);
        if (player.hasPermission(CONTACT_PERMISSION)) message(player, "/lyrics contact — 서버의 LRCLIB 연락처 설정", NamedTextColor.GRAY);
        message(player, "/lyrics link · /lyrics unlink — 서버 등록 링크 발급 · 현재 연결 해제", NamedTextColor.GRAY);
        message(player, "/lyrics revoke — 등록된 모든 도우미의 접속 권한 해제", NamedTextColor.GRAY);
        message(player, "/lyrics find 제목 [| 가수] [| 앨범] [| 길이(초)] — LRCLIB에서 불러오기", NamedTextColor.GRAY);
        message(player, "/lyrics local 파일ID · /lyrics demo — 로컬 가사 · 데모", NamedTextColor.GRAY);
        message(player, "/lyrics start [초] · /lyrics pause · /lyrics seek <초> · /lyrics stop", NamedTextColor.GRAY);
    }

    private static void message(CommandSender sender, String text, NamedTextColor color) {
        sender.sendMessage(Component.text(text, color));
    }
}

