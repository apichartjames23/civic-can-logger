package th.civic.canlogger;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads trips saved by TripRecorder (one per logger session folder). Plain Java, no Android types. */
public final class TripStore {
    private TripStore() { }

    public static class Point {
        public long t;
        public double lat, lon;
        public float kmh;   // CAN speed when present, else GPS speed
        public int rpm;
    }

    public static class Trip {
        public File dir;
        public long start, end;
        public double distanceKm;
        public long movingS;
        public float maxKmh, avgKmh;
        public int points;
        public boolean live;
    }

    /** Trips newest first; folders with fewer than 2 GPS points are left out. */
    public static List<Trip> list(File baseDir, File liveDir) {
        List<Trip> out = new ArrayList<>();
        File[] dirs = baseDir.listFiles();
        if (dirs == null) return out;
        Arrays.sort(dirs, new Comparator<File>() {
            @Override public int compare(File a, File b) { return b.getName().compareTo(a.getName()); }
        });
        for (File d : dirs) {
            if (!d.isDirectory() || !d.getName().startsWith("session_")) continue;
            if (!new File(d, "track.csv").exists()) continue;
            boolean live = d.equals(liveDir);
            Trip t = live ? null : readSummary(d);
            if (t == null) t = summarize(d);
            if (t == null || t.points < 2) continue;
            t.live = live;
            out.add(t);
        }
        return out;
    }

    private static final Pattern NUM = Pattern.compile("\"(\\w+)\":(-?[0-9.]+)");

    static Trip readSummary(File d) {
        File f = new File(d, "summary.json");
        if (!f.exists()) return null;
        try {
            String s = readAll(f);
            Trip t = new Trip();
            t.dir = d;
            Matcher m = NUM.matcher(s);
            while (m.find()) {
                double v = Double.parseDouble(m.group(2));
                switch (m.group(1)) {
                    case "start": t.start = (long) v; break;
                    case "end": t.end = (long) v; break;
                    case "distance_km": t.distanceKm = v; break;
                    case "moving_s": t.movingS = (long) v; break;
                    case "max_kmh": t.maxKmh = (float) v; break;
                    case "avg_kmh": t.avgKmh = (float) v; break;
                    case "points": t.points = (int) v; break;
                    default: break;
                }
            }
            return t;
        } catch (IOException e) {
            return null;
        }
    }

    /** Works the totals out from track.csv (used for the live trip and when summary.json is missing). */
    static Trip summarize(File d) {
        List<Point> pts = points(d, Integer.MAX_VALUE);
        if (pts.isEmpty()) return null;
        Trip t = new Trip();
        t.dir = d;
        t.start = pts.get(0).t;
        t.end = pts.get(pts.size() - 1).t;
        t.points = pts.size();
        long moving = 0;
        for (int i = 1; i < pts.size(); i++) {
            Point a = pts.get(i - 1), b = pts.get(i);
            double dm = meters(a, b);
            long dt = b.t - a.t;
            if (dm > 2 && dt > 0 && dm / (dt / 1000.0) < 70) t.distanceKm += dm / 1000.0;
            if (b.kmh > 3 && dt < 5000) moving += dt;
            if (b.kmh > t.maxKmh) t.maxKmh = b.kmh;
        }
        t.movingS = moving / 1000;
        t.avgKmh = moving > 0 ? (float) (t.distanceKm / (moving / 3600000.0)) : 0;
        return t;
    }

    /** GPS points of a trip, thinned to at most maxPoints. */
    public static List<Point> points(File d, int maxPoints) {
        List<Point> all = new ArrayList<>();
        File f = new File(d, "track.csv");
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            String line = r.readLine(); // header
            while ((line = r.readLine()) != null) {
                String[] c = line.split(",", -1);
                if (c.length < 9) continue;
                try {
                    Point p = new Point();
                    p.t = Long.parseLong(c[0]);
                    p.lat = Double.parseDouble(c[1]);
                    p.lon = Double.parseDouble(c[2]);
                    float gps = Float.parseFloat(c[4]);
                    p.kmh = c[7].isEmpty() ? Math.max(gps, 0) : Float.parseFloat(c[7]);
                    p.rpm = Integer.parseInt(c[8]);
                    all.add(p);
                } catch (NumberFormatException ignored) { }
            }
            r.close();
        } catch (IOException e) {
            return all;
        }
        if (all.size() <= maxPoints) return all;
        List<Point> thin = new ArrayList<>();
        double step = all.size() / (double) maxPoints;
        for (double i = 0; i < all.size(); i += step) thin.add(all.get((int) i));
        thin.add(all.get(all.size() - 1));
        return thin;
    }

    static double meters(Point a, Point b) {
        double r = 6371000, p1 = Math.toRadians(a.lat), p2 = Math.toRadians(b.lat);
        double dp = p2 - p1, dl = Math.toRadians(b.lon - a.lon);
        double h = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * r * Math.asin(Math.sqrt(h));
    }

    /** Writes track.gpx next to track.csv (for Google Earth and other map apps). */
    public static File writeGpx(File d) {
        List<Point> pts = points(d, Integer.MAX_VALUE);
        File gpx = new File(d, "track.gpx");
        try {
            BufferedWriter w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(gpx), "UTF-8"));
            w.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
            w.write("<gpx version=\"1.1\" creator=\"Civic Dash\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n");
            w.write("<trk><name>" + d.getName().replace("session_", "Civic ") + "</name><trkseg>\n");
            for (Point p : pts) {
                w.write(String.format(Locale.US, "<trkpt lat=\"%.6f\" lon=\"%.6f\"><time>%s</time><speed>%.2f</speed></trkpt>\n",
                        p.lat, p.lon, TripRecorder.isoUtc(p.t), p.kmh / 3.6));
            }
            w.write("</trkseg></trk>\n</gpx>\n");
            w.close();
        } catch (IOException ignored) { }
        return gpx;
    }

    private static String readAll(File f) throws IOException {
        FileInputStream in = new FileInputStream(f);
        byte[] b = new byte[(int) f.length()];
        int n = 0;
        while (n < b.length) {
            int k = in.read(b, n, b.length - n);
            if (k < 0) break;
            n += k;
        }
        in.close();
        return new String(b, 0, n, "UTF-8");
    }
}
