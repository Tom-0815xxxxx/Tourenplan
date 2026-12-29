package de.tourenplan.app;

import android.content.Context;
import android.net.Uri;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;

/**
 * Lädt die Kartenkacheln (OpenTopoMap) selbst statt über den WebView:
 * mit eindeutiger App-Kennung (User-Agent, Referer) und ohne den WebView-Zusatzkopf,
 * den Kartenserver ablehnen können. Geladene Kacheln werden auf dem Handy gespeichert
 * und ohne Netz von dort geliefert.
 */
final class Tiles {
    private static final String UA = "TourenplanApp/1.0 (Android; private Wander-App)";
    private static final String REF = "https://tom-0815xxxxx.github.io/Tourenplan/";

    static WebResourceResponse intercept(Context c, WebResourceRequest req) {
        if (req == null || !"GET".equalsIgnoreCase(req.getMethod())) return null;
        Uri u = req.getUrl();
        String host = u.getHost();
        String path = u.getPath();
        if (host == null || path == null || !host.endsWith("tile.opentopomap.org") || !path.matches("/\\d+/\\d+/\\d+\\.png")) return null;

        File dir = new File(c.getFilesDir(), "kacheln");
        dir.mkdirs();
        File f = new File(dir, path.substring(1).replace('/', '_'));
        if (f.exists() && f.length() > 0) {
            try { return png(new FileInputStream(f)); } catch (Exception ignored) { }
        }
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL("https://" + host + path).openConnection();
            con.setRequestProperty("User-Agent", UA);
            con.setRequestProperty("Referer", REF);
            con.setConnectTimeout(15000);
            con.setReadTimeout(20000);
            if (con.getResponseCode() != 200) return null;
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try (InputStream in = con.getInputStream()) {
                byte[] b = new byte[16384]; int n;
                while ((n = in.read(b)) > 0) bo.write(b, 0, n);
            }
            byte[] data = bo.toByteArray();
            if (data.length > 0) {
                try (FileOutputStream o = new FileOutputStream(f)) { o.write(data); } catch (Exception ignored) { }
            }
            return png(new ByteArrayInputStream(data));
        } catch (Exception e) {
            return null;   // offline und nicht gespeichert: WebView/Service Worker versuchen es selbst
        } finally {
            if (con != null) con.disconnect();
        }
    }

    private static WebResourceResponse png(InputStream in) {
        Map<String, String> h = new HashMap<>();
        h.put("Access-Control-Allow-Origin", "*");
        h.put("Cache-Control", "max-age=2592000");
        return new WebResourceResponse("image/png", null, 200, "OK", h, in);
    }

    static long count(Context c) {
        String[] l = new File(c.getFilesDir(), "kacheln").list();
        return l == null ? 0 : l.length;
    }
}
