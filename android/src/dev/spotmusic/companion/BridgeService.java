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
        String address = intent.getStringExtra("origin");
        String credential = intent.getStringExtra("credential");
        String nickname = intent.getStringExtra("nickname");
        session = new Thread(() -> run(address, credential, nickname), "SpotMusic bridge");
        session.start();
        return START_NOT_STICKY;
    }

    private void run(String address, String credential, String nickname) {
        URI origin = null;
        String token = null;
        String outcome = "연결이 해제되었습니다.";
        var worker = Executors.newSingleThreadExecutor();
        try {
            origin = Transport.origin(address);
            long deadline = SystemClock.elapsedRealtime() + 180000;
            boolean waiting = false;
            while (!stopRequested && token == null) {
                try {
                    token = Transport.request(origin.resolve("/spotmusic/v1/pair"), "Authorization", "Bearer " + credential,
                        PersonalAiClient.object("flow", "connect", "nickname", nickname), 5000).optString("token");
                } catch (Transport.HttpFailure error) {
                    if (error.status != 409 || SystemClock.elapsedRealtime() >= deadline) throw error;
                    if (!waiting) {
                        String status = "Minecraft에서 이 서버에 접속하면 자동으로 연결합니다.";
                        snapshot = new Snapshot(true, null, "", status, new JSONObject());
                        getSystemService(NotificationManager.class).notify(NOTIFICATION, notification(status));
                        waiting = true;
                    }
                    Thread.sleep(1500);
                }
            }
            if (stopRequested) return;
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
        } catch (IllegalArgumentException error) { outcome = "등록한 HTTPS 서버 주소를 확인하세요."; }
        catch (Transport.HttpFailure error) {
            if (error.status == 401) outcome = "연결이 종료되었습니다. 다시 연결하고, 계속 실패하면 서버를 다시 등록하세요.";
            else if (error.status == 403) outcome = "저장한 닉네임과 접속한 플레이어 닉네임이 다릅니다.";
            else if (error.status == 409) outcome = "Minecraft 접속 대기 시간이 지났습니다.";
            else outcome = "서버 연결 오류 (HTTP " + error.status + ")";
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
