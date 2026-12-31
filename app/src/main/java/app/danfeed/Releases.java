package app.danfeed;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Reads new versions from Danfeed's own web address: latest.json says what the newest one is, and app-<code>.apk lies next to it.
 * No Android classes, so it can be tested on a PC.
 */
public final class Releases {
    private static final long MAX_BYTES = 100_000_000;

    interface Progress { void at(int percent); }

    /** A failure worth explaining to the reader. */
    public static final class Problem extends IOException { Problem(String message) { super(message); } }

    public static final class Release {
        public int code;
        long size;
        public String version, notes, url, sha256;
    }

    static Release latest(String site) throws IOException {
        HttpURLConnection c = open(site + "latest.json", "application/json");
        try {
            int status = c.getResponseCode();
            if (status != 200) throw new Problem("Couldn’t check for updates (error " + status + "). Try again later.");
            StringBuilder text = new StringBuilder();
            try (java.io.Reader in = new java.io.InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8)) {
                char[] buffer = new char[8192];
                for (int n; (n = in.read(buffer)) > 0 && text.length() < 200_000; ) text.append(buffer, 0, n);
            }
            return parse(text.toString(), site);
        } finally { c.disconnect(); }
    }

    static Release parse(String json, String site) throws IOException {
        try {
            JSONObject o = new JSONObject(json);
            Release r = new Release();
            r.code = o.getInt("code");
            r.size = o.getLong("size");
            r.version = o.getString("version");
            r.notes = o.optString("notes").trim();
            r.sha256 = o.getString("sha256");
            r.url = site + "app-" + r.code + ".apk"; // always from the same place
            if (r.code > 0 && r.sha256.matches("[0-9a-f]{64}")) return r;
        } catch (JSONException e) { /* explained below */ }
        throw new Problem("The update information couldn’t be read. Try again later.");
    }

    /** Downloads the app and checks it arrived exactly as uploaded. */
    static void download(Release r, File to, Progress progress) throws IOException {
        if (r.size <= 0 || r.size > MAX_BYTES) throw new Problem("The update has an unexpected size.");
        HttpURLConnection c = open(r.url, "application/octet-stream");
        try {
            if (c.getResponseCode() != 200) throw new Problem("The download failed (error " + c.getResponseCode() + ").");
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            long done = 0;
            try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(to)) {
                byte[] buffer = new byte[65536];
                for (int n; (n = in.read(buffer)) > 0; ) {
                    done += n;
                    if (done > r.size) break;
                    out.write(buffer, 0, n);
                    hash.update(buffer, 0, n);
                    progress.at((int) (done * 100 / r.size));
                }
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : hash.digest()) hex.append(String.format("%02x", b));
            if (done != r.size || !hex.toString().equals(r.sha256)) throw new Problem("The download was damaged. Try again.");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        } finally { c.disconnect(); }
    }

    private static HttpURLConnection open(String url, String accept) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setRequestProperty("User-Agent", "Danfeed");
        c.setRequestProperty("Accept", accept);
        return c;
    }

    private Releases() {}
}
