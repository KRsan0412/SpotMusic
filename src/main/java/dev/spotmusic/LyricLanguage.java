package dev.spotmusic;

import java.util.Locale;

enum LyricLanguage {
    AUTO("auto", "자동 감지"), KO("ko", "한국어"), EN("en", "영어"), JA("ja", "일본어"),
    ZH_HANS("zh-Hans", "중국어 간체"), ZH_HANT("zh-Hant", "중국어 번체"), ES("es", "스페인어"),
    FR("fr", "프랑스어"), DE("de", "독일어"), PT("pt", "포르투갈어"), RU("ru", "러시아어"),
    IT("it", "이탈리아어"), VI("vi", "베트남어"), TH("th", "태국어"), ID("id", "인도네시아어"),
    HI("hi", "힌디어"), AR("ar", "아랍어");

    final String tag;
    final String label;

    LyricLanguage(String tag, String label) {
        this.tag = tag;
        this.label = label;
    }

    static LyricLanguage read(String tag, LyricLanguage fallback) {
        for (var language : values()) if (language.tag.equalsIgnoreCase(tag)) return language;
        return fallback;
    }

    static String describe(String tag) {
        if ("mul".equals(tag)) return "혼합 언어";
        var known = read(tag, null);
        if (known != null && known != AUTO) return known.label;
        if (tag.isEmpty() || "und".equals(tag)) return "원문 언어 미확인";
        return Locale.forLanguageTag(tag).getDisplayName(Locale.KOREAN);
    }

    boolean matches(String tag) {
        Locale target = Locale.forLanguageTag(this.tag);
        Locale source = Locale.forLanguageTag(tag);
        return target.getLanguage().equals(source.getLanguage())
            && (target.getScript().isEmpty() || target.getScript().equals(source.getScript()));
    }
}
