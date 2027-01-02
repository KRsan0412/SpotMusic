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
    private static final Pattern QUOTED = Pattern.compile("^(.{1,80}?)(?:\\s+['\"‘“「『]|[「『“])(.+)['\"’”」』]$");
    private static final Pattern FEATURE = Pattern.compile("(?iu)(?:\\s+|\\(|\\[|\\+)(?:feat(?:uring)?(?:\\.|\\s)|ft\\.)\\s*.+$");
    private static final Pattern ALIAS = Pattern.compile("^(.+?)\\s*\\(([^()]+)\\)$");
    private static final Pattern SEPARATOR = Pattern.compile("\\s+([-–—/_])\\s+");
    private static final Pattern WRAPPED = Pattern.compile("^[【\\[]([^】\\]]+)[】\\]]\\s*(.+)$");
    private static final Pattern TRAILER = Pattern.compile("(?iu)\\s*(?:\\[(?:가사|해석|발음|한글 자막|lyrics)[^\\]]*\\]|\\([^()]*\\s(?:op|ed|ost)\\s*\\d*\\))$");
    private static final Pattern LONG = Pattern.compile("(?iu)\\s*\\(long\\s+ver\\.?\\)$");
    // Remove caption badges before treating a pipe as a separator between title fields.
    private static final Pattern BRACKETS = Pattern.compile("【([^【】]*)】|\\[([^\\[\\]]*)\\]|\\(([^()]*)\\)");
    private static final String CAPTION_LABEL = "(?:가사(?:해석|번역|발음)?|발음|해석|번역|자막|한글자막|한글|한국어|일본어|영어|"
        + "歌詞|字幕|和訳|翻訳|lyrics?|translation|subtitles?|subs?|kor?|eng?|jp|ja|romaji|romanized)";
    private static final Pattern CAPTION = Pattern.compile("(?iu)(?:가사(?:해석|번역|발음)?|歌詞|lyrics?|자막|字幕|"
        + CAPTION_LABEL + "(?:[\\s|/·•,+:&・、-]+" + CAPTION_LABEL + ")+)");

    private static String stripCaptionBadges(String input) {
        return BRACKETS.matcher(input).replaceAll(match -> {
            String badge = match.group();
            String body = badge.substring(1, badge.length() - 1).strip();
            if (CAPTION.matcher(body).matches()) return " ";
            return java.util.regex.Matcher.quoteReplacement(badge);
        }).strip();
    }
    private static final String BADGE = "(?:(?:official|4k|hd|full)\\s+)*(?:official|music video|m/?v|pv|audio|visualizer|performance(?: video)?|live(?: clip| video| session| performance| stage| ver\\.?)?|lyrics?(?: video)?|라이브(?: 클립)?|가사|뮤직비디오|4k|hd)";
    private static final Pattern TAG = Pattern.compile("(?iu)^(?:\\[|【|\\()\\s*" + BADGE + "\\s*[\\]】)]\\s*");
    private static final Pattern END_TAG = Pattern.compile("(?iu)\\s*[\\[(【]\\s*(?:" + BADGE + "|live (?:at|from|in) .+|[^()\\[\\]]*\\b(?:world tour|concert|encore)\\b[^()\\[\\]]*)\\s*[\\])】]$");
    private static final Pattern CLIP = Pattern.compile("(?iu)\\s+(?:official\\s+)?(?:live (?:clip|session|performance|stage|video)|라이브\\s*클립|performance video|official visualizer|official mv|music video|lyrics? video)(?:\\s+[^|]*)?$");
    private static final Pattern COMPACT = Pattern.compile("\\s*([–—_/]|:(?=\\s)|-(?=\\s)|(?<=\\s)-)\\s*");
    private static final Pattern HYPHEN = Pattern.compile("-");
    private static final Pattern CHANNEL = Pattern.compile("(?iu)[\\[(【]([^\\]】)]+)\\s+(?:official|공식)(?:\\s+channel)?[\\])】]");
    private static final Pattern BY = Pattern.compile("(?iu)^(.+?)\\s+by\\s+([^|]+)$");
    private static final Pattern REVERSE_QUOTE = Pattern.compile("^['\"‘“「『](.+)['\"’”」』]\\s+(.+)$");

    private static String stripLabels(String text) {
        String clean = text.strip();
        for (int i = 0; i < 5; i++) {
            String before = clean;
            clean = TAG.matcher(clean).replaceFirst("");
            clean = TRAILER.matcher(clean).replaceFirst("").strip();
            clean = END_TAG.matcher(clean).replaceFirst("").strip();
            clean = CLIP.matcher(clean).replaceFirst("").strip();
            clean = LABEL.matcher(clean).replaceFirst("").strip();
            if (before.equals(clean)) break;
            clean = clean.replaceFirst("\\s+[-|]$", "").strip();
        }
        return clean;
    }

    private static String channel(String value) {
        var embedded = CHANNEL.matcher(value);
        if (embedded.find()) return embedded.group(1).strip();
        return value.replaceFirst("(?iu)\\s*(?:-\\s*Topic|\\[Official\\]|\\(Official\\)|\\s+Official(?:\\s+Channel)?|VEVO)$", "").strip();
    }

    private static boolean same(String value, String artist) {
        return !artist.isBlank() && LyricsLibrary.comparisonKey(value).equals(LyricsLibrary.comparisonKey(artist));
    }

    static List<Query> candidates(Query raw) {
        var result = new LinkedHashSet<Query>();
        String input = Normalizer.normalize(raw.title(), Normalizer.Form.NFKC).replace("\\_", "_").strip();
        String uploader = channel(Normalizer.normalize(raw.artist(), Normalizer.Form.NFKC));
        String clean = stripLabels(stripCaptionBadges(input));
        clean = clean.replaceFirst("^.+?:\\s+(?=.+\\s[-–—_]\\s.+)", "");
        boolean marked = !input.equals(clean) || clean.contains("|") || FEATURE.matcher(clean).find()
            || !uploader.equals(raw.artist());
        if (clean.isBlank() || !marked && !raw.album().isBlank()) return List.of(raw);
        var parts = java.util.Arrays.stream(clean.split("\\s*\\|\\s*")).map(VideoTitles::stripLabels)
            .filter(s -> !s.isBlank()).limit(8).toList();
        if (parts.size() == 2) {
            for (int i = 0; i < 2; i++) {
                String song = parts.get(i);
                if (same(channel(parts.get(1-i)), uploader) && !SEPARATOR.matcher(song).find()
                        && !QUOTED.matcher(song).matches() && !WRAPPED.matcher(song).matches())
                    addTitles(result, song, uploader, raw);
            }
        }
        for (String part : parts) {
            if (same(channel(part), uploader)) continue;
            var quoted = QUOTED.matcher(part);
            var wrapped = WRAPPED.matcher(part);
            var reverse = REVERSE_QUOTE.matcher(part);
            var by = BY.matcher(part);
            if (wrapped.matches()) {
                addTitles(result, wrapped.group(2), wrapped.group(1), raw);
            } else if (quoted.matches() && !SEPARATOR.matcher(quoted.group(1)).find()
                    && !quoted.group(1).matches(".*[-–—_]$")) {
                addTitles(result, quoted.group(2), quoted.group(1), raw);
            } else if (reverse.matches() && !reverse.group(2).matches("^(?:by\\s+|[-–—_/]).*")) {
                addTitles(result, reverse.group(1), reverse.group(2), raw);
            } else if (by.matches() && !SEPARATOR.matcher(part).find()) {
                addTitles(result, by.group(1), by.group(2), raw);
            } else {
                var alias = ALIAS.matcher(part);
                if (alias.matches() && SEPARATOR.matcher(alias.group(2)).find()) {
                    split(result, alias.group(1), raw, uploader);
                    split(result, alias.group(2), raw, uploader);
                } else split(result, part, raw, uploader);
            }
            if (!result.isEmpty()) break;
        }
        if (result.isEmpty() && !uploader.isBlank()) {
            for (String part : parts) {
                if (part.length() <= uploader.length() || same(channel(part), uploader)) continue;
                if (part.regionMatches(true, 0, uploader + " ", 0, uploader.length()+1))
                    addTitles(result, part.substring(uploader.length()).strip(), uploader, raw);
                else if (part.toLowerCase(java.util.Locale.ROOT).endsWith(" " + uploader.toLowerCase(java.util.Locale.ROOT)))
                    addTitles(result, part.substring(0, part.length()-uploader.length()), uploader, raw);
                if (!result.isEmpty()) break;
            }
        }
        if (result.isEmpty() && parts.size() >= 2) {
            String left = channel(parts.get(0)), right = channel(parts.get(1));
            boolean reverse = same(right, uploader);
            addTitles(result, reverse ? left : right, reverse ? right : left, raw);
            if (!same(left, uploader) && !reverse) addTitles(result, left, right, raw);
        }
        if (result.isEmpty() && marked && !uploader.isBlank() && parts.size() == 1)
            addTitles(result, parts.getFirst(), uploader, raw);
        if (result.isEmpty()) return List.of(raw);
        var queries = new java.util.ArrayList<>(result.stream().limit(6).toList());
        queries.add(raw);
        return List.copyOf(queries);
    }

    private static void split(LinkedHashSet<Query> out, String value, Query raw, String uploader) {
        var separator = SEPARATOR.matcher(value);
        if (!separator.find()) {
            separator = COMPACT.matcher(value);
            if (!separator.find()) {
                if (value.indexOf('-') != value.lastIndexOf('-')) return;
                separator = HYPHEN.matcher(value);
                if (!separator.find()) return;
            }
        }
        boolean slashSeparator = separator.group().strip().equals("/");
        String left = value.substring(0, separator.start()).strip();
        String right = value.substring(separator.end()).strip();
        if (same(channel(left), uploader)) left = uploader;
        if (same(channel(right), uploader)) right = uploader;
        if (!slashSeparator) {
            int slash = right.indexOf(" / ");
            if (slash > 0) {
                addTitles(out, right.substring(0,slash), left, raw);
                addTitles(out, right.substring(slash+3), left, raw);
                return;
            }
        }
        boolean reversed = same(right, uploader) || slashSeparator && !same(left, uploader);
        addTitles(out, reversed ? left : right, reversed ? right : left, raw);
        if (!same(left, uploader) && !same(right, uploader) && !FEATURE.matcher(value).find()
                && !ALIAS.matcher(left).matches() && !ALIAS.matcher(right).matches())
            addTitles(out, reversed ? right : left, reversed ? left : right, raw);
    }

    private static void addTitles(LinkedHashSet<Query> out, String title, String artist, Query raw) {
        artist = unquote(withoutFeature(artist));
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

    static boolean matchesArtist(String artistKey, String performer) {
        String first = withoutFeature(performer.split("[,、]", 2)[0]);
        if (artistKey.equals(LyricsLibrary.comparisonKey(first))) return true;
        var pair = ALIAS.matcher(Normalizer.normalize(first, Normalizer.Form.NFKC));
        return pair.matches() && (artistKey.equals(LyricsLibrary.comparisonKey(pair.group(1)))
            || artistKey.equals(LyricsLibrary.comparisonKey(pair.group(2))));
    }

    static String withoutFeature(String value) {
        return FEATURE.matcher(value.strip()).replaceFirst("").strip();
    }
}
