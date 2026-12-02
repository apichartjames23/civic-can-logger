package th.civic.canlogger;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.SharedPreferences;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** Reads engine data from a Bluetooth ELM327 (classic Bluetooth, SPP). Runs on its own thread and reconnects. */
public class ObdClient {

    private static final UUID SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    private static final Pattern ELM_NAME =
            Pattern.compile("(?i).*(obd|elm|v-?link|vgate|konnwei|scan|icar|veepeak).*");

    // Polled every loop (for launches) and in rotation (slow-changing values)
    // rpm comes from the CAN box already, so it is not polled here
    private static final int[] FAST = {0x11, 0x04};
    private static final int[] SLOW = {0x05, 0x0F, 0x06, 0x07, 0x0B, 0x10, 0x0E, 0x42};

    public static volatile String status = "OBD: ยังไม่เริ่ม";
    public static volatile boolean connected;
    public static volatile String elmVersion = "";
    public static volatile int readsPerSec;

    private static Thread thread;
    private static volatile boolean stopFlag;
    private static volatile BluetoothSocket socket;
    private static final Set<Integer> unsupported = new HashSet<>();

    public static synchronized void start(Context c) {
        if (thread != null && thread.isAlive()) return;
        final Context app = c.getApplicationContext();
        stopFlag = false;
        thread = new Thread(new Runnable() {
            @Override public void run() { loop(app); }
        }, "obd");
        thread.start();
    }

    public static synchronized void restart(Context c) {
        stop();
        try { if (thread != null) thread.join(3000); } catch (InterruptedException ignored) { }
        thread = null;
        start(c);
    }

    public static void stop() {
        stopFlag = true;
        closeSocket();
    }

    // ------------------------------------------------------------------

    private static void loop(Context c) {
        while (!stopFlag) {
            try {
                BluetoothDevice dev = pickDevice(c);
                if (dev == null) {
                    sleep(10000);
                    continue;
                }
                status = "OBD: กำลังเชื่อมต่อ " + name(dev) + "…";
                socket = connect(dev);
                InputStream in = socket.getInputStream();
                OutputStream out = socket.getOutputStream();
                init(in, out);
                connected = true;
                status = "OBD ● " + name(dev) + (elmVersion.isEmpty() ? "" : " · " + elmVersion);
                poll(in, out);
            } catch (Exception e) {
                if (!stopFlag) status = "OBD: " + (e.getMessage() == null ? e.toString() : e.getMessage()) + " · ลองใหม่ใน 5 วิ";
            } finally {
                connected = false;
                closeSocket();
            }
            sleep(5000);
        }
        status = "OBD: หยุดแล้ว";
    }

