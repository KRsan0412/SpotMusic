package dev.spotmusic.companion;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.os.SystemClock;
import java.net.URI;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.Executors;
import org.json.JSONObject;

public final class BridgeService extends Service {
    private static final String CHANNEL = "spotmusic_sync";
    private static final int NOTIFICATION = 190;
    private static final ArrayBlockingQueue<JSONObject> CONTROLS = new ArrayBlockingQueue<>(6);
    static volatile Snapshot snapshot = new Snapshot(false, null, "", "연결 대기 중", new JSONObject());
    private volatile boolean stopRequested;
    private Thread session;

    static final class Snapshot {
        final boolean running;
        final URI origin;
        final String song;
        final String status;
        final JSONObject settings;
        Snapshot(boolean running, URI origin, String song, String status, JSONObject settings) {
            this.running = running;
            this.origin = origin;
            this.song = song;
            this.status = status;
            this.settings = settings;
        }
    }

    static void enqueue(JSONObject control) { if (snapshot.origin != null) CONTROLS.offer(control); }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) { stopSelf(startId); return START_NOT_STICKY; }
        if ("disconnect".equals(intent.getAction())) {
            stopRequested = true;
            if (session == null) stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (session != null) return START_NOT_STICKY;
        var manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "SpotMusic 연결", NotificationManager.IMPORTANCE_LOW));
        startForeground(NOTIFICATION, notification("서버에 연결하는 중"));
        stopRequested = false;
        CONTROLS.clear();
        snapshot = new Snapshot(true, null, "", "서버에 연결하는 중입니다.", new JSONObject());
        String invitation = intent.getStringExtra("invitation");
        boolean shortPair = "short-pair".equals(intent.getAction());
        session = new Thread(() -> run(invitation, shortPair), "SpotMusic bridge");
        session.start();
        return START_NOT_STICKY;
    }

    private void run(String invitation, boolean shortPair) {
        URI origin = null;
        String token = null;
        String mobileRequest = null;
        String outcome = "연결이 해제되었습니다.";
        var worker = Executors.newSingleThreadExecutor();
        try {
            if (shortPair) {
                origin = Transport.origin(invitation == null ? "" : invitation.trim());
                URI endpoint = origin.resolve("/spotmusic/v1/pair");
                var issue = Transport.request(endpoint, "Accept", "application/json",
                    PersonalAiClient.object("flow", "mobile-start", "origin", origin.toString()), 5000);
                String pin = issue.optString("pin");
                mobileRequest = issue.optString("requestToken");
                if (!pin.matches("[0-9]{8}") || !mobileRequest.matches("[A-Za-z0-9_-]{43}"))
                    throw new IllegalStateException("짧은 연결 코드 형식");
                String instructions = "Minecraft에서 /lyrics pair " + pin + " 입력";
                snapshot = new Snapshot(true, null, "", instructions, new JSONObject());
                getSystemService(NotificationManager.class).notify(NOTIFICATION, notification(instructions));
                long deadline = SystemClock.elapsedRealtime() + 180000;
                long offlineSince = 0;
                while (!stopRequested && SystemClock.elapsedRealtime() < deadline) {
                    try {
                        var response = Transport.request(endpoint, "Authorization", "Bearer " + mobileRequest,
                            PersonalAiClient.object("flow", "mobile-poll"), 5000);
                        if (response.has("token")) { token = response.optString("token"); break; }
                        offlineSince = 0;
                    } catch (Transport.HttpFailure error) {
                        if (error.status == 410 || error.status == 401 || error.status < 500) throw error;
                        if (offlineSince == 0) offlineSince = SystemClock.elapsedRealtime();
                        if (SystemClock.elapsedRealtime() - offlineSince > 25000) throw error;
                    } catch (java.io.IOException error) {
                        if (offlineSince == 0) offlineSince = SystemClock.elapsedRealtime();
                        if (SystemClock.elapsedRealtime() - offlineSince > 25000) throw error;
                    }
                    Thread.sleep(1000);
                }
                if (token == null) {
                    if (!stopRequested) outcome = "짧은 코드가 만료되었습니다. 다시 코드를 받으세요.";
                    return;
                }
            } else {
                String[] fields = (invitation == null ? "" : invitation.trim()).split("\\|", -1);
                if (fields.length != 2 || !fields[1].matches("[A-Za-z0-9_-]{32}")) throw new IllegalArgumentException();
                origin = Transport.origin(fields[0]);
                if (stopRequested) return;
                token = Transport.request(origin.resolve("/spotmusic/v1/pair"), "Authorization", "Bearer " + fields[1], new JSONObject(), 5000)
                    .optString("token");
            }
            if (!token.matches("[A-Za-z0-9_-]{43}")) throw new IllegalStateException("연결 응답 형식");
            getSystemService(NotificationManager.class).notify(NOTIFICATION, notification(origin.getAuthority() + " · 연결됨"));
            var ai = new PersonalAiClient(this, origin);
            Future<JSONObject> pending = null;
            JSONObject settings = new JSONObject();
            long lastContact = SystemClock.elapsedRealtime();
            while (!stopRequested) {
                JSONObject payload;
                boolean mediaPermission = true;
                var preferences = getSharedPreferences("settings", 0);
                try {
                    mediaPermission = preferences.getBoolean("media-disclosure", false);
                    payload = mediaPermission ? MediaAccess.sample(this, preferences.getString("source", "")) : new JSONObject();
                }
                catch (SecurityException denied) { payload = new JSONObject(); mediaPermission = false; }
                catch (Exception interrupted) { payload = new JSONObject(); }
                String title = payload.optString("title");
                String artist = payload.optString("artist");
                String song = title.isEmpty() ? "" : (artist.isEmpty() ? "" : artist + " - ") + title;
                String status = mediaPermission ? origin.getAuthority() + " · 연결됨" : "연결됨 · 음악 감지에 알림 접근이 필요합니다.";
                payload.put("companion", true).put("localAi", ai.capabilities());
                JSONObject control = CONTROLS.peek();
                if (control != null) payload.put("control", control);
                if (pending != null && pending.isDone()) payload.put("aiReply", pending.get());
                try {
                    JSONObject reply = Transport.request(origin.resolve("/spotmusic/v1/playback"), "Authorization", "Bearer " + token, payload, 5000);
                    if (control != null) CONTROLS.poll();
                    if (payload.has("aiReply")) pending = null;
                    JSONObject job = reply.optJSONObject("aiJob");
                    if (pending == null && job != null && job.optString("id").matches("[A-Za-z0-9_-]{32}"))
                        pending = worker.submit(() -> ai.process(job));
                    JSONObject received = reply.optJSONObject("settings");
                    if (received != null && received.has("engine")) settings = received;
                    lastContact = SystemClock.elapsedRealtime();
                } catch (Transport.HttpFailure error) {
                    if (error.status == 401 || SystemClock.elapsedRealtime() - lastContact >= 25000) throw error;
                    status = "서버에 다시 연결하는 중입니다.";
                } catch (java.io.IOException error) {
                    if (SystemClock.elapsedRealtime() - lastContact >= 25000) throw error;
                    status = "네트워크 연결을 다시 확인하고 있습니다.";
                }
                snapshot = new Snapshot(true, origin, song, status, settings);
                Thread.sleep(900);
            }
        } catch (IllegalArgumentException error) { outcome = "HTTPS 연결 코드를 확인하세요."; }
        catch (Transport.HttpFailure error) {
            outcome = error.status == 401 || error.status == 410
                ? "코드가 만료되었거나 연결이 해제되었습니다. 새 코드를 발급하세요." : "서버 연결 오류 (HTTP " + error.status + ")";
        }
        catch (InterruptedException error) { Thread.currentThread().interrupt(); }
        catch (Exception error) { outcome = "서버에 연결하지 못했습니다. (" + error.getClass().getSimpleName() + ")"; }
        finally {
            worker.shutdownNow();
            if (token != null && !token.isEmpty()) {
                try {
                    Transport.request(origin.resolve("/spotmusic/v1/playback"), "Authorization", "Bearer " + token,
                        PersonalAiClient.object("disconnect", true), 4000);
                } catch (Exception ignored) {}
            } else if (mobileRequest != null && origin != null) {
                try {
                    Transport.request(origin.resolve("/spotmusic/v1/pair"), "Authorization", "Bearer " + mobileRequest,
                        PersonalAiClient.object("flow", "mobile-cancel"), 4000);
                } catch (Exception ignored) {}
            }
            snapshot = new Snapshot(false, null, "", outcome, new JSONObject());
            stopSelf();
        }
    }

    @Override public void onTimeout(int startId, int serviceType) {
        stopRequested = true;
        stopSelf(startId);
    }

    @Override public void onDestroy() {
        stopRequested = true;
        if (session != null) session.interrupt();
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    private Notification notification(String text) {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        var open = PendingIntent.getActivity(this, 1, new Intent(this, MainActivity.class), flags);
        var stop = PendingIntent.getService(this, 2, new Intent(this, BridgeService.class).setAction("disconnect"), flags);
        return new Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_media_play).setContentTitle("SpotMusic")
            .setContentText(text).setContentIntent(open).addAction(new Notification.Action.Builder(null, "연결 끊기", stop).build())
            .setVisibility(Notification.VISIBILITY_PRIVATE).setOngoing(true).build();
    }
}
