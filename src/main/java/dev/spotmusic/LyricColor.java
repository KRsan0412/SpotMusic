package dev.spotmusic;

import java.util.Locale;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;

enum LyricColor {
    MAIN("기본 가사", NamedTextColor.WHITE),
    SYNC("현재 가사 강조", TextColor.color(0xE6A2FF)),
    FILLED("지나간 가사", NamedTextColor.AQUA),
    PRONUNCIATION("발음", NamedTextColor.AQUA),
    TRANSLATION("번역", NamedTextColor.GRAY),
    BOSS_BAR("보스바", NamedTextColor.DARK_PURPLE);

    enum BarColor {
        PINK(BossBar.Color.PINK, NamedTextColor.LIGHT_PURPLE),
        BLUE(BossBar.Color.BLUE, NamedTextColor.BLUE),
        RED(BossBar.Color.RED, NamedTextColor.RED),
        GREEN(BossBar.Color.GREEN, NamedTextColor.GREEN),
        YELLOW(BossBar.Color.YELLOW, NamedTextColor.YELLOW),
        PURPLE(BossBar.Color.PURPLE, NamedTextColor.DARK_PURPLE),
        WHITE(BossBar.Color.WHITE, NamedTextColor.WHITE);

        final BossBar.Color bar;
        final TextColor swatch;

        BarColor(BossBar.Color bar, TextColor swatch) {
            this.bar = bar;
            this.swatch = swatch;
        }

        static BossBar.Color resolve(TextColor color) {
            for (var choice : values()) if (choice.swatch.value() == color.value()) return choice.bar;
            return BossBar.Color.PURPLE;
        }
    }

    final String label;
    final TextColor standard;

    LyricColor(String label, TextColor standard) {
        this.label = label;
        this.standard = standard;
    }

    String path() { return "lyric-colors." + name().toLowerCase(Locale.ROOT); }
}
