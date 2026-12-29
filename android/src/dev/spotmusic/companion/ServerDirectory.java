package dev.spotmusic.companion;

import android.content.Context;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

final class ServerDirectory {
    private static final String SLOT = "companion:servers";
    final List<Server> servers = new ArrayList<>();
    String nickname = "";

    static final class Server {
        final URI origin;
        final String nickname;
        final String credential;

        Server(URI origin, String nickname, String credential) {
            this.origin = origin;
            this.nickname = nickname;
            this.credential = credential;
        }
    }

    static ServerDirectory load(Context context) throws Exception {
        String encoded = LocalKeys.read(context, SLOT);
        var directory = new ServerDirectory();
        if (encoded.isEmpty()) return directory;
        var data = new JSONObject(encoded);
        directory.nickname = data.getString("nickname");
        var servers = data.getJSONArray("servers");
        for (int index = 0; index < servers.length(); index++) {
            var server = servers.getJSONObject(index);
            directory.servers.add(new Server(Transport.origin(server.getString("origin")),
                server.getString("nickname"), server.getString("credential")));
        }
        return directory;
    }

    void save(Context context) throws Exception {
        var items = new JSONArray();
        for (var server : servers) {
            items.put(PersonalAiClient.object("origin", server.origin.toString(),
                "nickname", server.nickname, "credential", server.credential));
        }
        LocalKeys.write(context, SLOT, PersonalAiClient.object("nickname", nickname, "servers", items).toString());
    }
}
