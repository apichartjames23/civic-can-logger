package th.civic.canlogger;

import android.content.Context;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Records the GPS track of a drive into the logger's session folder:
 * track.csv (one row per fix), summary.json and track.gpx when the drive ends.
 * Started and stopped by LoggerService, so every recording session is one trip.
 */
public final class TripRecorder {
    private TripRecorder() { }

    // Live values for the screens
    public static volatile double lat = Double.NaN, lon = Double.NaN;
    public static volatile float gpsSpeedKmh = -1, accuracy = -1;
    public static volatile long lastFixMs;
    public static volatile String status = "GPS: ยังไม่เริ่ม";

    // Running totals of the current trip
    public static volatile double distanceKm;
    public static volatile long movingMs;
    public static volatile float maxKmh;
    public static volatile long startMs;
    public static volatile int points;

    private static LocationManager lm;
    private static BufferedWriter csv;
    private static File dir;
    private static Location last;
    private static long lastTime;
    private static final Object lock = new Object();

    private static final LocationListener listener = new LocationListener() {
        @Override public void onLocationChanged(Location l) { onFix(l); }
        @Override public void onStatusChanged(String p, int s, Bundle b) { }
        @Override public void onProviderEnabled(String p) { status = "GPS: เปิดแล้ว รอสัญญาณ…"; }
        @Override public void onProviderDisabled(String p) { status = "GPS: ปิดอยู่ (เปิด Location ของจอ)"; }
    };

    /** Begins a trip in the given session folder. Safe to call from any thread. */
    public static void start(Context c, File sessionDir) {
        synchronized (lock) {
            stopLocked();
            dir = sessionDir;
            distanceKm = 0;
            movingMs = 0;
            maxKmh = 0;
            points = 0;
            last = null;
            startMs = System.currentTimeMillis();
            try {
                csv = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(new File(dir, "track.csv")), "UTF-8"));
                csv.write("time_ms,lat,lon,alt_m,gps_kmh,bearing,accuracy_m,can_kmh,rpm\n");
            } catch (IOException e) {
                status = "GPS: เขียนไฟล์ไม่ได้";
                csv = null;
                return;
            }
            lm = (LocationManager) c.getApplicationContext().getSystemService(Context.LOCATION_SERVICE);
            try {
                if (lm == null || !lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    status = "GPS: ปิดอยู่ (เปิด Location ของจอ)";
                } else {
                    status = "GPS: รอสัญญาณ…";
                }
                if (lm != null) {
                    lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, listener, Looper.getMainLooper());
                }
            } catch (SecurityException e) {
                status = "GPS: ไม่ได้รับสิทธิ์ตำแหน่ง";
            } catch (IllegalArgumentException e) {
                status = "GPS: จอนี้ไม่มี GPS";
            }
        }
    }

    /** Ends the trip: writes summary.json and track.gpx. */
    public static void stop() {
        synchronized (lock) {
            stopLocked();
        }
    }

    private static void stopLocked() {
        if (lm != null) {
            try { lm.removeUpdates(listener); } catch (SecurityException ignored) { }
            lm = null;
        }
        if (csv != null) {
            try { csv.close(); } catch (IOException ignored) { }
            csv = null;
            if (dir != null) {
                writeSummary(dir);
                TripStore.writeGpx(dir);
            }
        }
        dir = null;
    }

    private static void onFix(Location l) {
        long now = System.currentTimeMillis();
        synchronized (lock) {
            lat = l.getLatitude();
            lon = l.getLongitude();
            gpsSpeedKmh = l.hasSpeed() ? l.getSpeed() * 3.6f : -1;
            accuracy = l.hasAccuracy() ? l.getAccuracy() : -1;
            lastFixMs = now;
            status = String.format(Locale.US, "GPS ● ±%.0f m", accuracy < 0 ? 0f : accuracy);
            if (csv == null) return;

            // Speed: CAN speed is the most accurate, GPS speed is the fallback
            double can = CarState.speedKmh;
            float kmh = can >= 0 ? (float) can : Math.max(gpsSpeedKmh, 0);
            boolean good = !l.hasAccuracy() || l.getAccuracy() <= 30;
            if (good && last != null) {
                float d = last.distanceTo(l);
                long dt = now - lastTime;
                // ignore GPS jitter while stopped, and jumps that would need > 250 km/h
                if (d > 2 && dt > 0 && d / (dt / 1000f) < 70) distanceKm += d / 1000.0;
                if (kmh > 3 && dt < 5000) movingMs += dt;
            }
            if (good) {
                last = l;
                lastTime = now;
            }
            if (kmh > maxKmh) maxKmh = kmh;
            points++;
            try {
                csv.write(String.format(Locale.US, "%d,%.6f,%.6f,%.1f,%.1f,%.0f,%.0f,%s,%d\n",
                        now, l.getLatitude(), l.getLongitude(), l.hasAltitude() ? l.getAltitude() : 0,
                        Math.max(gpsSpeedKmh, -1), l.hasBearing() ? l.getBearing() : 0, Math.max(accuracy, -1),
                        can < 0 ? "" : String.format(Locale.US, "%.1f", can), Math.max(CarState.rpm, -1)));
                if (points % 10 == 0) csv.flush();
            } catch (IOException ignored) { }
        }
    }

    private static void writeSummary(File d) {
        long end = System.currentTimeMillis();
        double avg = movingMs > 0 ? distanceKm / (movingMs / 3600000.0) : 0;
        String json = String.format(Locale.US,
                "{\"start\":%d,\"end\":%d,\"distance_km\":%.3f,\"moving_s\":%d,\"max_kmh\":%.1f,\"avg_kmh\":%.1f,\"points\":%d}\n",
                startMs, end, distanceKm, movingMs / 1000, maxKmh, avg, points);
        try {
            FileOutputStream fo = new FileOutputStream(new File(d, "summary.json"));
            fo.write(json.getBytes("UTF-8"));
            fo.close();
        } catch (IOException ignored) { }
    }

    public static boolean hasFix() {
        return System.currentTimeMillis() - lastFixMs < 5000;
    }

    static String isoUtc(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return f.format(new Date(ms));
    }
}
