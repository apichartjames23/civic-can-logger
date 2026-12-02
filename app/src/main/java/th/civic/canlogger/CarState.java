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
    public static volatile String lastKey, boxVersion;
    public static volatile long lastKeyMs;
    public static volatile int lastKeyCode = -1;

    /** Steering wheel key press (frame 0x20), delivered on the reading thread. */
    public interface KeyListener { void onKey(int code); }
    public static volatile KeyListener keyListener;

    /** 0x24 byte 1 bit 0x04: headlights (seen on at dusk, never at noon). */
    public static boolean headlights() { byte[] b = body; return b != null && b.length > 1 && (b[1] & 0x04) != 0; }
    /** 0x24 byte 1 bit 0x02: likely driver seatbelt (set when a drive starts, clears at each stop). */
    public static boolean seatbelt() { byte[] b = body; return b != null && b.length > 1 && (b[1] & 0x02) != 0; }
    /** 0x24 byte 0 bit 0x40: driver door. Kept for older callers. */
    public static boolean doorOpen() { byte[] b = body; return b != null && (b[0] & 0x40) != 0; }

    /**
     * Open doors from 0x24 byte 0, mapped from the 19:57 door test (opened in order
     * driver, front passenger, rear left, rear right, boot): 0x40, 0x10, 0x20, 0x80, 0x08.
     * 0x04 = bonnet (confirmed by the user).
     */
    public static String doorsText() {
        byte[] b = body;
        if (b == null) return "—";
        int v = b[0] & 0xFF;
        StringBuilder sb = new StringBuilder();
        if ((v & 0x40) != 0) sb.append("คนขับ ");
        if ((v & 0x10) != 0) sb.append("ผู้โดยสาร ");
        if ((v & 0x20) != 0) sb.append("หลังซ้าย ");
        if ((v & 0x80) != 0) sb.append("หลังขวา ");
        if ((v & 0x08) != 0) sb.append("ฝาท้าย ");
        if ((v & 0x04) != 0) sb.append("ฝากระโปรงหน้า ");
        return sb.length() == 0 ? "ปิดครบ" : "เปิด: " + sb.toString().trim();
    }

    // ---- OBD-II values from the ELM327, indexed by mode-01 PID ----
    private static final double[] obd = new double[0x50];
    private static final long[] obdT = new long[0x50];

    public static void onObd(int pid, double v, long now) {
        if (pid < 0 || pid >= obd.length) return;
        obd[pid] = v;
        obdT[pid] = now;
    }

    /** Latest value of a PID, or NaN when not received in the last 30 s (slow PIDs come round every ~10 s). */
    public static double obd(int pid) {
        if (pid < 0 || pid >= obd.length) return Double.NaN;
        return System.currentTimeMillis() - obdT[pid] < 30000 ? obd[pid] : Double.NaN;
    }

    // ---- launch timing (standing start) ----
    public static class Launch {
        public double t20 = -1, t40 = -1, t60 = -1;
        public double maxThrottle = -1;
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
    private static final float[] histThr = new float[HIST];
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
                tripAKmL = kml(be16(d, 4));
                double[] km = new double[3], kml = new double[3];
                for (int i = 0; i < 3; i++) {
                    km[i] = be24(d, 6 + i * 5) / 10.0;
                    kml[i] = kml(be16(d, 9 + i * 5));
                }
                histKm = km;
                histKmL = kml;
            } else if (sub == 0x01 && d.length >= 12) {
                driveKmL = kml(be16(d, 2));
                driveKm = le16(d, 10) / 10.0;
            }
        } else if (type == 0x24) {
            body = d;
        } else if (type == 0x20 && d.length >= 2) {
            // Steering wheel key: code, 1 = pressed / 0 = released
            if ((d[1] & 0xFF) != 0) {
                int k = d[0] & 0xFF;
                lastKey = keyName(k);
                lastKeyCode = k;
                lastKeyMs = now;
                KeyListener l = keyListener;
                if (l != null) l.onKey(k);
            }
        } else if (type == 0x69 && d.length > 1) {
            // Box version text, e.g. 86 "IAP-RZ-01-01-B1", 87 "HD-RZ-01-1041-B1"
            StringBuilder sb = new StringBuilder();
            for (int i = 1; i < d.length; i++) {
                int c = d[i] & 0xFF;
                if (c >= 0x20 && c < 0x7F) sb.append((char) c);
            }
            if ((d[0] & 0xFF) == 0x87) boxVersion = sb.toString();
            else if (boxVersion == null) boxVersion = sb.toString();
        }
    }

    private static synchronized void onSpeed(double v, long now) {
        speedKmh = v;
        histT[histPos] = now;
        histSpeed[histPos] = (float) v;
        histRpm[histPos] = Math.max(rpm, 0);
        histThr[histPos] = now - obdT[0x11] < 2000 ? (float) obd[0x11] : -1f;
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
            if (now - obdT[0x11] < 2000) current.maxThrottle = Math.max(current.maxThrottle, obd[0x11]);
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

    /** Copies the chart history, oldest first. throttle is -1 where no OBD value was fresh. Returns the count. */
    public static synchronized int copyHistory(long[] t, float[] speed, float[] rpmOut, float[] thrOut) {
        int start = (histPos - histLen + HIST) % HIST;
        for (int i = 0; i < histLen; i++) {
            int j = (start + i) % HIST;
            t[i] = histT[j];
            speed[i] = histSpeed[j];
            rpmOut[i] = histRpm[j];
            thrOut[i] = histThr[j];
        }
        return histLen;
    }

    public static String fmt(double s) {
        return s < 0 ? "—" : String.format(java.util.Locale.US, "%.1f", s);
    }

    private static int le16(byte[] d, int i) {
        return (d[i] & 0xFF) | ((d[i + 1] & 0xFF) << 8);
    }

    public static String keyName(int k) {
        return k == 0x01 ? "VOL +" : k == 0x02 ? "VOL −" : String.format(java.util.Locale.US, "ปุ่ม %02X", k);
    }

    /** km/L x10, with 0xFFFF meaning "no value yet" (e.g. right after a trip reset). */
    private static double kml(int raw) {
        return raw == 0xFFFF ? -1 : raw / 10.0;
    }

    private static int be24(byte[] d, int i) {
        return ((d[i] & 0xFF) << 16) | ((d[i + 1] & 0xFF) << 8) | (d[i + 2] & 0xFF);
    }

    private static int be16(byte[] d, int i) {
        return ((d[i] & 0xFF) << 8) | (d[i + 1] & 0xFF);
    }
}
