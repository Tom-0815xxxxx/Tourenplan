package de.tourenplan.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Live-Übertragung zum Fernseher: legt den Stand der laufenden Aufzeichnung etwa jede Minute als
 * live.json auf dem eigenen Zweig „live“ des privaten Daten-Repositorys ab. Der Zweig enthält immer nur
 * einen Stand ohne Vorgeschichte (Commit ohne Eltern, Zweig wird umgesetzt).
 */
final class Live {
    static volatile String status = "";
    private static final int EVERY = 60, MIN_M = 10;
    private static final ScheduledExecutorService EX = Executors.newSingleThreadScheduledExecutor();
    private static volatile String ended = "";   // nach dem Endstand keinen Zwischenstand mehr senden
    private static int lastCount = -1;
    private static long lastSent = 0;

    private static SharedPreferences sp(Context c) { return c.getSharedPreferences("live", Context.MODE_PRIVATE); }
    private static File pending(Context c) { return new File(c.getFilesDir(), "live_ende.json"); }

    static void set(Context c, String json) {
        sp(c).edit().putString("cfg", json).apply();
        status = "";
        ended = "";
        EX.execute(() -> { lastCount = -1; pending(c).delete(); });
    }

    private static JSONObject cfg(Context c, String rid) {
        try {
            JSONObject o = new JSONObject(sp(c).getString("cfg", "{}"));
            return rid.equals(Bridge.clean(o.optString("rid"))) ? o : null;
        } catch (Exception e) { return null; }
    }

    static void forget(Context c, String rid) { if (cfg(c, rid) != null) sp(c).edit().remove("cfg").apply(); }

    static ScheduledFuture<?> schedule(Context c, String rid) {
        ended = "";
        EX.execute(() -> { lastCount = -1; pending(c).delete(); });
        return EX.scheduleWithFixedDelay(() -> tick(c, rid), 15, EVERY, TimeUnit.SECONDS);
    }

    private static void tick(Context c, String rid) {
        try {
            JSONObject g = cfg(c, rid);
            if (g == null || rid.equals(ended)) return;
            JSONObject o = payload(c, g, rid, "laeuft");
            int n = o.optInt("n");
            // Ohne neue Punkte (Rast) nur alle 5 Minuten ein Lebenszeichen
            if (n == lastCount && System.currentTimeMillis() - lastSent < 5 * 60000) return;
            send(g, o.toString());
            lastCount = n; lastSent = System.currentTimeMillis();
        } catch (Exception e) { fail(e); }
    }

    /** Endstand sofort zusammenstellen, senden und bei Funkloch später nachholen. */
    static void finish(Context c, String rid, String state) {
        JSONObject g = cfg(c, rid);
        if (g == null) return;
        ended = rid;
        if ("aus".equals(state)) sp(c).edit().remove("cfg").apply();
        try {
            JSONObject o = "aus".equals(state) ? new JSONObject().put("v", 1).put("state", "aus") : payload(c, g, rid, state);
            JSONObject p = new JSONObject().put("cfg", g).put("body", o.toString());
            EX.execute(() -> {
                try (FileOutputStream f = new FileOutputStream(pending(c))) { f.write(p.toString().getBytes(StandardCharsets.UTF_8)); }
                catch (Exception ignored) { }
                lastCount = -1;
                flush(c, 30);
            });
        } catch (Exception e) { fail(e); }
    }

    static void resume(Context c) { EX.execute(() -> flush(c, 5)); }

    private static void flush(Context c, int tries) {
        File f = pending(c);
        if (!f.exists()) return;
        try {
            JSONObject p = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            send(p.getJSONObject("cfg"), p.getString("body"));
            f.delete();
        } catch (Exception e) {
            fail(e);
            if (tries > 1) EX.schedule(() -> flush(c, tries - 1), EVERY, TimeUnit.SECONDS);
        }
    }

    private static void fail(Exception e) {
        status = e instanceof Refused ? e.getMessage() : "Fernseher: warte auf Netz";
    }

