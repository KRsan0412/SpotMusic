package dev.spotmusic;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

final class LyricsOptions implements InventoryHolder {
    enum Screen {
        PROVIDERS("가사 제공자 우선순위", 27, 22), AI("AI 가사", 45, 40),
        SOURCE("가사 원문 언어", 45, 40), TARGET("번역 도착어", 45, 40);

        final String label;
        final int size;
        final int back;

        Screen(String label, int size, int back) {
            this.label = label;
            this.size = size;
            this.back = back;
        }
    }

    private final Screen screen;
    private final Inventory inventory;
    private int selected = -1;

    LyricsOptions(Screen screen) {
        this.screen = screen;
        inventory = Bukkit.createInventory(this, screen.size, Component.text(screen.label));
    }

    @Override public Inventory getInventory() { return inventory; }

    void refresh(SpotMusicPlugin plugin, Player player) {
        var preferences = plugin.session(player).preferences;
        if (screen == Screen.PROVIDERS) {
            for (int index = 0; index < preferences.providers.size(); index++) {
                var provider = preferences.providers.get(index);
                Material material = switch (provider) {
                    case LRCLIB -> Material.LAPIS_LAZULI;
                    case OPEN_LYRICS -> Material.AMETHYST_SHARD;
                    case LRC_RED -> Material.REDSTONE;
                };
                var icon = LyricsMenu.icon(material, (index + 1) + "순위 · " + provider.label,
                    selected == index ? "옮길 위치를 클릭하세요" : "클릭해서 선택하거나 현재 선택과 교환", plugin.providerStatus(provider));
                if (selected == index) icon.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
                inventory.setItem(12 + index, icon);
            }
        } else if (screen == Screen.AI) {
            inventory.setItem(10, LyricsMenu.icon(Material.COMPARATOR, "AI 제공자", preferences.engine.label, "클릭하여 전환"));
            inventory.setItem(12, LyricsMenu.icon(Material.BOOKSHELF, "AI 모델 선택", plugin.activeAiModel(player), "텍스트 모델 목록 열기"));
            inventory.setItem(14, LyricsMenu.icon(Material.TRIPWIRE_HOOK, plugin.personalAiKeys() ? "내 API 키" : "공용 API 키",
                plugin.hasAiKey(player, preferences.engine) ? "설정됨" : "미설정",
                plugin.personalAiKeys() ? "클릭하여 Windows 도우미 설정 방법 보기"
                    : plugin.canEditAiKey(player) ? "클릭하여 설정" : "운영자가 관리합니다"));
            inventory.setItem(16, LyricsMenu.icon(Material.LEVER, "API 키 사용 방식", plugin.personalAiKeys() ? "플레이어별" : "운영자 공용",
                plugin.canManageAiKeys(player) ? "클릭하여 서버 설정 변경" : "운영자가 관리합니다"));
            inventory.setItem(19, LyricsMenu.icon(Material.FEATHER, "한국어 발음", preferences.pronunciation ? "켜짐" : "꺼짐"));
            inventory.setItem(21, LyricsMenu.icon(Material.WRITABLE_BOOK, "번역", preferences.translation ? "켜짐" : "꺼짐"));
            inventory.setItem(23, LyricsMenu.icon(Material.MAP, "가사 원문 언어", preferences.sourceLanguage.label));
            inventory.setItem(25, LyricsMenu.icon(Material.FILLED_MAP, "번역 도착어", preferences.targetLanguage.label));
            inventory.setItem(30, LyricsMenu.icon(Material.CLOCK, "AI 다시 요청", "현재 가사의 번역·발음을 다시 요청"));
            if (plugin.canEditAiKey(player)) {
                inventory.setItem(32, LyricsMenu.icon(Material.SPYGLASS, "AI 연결 테스트", "테스트 문장으로 현재 키와 모델을 확인"));
            }
        } else {
            var languages = languages();
            var active = screen == Screen.SOURCE ? preferences.sourceLanguage : preferences.targetLanguage;
            for (int index = 0; index < languages.size(); index++) {
                var language = languages.get(index);
                inventory.setItem(10 + (index / 7) * 9 + index % 7,
                    LyricsMenu.icon(language == active ? Material.LIME_DYE : Material.PAPER, language.label));
            }
        }
        inventory.setItem(screen.back, LyricsMenu.icon(Material.ARROW, screen == Screen.SOURCE || screen == Screen.TARGET ? "AI 가사로 돌아가기" : "가사 설정으로 돌아가기"));
    }

    void click(InventoryClickEvent event, SpotMusicPlugin plugin, Player player) {
        event.setCancelled(true);
        if (event.getClick() != ClickType.LEFT && event.getClick() != ClickType.RIGHT) return;
        int slot = event.getRawSlot();
        if (slot == screen.back) {
            if (screen == Screen.SOURCE || screen == Screen.TARGET) plugin.openOptions(player, Screen.AI);
            else plugin.openMainMenu(player);
            return;
        }
        var preferences = plugin.session(player).preferences;
        if (screen == Screen.PROVIDERS) {
            int destination = slot - 12;
            if (destination < 0 || destination >= preferences.providers.size()) return;
            if (selected >= 0 && selected != destination) {
                var order = new ArrayList<>(preferences.providers);
                Collections.swap(order, selected, destination);
                preferences.providers = java.util.List.copyOf(order);
                selected = -1;
                plugin.savePreferences(player, preferences);
                plugin.providerOrderChanged(player);
            } else selected = selected == destination ? -1 : destination;
        } else if (screen == Screen.AI) {
            switch (slot) {
                case 10 -> preferences.engine = preferences.engine == AiLyrics.Engine.OPENAI ? AiLyrics.Engine.GEMINI : AiLyrics.Engine.OPENAI;
                case 12 -> {
                    plugin.openAiModels(player);
                    return;
                }
                case 14 -> {
                    plugin.openKeyDialog(player, preferences.engine);
                    return;
                }
                case 16 -> {
                    plugin.toggleAiKeyMode(player);
                    return;
                }
                case 19 -> preferences.pronunciation = !preferences.pronunciation;
                case 21 -> preferences.translation = !preferences.translation;
                case 23, 25 -> {
                    plugin.openOptions(player, slot == 23 ? Screen.SOURCE : Screen.TARGET);
                    return;
                }
                case 30 -> {
                    plugin.retryAi(player);
                    return;
                }
                case 32 -> {
                    if (plugin.canEditAiKey(player)) plugin.testAiConnection(player);
                    return;
                }
                default -> { return; }
            }
            plugin.savePreferences(player, preferences);
            plugin.aiSettingsChanged(player);
        } else {
            int index = (slot / 9 - 1) * 7 + slot % 9 - 1;
            var languages = languages();
            if (slot < 10 || slot % 9 == 0 || slot % 9 == 8 || index < 0 || index >= languages.size()) return;
            if (screen == Screen.SOURCE) preferences.sourceLanguage = languages.get(index);
            else preferences.targetLanguage = languages.get(index);
            plugin.savePreferences(player, preferences);
            plugin.aiSettingsChanged(player);
            plugin.openOptions(player, Screen.AI);
            return;
        }
        refresh(plugin, player);
    }

    private List<LyricLanguage> languages() {
        var options = List.of(LyricLanguage.values());
        return screen == Screen.SOURCE ? options : options.subList(1, options.size());
    }
}
