package dev.spotmusic;

import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

final class AiModelMenu implements InventoryHolder {
    static final int PAGE_SIZE = 45;
    final AiLyrics.Engine engine;
    private final Inventory inventory;
    private List<AiModelCatalog.Model> models = List.of();
    private String status = "모델 목록을 불러오는 중…";
    private int page;
    private boolean loading;
    private long revision;

    AiModelMenu(AiLyrics.Engine engine) {
        this.engine = engine;
        inventory = Bukkit.createInventory(this, 54, Component.text(engine.label + " 모델 선택"));
    }

    @Override public Inventory getInventory() { return inventory; }

    boolean begin(long keyRevision) {
        if (loading) return false;
        revision = keyRevision;
        models = List.of();
        status = "모델 목록을 불러오는 중…";
        loading = true;
        page = 0;
        return true;
    }

    void finish(List<AiModelCatalog.Model> result, String failure) {
        loading = false;
        models = result;
        status = failure;
    }

    void refresh(String selected, boolean custom) {
        inventory.clear();
        int start = page * PAGE_SIZE;
        int end = Math.min(models.size(), start + PAGE_SIZE);
        for (int i = start; i < end; i++) {
            var model = models.get(i);
            boolean active = selected.equals(model.id());
            var icon = LyricsMenu.icon(active ? Material.ENCHANTED_BOOK : Material.BOOK, model.name(), model.id(),
                active ? "현재 사용 중" : "클릭하여 이 모델 사용");
            if (active) icon.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
            inventory.setItem(i - start, icon);
        }
        inventory.setItem(45, LyricsMenu.icon(Material.ARROW, "AI 가사로 돌아가기"));
        if (page > 0) inventory.setItem(47, LyricsMenu.icon(Material.ARROW, "이전 페이지"));
        if (end < models.size()) inventory.setItem(51, LyricsMenu.icon(Material.ARROW, "다음 페이지"));
        String summary = models.isEmpty() ? status == null ? "사용 가능한 모델이 없습니다" : status
            : "전체 " + models.size() + "개 · " + (page + 1) + "/" + pages(models.size());
        inventory.setItem(49, LyricsMenu.icon(loading ? Material.CLOCK : Material.PAPER, summary, "현재 모델 · " + selected));
        inventory.setItem(50, LyricsMenu.icon(Material.COMPASS, "서버 기본 모델", custom ? "클릭하여 기본 모델 사용" : "현재 사용 중"));
        if (!loading) inventory.setItem(53, LyricsMenu.icon(Material.CLOCK, "모델 목록 새로고침"));
    }

    static int pages(int itemCount) { return Math.max(1, (itemCount + PAGE_SIZE - 1) / PAGE_SIZE); }

    void click(InventoryClickEvent event, SpotMusicPlugin plugin, Player player) {
        event.setCancelled(true);
        if (event.getClick() != ClickType.LEFT && event.getClick() != ClickType.RIGHT) return;
        int slot = event.getRawSlot();
        switch (slot) {
            case 45 -> plugin.openOptions(player, LyricsOptions.Screen.AI);
            case 47 -> turn(plugin, player, -1);
            case 51 -> turn(plugin, player, 1);
            case 50 -> plugin.selectAiModel(player, engine, null, revision);
            case 53 -> plugin.refreshAiModels(player, this);
            default -> {
                if (slot < 0 || slot >= PAGE_SIZE) return;
                int index = page * PAGE_SIZE + slot;
                if (index < models.size()) plugin.selectAiModel(player, engine, models.get(index), revision);
            }
        }
    }

    private void turn(SpotMusicPlugin plugin, Player player, int direction) {
        page = Math.clamp(page + direction, 0, pages(models.size()) - 1);
        refresh(plugin.activeAiModel(player), plugin.hasModelOverride(player));
    }
}
