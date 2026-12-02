package th.civic.canlogger;

/**
 * Latest decoded car values for the Raise box on a Civic FB (logcat source).
 *
 * Confirmed from a recorded drive (2026-12-02):
 *   0x7D sub 0x03 : speed, little-endian u16 / 100 km/h
 *   0x7D sub 0x0A : engine rpm, little-endian u16 / 4
 *   0x33 sub 0x05 : trip A distance (u16 BE /10 km), trip A average (u16 BE /10 km/L), then 3 history pairs
 * Likely, still to confirm:
 *   0x7D sub 0x01 : bit 0x08 / 0x10 = turn signals (which is left/right not confirmed)
 *   0x33 sub 0x01 : this-drive average (bytes 2-3 BE /10), this-drive distance (bytes 10-11 LE /10 km)
 *   0x24 byte 0 bit 0x40 : a door open
 */
public class CarState {

    public static volatile long lastFrameMs;
    public static volatile int fps;
    private static long fpsWindowStart;
    private static int fpsCount;

    // Confirmed
    public static volatile double speedKmh = -1;
    public static volatile int rpm = -1;
    public static volatile double tripAKm = -1, tripAKmL = -1;
    public static volatile double[] histKm, histKmL;

    // Likely
    public static volatile int turnBits;
    public static volatile long turnSeenMs;
    /** Last non-zero turn bits, kept while the lamp blinks off. */
    public static volatile int turnLastOn;
    public static volatile double driveKm = -1, driveKmL = -1;
    public static volatile byte[] body;

    // ---- launch timing (standing start) ----
    public static class Launch {
        public double t20 = -1, t40 = -1, t60 = -1;
        public int maxRpm;
        public long at;
    }
    public static volatile Launch lastLaunch, bestLaunch;
    private static boolean armed;
    private static long launchStart;
    private static Launch current;

    // ---- history for the chart (last 120 s) ----
    public static final int HIST = 240;
    private static final long[] histT = new long[HIST];
    private static final float[] histSpeed = new float[HIST];
    private static final float[] histRpm = new float[HIST];
    private static int histPos, histLen;

    static synchronized void countFrame(long now) {
        lastFrameMs = now;
        if (now - fpsWindowStart >= 1000) {
            fps = fpsCount;
            fpsCount = 0;
            fpsWindowStart = now;
        }
        fpsCount++;
    }

    public static void onFrame(String dir, int type, byte[] d) {
        onFrame(dir, type, d, System.currentTimeMillis());
    }

    /** Same as above with an explicit time, used to replay recorded files. */
    public static void onFrame(String dir, int type, byte[] d, long now) {
        countFrame(now);
        if ("tx".equals(dir) || d.length == 0) return;
        int sub = d[0] & 0xFF;
        if (type == 0x7D) {
            if (sub == 0x03 && d.length >= 3) onSpeed(le16(d, 1) / 100.0, now);
            else if (sub == 0x0A && d.length >= 3) rpm = le16(d, 1) / 4;
            else if (sub == 0x01 && d.length >= 2) {
                turnBits = d[1] & 0xFF;
                if (turnBits != 0) {
                    turnSeenMs = now;
                    turnLastOn = turnBits;
                }
            }
        } else if (type == 0x33) {
            if (sub == 0x05 && d.length >= 21) {
                // 05 | trip A: 3-byte km x10, 2-byte km/L x10 | 3 history records of the same shape
                tripAKm = be24(d, 1) / 10.0;
                tripAKmL = be16(d, 4) / 10.0;
                double[] km = new double[3], kml = new double[3];
                for (int i = 0; i < 3; i++) {
                    km[i] = be24(d, 6 + i * 5) / 10.0;
                    kml[i] = be16(d, 9 + i * 5) / 10.0;
                }
                histKm = km;
                histKmL = kml;
            } else if (sub == 0x01 && d.length >= 12) {
                driveKmL = be16(d, 2) / 10.0;
                driveKm = le16(d, 10) / 10.0;
            }
        } else if (type == 0x24) {
            body = d;
        }
    }

    private static synchronized void onSpeed(double v, long now) {
        speedKmh = v;
        histT[histPos] = now;
        histSpeed[histPos] = (float) v;
        histRpm[histPos] = Math.max(rpm, 0);
        histPos = (histPos + 1) % HIST;
        if (histLen < HIST) histLen++;

        // Standing-start timing: arm when stopped, start when the car moves.
        if (v < 1) {
            if (current != null) finishLaunch();
            armed = true;
            return;
        }
        if (armed && current == null) {
            current = new Launch();
            current.at = now;
            launchStart = now;
            armed = false;
        }
        if (current != null) {
            double t = (now - launchStart) / 1000.0;
            current.maxRpm = Math.max(current.maxRpm, rpm);
            if (current.t20 < 0 && v >= 20) current.t20 = t;
            if (current.t40 < 0 && v >= 40) current.t40 = t;
            if (current.t60 < 0 && v >= 60) {
                current.t60 = t;
                finishLaunch();
            } else if (t > 30) {
                // Took too long (traffic): keep what was reached, stop timing.
                finishLaunch();
            }
        }
    }

    private static void finishLaunch() {
        Launch l = current;
        current = null;
        if (l.t20 < 0) return;
        lastLaunch = l;
        Launch b = bestLaunch;
        if (l.t60 > 0 && (b == null || b.t60 < 0 || l.t60 < b.t60)) bestLaunch = l;
        else if (b == null) bestLaunch = l;
        LoggerState.addRecent("ออกตัว: 0-20 " + fmt(l.t20) + " s, 0-40 " + fmt(l.t40) + " s, 0-60 " + fmt(l.t60) + " s");
    }

    /** Copies the chart history, oldest first. Returns the number of samples. */
    public static synchronized int copyHistory(long[] t, float[] speed, float[] rpmOut) {
        int start = (histPos - histLen + HIST) % HIST;
        for (int i = 0; i < histLen; i++) {
            int j = (start + i) % HIST;
            t[i] = histT[j];
            speed[i] = histSpeed[j];
            rpmOut[i] = histRpm[j];
        }
        return histLen;
    }

    public static String fmt(double s) {
        return s < 0 ? "—" : String.format(java.util.Locale.US, "%.1f", s);
    }

    private static int le16(byte[] d, int i) {
        return (d[i] & 0xFF) | ((d[i + 1] & 0xFF) << 8);
    }

    private static int be24(byte[] d, int i) {
        return ((d[i] & 0xFF) << 16) | ((d[i + 1] & 0xFF) << 8) | (d[i + 2] & 0xFF);
    }

    private static int be16(byte[] d, int i) {
        return ((d[i] & 0xFF) << 8) | (d[i + 1] & 0xFF);
    }
}
