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
    private static final Pattern FEATURE = Pattern.compile("(?iu)(?:\\s+|\\(|\\[|\\+)(?:feat(?:uring)?(?:\\.|\\s)|ft\\.)\\s*.+$");
    private static final Pattern ALIAS = Pattern.compile("^(.+?)\\s*\\(([^()]+)\\)$");
    private static final Pattern SEPARATOR = Pattern.compile("\\s+([-–—/_])\\s+");
    private static final Pattern WRAPPED = Pattern.compile("^【([^】]+)】\\s*(.+)$");
    private static final Pattern TRAILER = Pattern.compile("(?iu)\\s*(?:\\[(?:가사|해석|발음|한글 자막|lyrics)[^\\]]*\\]|\\([^()]*\\s(?:op|ed|ost)\\s*\\d*\\))$");
    private static final Pattern LONG = Pattern.compile("(?iu)\\s*\\(long\\s+ver\\.?\\)$");
    private static final Pattern PREFIX = Pattern.compile("(?iu)^\\s*\\[(?:official(?: mv| music video)?|m/?v|mv|가사|lyrics?)\\]\\s*");

    static List<Query> candidates(Query raw) {
        var result = new LinkedHashSet<Query>();
        String input = Normalizer.normalize(raw.title(), Normalizer.Form.NFKC).replace("\\_", "_").strip();
        String clean = PREFIX.matcher(input).replaceFirst("");
        for (int i=0;i<3;i++) clean = TRAILER.matcher(clean).replaceFirst("").strip();
        clean = clean.replaceFirst("^.+?:\\s+(?=.+\\s[-–—_]\\s.+)", "");
        for (int i = 0; i < 2; i++) {
            String next = LABEL.matcher(clean).replaceFirst("");
            if (next.equals(clean)) break;
            clean = next.strip().replaceFirst("\\s+[-|]$", "").strip();
        }
        if (clean.isBlank()) return List.of(raw);
        boolean marked = !input.equals(clean) || clean.contains("|") || FEATURE.matcher(clean).find();
        if (!marked && !raw.album().isBlank()) return List.of(raw);
        var quoted = QUOTED.matcher(clean);
        var wrapped = WRAPPED.matcher(clean);
        if (wrapped.matches()) {
            addTitles(result, wrapped.group(2), wrapped.group(1), raw);
        } else if (quoted.matches() && !SEPARATOR.matcher(quoted.group(1)).find() && !quoted.group(1).matches(".*[-–—_]$")) {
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
        var queries = new java.util.ArrayList<>(result.stream().limit(6).toList());
        queries.add(raw);
        return List.copyOf(queries);
    }

    private static void split(LinkedHashSet<Query> out, String value, Query raw) {
        var separator = SEPARATOR.matcher(value);
        if (!separator.find()) return;
        String left = value.substring(0, separator.start()).strip();
        String right = value.substring(separator.end()).strip();
        if (!separator.group(1).equals("/")) {
            int slash = right.indexOf(" / ");
            if (slash > 0) {
                addTitles(out, right.substring(0,slash), left, raw);
                addTitles(out, right.substring(slash+3), left, raw);
                return;
            }
        }
        boolean reversed = separator.group(1).equals("/") ||
            LyricsLibrary.comparisonKey(right).equals(LyricsLibrary.comparisonKey(raw.artist()));
        addTitles(out, reversed ? left : right, reversed ? right : left, raw);
    }

    private static void addTitles(LinkedHashSet<Query> out, String title, String artist, Query raw) {
        artist = withoutFeature(artist);
        title = withoutFeature(title);
        if (title.isBlank() || artist.isBlank() || artist.length() > 90) return;
        var artists = new LinkedHashSet<String>();
        var pair = ALIAS.matcher(artist);
        if (pair.matches()) {
            artist = pair.group(1).strip();
            artists.add(pair.group(2).strip());
        }
        artists.addFirst(artist);
        var titles = new LinkedHashSet<String>();
        var alias = ALIAS.matcher(title);
        if (LONG.matcher(title).find()) {
            titles.add(title);
            titles.add(LONG.matcher(title).replaceFirst(""));
        } else if (alias.matches() && !alias.group(2).matches("(?iu).*(remix|live|cover|ver\\b|version|edit|라이브|커버).*")) {
            titles.add(unquote(alias.group(1)));
            titles.add(unquote(alias.group(2)));
        } else titles.add(unquote(title));
        if (alias.matches() && !title.contains("'") && !title.contains("\"")) titles.add(title);
        for (String performer : artists) {
            int i = 0;
            for (String song : titles) {
                if (!song.isBlank() && !performer.isBlank()) out.add(new Query(song, performer, "", raw.duration(), true));
                if (++i >= 3) break;
            }
            if (out.size() >= 6) break;
        }
    }

    private static String unquote(String s) {
        return s.strip().replaceFirst("^['\"‘“「『](.+)['\"’”」』]$", "$1").strip();
    }

    static String withoutFeature(String value) {
        return FEATURE.matcher(value.strip()).replaceFirst("").strip();
    }
}
