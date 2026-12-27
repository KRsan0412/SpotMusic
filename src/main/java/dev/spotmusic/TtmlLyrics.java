package dev.spotmusic;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;

final class TtmlLyrics {
    private TtmlLyrics() {}

    static LyricsTrack parse(String isrc, String artist, String title, long duration, String xml) throws Exception {
        var factory = DocumentBuilderFactory.newDefaultInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        var parser = factory.newDocumentBuilder();
        parser.setErrorHandler(new DefaultHandler());
        var document = parser.parse(new InputSource(new StringReader(xml)));
        var paragraphs = document.getElementsByTagNameNS("*", "p");
        var lines = new ArrayList<LyricsTrack.Line>();
        for (int index = 0; index < paragraphs.getLength() && index < 2500; index++) {
            Element paragraph = (Element) paragraphs.item(index);
            long start = time(paragraph.getAttribute("begin"));
            long end = time(paragraph.getAttribute("end"));
            var words = new ArrayList<LyricsTrack.Word>();
            readWords(paragraph, words);
            if (start < 0 && !words.isEmpty()) start = words.getFirst().start();
            if (start < 0) continue;
            String text = text(paragraph.getTextContent(), 360).strip();
            String combined = String.join("", words.stream().map(LyricsTrack.Word::text).toList());
            if (!text(combined, 360).strip().equals(text)) words.clear();
            if (end < 0) {
                long length = time(paragraph.getAttribute("dur"));
                if (length > 0) end = start + length;
            }
            lines.add(new LyricsTrack.Line(text, start, end, List.copyOf(words)));
        }
        return LyricsTrack.normalize("lrc-red-" + isrc, artist, title, duration, lines, false)
            .withSource(LyricProvider.LRC_RED, "https://lrc.red/s/" + isrc);
    }

    private static void readWords(Element parent, List<LyricsTrack.Word> words) {
        for (Node node = parent.getFirstChild(); node != null && words.size() < 100; node = node.getNextSibling()) {
            if (node instanceof Element element) {
                long begin = time(element.getAttribute("begin"));
                if (begin < 0) readWords(element, words);
                else {
                    String value = text(element.getTextContent(), 360);
                    if (!value.isEmpty()) words.add(new LyricsTrack.Word(value, begin, time(element.getAttribute("end"))));
                }
            } else if ((node.getNodeType() == Node.TEXT_NODE || node.getNodeType() == Node.CDATA_SECTION_NODE) && !words.isEmpty()) {
                var previous = words.removeLast();
                words.add(new LyricsTrack.Word(previous.text() + text(node.getNodeValue(), 360), previous.start(), previous.end()));
            }
        }
    }

    private static String text(String text, int limit) {
        return LyricsTrack.clean(text.replaceAll("\\s+", " "), limit);
    }

    private static long time(String value) {
        if (value.isEmpty()) return -1;
        try {
            if (value.endsWith("ms")) return LyricsTrack.time(Double.parseDouble(value.substring(0, value.length() - 2)));
            if (value.endsWith("s")) return LyricsTrack.time(Double.parseDouble(value.substring(0, value.length() - 1)) * 1000);
            double seconds = 0;
            for (String part : value.split(":")) seconds = seconds * 60 + Double.parseDouble(part);
            return LyricsTrack.time(seconds * 1000);
        } catch (NumberFormatException malformed) {
            return -1;
        }
    }
}
