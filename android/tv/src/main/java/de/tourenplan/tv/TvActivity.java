package de.tourenplan.tv;

import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.view.WindowManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Fernseher-App: zeigt die mitgelieferte Seite tv.html und lädt Kartenkacheln mit App-Kennung. */
public class TvActivity extends Activity {
    // Für App-Inhalte reservierte Adresse (Google); sie wird nie aus dem Netz geladen
    private static final String HOST = "appassets.androidplatform.net";
    private WebView web;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        web = new WebView(this);
        web.setBackgroundColor(0xFF10161A);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req) {
                Uri u = req.getUrl();
                String host = u.getHost(), path = u.getPath();
                if (host == null || path == null) return null;
                if (host.equals(HOST)) return asset(path.substring(1));
                if (host.endsWith("tile.opentopomap.org") && path.matches("/\\d+/\\d+/\\d+\\.png")) return tile(host, path);
                return null;
            }
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) { return !HOST.equals(req.getUrl().getHost()); }
        });
        web.loadUrl("https://" + HOST + "/tv.html");
        web.requestFocus();
    }

    private WebResourceResponse asset(String name) {
        String type = name.endsWith(".html") ? "text/html" : name.endsWith(".js") ? "text/javascript" : name.endsWith(".css") ? "text/css" : "application/octet-stream";
        try { return new WebResourceResponse(type, "utf-8", getAssets().open(name)); }
        catch (Exception e) { return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null, new ByteArrayInputStream(new byte[0])); }
    }

    private WebResourceResponse tile(String host, String path) {
        File dir = new File(getCacheDir(), "kacheln");
        dir.mkdirs();
        File f = new File(dir, path.substring(1).replace('/', '_'));
        HttpURLConnection con = null;
        try {
            if (f.length() > 0) return new WebResourceResponse("image/png", null, new FileInputStream(f));
            con = (HttpURLConnection) new URL("https://" + host + path).openConnection();
            con.setRequestProperty("User-Agent", "TourenplanApp/1.0 (Android TV; private Wander-App)");
            con.setRequestProperty("Referer", "https://tom-0815xxxxx.github.io/Tourenplan/");
            con.setConnectTimeout(15000);
            con.setReadTimeout(20000);
            if (con.getResponseCode() != 200) return null;
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try (InputStream in = con.getInputStream()) { byte[] b = new byte[16384]; int n; while ((n = in.read(b)) > 0) bo.write(b, 0, n); }
            byte[] data = bo.toByteArray();
            // Erst vollständig schreiben, dann umbenennen: nie halbe Kacheln im Speicher
            File tmp = File.createTempFile("k", null, dir);
            try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(data); }
            if (!tmp.renameTo(f)) tmp.delete();
            return new WebResourceResponse("image/png", null, new ByteArrayInputStream(data));
        } catch (Exception e) {
            return null;
        } finally { if (con != null) con.disconnect(); }
    }

    @Override protected void onPause() { super.onPause(); web.onPause(); web.pauseTimers(); }
    @Override protected void onResume() { super.onResume(); web.resumeTimers(); web.onResume(); }

    @Override
    public void onBackPressed() {
        // Seite entscheidet zuerst (Menü schließen), sonst App verlassen
        web.evaluateJavascript("window.tvBack?tvBack():false", r -> { if (!"true".equals(r)) finish(); });
    }
}
