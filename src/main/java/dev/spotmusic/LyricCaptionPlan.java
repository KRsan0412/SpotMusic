package dev.spotmusic;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class LyricCaptionPlan {
    // The existing Windows and Android companions enforce these limits per request.
    private static final int MAX_REQUEST_ROWS = 96;
    private static final int MAX_REQUEST_CHARS = 6_000;
    record Request(String text, boolean pronunciation, boolean translation) {}
    private record Span(int start, int end) {}
    private record Line(String text, List<Span> pronunciation, List<Span> translation) {}

    private final List<Line> lines;
    private final List<Request> requests;
    private final boolean mixedKorean;

    private LyricCaptionPlan(List<Line> lines, List<Request> requests, boolean mixedKorean) {
        this.lines = lines;
        this.requests = requests;
        this.mixedKorean = mixedKorean;
    }

    static LyricCaptionPlan create(AiLyrics.Options options, List<String> originals) {
        var lines = new ArrayList<Line>();
        var requests = new LinkedHashMap<String, Request>();
        boolean korean = false;
        boolean foreign = false;
        for (String text : originals) {
            boolean hasKorean = hasHangul(text);
            var nonKorean = foreignSpans(text);
            korean |= hasKorean;
            foreign |= !nonKorean.isEmpty();
            var whole = hasKorean || !nonKorean.isEmpty() ? List.of(new Span(0, text.length())) : List.<Span>of();
            var pronunciation = options.pronunciation() ? (hasKorean ? nonKorean : whole) : List.<Span>of();
            var translation = !options.translation() ? List.<Span>of() :
                options.target() == LyricLanguage.KO && hasKorean ? nonKorean : whole;
            lines.add(new Line(text, pronunciation, translation));
            addRequests(requests, text, pronunciation, true);
            addRequests(requests, text, translation, false);
        }
        return new LyricCaptionPlan(List.copyOf(lines), List.copyOf(requests.values()), korean && foreign);
    }

    List<Request> requests() { return requests; }

    List<List<Request>> batches() {
        var batches = new ArrayList<List<Request>>();
        int start = 0;
        int chars = 0;
        for (int index = 0; index < requests.size(); index++) {
            int size = requests.get(index).text().length();
            if (index - start == MAX_REQUEST_ROWS || chars + size > MAX_REQUEST_CHARS) {
                batches.add(requests.subList(start, index));
                start = index;
                chars = 0;
            }
            chars += size;
        }
        if (start < requests.size()) batches.add(requests.subList(start, requests.size()));
        return List.copyOf(batches);
    }

    String detectedLanguage(String detected, LyricLanguage target) {
        return mixedKorean && target == LyricLanguage.KO ? "mul" : detected;
    }

    Map<String, AiLyrics.Caption> assemble(Map<String, AiLyrics.Caption> parts) {
        var result = new LinkedHashMap<String, AiLyrics.Caption>();
        for (Line line : lines) {
            String pronunciation = assemble(line.text(), line.pronunciation(), parts, true);
            String translation = assemble(line.text(), line.translation(), parts, false);
            if (!pronunciation.isBlank() || !translation.isBlank()) {
                result.put(line.text(), new AiLyrics.Caption(pronunciation, translation));
            }
        }
        return Map.copyOf(result);
    }

    static boolean hasHangul(String text) {
        return text.codePoints().anyMatch(LyricCaptionPlan::isHangul);
    }

    static boolean isHangulPronunciation(String text) {
        return hasHangul(text) && text.codePoints().noneMatch(code -> Character.isLetter(code) && !isHangul(code));
    }

    private static boolean isHangul(int code) {
        return Character.isLetter(code) && Character.UnicodeScript.of(code) == Character.UnicodeScript.HANGUL;
    }

    private static List<Span> foreignSpans(String text) {
        var spans = new ArrayList<Span>();
        int start = -1;
        int end = -1;
        for (int offset = 0; offset < text.length();) {
            int code = text.codePointAt(offset);
            int next = offset + Character.charCount(code);
            if (isHangul(code)) {
                if (start >= 0) spans.add(new Span(start, end));
                start = -1;
            } else if (Character.isLetter(code)) {
                if (start < 0) start = offset;
                end = next;
            } else if (start >= 0 && offset == end && isCombiningMark(code)) {
                end = next;
            }
            offset = next;
        }
        if (start >= 0) spans.add(new Span(start, end));
        return spans;
    }

    private static boolean isCombiningMark(int code) {
        int type = Character.getType(code);
        return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK || type == Character.ENCLOSING_MARK;
    }

    private static void addRequests(Map<String, Request> requests, String text, List<Span> spans, boolean pronunciation) {
        for (Span span : spans) {
            String part = text.substring(span.start(), span.end());
            Request existing = requests.get(part);
            requests.put(part, new Request(part, pronunciation || existing != null && existing.pronunciation(),
                !pronunciation || existing != null && existing.translation()));
        }
    }

    private static String assemble(String text, List<Span> spans, Map<String, AiLyrics.Caption> parts, boolean pronunciation) {
        var result = new StringBuilder();
        int offset = 0;
        boolean changed = false;
        for (Span span : spans) {
            String original = text.substring(span.start(), span.end());
            var caption = parts.get(original);
            String replacement = caption == null ? "" : pronunciation ? caption.pronunciation() : caption.translation();
            changed |= !replacement.isBlank();
            result.append(text, offset, span.start()).append(replacement.isBlank() ? original : replacement);
            offset = span.end();
        }
        return changed ? result.append(text, offset, text.length()).toString() : "";
    }
}
