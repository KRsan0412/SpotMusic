package dev.spotmusic;

import java.util.concurrent.TimeUnit;

final class Playback {
    LyricsTrack track;
    private long clockEndMs;
    private long anchorMs;
    private long anchorNanos;
    private boolean playing;

    Playback(LyricsTrack track) {
        this.track = track;
        clockEndMs = track.durationMs();
    }

    long position(long now) {
        long elapsed = playing ? TimeUnit.NANOSECONDS.toMillis(Math.max(0, now - anchorNanos)) : 0;
        return Math.min(clockEndMs, anchorMs + elapsed);
    }

    boolean playing() {
        return playing;
    }

    void resume(long now) {
        if (playing) return;
        if (anchorMs == clockEndMs) anchorMs = 0;
        anchorNanos = now;
        playing = true;
    }

    void pause(long now) {
        anchorMs = position(now);
        playing = false;
    }

    void seek(long milliseconds, long now) {
        anchorMs = Math.clamp(milliseconds, 0, clockEndMs);
        anchorNanos = now;
    }

    void synchronize(PlaybackBridge.Sample sample, long now) {
        clockEndMs = sample.clockEndMs();
        seek(sample.positionAt(now), now);
        playing = sample.playing();
    }

    void replaceLyrics(LyricsTrack lyrics) {
        track = new LyricsTrack(lyrics.key(), track.artist(), track.title(), lyrics.durationMs(), lyrics.lines(),
            lyrics.provider(), lyrics.sourceUrl());
    }
}
