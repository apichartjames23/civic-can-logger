package th.civic.canlogger;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Tools for finding where the CAN box data flows on this head unit. */
public class Diag {

    // ------------------------------------------------------------------ ports

    /** Reads each readable /dev/ttyS* for a few seconds and counts valid Raise frames. */
    public static String portTest(Context c, long msPerPort) {
        StringBuilder sb = new StringBuilder("=== ทดสอบพอร์ต (" + msPerPort / 1000 + " วิ/พอร์ต) ===\n");
        File[] devs = new File("/dev").listFiles();
        if (devs == null) return sb.append("อ่าน /dev ไม่ได้\n").toString();
        Arrays.sort(devs);
        File out = FileUtil.diagDir(c);
        boolean any = false;
        for (File f : devs) {
            String n = f.getName();
            if (!n.startsWith("ttyS") && !n.startsWith("ttyUSB") && !n.startsWith("ttyACM")) continue;
            if (!f.canRead()) continue;
            any = true;
            byte[] data = sample(f.getPath(), msPerPort);
            try {
                FileOutputStream fo = new FileOutputStream(new File(out, "port_" + n + ".bin"));
                fo.write(data);
                fo.close();
            } catch (Exception ignored) { }

            final int[] ok = {0}, bad = {0}, ack = {0};
            final TreeMap<String, Integer> types = new TreeMap<>();
            RaiseParser p = new RaiseParser(new RaiseParser.Listener() {
                @Override public void onFrame(int type, byte[] d, boolean good) {
                    if (good) {
                        ok[0]++;
                        String k = String.format("%02X", type);
                        Integer v = types.get(k);
                        types.put(k, v == null ? 1 : v + 1);
                    } else bad[0]++;
                }
                @Override public void onAck(int b) { ack[0]++; }
                @Override public void onJunk(int b) { }
            });
            p.feed(data, data.length);

            sb.append('\n').append(f.getPath()).append(": ").append(data.length).append(" ไบต์");
            if (data.length > 0) {
                sb.append(" · เฟรม Raise ถูก ").append(ok[0]).append(" ผิด ").append(bad[0]).append(" ACK ").append(ack[0]);
                if (!types.isEmpty()) sb.append("\n  ชนิด: ").append(types);
                int k = Math.min(data.length, 48);
                sb.append("\n  ตัวอย่าง: ").append(RaiseParser.hex(Arrays.copyOf(data, k))).append(data.length > k ? " …" : "");
            }
            sb.append('\n');
        }
        if (!any) sb.append("ไม่มีพอร์ตที่อ่านได้\n");
        sb.append("\nถ้าพอร์ตไหนมี \"เฟรม Raise ถูก\" มากกว่า 0 = กล่อง CAN ต่ออยู่ที่พอร์ตนั้น\n");
        save(c, "port_test.txt", sb.toString());
        return sb.toString();
    }

    /** Reads a port for ms milliseconds via `cat`, then stops it. */
    static byte[] sample(String path, long ms) {
        final ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            final Process p = new ProcessBuilder("sh", "-c", "exec cat " + path).start();
            Thread t = new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        InputStream in = p.getInputStream();
                        byte[] buf = new byte[4096];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            synchronized (bos) { bos.write(buf, 0, n); }
                        }
                    } catch (Exception ignored) { }
                }
            });
            t.start();
            if (!p.waitFor(ms, TimeUnit.MILLISECONDS)) p.destroy();
            t.join(1000);
        } catch (Exception ignored) { }
        synchronized (bos) { return bos.toByteArray(); }
    }

    // ----------------------------------------------------------------- logcat

    private static final Pattern TAG = Pattern.compile("^\\S+\\s+\\S+\\s+[VDIWEF]/([^(:]+)");

    /** Dumps the whole logcat buffer, saves it, and summarises tags and frame-like lines. */
    public static String logcatDump(Context c) {
        StringBuilder sb = new StringBuilder("=== Logcat dump ===\n");
        String cmd = Probe.canReadLogs(c) ? "logcat -d -v time -b main,system,events" : "su -c 'logcat -d -v time'";
        String text = Probe.exec(new String[]{"sh", "-c", cmd}, 20000);
        save(c, "logcat_dump.txt", text);
        String[] lines = text.split("\n");
        sb.append("บรรทัดทั้งหมด: ").append(lines.length).append('\n');

        Map<String, Integer> tags = new HashMap<>();
        List<String> frameLines = new ArrayList<>();
        List<String> canLines = new ArrayList<>();
        for (String l : lines) {
            Matcher m = TAG.matcher(l);
            if (m.find()) {
                String t = m.group(1).trim();
                Integer v = tags.get(t);
                tags.put(t, v == null ? 1 : v + 1);
            }
            if (!RaiseParser.findInText(l).isEmpty() && frameLines.size() < 15) frameLines.add(l);
            String low = l.toLowerCase();
            if ((low.contains("can") && (low.contains("rx") || low.contains("tx") || low.contains("box") || low.contains("bus")))
                    || low.contains("mcu") || low.contains("raise")) {
                if (canLines.size() < 25) canLines.add(l);
            }
        }

        List<Map.Entry<String, Integer>> sorted = new ArrayList<>(tags.entrySet());
        Collections.sort(sorted, new Comparator<Map.Entry<String, Integer>>() {
            @Override public int compare(Map.Entry<String, Integer> a, Map.Entry<String, Integer> b) {
                return b.getValue() - a.getValue();
            }
        });
        sb.append("\nTag ที่พบบ่อย:\n");
        for (int i = 0; i < Math.min(30, sorted.size()); i++) {
            sb.append(String.format("  %5d  %s\n", sorted.get(i).getValue(), sorted.get(i).getKey()));
        }
        sb.append("\nบรรทัดที่มีเฟรม Raise (2E …): ").append(frameLines.size()).append('\n');
        for (String l : frameLines) sb.append("  ").append(cut(l)).append('\n');
        sb.append("\nบรรทัดที่เกี่ยวกับ can/mcu:\n");
        for (String l : canLines) sb.append("  ").append(cut(l)).append('\n');
        save(c, "logcat_summary.txt", sb.toString());
        return sb.toString();
    }

    // --------------------------------------------------------------- packages

    public static String vendorPackages() {
        String out = Probe.exec(new String[]{"sh", "-c",
                "pm list packages | grep -i -E 'nwd|can|mcu|car|bus|raise|vehicle' | sed 's/package://' | sort | head -60"}, 15000);
        return "=== แอปของจอที่น่าจะเกี่ยวกับ CAN ===\n" + (out.isEmpty() ? "(ไม่พบ)\n" : out);
    }

    // ------------------------------------------------------------------ utils

    private static String cut(String s) {
        return s.length() > 160 ? s.substring(0, 160) + "…" : s;
    }

    static void save(Context c, String name, String text) {
        try {
            FileOutputStream fo = new FileOutputStream(new File(FileUtil.diagDir(c), name));
            fo.write(text.getBytes("UTF-8"));
            fo.close();
        } catch (Exception ignored) { }
    }
}
