package dev.spotmusic;

import java.util.HashMap;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.configuration.ConfigurationSection;

final class PlayerPreferences {
    static final int DEFAULT_DISTANCE = 32;
    static final int DEFAULT_SIZE = 110;
    static final int MAX_OFFSET = 10_000;

    int distance = DEFAULT_DISTANCE;
    int size = DEFAULT_SIZE;
    int globalOffset;
    boolean showLyrics = true;
    boolean shareLyrics;
    boolean shareTitle = true;
    boolean showBossBar = true;
    boolean animate = true;
    enum Placement {
        FIXED("고정"), FOLLOW("시야 따라가기"), AROUND("주변");

        final String label;
        Placement(String label) { this.label = label; }

        Placement next() { return values()[(ordinal() + 1) % values().length]; }
    }

    Placement placement = Placement.FOLLOW;
    boolean pronunciation;
    boolean translation;
    AiLyrics.Engine engine = AiLyrics.Engine.OPENAI;
    LyricLanguage sourceLanguage = LyricLanguage.AUTO;
    LyricLanguage targetLanguage = LyricLanguage.KO;
    List<LyricProvider> providers = List.of(LyricProvider.values());
    private final Map<String, Integer> trackOffsets = new HashMap<>();
    private final Map<AiLyrics.Engine, AiModelCatalog.Choice> aiModels = new EnumMap<>(AiLyrics.Engine.class);
    private final Map<LyricColor, TextColor> lyricColors = new EnumMap<>(LyricColor.class);

    PlayerPreferences(ConfigurationSection source) {
        if (source == null) return;
        distance = Math.clamp(source.getInt("distance", DEFAULT_DISTANCE), 15, 70);
        size = Math.clamp(source.getInt("size", DEFAULT_SIZE), 50, 220);
        globalOffset = Math.clamp(source.getInt("global-offset"), -MAX_OFFSET, MAX_OFFSET);
        showLyrics = source.getBoolean("show-lyrics", true);
        shareLyrics = source.getBoolean("share-lyrics", false);
        shareTitle = source.getBoolean("share-title", true);
        showBossBar = source.getBoolean("show-boss-bar", true);
        animate = source.getBoolean("animate", true);
        placement = source.getBoolean("in-view", false) ? Placement.FIXED : Placement.FOLLOW;
        String savedPlacement = source.getString("placement", "");
        for (var value : Placement.values()) if (value.name().equalsIgnoreCase(savedPlacement)) placement = value;
        pronunciation = source.getBoolean("korean-pronunciation", false);
        translation = source.getBoolean("korean-translation", false);
        if ("gemini".equals(source.getString("ai-engine"))) engine = AiLyrics.Engine.GEMINI;
        sourceLanguage = LyricLanguage.read(source.getString("source-language", ""), LyricLanguage.AUTO);
        targetLanguage = LyricLanguage.read(source.getString("target-language", ""), LyricLanguage.KO);
        if (targetLanguage == LyricLanguage.AUTO) targetLanguage = LyricLanguage.KO;
        providers = LyricProvider.order(source.getStringList("provider-order"));
        for (var role : LyricColor.values()) {
            TextColor color = TextColor.fromHexString(source.getString(role.path(), ""));
            if (color != null) lyricColors.put(role, color);
        }
        for (var provider : AiLyrics.Engine.values()) {
            String path = "ai-models." + provider.id();
            String id = source.getString(path + ".id", "");
            if (AiModelCatalog.validId(provider, id)) {
                aiModels.put(provider, new AiModelCatalog.Choice(id, source.getBoolean(path + ".generate-content")));
            }
        }
        ConfigurationSection tracks = source.getConfigurationSection("track-offsets");
        if (tracks == null) return;
        for (String key : tracks.getKeys(false)) {
            int offset = Math.clamp(tracks.getInt(key), -MAX_OFFSET, MAX_OFFSET);
            if (offset != 0) trackOffsets.put(key, offset);
        }
    }

    int trackOffset(String key) {
        return trackOffsets.getOrDefault(key, 0);
    }

    TextColor color(LyricColor role) { return color(role, role.standard); }

    TextColor color(LyricColor role, TextColor fallback) { return lyricColors.getOrDefault(role, fallback); }

    void setColor(LyricColor role, TextColor color) {
        if (color == null) lyricColors.remove(role);
        else lyricColors.put(role, color);
    }

    AiModelCatalog.Choice aiModel(AiLyrics.Engine provider) {
        return aiModels.get(provider);
    }

    void setAiModel(AiLyrics.Engine provider, AiModelCatalog.Model model) {
        if (model == null) aiModels.remove(provider);
        else aiModels.put(provider, new AiModelCatalog.Choice(model.id(), model.generateContent()));
    }

    void setTrackOffset(String key, int offset) {
        if (offset == 0) trackOffsets.remove(key);
        else trackOffsets.put(key, Math.clamp(offset, -MAX_OFFSET, MAX_OFFSET));
    }

    void write(ConfigurationSection target) {
        target.set("distance", distance);
        target.set("size", size);
        target.set("global-offset", globalOffset);
        target.set("show-lyrics", showLyrics);
        target.set("share-lyrics", shareLyrics);
        target.set("share-title", shareTitle);
        target.set("show-boss-bar", showBossBar);
        target.set("animate", animate);
        target.set("placement", placement.name());
        target.set("korean-pronunciation", pronunciation);
        target.set("korean-translation", translation);
        target.set("ai-engine", engine.id());
        target.set("source-language", sourceLanguage.tag);
        target.set("target-language", targetLanguage.tag);
        target.set("provider-order", providers.stream().map(Enum::name).toList());
        lyricColors.forEach((role, color) -> target.set(role.path(), color.asHexString()));
        for (var entry : aiModels.entrySet()) {
            String path = "ai-models." + entry.getKey().id();
            target.set(path + ".id", entry.getValue().id());
            target.set(path + ".generate-content", entry.getValue().generateContent());
        }
        target.createSection("track-offsets", trackOffsets);
    }
}
