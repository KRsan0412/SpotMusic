package dev.spotmusic;

import java.util.LinkedHashSet;
import java.util.List;

enum LyricProvider {
    LRCLIB("LRCLIB", "https://lrclib.net"),
    OPEN_LYRICS("Open Lyrics · LRCMux", "https://lrcmux.dev"),
    LRC_RED("lrc.red", "https://lrc.red");

    final String label;
    final String url;

    LyricProvider(String label, String url) {
        this.label = label;
        this.url = url;
    }

    static List<LyricProvider> order(List<String> saved) {
        var result = new LinkedHashSet<LyricProvider>();
        for (String name : saved) {
            for (var provider : values()) {
                if (provider.name().equals(name)) result.add(provider);
            }
        }
        result.addAll(List.of(values()));
        return List.copyOf(result);
    }
}