    /** Punkte ausgedünnt (ab 10 m Abstand) und als Differenzen: d = [dLat, dLon, dHöhe, dSekunden, …], Grad × 1e5. */
    private static JSONObject payload(Context c, JSONObject g, String rid, String state) throws Exception {
        JSONArray d = new JSONArray(), first = null;
        int n = 0;
        long la = 0, lo = 0, al = 0, ts = 0;
        double plat = 0, plon = 0;
        String[] tail = null;
        File f = Bridge.file(c, rid);
        if (f.exists()) try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            String line;
            while (true) {
                line = r.readLine();
                String[] p;
                boolean force = false;
                if (line == null) { if (tail == null) break; p = tail; force = true; }
                else { p = line.split(","); if (p.length < 4) continue; n++; }
                double lat = Double.parseDouble(p[0]), lon = Double.parseDouble(p[1]);
                double dy = (lat - plat) * 110574, dx = (lon - plon) * 111320 * Math.cos(Math.toRadians(lat));
                if (first != null && !force && Math.hypot(dx, dy) < MIN_M) { tail = p; continue; }
                tail = null;
                long a = Math.round(lat * 1e5), o = Math.round(lon * 1e5), t = Long.parseLong(p[3]) / 1000;
                long h = "null".equals(p[2]) ? al : Math.round(Double.parseDouble(p[2]));
                if (first == null) first = new JSONArray().put(a).put(o).put(h).put(t);
                else d.put(a - la).put(o - lo).put(h - al).put(t - ts);
                la = a; lo = o; al = h; ts = t; plat = lat; plon = lon;
                if (line == null) break;
            }
        }
        return new JSONObject().put("v", 1).put("state", state).put("rid", rid)
                .put("tour", g.optString("tour")).put("title", g.optString("title")).put("who", g.optString("who"))
                .put("start", g.optLong("start")).put("sent", System.currentTimeMillis()).put("n", n)
                .put("o", first == null ? JSONObject.NULL : first).put("d", d);
    }

    private static final class Refused extends IOException { final int code; Refused(int c, String m) { super(m); code = c; } }

    private static void send(JSONObject g, String body) throws Exception {
        String tree = call(g, "POST", "git/trees", new JSONObject().put("tree", new JSONArray().put(new JSONObject()
                .put("path", "live.json").put("mode", "100644").put("type", "blob").put("content", body)))).getString("sha");
        String commit = call(g, "POST", "git/commits", new JSONObject().put("message", "live").put("tree", tree)
                .put("parents", new JSONArray())).getString("sha");
        try {
            call(g, "PATCH", "git/refs/heads/live", new JSONObject().put("sha", commit).put("force", true));
        } catch (Refused e) {
            if (e.code != 404 && e.code != 422) throw e;
            call(g, "POST", "git/refs", new JSONObject().put("ref", "refs/heads/live").put("sha", commit));
        }
        status = "Fernseher: gesendet " + new java.text.SimpleDateFormat("HH:mm", java.util.Locale.GERMANY).format(new java.util.Date());
    }

    private static JSONObject call(JSONObject g, String method, String path, JSONObject body) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL("https://api.github.com/repos/" + g.getString("owner") + "/" + g.getString("repo") + "/" + path).openConnection();
        try {
            con.setRequestMethod(method);
            con.setRequestProperty("Authorization", "token " + g.getString("token"));
            con.setRequestProperty("Accept", "application/vnd.github+json");
            con.setRequestProperty("Content-Type", "application/json");
            con.setRequestProperty("User-Agent", "TourenplanApp");
            con.setConnectTimeout(15000);
            con.setReadTimeout(20000);
            con.setDoOutput(true);
            con.getOutputStream().write(body.toString().getBytes(StandardCharsets.UTF_8));
            int code = con.getResponseCode();
            if (code / 100 != 2) throw new Refused(code, code == 401 || code == 403 ? "Fernseher: Schlüssel ohne Schreibrecht" : "Fernseher: GitHub-Fehler " + code);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try (InputStream in = con.getInputStream()) { byte[] b = new byte[8192]; int k; while ((k = in.read(b)) > 0) bo.write(b, 0, k); }
            return new JSONObject(bo.toString("UTF-8"));
        } finally { con.disconnect(); }
    }
}
