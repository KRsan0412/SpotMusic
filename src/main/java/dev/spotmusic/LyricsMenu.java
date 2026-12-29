package dev.spotmusic;

import java.util.Arrays;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

final class LyricsMenu implements InventoryHolder {
    private static final int ANDROID = 13;
    private static final int LINK = 11;
    private static final int PLAYBACK = 15;
    private static final int PLACEMENT = 19;
    private static final int DISTANCE = 21;
    private static final int SIZE = 22;
    private static final int ANIMATION = 23;
    private static final int COLORS = 25;
    private static final int SHOW_LYRICS = 29;
    private static final int SHARE_LYRICS = 30;
    private static final int SHARE_TITLE = 32;
    private static final int BOSS_BAR = 33;
    private static final int GLOBAL_OFFSET = 37;
    private static final int TRACK_OFFSET = 39;
    private static final int PROVIDERS = 41;
    private static final int AI = 43;
    private static final int HELP = 4;

    private final Inventory inventory = Bukkit.createInventory(this, 45, Component.text("가사 설정"));

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    void refresh(PlayerPreferences preferences, Playback playback, boolean automatic) {
        String trackOffset = playback == null ? "곡을 먼저 불러오세요" : offset(preferences.trackOffset(playback.track.key()));
        inventory.setItem(LINK, icon(Material.JUKEBOX, "도우미 연결", automatic ? "연결됨" : "연결 안 됨",
            "좌클릭: 연결 코드 · 우클릭: 연결 해제"));
        inventory.setItem(ANDROID, icon(Material.RECOVERY_COMPASS, "Android 숫자 코드 연결",
            "채팅에 서버 주소와 연결 방법 표시", "채팅 복사 없이 연결 가능"));
        inventory.setItem(PLACEMENT, icon(Material.ENDER_EYE, "가사 배치", preferences.placement.label,
            "고정 · 시야 따라가기 · 주변"));
        inventory.setItem(PROVIDERS, icon(Material.HOPPER, "가사 제공자 우선순위", "아이템 순서를 바꿔 검색 우선순위 설정"));
        inventory.setItem(AI, icon(Material.ENCHANTED_BOOK, "AI 가사", "발음 · 번역 언어 · API 키"));
        inventory.setItem(DISTANCE, icon(Material.COMPASS, "가사 거리", format("%.1f 블록", preferences.distance / 10.0),
            "좌클릭 +0.5 · 우클릭 -0.5 · 버리기 키 기본값"));
        inventory.setItem(SIZE, icon(Material.SPYGLASS, "글자 크기", preferences.size + "%",
            "좌클릭 +10% · 우클릭 -10% · 버리기 키 기본값"));
        inventory.setItem(GLOBAL_OFFSET, icon(Material.CLOCK, "전역 싱크 오프셋", offset(preferences.globalOffset),
            "좌/우클릭 ±100 ms · Shift ±500 ms", "버리기 키 초기화 · 양수는 가사를 앞당김"));
        inventory.setItem(TRACK_OFFSET, icon(Material.WRITABLE_BOOK, "곡별 싱크 오프셋", trackOffset,
            "좌/우클릭 ±100 ms · Shift ±500 ms", "버리기 키 초기화 · 전역 오프셋과 더해짐"));
        inventory.setItem(SHOW_LYRICS, icon(Material.GLOW_INK_SAC, "내 가사 표시", state(preferences.showLyrics)));
        inventory.setItem(SHARE_LYRICS, icon(Material.WRITTEN_BOOK, "다른 플레이어에게 내 가사 공개", state(preferences.shareLyrics),
            "주변 플레이어에게 현재 가사를 표시"));
        inventory.setItem(SHARE_TITLE, icon(Material.NAME_TAG, "머리 위 곡명 공개", state(preferences.shareTitle)));
        inventory.setItem(BOSS_BAR, icon(Material.END_CRYSTAL, "보스바에 곡명 표시", state(preferences.showBossBar), "내 화면 위에 아티스트와 곡 제목을 표시"));
        inventory.setItem(ANIMATION, icon(Material.AMETHYST_SHARD, "가사 애니메이션", preferences.animate ? "물결과 잔상" : "움직임 없음"));
        boolean playing = playback != null && playback.playing();
        inventory.setItem(PLAYBACK, automatic ? icon(Material.NOTE_BLOCK, "음악 앱에서 재생 제어",
            playback == null ? "재생을 기다리는 중" : playback.track.label(), "우클릭: 연결 해제") :
            icon(playing ? Material.YELLOW_CONCRETE : Material.LIME_CONCRETE,
            playing ? "일시정지" : "가사 타이머 시작", playback == null ? "곡을 먼저 불러오세요" : playback.track.label(),
            "우클릭: 정지 및 처음으로"));
        inventory.setItem(HELP, icon(Material.BOOK, "가사 불러오기", "/lyrics find 제목 [| 가수]", "/lyrics local 파일ID", "/lyrics demo"));
        inventory.setItem(COLORS, icon(Material.PAINTING, "가사 색상", "기본 가사 · 싱크 강조 · 발음 · 번역"));
    }

