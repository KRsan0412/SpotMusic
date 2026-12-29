package dev.spotmusic;

import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

final class LyricColorMenu implements InventoryHolder {
    private record Swatch(Material material, TextColor color) {}
    private static final List<Swatch> PALETTE = List.of(
        new Swatch(Material.WHITE_DYE, NamedTextColor.WHITE), new Swatch(Material.ORANGE_DYE, NamedTextColor.GOLD),
        new Swatch(Material.MAGENTA_DYE, NamedTextColor.LIGHT_PURPLE), new Swatch(Material.LIGHT_BLUE_DYE, NamedTextColor.AQUA),
        new Swatch(Material.YELLOW_DYE, NamedTextColor.YELLOW), new Swatch(Material.LIME_DYE, NamedTextColor.GREEN),
        new Swatch(Material.PINK_DYE, TextColor.color(0xFFACCE)), new Swatch(Material.GRAY_DYE, NamedTextColor.DARK_GRAY),
        new Swatch(Material.LIGHT_GRAY_DYE, NamedTextColor.GRAY), new Swatch(Material.CYAN_DYE, NamedTextColor.DARK_AQUA),
        new Swatch(Material.PURPLE_DYE, NamedTextColor.DARK_PURPLE), new Swatch(Material.BLUE_DYE, NamedTextColor.BLUE),
        new Swatch(Material.GREEN_DYE, NamedTextColor.DARK_GREEN), new Swatch(Material.RED_DYE, NamedTextColor.RED),
        new Swatch(Material.NETHER_BRICK, NamedTextColor.DARK_RED), new Swatch(Material.BLACK_DYE, NamedTextColor.BLACK));
    private static final List<Swatch> BOSS_PALETTE = List.of(
        bossSwatch(Material.PINK_DYE, LyricColor.BarColor.PINK), bossSwatch(Material.BLUE_DYE, LyricColor.BarColor.BLUE),
        bossSwatch(Material.RED_DYE, LyricColor.BarColor.RED), bossSwatch(Material.LIME_DYE, LyricColor.BarColor.GREEN),
        bossSwatch(Material.YELLOW_DYE, LyricColor.BarColor.YELLOW), bossSwatch(Material.PURPLE_DYE, LyricColor.BarColor.PURPLE),
        bossSwatch(Material.WHITE_DYE, LyricColor.BarColor.WHITE));
    private static final List<Integer> CATEGORY_SLOTS = List.of(11, 13, 15, 20, 22, 24);
    private final Inventory inventory;
    private final LyricColor role;
    private final List<Swatch> palette;
    private final int footer;

    LyricColorMenu(LyricColor role, PlayerPreferences preferences) {
        this.role = role;
        palette = role == LyricColor.BOSS_BAR ? BOSS_PALETTE : PALETTE;
        footer = role == null || role == LyricColor.BOSS_BAR ? 27 : 36;
        inventory = Bukkit.createInventory(this, footer + 9, Component.text(role == null ? "가사 및 보스바 색상" : role.label + " 색상"));
        if (role == null) {
            var roles = LyricColor.values();
            for (int index = 0; index < roles.length; index++) {
                LyricColor choice = roles[index];
                inventory.setItem(CATEGORY_SLOTS.get(index), preview(Material.BOOK, choice.label, preferences.color(choice), false));
            }
            inventory.setItem(footer + 4, LyricsMenu.icon(Material.ARROW, "가사 설정으로 돌아가기"));
        } else {
            TextColor chosen = preferences.color(role);
            for (int index = 0; index < palette.size(); index++) {
                var swatch = palette.get(index);
                inventory.setItem(swatchSlot(index), preview(swatch.material(), role.label, swatch.color(), chosen.value() == swatch.color().value()));
            }
            inventory.setItem(footer + 2, LyricsMenu.icon(Material.ARROW, "색상 목록으로 돌아가기"));
            if (role != LyricColor.BOSS_BAR) {
                inventory.setItem(footer + 4, LyricsMenu.icon(Material.WRITABLE_BOOK, "직접 색상 입력", "#RRGGBB로 입력", "현재 색상 · " + chosen.asHexString()));
            }
            inventory.setItem(footer + 6, preview(Material.BARRIER, "기본 색상으로 초기화", role.standard, false));
        }
    }

    @Override public Inventory getInventory() { return inventory; }

    void click(InventoryClickEvent event, SpotMusicPlugin plugin, Player player) {
        event.setCancelled(true);
        if (event.getClick() != ClickType.LEFT && event.getClick() != ClickType.RIGHT) return;
        int slot = event.getRawSlot();
        if (role == null) {
            if (slot == footer + 4) plugin.openMainMenu(player);
            int index = CATEGORY_SLOTS.indexOf(slot);
            if (index >= 0) plugin.openLyricColors(player, LyricColor.values()[index]);
            return;
        }
        if (slot == footer + 2) plugin.openLyricColors(player, null);
        else if (slot == footer + 4 && role != LyricColor.BOSS_BAR) plugin.openLyricColorDialog(player, role);
        else if (slot == footer + 6) plugin.setLyricColor(player, role, null);
        else {
            for (int index = 0; index < palette.size(); index++) {
                if (slot == swatchSlot(index)) {
                    plugin.setLyricColor(player, role, palette.get(index).color());
                    return;
                }
            }
        }
    }

    private static int swatchSlot(int index) { return 1 + index / 4 * 9 + index % 4 * 2; }

    private static Swatch bossSwatch(Material material, LyricColor.BarColor choice) { return new Swatch(material, choice.swatch); }

    private static ItemStack preview(Material material, String title, TextColor color, boolean selected) {
        ItemStack item = LyricsMenu.icon(material, title, color.asHexString(), selected ? "현재 사용 중" : "클릭하여 선택");
        item.editMeta(meta -> {
            meta.displayName(Component.text(title, color).decoration(TextDecoration.ITALIC, false));
            if (selected) meta.setEnchantmentGlintOverride(true);
        });
        return item;
    }
}