    private static BluetoothDevice pickDevice(Context c) {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null) {
            status = "OBD: จอนี้ไม่เปิดให้แอปใช้ Bluetooth";
            return null;
        }
        if (!a.isEnabled()) {
            status = "OBD: Bluetooth ปิดอยู่";
            return null;
        }
        Set<BluetoothDevice> bonded;
        try {
            bonded = a.getBondedDevices();
        } catch (SecurityException e) {
            status = "OBD: ไม่ได้รับสิทธิ์ Bluetooth";
            return null;
        }
        String mac = prefs(c).getString("obd_mac", null);
        if (bonded != null) {
            for (BluetoothDevice d : bonded) {
                if (mac != null && mac.equals(d.getAddress())) return d;
            }
            if (mac == null) {
                for (BluetoothDevice d : bonded) {
                    String n = name(d);
                    if (ELM_NAME.matcher(n).matches()) return d;
                }
            }
        }
        status = "OBD: ไม่พบ ELM327 ที่จับคู่ไว้ (จับคู่ในหน้า Bluetooth ก่อน)";
        return null;
    }

    private static BluetoothSocket connect(BluetoothDevice d) throws IOException {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        try { a.cancelDiscovery(); } catch (SecurityException ignored) { }
        IOException last = null;
        // 1) standard SPP, 2) insecure SPP, 3) channel 1 directly (needed by some clones)
        for (int attempt = 0; attempt < 3 && !stopFlag; attempt++) {
            BluetoothSocket s = null;
            try {
                if (attempt == 0) s = d.createRfcommSocketToServiceRecord(SPP);
                else if (attempt == 1) s = d.createInsecureRfcommSocketToServiceRecord(SPP);
                else {
                    Method m = d.getClass().getMethod("createRfcommSocket", int.class);
                    s = (BluetoothSocket) m.invoke(d, 1);
                }
                s.connect();
                return s;
            } catch (Exception e) {
                last = e instanceof IOException ? (IOException) e : new IOException(e.toString());
                try { if (s != null) s.close(); } catch (IOException ignored) { }
            }
        }
        throw last != null ? new IOException("เชื่อมต่อไม่ได้ (" + last.getMessage() + ")") : new IOException("หยุดแล้ว");
    }

    private static void init(InputStream in, OutputStream out) throws IOException {
        String z = cmd(in, out, "ATZ", 4000);
        int i = z.indexOf("ELM327");
        elmVersion = i >= 0 ? z.substring(i).split("[\\r\\n>]")[0].trim() : "";
        for (String c : new String[]{"ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0"}) cmd(in, out, c, 2000);
        String r = cmd(in, out, "0100", 12000); // first query searches for the protocol
        if (r.contains("UNABLE") || r.contains("ERROR") || r.contains("NO DATA")) {
            throw new IOException("ELM327 คุยกับรถไม่ได้ (" + r.trim() + ") · ติดเครื่องหรือยัง?");
        }
        synchronized (unsupported) { unsupported.clear(); }
    }

    private static void poll(InputStream in, OutputStream out) throws IOException {
        int slowIdx = 0, count = 0;
        long window = System.currentTimeMillis();
        while (!stopFlag) {
            for (int pid : FAST) if (query(in, out, pid)) count++;
            for (int k = 0; k < SLOW.length; k++) {
                int pid = SLOW[slowIdx++ % SLOW.length];
                if (isUnsupported(pid)) continue;
                if (query(in, out, pid)) count++;
                break;
            }
            long now = System.currentTimeMillis();
            if (now - window >= 1000) {
                readsPerSec = (int) (count * 1000 / (now - window));
                count = 0;
                window = now;
            }
        }
    }

    private static boolean isUnsupported(int pid) {
        synchronized (unsupported) { return unsupported.contains(pid); }
    }

    /** Sends mode 01 PID, decodes the answer into CarState and the log. */
    private static boolean query(InputStream in, OutputStream out, int pid) throws IOException {
        String r = cmd(in, out, String.format(Locale.US, "01%02X", pid), 3000);
        String clean = r.replaceAll("[\\s>]", "").toUpperCase(Locale.US);
        String key = String.format(Locale.US, "41%02X", pid);
        int i = clean.indexOf(key);
        if (i < 0) {
            if (clean.contains("NODATA") || clean.contains("?")) {
                synchronized (unsupported) { unsupported.add(pid); }
            }
            if (clean.contains("STOPPED") || clean.contains("UNABLE")) throw new IOException("ELM327: " + r.trim());
            return false;
        }
        String hex = clean.substring(i + 4);
        int n = Math.min(hex.length() / 2, 4);
        int[] b = new int[n];
        for (int k = 0; k < n; k++) b[k] = Integer.parseInt(hex.substring(k * 2, k * 2 + 2), 16);
        double v = decode(pid, b);
        if (Double.isNaN(v)) return false;
        CarState.onObd(pid, v, System.currentTimeMillis());
        StringBuilder raw = new StringBuilder();
        for (int k = 0; k < n; k++) raw.append(k > 0 ? " " : "").append(String.format("%02X", b[k]));
        LoggerService.logObd(pid, raw.toString(), v);
        return true;
    }

    static double decode(int pid, int[] b) {
        if (b.length < 1) return Double.NaN;
        int a = b[0], c = b.length > 1 ? b[1] : -1;
        switch (pid) {
            case 0x04: case 0x11: return a * 100.0 / 255;
            case 0x05: case 0x0F: return a - 40;
            case 0x06: case 0x07: return (a - 128) * 100.0 / 128;
            case 0x0B: case 0x0D: return a;
            case 0x0C: return c < 0 ? Double.NaN : (a * 256 + c) / 4.0;
            case 0x0E: return a / 2.0 - 64;
            case 0x10: return c < 0 ? Double.NaN : (a * 256 + c) / 100.0;
            case 0x42: return c < 0 ? Double.NaN : (a * 256 + c) / 1000.0;
            default: return Double.NaN;
        }
    }

    /** Writes a command and reads until the '>' prompt or the timeout. */
    private static String cmd(InputStream in, OutputStream out, String c, long timeoutMs) throws IOException {
        out.write((c + "\r").getBytes("US-ASCII"));
        out.flush();
        StringBuilder sb = new StringBuilder();
        long end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end && !stopFlag) {
            if (in.available() > 0) {
                int ch = in.read();
                if (ch < 0) throw new IOException("การเชื่อมต่อขาด");
                if (ch == '>') return sb.toString();
                sb.append((char) ch);
            } else {
                sleep(5);
            }
        }
        if (stopFlag) throw new IOException("หยุดแล้ว");
        throw new IOException("ELM327 ไม่ตอบ (" + c + ")");
    }

    // ------------------------------------------------------------------

    public static String[] bondedList() {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null) return new String[0];
        try {
            Set<BluetoothDevice> s = a.getBondedDevices();
            if (s == null) return new String[0];
            String[] out = new String[s.size()];
            int i = 0;
            for (BluetoothDevice d : s) out[i++] = name(d) + " | " + d.getAddress();
            Arrays.sort(out);
            return out;
        } catch (SecurityException e) {
            return new String[0];
        }
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("cfg", Context.MODE_PRIVATE);
    }

    private static String name(BluetoothDevice d) {
        try {
            String n = d.getName();
            return n == null ? d.getAddress() : n;
        } catch (SecurityException e) {
            return d.getAddress();
        }
    }

    private static void closeSocket() {
        BluetoothSocket s = socket;
        socket = null;
        if (s != null) {
            try { s.close(); } catch (IOException ignored) { }
        }
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }
}
