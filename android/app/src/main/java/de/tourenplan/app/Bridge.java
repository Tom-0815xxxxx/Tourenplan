package de.tourenplan.app;

import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Base64;
import android.webkit.JavascriptInterface;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.OutputStream;

/** Schnittstelle für die Web-App: window.TPNative */
public class Bridge {
    private final MainActivity a;
    Bridge(MainActivity a) { this.a = a; }

    static String clean(String rid) { return rid == null ? "x" : rid.replaceAll("[^a-zA-Z0-9]", ""); }
    static File file(android.content.Context c, String rid) { return new File(c.getFilesDir(), "rec_" + clean(rid) + ".txt"); }

    @JavascriptInterface public boolean available() { return true; }

    /** Startet (oder setzt fort) die Aufzeichnung. Antwort: "ok" oder "noperm". */
    @JavascriptInterface public String start(String rid) {
        if (!a.hasLoc()) { a.runOnUiThread(a::askPerms); return "noperm"; }
        Intent i = new Intent(a, TrackService.class);
        i.putExtra("rid", clean(rid));
        a.startForegroundService(i);
        return "ok";
    }

    @JavascriptInterface public long tiles() { return Tiles.count(a); }

    /** Live-Übertragung für den Fernseher: Einstellungen (JSON mit rid, tour, title, who, start, owner, repo, token). */
    @JavascriptInterface public void liveSet(String json) { Live.set(a.getApplicationContext(), json); }
    /** Letzten Stand senden: "pause", "ende" oder "aus" (löscht die Position). */
    @JavascriptInterface public void liveState(String rid, String state) { Live.finish(a.getApplicationContext(), clean(rid), state); }
    @JavascriptInterface public String liveStatus() { return Live.status; }

    @JavascriptInterface public void stop() { a.stopService(new Intent(a, TrackService.class)); }
    @JavascriptInterface public boolean running() { return TrackService.running; }
    @JavascriptInterface public String status() { return TrackService.status; }

    /** Punkte ab Index from als JSON: [[lat,lon,alt|null,zeit_ms,genauigkeit],…] */
    @JavascriptInterface public String points(String rid, int from) {
        File f = file(a, rid);
        if (!f.exists()) return "[]";
        StringBuilder sb = new StringBuilder("[");
        int i = 0; boolean first = true;
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isEmpty()) continue;
                if (i++ < from) continue;
                if (!first) sb.append(',');
                sb.append('[').append(line).append(']');
                first = false;
            }
        } catch (Exception e) { return "[]"; }
        return sb.append(']').toString();
    }

    @JavascriptInterface public void clear(String rid) { Live.forget(a.getApplicationContext(), clean(rid)); file(a, rid).delete(); }

    /** Bildschirm während der Navigation anlassen. */
    @JavascriptInterface public void keepScreenOn(boolean on) {
        a.runOnUiThread(() -> {
            if (on) a.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else a.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        });
    }

    /** Route und Zeitwarnungen für den Hintergrunddienst: {"route":[[lat,lon],…],"alerts":[{"t":ms,"title":"…","text":"…"}]} */
    @JavascriptInterface public void navSet(String json) { TrackService.setNav(json); }
    @JavascriptInterface public void navClear() { TrackService.clearNav(); }

    @JavascriptInterface public boolean batteryOk() {
        PowerManager pm = (PowerManager) a.getSystemService(android.content.Context.POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(a.getPackageName());
    }

    @JavascriptInterface public void battery() {
        a.runOnUiThread(() -> {
            try {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + a.getPackageName()));
                a.startActivity(i);
            } catch (Exception e) {
                try { a.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); } catch (Exception ignored) { }
            }
        });
    }

    /** Speichert eine Datei (Base64) im Ordner „Download“. */
    @JavascriptInterface public boolean saveFile(String name, String mime, String b64) {
        try {
            byte[] data = Base64.decode(b64, Base64.DEFAULT);
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, name);
                v.put(MediaStore.Downloads.MIME_TYPE, mime);
                v.put(MediaStore.Downloads.RELATIVE_PATH, "Download");
                Uri u = a.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (u == null) return false;
                try (OutputStream o = a.getContentResolver().openOutputStream(u)) { o.write(data); }
                return true;
            }
            File dir = a.getExternalFilesDir(null);
            try (OutputStream o = new java.io.FileOutputStream(new File(dir, name))) { o.write(data); }
            return true;
        } catch (Exception e) { return false; }
    }
}
