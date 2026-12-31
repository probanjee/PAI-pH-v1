package app.pai.holoos.core;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.MessageDigest;

import app.pai.holoos.actions.NetServices;

/**
 * In-app APK updater supporting:
 *   1. Direct LAN updates from Desktop PAI (/api/mobile/update/info + /apk) with SHA-256 verification.
 *   2. Fallback check against GitHub Releases (probanjee/PAI-pH-v1) when desktop is offline.
 */
public final class AppUpdater {
    public static final String GITHUB_LATEST_API =
            "https://api.github.com/repos/probanjee/PAI-pH-v1/releases/latest";

    public interface ProgressCallback {
        void onProgress(int pct, long doneBytes, long totalBytes);
    }

    public static final class UpdateInfo {
        public final String source;       // "desktop" or "github"
        public final int versionCode;
        public final String versionName;
        public final String sha256;
        public final long size;
        public final String downloadUrl;
        public final String notes;
        public final boolean isNewer;
        public final boolean hasDirectApk;

        UpdateInfo(String source, int versionCode, String versionName, String sha256,
                   long size, String downloadUrl, String notes, boolean isNewer, boolean hasDirectApk) {
            this.source = source;
            this.versionCode = versionCode;
            this.versionName = versionName;
            this.sha256 = sha256;
            this.size = size;
            this.downloadUrl = downloadUrl;
            this.notes = notes;
            this.isNewer = isNewer;
            this.hasDirectApk = hasDirectApk;
        }
    }

    private AppUpdater() {
    }

    public static int installedVersionCode(Activity act) {
        try {
            PackageInfo pi = act.getPackageManager().getPackageInfo(act.getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= 28) return (int) pi.getLongVersionCode();
            return pi.versionCode;
        } catch (PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    public static String installedVersionName(Activity act) {
        try {
            PackageInfo pi = act.getPackageManager().getPackageInfo(act.getPackageName(), 0);
            return pi.versionName == null ? "0.0.0" : pi.versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "0.0.0";
        }
    }

    public static UpdateInfo checkDesktop(LocalStore store, DesktopBridge bridge, int myCode, String myName) throws Exception {
        JSONObject res = bridge.get("/api/mobile/update/info");
        if (!res.optBoolean("ok", false)) {
            throw new RuntimeException(res.optString("error", "No APK found on Desktop PAI."));
        }
        int rCode = res.optInt("version_code", 0);
        String rName = res.optString("version_name", "0.0.0");
        String sha = res.optString("sha256", "");
        long size = res.optLong("size", 0L);
        String rel = res.optString("download_url", "/api/mobile/update/apk");
        String base = store.getDesktopUrl();
        String tok = URLEncoder.encode(store.getDesktopToken(), "UTF-8");
        String full = base + rel + (rel.contains("?") ? "&" : "?") + "token=" + tok;
        boolean newer = (rCode > myCode) || (rCode == myCode && !rName.equals(myName) && rCode > 0);
        String notes = "Built " + res.optString("built_at", "") + " (" + Math.round(size / 1024f) + " KB)";
        return new UpdateInfo("desktop", rCode, rName, sha, size, full, notes, newer, true);
    }

    public static UpdateInfo checkGitHub(String myName) throws Exception {
        String raw = NetServices.httpGet(GITHUB_LATEST_API);
        JSONObject rel = new JSONObject(raw);
        String tag = rel.optString("tag_name", "").replaceFirst("^[^0-9]*", "");
        JSONArray assets = rel.optJSONArray("assets");
        String apkUrl = "";
        long apkSize = 0L;
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.optJSONObject(i);
                if (a != null && a.optString("name", "").toLowerCase().endsWith(".apk")) {
                    apkUrl = a.optString("browser_download_url", "");
                    apkSize = a.optLong("size", 0L);
                    break;
                }
            }
        }
        boolean newer = compareVersions(tag, myName) > 0;
        String notes = rel.optString("name", tag);
        return new UpdateInfo("github", 0, tag.isEmpty() ? "unknown" : tag, "",
                apkSize, apkUrl, notes, newer, !apkUrl.isEmpty());
    }

    private static int compareVersions(String a, String b) {
        String[] pa = a.replaceAll("[^0-9.]", "").split("\\.");
        String[] pb = b.replaceAll("[^0-9.]", "").split("\\.");
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            int va = i < pa.length && !pa[i].isEmpty() ? safeInt(pa[i]) : 0;
            int vb = i < pb.length && !pb[i].isEmpty() ? safeInt(pb[i]) : 0;
            if (va != vb) return Integer.compare(va, vb);
        }
        return 0;
    }

    private static int safeInt(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public static File downloadAndVerify(Activity act, UpdateInfo info, ProgressCallback cb) throws Exception {
        if (info.downloadUrl == null || info.downloadUrl.isEmpty()) {
            throw new IllegalStateException("No direct APK download URL available.");
        }
        File dest = ApkProvider.updateFile(act);
        File tmp = new File(dest.getParentFile(), "download.tmp");
        HttpURLConnection conn = (HttpURLConnection) new URL(info.downloadUrl).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(30000);
        conn.setInstanceFollowRedirects(true);
        int code = conn.getResponseCode();
        if (code < 200 || code >= 300) {
            conn.disconnect();
            throw new RuntimeException("Download failed: HTTP " + code);
        }
        long total = conn.getContentLength();
        if (total <= 0) total = info.size;

        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        long done = 0L;
        InputStream in = conn.getInputStream();
        FileOutputStream out = new FileOutputStream(tmp);
        try {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
                sha.update(buf, 0, n);
                done += n;
                if (cb != null) {
                    int pct = total > 0 ? (int) Math.min(100L, (done * 100L) / total) : -1;
                    cb.onProgress(pct, done, total);
                }
            }
            out.flush();
        } finally {
            out.close();
            in.close();
            conn.disconnect();
        }

        if (done < 10_000L) {
            tmp.delete();
            throw new RuntimeException("Downloaded file is too small to be a valid APK.");
        }
        if (info.sha256 != null && !info.sha256.isEmpty()) {
            String got = toHex(sha.digest());
            if (!got.equalsIgnoreCase(info.sha256)) {
                tmp.delete();
                throw new SecurityException("SHA-256 checksum mismatch! Update aborted.");
            }
        }
        if (dest.exists()) dest.delete();
        if (!tmp.renameTo(dest)) {
            throw new RuntimeException("Could not finalize downloaded APK.");
        }
        return dest;
    }

    public static boolean launchInstall(Activity act) {
        if (Build.VERSION.SDK_INT >= 26 && !act.getPackageManager().canRequestPackageInstalls()) {
            Intent perm = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + act.getPackageName()));
            act.startActivity(perm);
            return false;
        }
        Intent install = new Intent(Intent.ACTION_VIEW);
        install.setDataAndType(ApkProvider.updateUri(), "application/vnd.android.package-archive");
        install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        act.startActivity(install);
        return true;
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            int v = b & 0xFF;
            if (v < 16) sb.append('0');
            sb.append(Integer.toHexString(v));
        }
        return sb.toString();
    }
}
