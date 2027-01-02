package dev.spotmusic;

import dev.spotmusic.LyricsLibrary.Query;
import java.util.List;
import java.util.Map;

public final class VideoPerformanceTest {
    private static void check(String input, String channel, String artist, String title) {
        var raw = new Query(input, channel, "", 275);
        var queries = VideoTitles.candidates(raw);
        if (!queries.getFirst().equals(new Query(title, artist, "", 275, true))
                || queries.size() > 7 || !queries.getLast().equals(raw))
            throw new AssertionError(input + " -> " + queries);
    }

    public static void main(String[] args) {
        String video = "💫 우리들을 감동시킨 그 노래 | RADWIMPS - 前前前世 ( 전전전세 )【가사 해석 | Lyrics】";
        check(video, "Channel", "RADWIMPS", "前前前世");
        var names = VideoTitles.candidates(new Query(video, "Channel", "", 284));
        if (!names.contains(new Query("전전전세", "RADWIMPS", "", 284, true))) throw new AssertionError(names);
        for (String badge : List.of("【가사 해석 | Lyrics】", "[가사/번역/발음]", "（歌詞｜和訳）", "【Lyrics • KOR SUB】")) {
            check("소개 | Artist - Song (곡명)" + badge, "Channel", "Artist", "Song");
            check(badge + " Artist - Song (Remix)", "Channel", "Artist", "Song (Remix)");
        }
        check("【歌手】曲名【歌詞 | Lyrics】", "Channel", "歌手", "曲名");
        var channel = "이지금 [IU Official]";
        String clip = " Live Clip (2024 IU HEREH WORLD TOUR CONCERT ENCORE : THE WINNING)";
        for (String prefix : List.of("IU 'Love wins all'", "IU Love wins all", "IU ‘Love wins all’",
                "IU - Love wins all", "IU「Love wins all」", "Love wins all"))
            check(prefix + clip, channel, "IU", "Love wins all");
        for (String input : List.of("Love wins all | IU Official", "IU | Love wins all", "IU: Love wins all",
                "Love wins all by IU", "[IU] Love wins all", "Love wins all/IU", "IU/Love wins all",
                "IU_Love wins all", "IU-Love wins all", "Love wins all — IU", "IU – Love wins all",
                "[Live Clip] IU - Love wins all", "IU - Love wins all (Live at Seoul)",
                "IU - Love wins all (Official Live Clip)", "IU - Love wins all [4K] [MV]",
                "IU - Love wins all | 2024 Concert", "IU Love wins all 라이브 클립", "‘Love wins all’ IU",
                "IU : Love wins all", "Love wins all IU", "IU - Love wins all (Official Music Video)"))
            check(input, channel, "IU", "Love wins all");
        check("Song name (Official Audio)", "Some Artist - Topic", "Some Artist", "Song name");
        check("First Light Live Session", "ArtistVEVO", "Artist", "First Light");
        check("【歌手】新曲（MV）", "Other", "歌手", "新曲");
        check("Artist 'Title' Live Clip (2025 Tour)", "unrelated", "Artist", "Title");
        check("Artist - Don't Stop (Remix)", "Artist", "Artist", "Don't Stop (Remix)");
        Query album = new Query("Love - Part 2", "Artist", "Album", 220);
        if (!VideoTitles.candidates(album).equals(List.of(album))) throw new AssertionError(album);
        Query q = VideoTitles.candidates(new Query("IU 'Love wins all'" + clip, channel, "", 275)).getFirst();
        if (!VideoTitles.matchesArtist("iu", "아이유 (IU)") || !VideoTitles.matchesArtist("iu", "IU（아이유）"))
            throw new AssertionError("bilingual metadata");
        check("IU - Love wins all | IU Official", channel, "IU", "Love wins all");
        check("IU | A-B", channel, "IU", "A-B");
        for (String name : List.of("Love wins all (Cover)", "Love wins all (Remix)")) {
            var wrong = Map.of("artistName", "IU", "trackName", name, "duration", 275, "syncedLyrics", "[00:01.00]test");
            if (LyricsLibrary.rankedMatch(q, List.of(wrong)) != null) throw new AssertionError(name);
        }
    }
}
