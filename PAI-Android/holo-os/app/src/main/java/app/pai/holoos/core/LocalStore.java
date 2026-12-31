package app.pai.holoos.core;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Compact persistent storage mirroring PAI desktop memory/config on Android.
 */
public final class LocalStore {
    private static final String PREFS = "pai_compact_os";
    private final SharedPreferences prefs;

    public LocalStore(Context ctx) {
        this.prefs = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public String getDesktopUrl() {
        return prefs.getString("desktop_url", "").trim();
    }

    public String getDesktopToken() {
        return prefs.getString("desktop_token", "").trim();
    }

    public String getDesktopHost() {
        return prefs.getString("desktop_host", "").trim();
    }

    public void setDesktopSession(String url, String token, String host) {
        prefs.edit()
                .putString("desktop_url", url == null ? "" : url.trim())
                .putString("desktop_token", token == null ? "" : token.trim())
                .putString("desktop_host", host == null ? "" : host.trim())
                .apply();
    }

    public void clearDesktopToken() {
        prefs.edit().remove("desktop_token").apply();
    }

    public boolean isDesktopLinked() {
        return !getDesktopUrl().isEmpty() && !getDesktopToken().isEmpty();
    }

    public int getThemeIdx() {
        return prefs.getInt("theme_idx", 0);
    }

    public void setThemeIdx(int idx) {
        prefs.edit().putInt("theme_idx", idx).apply();
    }

    public boolean getAutoOrbit() {
        return prefs.getBoolean("auto_orbit", true);
    }

    public void setAutoOrbit(boolean on) {
        prefs.edit().putBoolean("auto_orbit", on).apply();
    }

    public float getGlowLevel() {
        return prefs.getFloat("glow_level", 1.0f);
    }

    public void setGlowLevel(float g) {
        prefs.edit().putFloat("glow_level", g).apply();
    }

    public JSONArray getArray(String key) {
        String raw = prefs.getString(key, "[]");
        try {
            return new JSONArray(raw);
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    public void putArray(String key, JSONArray arr) {
        prefs.edit().putString(key, arr.toString()).apply();
    }

    public JSONObject getObject(String key) {
        String raw = prefs.getString(key, "{}");
        try {
            return new JSONObject(raw);
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    public void putObject(String key, JSONObject obj) {
        prefs.edit().putString(key, obj.toString()).apply();
    }

    public String getString(String key, String def) {
        return prefs.getString(key, def);
    }

    public void putString(String key, String val) {
        prefs.edit().putString(key, val).apply();
    }
}
