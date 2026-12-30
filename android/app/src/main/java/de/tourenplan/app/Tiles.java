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
    private static final String WUA = "TourenplanApp/1.0 (https://tom-0815xxxxx.github.io/Tourenplan/; private Wander-App)";

    static WebResourceResponse intercept(Context c, WebResourceRequest req) {
        if (req == null || !"GET".equalsIgnoreCase(req.getMethod())) return null;
        Uri u = req.getUrl();
        String host = u.getHost();
        String path = u.getPath();
        if (host == null || path == null) return null;
        if (host.equals("upload.wikimedia.org")) return image(c, u);
        if ((host.equals("de.wikipedia.org") || host.equals("commons.wikimedia.org")) && path.equals("/w/api.php")) return api(u);
        if (!host.endsWith("tile.opentopomap.org") || !path.matches("/\\d+/\\d+/\\d+\\.png")) return null;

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

    /** Tourbilder von Wikimedia: mit App-Kennung laden (Wikimedia verlangt eine) und auf dem Handy speichern. */
    private static WebResourceResponse image(Context c, Uri u) {
        File dir = new File(c.getFilesDir(), "bilder");
        dir.mkdirs();
        File f = new File(dir, Integer.toHexString(u.toString().hashCode()) + "_" + String.valueOf(u.getLastPathSegment()).replaceAll("[^A-Za-z0-9._-]", "_"));
        if (f.exists() && f.length() > 0) {
            try { return resp("image/jpeg", new FileInputStream(f)); } catch (Exception ignored) { }
        }
        byte[] data = get(u.toString());
        if (data == null) return null;
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(data); } catch (Exception ignored) { }
        String p = u.getPath().toLowerCase();
        return resp(p.endsWith(".png") ? "image/png" : p.endsWith(".webp") ? "image/webp" : "image/jpeg", new ByteArrayInputStream(data));
    }

    /** Wikipedia-/Commons-Abfragen (Bildsuche) mit App-Kennung durchreichen. */
    private static WebResourceResponse api(Uri u) {
        byte[] data = get(u.toString());
        if (data == null) return null;
        Map<String, String> h = new HashMap<>();
        h.put("Access-Control-Allow-Origin", "*");
        return new WebResourceResponse("application/json", "utf-8", 200, "OK", h, new ByteArrayInputStream(data));
    }

    private static byte[] get(String url) {
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL(url).openConnection();
            con.setRequestProperty("User-Agent", WUA);
            con.setConnectTimeout(15000);
            con.setReadTimeout(25000);
            if (con.getResponseCode() != 200) return null;
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try (InputStream in = con.getInputStream()) {
                byte[] b = new byte[16384]; int n;
                while ((n = in.read(b)) > 0) bo.write(b, 0, n);
            }
            return bo.size() > 0 ? bo.toByteArray() : null;
        } catch (Exception e) {
            return null;
        } finally {
            if (con != null) con.disconnect();
        }
    }

    private static WebResourceResponse resp(String type, InputStream in) {
        Map<String, String> h = new HashMap<>();
        h.put("Access-Control-Allow-Origin", "*");
        h.put("Cache-Control", "max-age=2592000");
        return new WebResourceResponse(type, null, 200, "OK", h, in);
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
