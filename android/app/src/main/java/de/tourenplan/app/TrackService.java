package de.tourenplan.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Handler;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

import java.io.FileWriter;
import java.util.Locale;

/** Vordergrunddienst: zeichnet GPS-Punkte auch bei gesperrtem Bildschirm in eine Datei auf. */
public class TrackService extends Service implements LocationListener {
    static volatile boolean running = false;
    static volatile String status = "";
    private static final String CH = "aufzeichnung", CH_W = "warnungen";

    /* Navigation: Route (lat/lon) und Zeitwarnungen, gesetzt von der Web-App */
    private static volatile double[][] route = null;
    private static final List<long[]> alertTimes = new ArrayList<>();
    private static final List<String[]> alertTexts = new ArrayList<>();
    private int offCount = 0;
    private boolean offWarned = false;
    private Handler handler;
    private final Runnable checker = new Runnable() {
        @Override public void run() { checkAlerts(); if (handler != null) handler.postDelayed(this, 30000); }
    };

    static void setNav(String json) {
        try {
            JSONObject o = new JSONObject(json);
            if (o.has("route")) {
                JSONArray r = o.getJSONArray("route");
                double[][] pts = new double[r.length()][2];
                for (int i = 0; i < r.length(); i++) { JSONArray p = r.getJSONArray(i); pts[i][0] = p.getDouble(0); pts[i][1] = p.getDouble(1); }
                route = pts;
            }
            if (o.has("alerts")) {
                JSONArray al = o.getJSONArray("alerts");
                synchronized (alertTimes) {
                    alertTimes.clear(); alertTexts.clear();
                    for (int i = 0; i < al.length(); i++) {
                        JSONObject x = al.getJSONObject(i);
                        alertTimes.add(new long[]{x.getLong("t"), 0});
                        alertTexts.add(new String[]{x.optString("title"), x.optString("text")});
                    }
                }
            }
        } catch (Exception ignored) { }
    }
    static void clearNav() { route = null; synchronized (alertTimes) { alertTimes.clear(); alertTexts.clear(); } }

    private void warn(int id, String title, String text) {
        Intent open = new Intent(this, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 1, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(this, CH_W).setContentTitle(title).setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setSmallIcon(android.R.drawable.ic_dialog_alert).setAutoCancel(true).setContentIntent(pi).build();
        ((NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE)).notify(id, n);
    }

    private void checkAlerts() {
        long now = System.currentTimeMillis();
        synchronized (alertTimes) {
            for (int i = 0; i < alertTimes.size(); i++) {
                long[] a = alertTimes.get(i);
                if (a[1] == 0 && a[0] <= now && now - a[0] < 15 * 60000) { a[1] = 1; String[] t = alertTexts.get(i); warn(100 + i, t[0], t[1]); }
            }
        }
    }

    /** Abstand in Metern zur Route (lokal eben gerechnet). */
    private static double distToRoute(double lat, double lon) {
        double[][] r = route;
        if (r == null || r.length < 2) return -1;
        double kx = 111320 * Math.cos(Math.toRadians(lat)), ky = 110574, best = Double.MAX_VALUE;
        for (int i = 1; i < r.length; i++) {
            double ax = (r[i-1][1] - lon) * kx, ay = (r[i-1][0] - lat) * ky, bx = (r[i][1] - lon) * kx, by = (r[i][0] - lat) * ky;
            double dx = bx - ax, dy = by - ay, l2 = dx * dx + dy * dy;
            double u = l2 > 0 ? Math.max(0, Math.min(1, -(ax * dx + ay * dy) / l2)) : 0;
            double px = ax + u * dx, py = ay + u * dy, d = Math.sqrt(px * px + py * py);
            if (d < best) best = d;
        }
        return best;
    }

    private String rid;
    private LocationManager lm;
    private PowerManager.WakeLock wl;
    private Location last;
    private int count = 0;
    private long started;
    private java.util.concurrent.ScheduledFuture<?> live;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        SharedPreferences sp = getSharedPreferences("rec", MODE_PRIVATE);
        String r = intent != null ? intent.getStringExtra("rid") : null;
        if (r == null) r = sp.getString("rid", null);
        if (r == null) { stopSelf(); return START_NOT_STICKY; }
        if (running && r.equals(rid)) return START_STICKY;
        rid = r;
        sp.edit().putString("rid", rid).apply();
        started = System.currentTimeMillis();

        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CH, "Aufzeichnung", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel(CH_W, "Warnungen (Zeit, abseits der Route)", NotificationManager.IMPORTANCE_HIGH));
        handler = new Handler(Looper.getMainLooper());
        handler.postDelayed(checker, 30000);
        Notification n = note("GPS wird gesucht …");
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
        else startForeground(1, n);

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tourenplan:aufzeichnung");
        wl.acquire(16L * 60 * 60 * 1000);

        lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000, 0, this, Looper.getMainLooper());
            running = true;
            if (live != null) live.cancel(false);
            live = Live.schedule(getApplicationContext(), rid);
            status = "GPS wird gesucht …";
        } catch (SecurityException e) {
            status = "Standortfreigabe fehlt";
            stopSelf();
        }
        return START_STICKY;
    }

    private Notification note(String text) {
        Intent open = new Intent(this, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CH)
                .setContentTitle("Tourenplan: Aufzeichnung läuft")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setOngoing(true)
                .setContentIntent(pi)
                .build();
    }

    @Override
    public void onLocationChanged(Location l) {
        float acc = l.hasAccuracy() ? l.getAccuracy() : 999;
        status = String.format(Locale.US, "GPS ±%d m", Math.round(acc));
        if (acc <= 40) {
            double d = distToRoute(l.getLatitude(), l.getLongitude());
            if (d >= 0) {
                if (d > Math.max(60, acc * 1.5)) { offCount++; if (offCount >= 3 && !offWarned) { offWarned = true; warn(99, "Abseits der Route", Math.round(d) + " m vom geplanten Weg entfernt."); } }
                else if (d < 35) { offCount = 0; offWarned = false; }
            }
        }
        if (acc > 40 && !(count == 0 && acc <= 80)) return;
        if (last != null && l.distanceTo(last) < 4 && l.getTime() - last.getTime() < 20000) return;
        last = l;
        count++;
        String alt = l.hasAltitude() ? String.format(Locale.US, "%.1f", l.getAltitude()) : "null";
        String line = String.format(Locale.US, "%.6f,%.6f,%s,%d,%d\n", l.getLatitude(), l.getLongitude(), alt, l.getTime(), Math.round(acc));
        try (FileWriter w = new FileWriter(Bridge.file(this, rid), true)) { w.write(line); } catch (Exception ignored) { }
        if (count == 1 || count % 20 == 0) {
            long min = (System.currentTimeMillis() - started) / 60000;
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            nm.notify(1, note(count + " Punkte · seit " + min + " min"));
        }
    }

    // Für ältere Android-Versionen nötig
    @Override public void onStatusChanged(String p, int s, Bundle b) { }
    @Override public void onProviderEnabled(String p) { }
    @Override public void onProviderDisabled(String p) { status = "GPS ist ausgeschaltet"; }

    @Override
    public void onDestroy() {
        running = false;
        if (live != null) { live.cancel(false); live = null; }
        if (handler != null) { handler.removeCallbacks(checker); handler = null; }
        try { if (lm != null) lm.removeUpdates(this); } catch (Exception ignored) { }
        try { if (wl != null && wl.isHeld()) wl.release(); } catch (Exception ignored) { }
        getSharedPreferences("rec", MODE_PRIVATE).edit().remove("rid").apply();
        super.onDestroy();
    }
}
