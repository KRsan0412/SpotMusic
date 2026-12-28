package dev.spotmusic.companion;

import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;
import java.util.List;
import java.util.Locale;
import org.json.JSONObject;

public final class MediaAccess extends NotificationListenerService {
    static JSONObject sample(Context context, String filter) throws Exception {
        var manager = context.getSystemService(MediaSessionManager.class);
        List<MediaController> sessions = manager.getActiveSessions(new ComponentName(context, MediaAccess.class));
        MediaController selected = null;
        for (var controller : sessions) {
            if (!filter.isEmpty() && !controller.getPackageName().toLowerCase(Locale.ROOT).contains(filter.toLowerCase(Locale.ROOT))) continue;
            if (controller.getMetadata() == null) continue;
            if (selected == null) selected = controller;
            var state = controller.getPlaybackState();
            if (state != null && state.getState() == PlaybackState.STATE_PLAYING) { selected = controller; break; }
        }
        var json = new JSONObject();
        if (selected == null) return json;
        var metadata = selected.getMetadata();
        if (metadata == null) return json;
        var state = selected.getPlaybackState();
        boolean playing = state != null && state.getState() == PlaybackState.STATE_PLAYING;
        long position = state == null ? -1 : state.getPosition();
        long duration = Math.max(0, metadata.getLong(MediaMetadata.METADATA_KEY_DURATION));
        if (position >= 0 && playing && state.getLastPositionUpdateTime() > 0) {
            long elapsed = Math.max(0, SystemClock.elapsedRealtime() - state.getLastPositionUpdateTime());
            position += Math.round(elapsed * (double) state.getPlaybackSpeed());
        }
        if (duration > 0 && position >= 0) position = Math.min(duration, position);
        String title = clip(metadata.getString(MediaMetadata.METADATA_KEY_TITLE), 140);
        if (title.isEmpty()) title = clip(metadata.getDescription().getTitle(), 140);
        String artist = clip(metadata.getString(MediaMetadata.METADATA_KEY_ARTIST), 90);
        if (artist.isEmpty()) artist = clip(metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST), 90);
        return json.put("title", title).put("artist", artist).put("album", clip(metadata.getString(MediaMetadata.METADATA_KEY_ALBUM), 140))
            .put("playing", playing).put("timed", position >= 0).put("positionMs", Math.max(0, position)).put("durationMs", duration);
    }

    private static String clip(CharSequence value, int length) {
        return value == null ? "" : value.subSequence(0, Math.min(value.length(), length)).toString();
    }
}
