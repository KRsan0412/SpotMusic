package dev.spotmusic;

import java.util.List;
import java.util.Map;
import dev.spotmusic.LyricsLibrary.Query;

public final class VideoTitlesTest {
    private static void check(String input, String artist, String title, String alternate) {
        var queries = VideoTitles.candidates(new Query(input, "Channel", "", 200));
        if (!queries.getFirst().equals(new Query(title, artist, "", 200, true))
                || queries.stream().noneMatch(q -> (q.artist()+"|"+q.title()).equals(alternate)))
            throw new AssertionError(queries);
        var query = queries.getFirst();
        for (var wrong : List.of(new Query(title, "Wrong", "", 200), new Query(title, artist, "", 60))) {
            var hit = Map.of("artistName", wrong.artist(), "trackName", wrong.title(),
                "duration", wrong.duration(), "syncedLyrics", "[00:01.00]test");
            if (LyricsLibrary.rankedMatch(query, List.of(hit)) != null) throw new AssertionError(wrong);
        }
    }

    public static void main(String[] args) {
        check("확실한 건, 너는 아름다워💔: 오피셜히게단디즘(Official髭男dism) - Pretender [가사/해석/발음]", "Official髭男dism", "Pretender", "Official HIGE DANdism|Pretender");
        check("겁많은 목소리는 덮어버려👊: 오피셜히게단디즘 - 화이트 노이즈(White Noise) (도쿄리벤저스 op) [가사/발음/한글 자막/해석]", "Official髭男dism", "화이트 노이즈", "Official髭男dism|ホワイトノイズ");
        check("[MV] ABM - '좋아하는 틈새' (My Lovely Nook) feat. 오토마치 우나", "ABM", "좋아하는 틈새", "AnythingBecomeMoe|My Lovely Nook");
        check("[MV] BESTie(베스티) \\_ Love Options(연애의 조건)", "BESTie", "Love Options", "베스티|연애의 조건");
        check("エゴロック(long ver.) / すりぃ feat.鏡音レン", "すりぃ", "エゴロック(long ver.)", "Three|Ego Rock");
        check("熱異常 / いよわ feat.足立レイ（Heat abnormal / Iyowa feat.Adachi Rei）", "いよわ", "熱異常", "Iyowa|Heat abnormal");
        check("【imase】NIGHT DANCER（MV）", "imase", "NIGHT DANCER", "이마세|NIGHT DANCER");
        check("rusino - 루프 더 룸 feat. 하츠네 미쿠 / \"Looping the Rooms\" ft. Hatsune Miku", "rusino", "루프 더 룸", "ルシノ|ループザルーム");
    }
}
