package dev.spotmusic.companion;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

final class Transport {
    static final class HttpFailure extends IOException {
        final int status;
        HttpFailure(int status) { super("HTTP " + status); this.status = status; }
    }

    static JSONObject request(URI url, String header, String token, JSONObject body, int timeout) throws Exception {
        if (!"https".equals(url.getScheme())) throw new IllegalArgumentException("HTTPS URL이 필요합니다.");
        var connection = (HttpURLConnection) url.toURL().openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(timeout);
            connection.setRequestProperty(header, token);
            if (body != null) {
                connection.setRequestMethod("POST");
                connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(bytes.length);
                try (var output = connection.getOutputStream()) { output.write(bytes); }
            }
            int status = connection.getResponseCode();
            if (status == 204) return new JSONObject();
            if (status < 200 || status >= 300) throw new HttpFailure(status);
            try (var input = connection.getInputStream(); var output = new ByteArrayOutputStream()) {
                int limit = timeout > 10_000 ? 1_000_000 : 128_000;
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (output.size() + count > limit) throw new IOException("응답이 너무 큽니다.");
                    output.write(buffer, 0, count);
                }
                return new JSONObject(new String(output.toByteArray(), StandardCharsets.UTF_8));
            }
        } finally { connection.disconnect(); }
    }

    static URI origin(String code) {
        URI uri = URI.create(code);
        if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null || uri.getRawQuery() != null
            || uri.getRawFragment() != null || !uri.getRawPath().matches("/?")) throw new IllegalArgumentException("HTTPS 서버 주소를 확인하세요.");
        return uri;
    }

    static URI sharedOrigin(String text) {
        URI uri = URI.create(text);
        if ("/spotmusic/v1/pair".equals(uri.getRawPath()) && "open=android".equals(uri.getRawQuery())
            && uri.getRawFragment() == null) {
            return origin(uri.resolve("/").toString());
        }
        return origin(text);
    }
}
