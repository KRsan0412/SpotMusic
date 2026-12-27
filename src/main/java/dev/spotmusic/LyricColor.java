package dev.spotmusic;

import java.util.Locale;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;

enum LyricColor {
    MAIN("기본 가사", NamedTextColor.WHITE),
    SYNC("싱크 강조", TextColor.color(0xE6A2FF)),
    PRONUNCIATION("발음", NamedTextColor.AQUA),
    TRANSLATION("번역", NamedTextColor.GRAY);

    final String label;
    final TextColor standard;

    LyricColor(String label, TextColor standard) {
        this.label = label;
        this.standard = standard;
    }

    String path() { return "lyric-colors." + name().toLowerCase(Locale.ROOT); }
}
