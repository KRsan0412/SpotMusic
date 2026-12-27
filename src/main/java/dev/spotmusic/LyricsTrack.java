package dev.spotmusic;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

record LyricsTrack(String key, String artist, String title, long durationMs, List<Line> lines, LyricProvider provider, String sourceUrl) {
    private static final long MAX_TIME = 7_200_000;
    private static final int MAX_LINES = 2500;
    private static final String LRC_TIME = "(\\d{1,3}):([0-5]\\d)(?:[.:](\\d{1,3}))?";
    private static final Pattern STAMP = Pattern.compile("\\[" + LRC_TIME + "\\]");
    private static final Pattern WORD_STAMP = Pattern.compile("<" + LRC_TIME + ">");
    private static final Pattern OFFSET = Pattern.compile("(?im)^\\[offset:\\s*([+-]?\\d{1,6})\\s*]\\s*$");

    record Word(String text, long start, long end) {}
    record Line(String text, long start, long end, List<Word> words) {}

    LyricsTrack(String key, String artist, String title, long durationMs, List<Line> lines, boolean remote) {
        this(key, artist, title, durationMs, lines, remote ? LyricProvider.LRCLIB : null, remote ? LyricProvider.LRCLIB.url : "");
    }

    LyricsTrack withSource(LyricProvider source, String url) {
        return new LyricsTrack(key, artist, title, durationMs, lines, source, url);
    }

    boolean remote() { return provider != null; }

    static boolean isInstrumental(String text) {
        String trimmed = text.strip();
        return trimmed.isEmpty() || trimmed.matches("[.·•…⋯♪♫♬\\s]+")
            || trimmed.matches("(?iu)[\\[(]?\\s*(?:instrumental(?: break)?|interlude|간주(?:중)?|전주)\\s*[\\])]?");
    }

    static LyricsTrack fromLrc(String key, String artist, String title, long duration, String input, boolean remote) {
        Matcher offsetTag = OFFSET.matcher(input);
        long offset = offsetTag.find() ? Long.parseLong(offsetTag.group(1)) : 0;
        List<Line> lines = new ArrayList<>();
        for (String raw : input.split("\\R")) {
            String row = raw.replace("\ufeff", "").strip();
            Matcher matcher = STAMP.matcher(row);
            List<Long> times = new ArrayList<>();
            int textStart = 0;
            while (matcher.find() && matcher.start() == textStart) {
                times.add(lrcTime(matcher));
                textStart = matcher.end();
            }
            if (times.isEmpty()) continue;
            String body = row.substring(textStart).strip();
            String text = clean(WORD_STAMP.matcher(body).replaceAll(""), 360).strip();
            for (long time : times) {
                if (lines.size() >= MAX_LINES) break;
                long start = Math.clamp(time - offset, 0, MAX_TIME);
                List<Word> words = lrcWords(body, time - times.getFirst() - offset, start);
                lines.add(new Line(text, start, -1, matchingWords(text, words)));
            }
        }
        return normalize(key, artist, title, duration, lines, remote);
    }

    private static List<Word> lrcWords(String body, long shift, long lineStart) {
        Matcher matcher = WORD_STAMP.matcher(body);
        if (!matcher.find()) return List.of();
        List<Word> words = new ArrayList<>();
        if (matcher.start() > 0) words.add(new Word(body.substring(0, matcher.start()), lineStart, -1));
        long start = Math.clamp(lrcTime(matcher) + shift, lineStart, MAX_TIME);
        int textStart = matcher.end();
        while (matcher.find() && words.size() < 100) {
            long end = Math.clamp(lrcTime(matcher) + shift, start, MAX_TIME);
            if (matcher.start() > textStart) words.add(new Word(body.substring(textStart, matcher.start()), start, end));
            start = end;
            textStart = matcher.end();
        }
        if (textStart < body.length()) words.add(new Word(body.substring(textStart), start, -1));
        return words;
    }

    private static long lrcTime(Matcher matcher) {
        String fraction = matcher.group(3);
        long milliseconds = fraction == null ? 0 : Long.parseLong((fraction + "00").substring(0, 3));
        return Long.parseLong(matcher.group(1)) * 60_000 + Long.parseLong(matcher.group(2)) * 1_000 + milliseconds;
    }

