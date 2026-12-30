package dev.spotmusic;

import java.text.Normalizer;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Pattern;
import dev.spotmusic.LyricsLibrary.Query;

/** Derive provider queries only. Keep the media session's identity and clock intact. */
final class VideoTitles {
    private static final Pattern LABEL = Pattern.compile(
        "(?iu)(?:^|\\s++|[\\[(])(?:official\\s+)?(?:music\\s+video|m/?v|lyric(?:s| video)?|official audio|뮤직비디오|가사|youtube)\\s*[)\\]]?$");
    private static final Pattern QUOTED = Pattern.compile("^(.{1,80}?)\\s+['\"‘“「『](.+)['\"’”」』]$");
    private static final Pattern FEATURE = Pattern.compile("(?iu)(?:\\s+|\\(|\\[)(?:feat(?:uring)?(?:\\.|\\s)|ft\\.)\\s*.+$");
    private static final Pattern ALIAS = Pattern.compile("^(.+?)\\s*\\(([^()]+)\\)$");
    private static final Pattern SEPARATOR = Pattern.compile("\\s+([-–—/])\\s+");
    private static final Pattern PREFIX = Pattern.compile("(?iu)^\\s*\\[(?:official(?: mv| music video)?|m/?v|mv|가사|lyrics?)\\]\\s*");

    static List<Query> candidates(Query raw) {
        var result = new LinkedHashSet<Query>();
        String input = Normalizer.normalize(raw.title(), Normalizer.Form.NFKC).strip();
        String clean = PREFIX.matcher(input).replaceFirst("");
        for (int i = 0; i < 2; i++) {
            String next = LABEL.matcher(clean).replaceFirst("");
            if (next.equals(clean)) break;
            clean = next.strip().replaceFirst("\\s+[-|]$", "").strip();
        }
        if (clean.isBlank()) return List.of(raw);
        boolean marked = !input.equals(clean) || clean.contains("|") || FEATURE.matcher(clean).find();
        if (!marked && !raw.album().isBlank()) return List.of(raw);
        var quoted = QUOTED.matcher(clean);
        if (quoted.matches()) {
            addTitles(result, quoted.group(2), quoted.group(1), raw);
        } else {
            for (String part : clean.split("\\s*\\|\\s*")) {
                var alias = ALIAS.matcher(part);
                if (alias.matches() && SEPARATOR.matcher(alias.group(2)).find()) {
                    split(result, alias.group(1), raw);
                    split(result, alias.group(2), raw);
                } else split(result, part, raw);
                if (!result.isEmpty()) break;
            }
        }
        if (result.isEmpty() && marked && !raw.artist().isBlank() && !clean.contains("|")) {
            addTitles(result, clean, raw.artist().replaceFirst("(?iu)\\s*-\\s*Topic$", ""), raw);
        }
        if (result.isEmpty()) return List.of(raw);
        var queries = new java.util.ArrayList<>(result.stream().limit(3).toList());
        queries.add(raw);
        return List.copyOf(queries);
    }

    private static void split(LinkedHashSet<Query> out, String value, Query raw) {
        var separator = SEPARATOR.matcher(value);
        if (!separator.find()) return;
        String left = value.substring(0, separator.start()).strip();
        String right = value.substring(separator.end()).strip();
        boolean reversed = separator.group(1).equals("/") ||
            LyricsLibrary.comparisonKey(right).equals(LyricsLibrary.comparisonKey(raw.artist()));
        addTitles(out, reversed ? left : right, reversed ? right : left, raw);
    }

    private static void addTitles(LinkedHashSet<Query> out, String title, String artist, Query raw) {
        artist = withoutFeature(artist);
        title = withoutFeature(title);
        if (title.isBlank() || artist.isBlank() || artist.length() > 90) return;
        var alias = ALIAS.matcher(title);
        if (alias.matches() && !alias.group(2).matches("(?iu).*(remix|live|cover|version|edit|라이브|커버).*")) {
            out.add(new Query(alias.group(1).strip(), artist, "", raw.duration(), true));
            out.add(new Query(alias.group(2).strip(), artist, "", raw.duration(), true));
        }
        out.add(new Query(title, artist, "", raw.duration(), true));
    }

    static String withoutFeature(String value) {
        return FEATURE.matcher(value.strip()).replaceFirst("").strip();
    }
}
