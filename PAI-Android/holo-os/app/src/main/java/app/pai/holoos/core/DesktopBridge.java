package app.pai.holoos.core;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Direct LAN HTTP bridge to Desktop PAI's FastAPI DashboardServer (/api/mobile/*).
 */
public final class DesktopBridge {
    private final LocalStore store;

    public DesktopBridge(LocalStore store) {
        this.store = store;
    }

    public static String normalizeBaseUrl(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) return "";
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        if (!s.startsWith("http://") && !s.startsWith("https://")) {
            s = "http://" + s;
        }
        if (!s.matches("https?://[^/]+:\\d+.*")) {
            s = s + ":8000";
        }
        return s;
    }

    public JSONObject ping(String rawUrl) throws Exception {
        String base = normalizeBaseUrl(rawUrl);
        return request("GET", base + "/api/mobile/ping", null, null, 6000);
    }

    public JSONObject login(String rawUrl, String pairingKey) throws Exception {
        String base = normalizeBaseUrl(rawUrl);
        JSONObject ping = ping(base);
        JSONObject body = new JSONObject();
        body.put("pin", pairingKey.trim().toUpperCase());
        JSONObject res = request("POST", base + "/login", body, null, 8000);
        if (res.optBoolean("ok", false)) {
            String tok = res.optString("token", "");
            String host = ping.optString("host", base);
            store.setDesktopSession(base, tok, host);
        }
        return res;
    }

    public JSONObject get(String path) throws Exception {
        String base = store.getDesktopUrl();
        if (base.isEmpty()) throw new IllegalStateException("Desktop not paired.");
        return request("GET", base + path, null, store.getDesktopToken(), 15000);
    }

    public JSONObject post(String path, JSONObject body) throws Exception {
        String base = store.getDesktopUrl();
        if (base.isEmpty()) throw new IllegalStateException("Desktop not paired.");
        return request("POST", base + path, body, store.getDesktopToken(), 25000);
    }

    public JSONObject delete(String path, JSONObject body) throws Exception {
        String base = store.getDesktopUrl();
        if (base.isEmpty()) throw new IllegalStateException("Desktop not paired.");
        return request("DELETE", base + path, body, store.getDesktopToken(), 15000);
    }

    public Bitmap fetchImage(String relativeUrl) throws Exception {
        String base = store.getDesktopUrl();
        if (base.isEmpty()) throw new IllegalStateException("Desktop not paired.");
        String sep = relativeUrl.contains("?") ? "&" : "?";
        String full = base + relativeUrl + sep + "token=" + java.net.URLEncoder.encode(store.getDesktopToken(), "UTF-8");
        HttpURLConnection conn = (HttpURLConnection) new URL(full).openConnection();
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(20000);
        conn.setRequestMethod("GET");
        int code = conn.getResponseCode();
        if (code != 200) throw new RuntimeException("HTTP " + code);
        InputStream in = conn.getInputStream();
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
            byte[] data = out.toByteArray();
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, opts);
            int sample = 1;
            while (opts.outWidth / sample > 1200 || opts.outHeight / sample > 1200) sample *= 2;
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = sample;
            return BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        } finally {
            in.close();
            conn.disconnect();
        }
    }

    private JSONObject request(String method, String urlStr, JSONObject body, String token, int timeoutMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(Math.min(8000, timeoutMs));
        conn.setReadTimeout(timeoutMs);
        conn.setRequestMethod(method);
        conn.setRequestProperty("Accept", "application/json");
        if (token != null && !token.isEmpty()) {
            conn.setRequestProperty("Authorization", "Bearer " + token);
        }
        if (body != null) {
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
            OutputStream os = conn.getOutputStream();
            os.write(bytes);
            os.flush();
            os.close();
        }
        int code = conn.getResponseCode();
        InputStream is = code >= 200 && code < 400 ? conn.getInputStream() : conn.getErrorStream();
        StringBuilder sb = new StringBuilder();
        if (is != null) {
            BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
        }
        conn.disconnect();
        String text = sb.toString().trim();
        if (code == 401) {
            store.clearDesktopToken();
            throw new RuntimeException("Session expired (401). Re-pair with desktop key.");
        }
        if (text.isEmpty()) {
            JSONObject empty = new JSONObject();
            empty.put("ok", code >= 200 && code < 300);
            return empty;
        }
        return new JSONObject(text);
    }
}