    static LyricsTrack fromYaml(String key, String artist, String title, long duration, String input, boolean remote) {
        LoaderOptions options = new LoaderOptions();
        options.setMaxAliasesForCollections(0);
        options.setNestingDepthLimit(16);
        options.setCodePointLimit(500_000);
        options.setAllowDuplicateKeys(false);
        Object parsed = new Yaml(new SafeConstructor(options)).load(input);
        if (!(parsed instanceof Map<?, ?> root)) return normalize(key, artist, title, duration, List.of(), remote);
        if (root.get("metadata") instanceof Map<?, ?> metadata) {
            if (artist.isBlank()) artist = string(metadata.get("artist"));
            if (title.isBlank()) title = string(metadata.get("title"));
            if (duration <= 0) duration = time(metadata.get("duration_ms"));
        }
        List<Line> lines = new ArrayList<>();
        if (root.get("lines") instanceof List<?> entries) {
            for (Object entry : entries) {
                if (lines.size() >= MAX_LINES) break;
                if (!(entry instanceof Map<?, ?> cue)) continue;
                long start = time(cue.get("start_ms"));
                if (start < 0) continue;
                String text = clean(string(cue.get("text")), 360);
                List<Word> words = new ArrayList<>();
                if (cue.get("words") instanceof List<?> tokens && tokens.size() <= 100) {
                    for (Object token : tokens) {
                        if (!(token instanceof Map<?, ?> word)) continue;
                        long wordStart = time(word.get("start_ms"));
                        String wordText = clean(string(word.get("text")), 360);
                        if (wordStart < start || wordText.isEmpty()) continue;
                        words.add(new Word(wordText, wordStart, time(word.get("end_ms"))));
                    }
                }
                lines.add(new Line(text, start, time(cue.get("end_ms")), matchingWords(text, words)));
            }
        }
        return normalize(key, artist, title, duration, lines, remote);
    }

    private static List<Word> matchingWords(String text, List<Word> words) {
        StringBuilder joined = new StringBuilder();
        long lastStart = -1;
        for (Word word : words) {
            if (word.start() < lastStart) return List.of();
            lastStart = word.start();
            joined.append(word.text());
        }
        return joined.toString().equals(text) ? List.copyOf(words) : List.of();
    }

    static LyricsTrack normalize(String key, String artist, String title, long duration, List<Line> lines, boolean remote) {
        List<Line> sorted = lines.stream().filter(line -> line.start() < MAX_TIME).sorted(Comparator.comparingLong(Line::start)).toList();
        long lastStart = sorted.isEmpty() ? 0 : sorted.getLast().start();
        long lastEnd = sorted.stream().mapToLong(Line::end).max().orElse(-1);
        long fallbackDuration = Math.max(lastStart + 6_000, lastEnd);
        long trackEnd = Math.min(MAX_TIME, duration > lastStart ? duration : fallbackDuration);
        List<Line> normalized = new ArrayList<>(sorted.size());
        long nextStart = trackEnd;
        for (int index = sorted.size() - 1; index >= 0; index--) {
            Line line = sorted.get(index);
            if (index + 1 < sorted.size() && sorted.get(index + 1).start() > line.start()) {
                nextStart = sorted.get(index + 1).start();
            }
            long end = line.end() > line.start() ? Math.min(trackEnd, line.end()) : nextStart;
            if (!isInstrumental(line.text())) {
                long wordEnd = line.words().stream().mapToLong(Word::end).max().orElse(-1);
                if (wordEnd > line.start() && end - wordEnd >= 2_500) end = wordEnd + 700;
                else if ((line.end() <= line.start() || end == nextStart && line.words().isEmpty()) && end - line.start() > 12_000) {
                    long lastWordStart = line.words().stream().mapToLong(Word::start).max().orElse(line.start());
                    end = Math.min(end, Math.max(line.start() + 10_000, lastWordStart + 1_500));
                }
            }
            normalized.add(new Line(line.text(), line.start(), end, line.words()));
        }
        return new LyricsTrack(key, clean(artist, 90), clean(title, 140), trackEnd, List.copyOf(normalized.reversed()), remote);
    }

    int firstAfter(long position) {
        int low = 0;
        int high = lines.size();
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (lines.get(mid).start() <= position) low = mid + 1;
            else high = mid;
        }
        return low;
    }

    String label() {
        return artist.isBlank() ? title : artist + " - " + title;
    }

    boolean hasLyrics() {
        return lines.stream().anyMatch(line -> !isInstrumental(line.text()));
    }

    static long time(Object value) {
        if (!(value instanceof Number number)) return -1;
        double time = number.doubleValue();
        return Double.isFinite(time) && time >= 0 && time <= MAX_TIME ? Math.round(time) : -1;
    }

    static String string(Object value) {
        return value instanceof String text ? text : "";
    }

    static String clean(String text, int limit) {
        Objects.requireNonNull(text);
        StringBuilder result = new StringBuilder();
        text.codePoints().filter(codePoint -> !Character.isISOControl(codePoint) && codePoint != '§')
            .limit(limit).forEach(result::appendCodePoint);
        return result.toString();
    }
}
