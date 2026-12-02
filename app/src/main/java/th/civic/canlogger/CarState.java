package th.civic.canlogger;

/** Latest decoded car values. Fields stay null / -1 until a frame that carries them is understood. */
public class CarState {

    /** Last time any valid frame arrived (ms). */
    public static volatile long lastFrameMs;

    /** Frames per second, updated once a second. */
    public static volatile int fps;
    private static long fpsWindowStart;
    private static int fpsCount;

    /** Raw data of frame 0x24 (door / body status). Bit meaning is still being mapped. */
    public static volatile byte[] door;
    public static volatile long doorChangedMs;

    /**
     * Frame 0x83, believed to be the i-MID fuel history: a count byte, then records of
     * 3-byte distance (x0.1 km) and 2-byte economy (x0.1 km/L). Still a hypothesis.
     */
    public static volatile double[] fuelDistKm;
    public static volatile double[] fuelKmL;
    public static volatile String fuelRaw;

    /** Not decoded yet: stays -1 until the speed frame is found. */
    public static volatile int speedKmh = -1;

    static synchronized void countFrame(long now) {
        lastFrameMs = now;
        if (now - fpsWindowStart >= 1000) {
            fps = fpsCount;
            fpsCount = 0;
            fpsWindowStart = now;
        }
        fpsCount++;
    }

    /** Called for every frame whose checksum is correct. */
    public static void onFrame(String dir, int type, byte[] data) {
        long now = System.currentTimeMillis();
        countFrame(now);
        // Frames read from logcat without an arrow come in as "?": treat them as coming from the box.
        if ("tx".equals(dir)) return;
        switch (type) {
            case 0x24:
                byte[] old = door;
                if (old == null || !java.util.Arrays.equals(old, data)) doorChangedMs = now;
                door = data;
                break;
            case 0x83:
                decodeFuelHistory(data);
                break;
            default:
                break;
        }
    }

    private static void decodeFuelHistory(byte[] d) {
        fuelRaw = RaiseParser.hex(d);
        if (d.length < 6) return;
        int records = (d.length - 1) / 5;
        double[] dist = new double[records];
        double[] eco = new double[records];
        for (int i = 0; i < records; i++) {
            int o = 1 + i * 5;
            int km10 = ((d[o] & 0xFF) << 16) | ((d[o + 1] & 0xFF) << 8) | (d[o + 2] & 0xFF);
            int kml10 = ((d[o + 3] & 0xFF) << 8) | (d[o + 4] & 0xFF);
            dist[i] = km10 / 10.0;
            eco[i] = kml10 / 10.0;
        }
        fuelDistKm = dist;
        fuelKmL = eco;
    }
}
