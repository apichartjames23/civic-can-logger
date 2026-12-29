package th.civic.canlogger;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.util.Arrays;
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

    public static synchronized void start(Context c) {
        if (thread != null && thread.isAlive()) return;
        final Context app = c.getApplicationContext();
        stopFlag = false;
        thread = new Thread(new Runnable() {
            @Override public void run() { loop(app); }
        }, "obd");
        thread.start();
    }

    /** Starts again after stop(), waiting for the old thread to finish first. */
    public static synchronized void startFresh(Context c) {
        try { if (thread != null && stopFlag) thread.join(4000); } catch (InterruptedException ignored) { }
        if (thread != null && !thread.isAlive()) thread = null;
        start(c);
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

    /** Connect attempts in a row that failed before the adapter answered. */
    private static int connectFails;

    private static void loop(Context c) {
        while (!stopFlag) {
            boolean answered = false;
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
                answered = true;
                connectFails = 0;
                // Remember the adapter that actually answered
                prefs(c).edit().putString("obd_mac", dev.getAddress()).apply();
                connected = true;
                status = "OBD ● " + name(dev) + (elmVersion.isEmpty() ? "" : " · " + elmVersion);
                poll(in, out);
            } catch (Exception e) {
                if (!answered) connectFails++;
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
        BluetoothDevice saved = null, byName = null;
        if (bonded != null) {
            for (BluetoothDevice d : bonded) {
                if (mac != null && mac.equals(d.getAddress())) saved = d;
                if (byName == null && ELM_NAME.matcher(name(d)).matches()) byName = d;
            }
        }
        boolean savedIsObd = saved != null && ELM_NAME.matcher(name(saved)).matches();
        // 1) the saved adapter, if it looks like an OBD adapter and is not failing again and again
        if (savedIsObd && (connectFails < 2 || byName == null || byName == saved)) return saved;
        // 2) any paired device named like an OBD adapter
        if (byName != null) return byName;
        // 3) nothing paired: search for one and pair it
        BluetoothDevice found = discover(c, a);
        if (found != null) {
            if (found.getBondState() == BluetoothDevice.BOND_BONDED || pair(c, found)) return found;
            status = "OBD: เจอ " + name(found) + " แต่จับคู่ไม่สำเร็จ (ลองรหัส 1234 ในหน้า Bluetooth)";
            return null;
        }
        // 4) a device the user picked by hand that does not look like an OBD adapter
        if (saved != null && connectFails < 2) return saved;
        status = "OBD: ไม่พบ ELM327 · เสียบตัว OBD แล้วติดเครื่อง แอปจะค้นหาใหม่เอง";
        return null;
    }

    /** Searches nearby Bluetooth devices for one named like an OBD adapter (about 12 s). */
    private static BluetoothDevice discover(Context c, BluetoothAdapter a) {
        status = "OBD: กำลังค้นหา ELM327…";
        final BluetoothDevice[] found = {null};
        final Object lock = new Object();
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent i) {
                if (BluetoothDevice.ACTION_FOUND.equals(i.getAction())) {
                    BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                    if (d != null && found[0] == null && ELM_NAME.matcher(name(d)).matches()) {
                        found[0] = d;
                        synchronized (lock) { lock.notifyAll(); }
                    }
                } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(i.getAction())) {
                    synchronized (lock) { lock.notifyAll(); }
                }
            }
        };
        IntentFilter f = new IntentFilter(BluetoothDevice.ACTION_FOUND);
        f.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        try {
            c.registerReceiver(r, f);
            if (a.isDiscovering()) a.cancelDiscovery();
            if (!a.startDiscovery()) {
                status = "OBD: ค้นหาไม่ได้ (เปิด Location ของจอ และอนุญาตตำแหน่งให้แอป)";
                return null;
            }
            synchronized (lock) {
                long end = System.currentTimeMillis() + 15000;
                while (found[0] == null && !stopFlag && System.currentTimeMillis() < end && a.isDiscovering()) {
                    lock.wait(1000);
                }
            }
        } catch (SecurityException e) {
            status = "OBD: ไม่ได้รับสิทธิ์ค้นหา Bluetooth";
        } catch (InterruptedException ignored) {
        } finally {
            try { a.cancelDiscovery(); } catch (SecurityException ignored) { }
            try { c.unregisterReceiver(r); } catch (IllegalArgumentException ignored) { }
        }
        return found[0];
    }

    /** Pairs with the adapter, answering the PIN request with 1234 and then 0000. */
    private static boolean pair(Context c, final BluetoothDevice d) {
        for (final String pin : new String[]{"1234", "0000"}) {
            status = "OBD: กำลังจับคู่ " + name(d) + " (รหัส " + pin + ")…";
            BroadcastReceiver r = new BroadcastReceiver() {
                @Override public void onReceive(Context ctx, Intent i) {
                    if (BluetoothDevice.ACTION_PAIRING_REQUEST.equals(i.getAction())) {
                        try { d.setPin(pin.getBytes("US-ASCII")); } catch (Exception ignored) { }
                    }
                }
            };
            IntentFilter f = new IntentFilter(BluetoothDevice.ACTION_PAIRING_REQUEST);
            f.setPriority(IntentFilter.SYSTEM_HIGH_PRIORITY - 1);
            try {
                c.registerReceiver(r, f);
                if (d.getBondState() != BluetoothDevice.BOND_BONDING) d.createBond();
                long end = System.currentTimeMillis() + 25000;
                while (!stopFlag && System.currentTimeMillis() < end) {
                    int st = d.getBondState();
                    if (st == BluetoothDevice.BOND_BONDED) {
                        prefs(c).edit().putString("obd_mac", d.getAddress()).apply();
                        return true;
                    }
                    if (st == BluetoothDevice.BOND_NONE && System.currentTimeMillis() > end - 20000) break;
                    sleep(500);
                }
            } catch (SecurityException e) {
                return false;
            } finally {
                try { c.unregisterReceiver(r); } catch (IllegalArgumentException ignored) { }
            }
        }
        return false;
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

    // ---- polling strategy, picked at connect time ----
    /** 2 = several PIDs per request (CAN), 1 = one PID with "expect 1 reply" suffix, 0 = plain one PID. */
    public static volatile int mode;
    public static volatile boolean engineOnly;
    private static final boolean[] supported = new boolean[0x61];
    private static final int[] fails = new int[0x61];
    private static final long[] skipUntil = new long[0x61];

    /** Data bytes per PID (mode 01). */
    private static int len(int pid) {
        switch (pid) {
            case 0x0C: case 0x10: case 0x1F: case 0x42: return 2;
            default: return 1;
        }
    }

    private static void init(InputStream in, OutputStream out) throws IOException {
        String z = cmd(in, out, "ATZ", 4000);
        int i = z.indexOf("ELM327");
        elmVersion = i >= 0 ? z.substring(i).split("[\\r\\n>]")[0].trim() : "";
        // echo off, no linefeeds, no spaces, no headers, adaptive timing (aggressive), auto protocol
        for (String c : new String[]{"ATE0", "ATL0", "ATS0", "ATH0", "ATAT2", "ATSP0"}) cmd(in, out, c, 2000);
        String r = cmd(in, out, "0100", 12000); // first query searches for the protocol
        if (r.contains("UNABLE") || r.contains("ERROR") || r.contains("NO DATA")) {
            throw new IOException("ELM327 คุยกับรถไม่ได้ (" + r.trim() + ") · ติดเครื่องหรือยัง?");
        }
        // Talk to the engine ECU only (7E0 -> 7E8). Broadcast requests also get answers from other
        // modules (e.g. the gearbox) and two multi-frame replies then mix together.
        engineOnly = false;
        String sh = cmd(in, out, "ATSH7E0", 2000);
        if (!sh.contains("?")) {
            String t = cmd(in, out, "0100", 5000);
            if (t.contains("41") && !t.contains("NO DATA")) {
                String cra = cmd(in, out, "ATCRA7E8", 2000);
                String t2 = cra.contains("?") ? "" : cmd(in, out, "0100", 5000);
                if (t2.contains("41") && !t2.contains("NO DATA")) {
                    engineOnly = true;
                    r = t2;
                } else {
                    cmd(in, out, "ATAR", 2000);
                    engineOnly = true; // header still points at the engine ECU
                    r = t;
                }
            } else {
                cmd(in, out, "ATSH7DF", 2000); // back to broadcast
            }
        }

        for (int p = 0; p < supported.length; p++) {
            supported[p] = true;
            fails[p] = 0;
            skipUntil[p] = 0;
        }
        // Supported-PID bitmaps (PIDs 01-20, 21-40, 41-60); if they cannot be read, assume all.
        readBitmap(r, 0x00);
        readBitmap(cmd(in, out, "0120", 3000), 0x20);
        readBitmap(cmd(in, out, "0140", 3000), 0x40);

        // Pick the fastest mode this adapter handles.
        int[] probe = filter(new int[]{0x11, 0x04, 0x05});
        mode = 0;
        if (probe.length >= 2 && request(in, out, probe, 2) >= 2) mode = 2;
        else if (request(in, out, new int[]{probe.length > 0 ? probe[0] : 0x11}, 1) >= 1) mode = 1;
        status = "OBD ● เชื่อมต่อแล้ว · โหมด " + (mode == 2 ? "หลายค่าต่อคำสั่ง" : mode == 1 ? "เร็ว" : "ปกติ")
                + (engineOnly ? " · ECU เครื่องยนต์" : "");
    }

    private static void readBitmap(String r, int base) {
        String h = r.replaceAll("[\\s>]", "").toUpperCase(Locale.US);
        String key = String.format(Locale.US, "41%02X", base);
        int i = h.indexOf(key);
        if (i < 0 || h.length() < i + 12) return;
        long bits = Long.parseLong(h.substring(i + 4, i + 12), 16);
        for (int k = 0; k < 32; k++) {
            int pid = base + 1 + k;
            if (pid < supported.length) supported[pid] = ((bits >> (31 - k)) & 1) == 1;
        }
    }

    private static int[] filter(int[] pids) {
        long now = System.currentTimeMillis();
        int n = 0;
        int[] tmp = new int[pids.length];
        for (int p : pids) if (supported[p] && now >= skipUntil[p]) tmp[n++] = p;
        return Arrays.copyOf(tmp, n);
    }

    private static void poll(InputStream in, OutputStream out) throws IOException {
        int slowIdx = 0, count = 0;
        long window = System.currentTimeMillis();
        while (!stopFlag) {
            if (mode == 2) {
                // One request: the 2 fast PIDs + up to 4 slow ones in rotation (6 PIDs max per request)
                int[] fast = filter(FAST);
                int[] slow = filter(SLOW);
                int take = Math.min(slow.length, 6 - fast.length);
                int[] req = new int[fast.length + take];
                System.arraycopy(fast, 0, req, 0, fast.length);
                for (int k = 0; k < take; k++) req[fast.length + k] = slow[(slowIdx + k) % slow.length];
                slowIdx += Math.max(take, 1);
                if (req.length > 0) count += request(in, out, req, 2);
                else sleep(200);
            } else {
                for (int pid : filter(FAST)) count += request(in, out, new int[]{pid}, mode);
                int[] slow = filter(SLOW);
                if (slow.length > 0) count += request(in, out, new int[]{slow[slowIdx++ % slow.length]}, mode);
            }
            long now = System.currentTimeMillis();
            if (now - window >= 1000) {
                readsPerSec = (int) (count * 1000 / (now - window));
                count = 0;
                window = now;
            }
        }
    }

    /**
     * Sends one mode-01 request for the given PIDs and stores every value found.
     * Returns how many values were decoded. A PID that keeps failing is skipped for 30 s, never for good.
     */
    private static int request(InputStream in, OutputStream out, int[] pids, int useMode) throws IOException {
        StringBuilder c = new StringBuilder("01");
        for (int p : pids) c.append(String.format(Locale.US, "%02X", p));
        if (useMode == 1 && pids.length == 1) c.append('1'); // "expect one reply": no waiting for the timeout
        String r = cmd(in, out, c.toString(), 3000);
        String up = r.toUpperCase(Locale.US);
        if (up.contains("STOPPED") || up.contains("UNABLE") || up.contains("CAN ERROR") || up.contains("BUS ERROR")) {
            throw new IOException("ELM327: " + r.trim());
        }
        long now = System.currentTimeMillis();
        int got = parse(r, pids, now);
        for (int p : pids) {
            if (now - lastSeen[p] < 100) {
                fails[p] = 0;
            } else if (++fails[p] >= 3) {
                skipUntil[p] = now + 30000;
                fails[p] = 0;
            }
        }
        return got;
    }

    private static final long[] lastSeen = new long[0x61];

    /** Parses single- or multi-frame replies (headers and spaces off). */
    static int parse(String r, int[] asked, long now) {
        String[] lines = r.toUpperCase(Locale.US).replace("SEARCHING...", "").split("[\\r\\n]+");
        StringBuilder hex = new StringBuilder();
        int total = -1;
        boolean multi = false;
        for (String line : lines) {
            String l = line.replaceAll("[\\s>]", "");
            if (l.isEmpty()) continue;
            if (!multi && hex.length() == 0 && l.matches("[0-9A-F]{3}")) { total = Integer.parseInt(l, 16); continue; }
            if (l.matches("[0-9A-F]:[0-9A-F]+")) {
                if (l.charAt(0) == '0' && hex.length() > 0) break; // frame 0 again = a second module answering
                multi = true;
                hex.append(l.substring(2));
                continue;
            }
            if (l.matches("[0-9A-F]+")) {
                if (hex.length() == 0) hex.append(l);
                else if (!multi) break; // a second ECU answering: keep the first answer only
            }
        }
        String h = hex.toString();
        if (total > 0 && h.length() > total * 2) h = h.substring(0, total * 2);
        int i = h.indexOf("41");
        if (i < 0) return 0;
        int pos = i + 2, got = 0;
        while (pos + 2 <= h.length()) {
            int pid = Integer.parseInt(h.substring(pos, pos + 2), 16);
            boolean wanted = false;
            for (int a : asked) if (a == pid) wanted = true;
            if (!wanted) break;
            int n = len(pid);
            if (pos + 2 + n * 2 > h.length()) break;
            int[] b = new int[n];
            StringBuilder raw = new StringBuilder();
            for (int k = 0; k < n; k++) {
                b[k] = Integer.parseInt(h.substring(pos + 2 + k * 2, pos + 4 + k * 2), 16);
                raw.append(k > 0 ? " " : "").append(String.format("%02X", b[k]));
            }
            pos += 2 + n * 2;
            double v = decode(pid, b);
            if (Double.isNaN(v) || !plausible(pid, v)) continue;
            if (pid < lastSeen.length) lastSeen[pid] = now;
            CarState.onObd(pid, v, now);
            LoggerService.logObd(pid, raw.toString(), v);
            got++;
        }
        return got;
    }

    /** Rejects values no running engine can have (e.g. 0.34 V from a mixed-up reply). */
    static boolean plausible(int pid, double v) {
        switch (pid) {
            case 0x04: case 0x11: return v >= 0 && v <= 100;
            case 0x05: return v >= -40 && v <= 140;
            case 0x0F: return v >= -40 && v <= 120;
            case 0x06: case 0x07: return v >= -50 && v <= 50;
            case 0x0B: return v >= 10 && v <= 255;
            case 0x0C: return v >= 0 && v <= 9000;
            case 0x0E: return v >= -30 && v <= 60;
            case 0x10: return v >= 0 && v <= 300;
            case 0x42: return v >= 8 && v <= 17;
            default: return true;
        }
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
            Arrays.sort(out, new java.util.Comparator<String>() {
                @Override public int compare(String x, String y) {
                    boolean ox = ELM_NAME.matcher(x).matches(), oy = ELM_NAME.matcher(y).matches();
                    if (ox != oy) return ox ? -1 : 1; // OBD adapters first
                    return x.compareToIgnoreCase(y);
                }
            });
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