    void click(InventoryClickEvent event, SpotMusicPlugin plugin, Player player) {
        event.setCancelled(true);
        if (event.getRawSlot() < 0 || event.getRawSlot() >= inventory.getSize()) return;
        ClickType click = event.getClick();
        boolean reset = click == ClickType.DROP || click == ClickType.MIDDLE;
        if (!reset && !click.isLeftClick() && !click.isRightClick()) return;
        int direction = click.isRightClick() ? -1 : 1;
        int shift = direction * (click.isShiftClick() ? 500 : 100);
        var session = plugin.session(player);
        var preferences = session.preferences;
        switch (event.getRawSlot()) {
            case PLACEMENT -> {
                if (reset) return;
                preferences.placement = preferences.placement.next();
            }
            case LINK -> {
                if (reset) return;
                if (click.isRightClick()) plugin.unlink(player, session);
                else plugin.linkFromMenu(player, this, false);
                return;
            }
            case ANDROID -> {
                if (!reset) plugin.linkFromMenu(player, this, true);
                return;
            }
            case PROVIDERS, AI -> {
                if (!reset) plugin.openOptions(player, event.getRawSlot() == PROVIDERS ? LyricsOptions.Screen.PROVIDERS : LyricsOptions.Screen.AI);
                return;
            }
            case DISTANCE -> preferences.distance = reset ? PlayerPreferences.DEFAULT_DISTANCE : Math.clamp(preferences.distance + direction * 5, 15, 70);
            case SIZE -> preferences.size = reset ? PlayerPreferences.DEFAULT_SIZE : Math.clamp(preferences.size + direction * 10, 50, 220);
            case GLOBAL_OFFSET -> preferences.globalOffset = reset ? 0 : Math.clamp(preferences.globalOffset + shift,
                -PlayerPreferences.MAX_OFFSET, PlayerPreferences.MAX_OFFSET);
            case TRACK_OFFSET -> {
                if (session.playback == null) return;
                String key = session.playback.track.key();
                preferences.setTrackOffset(key, reset ? 0 : preferences.trackOffset(key) + shift);
            }
            case SHOW_LYRICS -> {
                if (reset) return;
                preferences.showLyrics = !preferences.showLyrics;
            }
            case SHARE_LYRICS -> {
                if (reset) return;
                preferences.shareLyrics = !preferences.shareLyrics;
            }
            case SHARE_TITLE -> {
                if (reset) return;
                preferences.shareTitle = !preferences.shareTitle;
            }
            case BOSS_BAR -> {
                if (reset) return;
                preferences.showBossBar = !preferences.showBossBar;
            }
            case ANIMATION -> {
                if (reset) return;
                preferences.animate = !preferences.animate;
            }
            case PLAYBACK -> {
                if (reset) return;
                if (click.isRightClick()) plugin.stop(player, session);
                else plugin.toggle(player, session);
                return;
            }
            case HELP -> {
                if (!reset) plugin.help(player);
                return;
            }
            case COLORS -> {
                if (!reset) plugin.openLyricColors(player, null);
                return;
            }
            default -> { return; }
        }
        plugin.savePreferences(player, preferences);
        refresh(preferences, session.playback, session.automatic != null);
    }

    void drag(InventoryDragEvent event) {
        if (event.getRawSlots().stream().anyMatch(slot -> slot < inventory.getSize())) event.setCancelled(true);
    }

    private static String state(boolean enabled) {
        return enabled ? "켜짐 · 클릭하여 끄기" : "꺼짐 · 클릭하여 켜기";
    }

    private static String offset(int milliseconds) {
        return format("%+d ms", milliseconds);
    }

    private static String format(String format, Object argument) {
        return String.format(Locale.ROOT, format, argument);
    }

    static ItemStack icon(Material material, String title, String... description) {
        ItemStack item = new ItemStack(material);
        item.editMeta(meta -> {
            meta.displayName(Component.text(title, NamedTextColor.LIGHT_PURPLE).decoration(TextDecoration.ITALIC, false));
            meta.lore(Arrays.stream(description)
                .map(line -> Component.text(line, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)).toList());
        });
        return item;
    }
}
