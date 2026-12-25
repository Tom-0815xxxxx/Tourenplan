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

import java.io.FileWriter;
import java.util.Locale;

/** Vordergrunddienst: zeichnet GPS-Punkte auch bei gesperrtem Bildschirm in eine Datei auf. */
public class TrackService extends Service implements LocationListener {
    static volatile boolean running = false;
    static volatile String status = "";
    private static final String CH = "aufzeichnung";

    private String rid;
    private LocationManager lm;
    private PowerManager.WakeLock wl;
    private Location last;
    private int count = 0;
    private long started;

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
        try { if (lm != null) lm.removeUpdates(this); } catch (Exception ignored) { }
        try { if (wl != null && wl.isHeld()) wl.release(); } catch (Exception ignored) { }
        getSharedPreferences("rec", MODE_PRIVATE).edit().remove("rid").apply();
        super.onDestroy();
    }
}
