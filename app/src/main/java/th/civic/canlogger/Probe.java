package th.civic.canlogger;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

/** Checks the head unit: Android version, root, serial ports and which process holds them. */
public class Probe {

    public static volatile String suggestedPort;

    private static final String[] PORT_PREFIXES = {
            "ttyS", "ttyMT", "ttyHS", "ttyMSM", "ttyUSB", "ttyACM", "ttyAMA",
            "ttyFIQ", "ttySAC", "ttyWCH", "ttyGS", "ttyHSL", "ttyBT"
    };

    public static String deviceSummary() {
        StringBuilder sb = new StringBuilder();
        sb.append("Android ").append(Build.VERSION.RELEASE)
          .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("รุ่น: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        sb.append("Hardware: ").append(Build.HARDWARE).append(" · Board: ").append(Build.BOARD);
        if (Build.VERSION.SDK_INT >= 31) {
            sb.append(" · SoC: ").append(Build.SOC_MANUFACTURER).append(' ').append(Build.SOC_MODEL);
        }
        sb.append('\n');
        return sb.toString();
    }

    public static boolean hasRoot() {
        String out = exec(new String[]{"su", "-c", "id"}, 8000);
        return out.contains("uid=0");
    }

    public static boolean canReadLogs(Context c) {
        return c.checkSelfPermission("android.permission.READ_LOGS") == PackageManager.PERMISSION_GRANTED;
    }

    public static String run(Context c) {
        StringBuilder sb = new StringBuilder();
        sb.append("=== เครื่อง ===\n").append(deviceSummary());
        sb.append("Fingerprint: ").append(Build.FINGERPRINT).append('\n');

        boolean root = hasRoot();
        sb.append("\n=== สิทธิ์ ===\n");
        sb.append("Root: ").append(root ? "มี" : "ไม่มี").append('\n');
        sb.append("READ_LOGS: ").append(canReadLogs(c) ? "ได้รับแล้ว" : "ยังไม่ได้").append('\n');

        sb.append("\n=== พอร์ต serial (อ่าน/เขียนได้จากแอปนี้หรือไม่) ===\n");
        File[] devs = new File("/dev").listFiles();
        String firstOpenable = null;
        if (devs != null) {
            Arrays.sort(devs);
            for (File f : devs) {
                String n = f.getName();
                for (String p : PORT_PREFIXES) {
                    if (n.startsWith(p)) {
                        boolean r = f.canRead(), w = f.canWrite();
                        sb.append(f.getPath()).append("  read=").append(r ? "Y" : "n")
                          .append(" write=").append(w ? "Y" : "n").append('\n');
                        if (r && firstOpenable == null && !n.startsWith("ttyGS")) firstOpenable = f.getPath();
                        break;
                    }
                }
            }
        }

        String holder = null;
        if (root) {
            sb.append("\n=== โปรเซสที่เปิดพอร์ตอยู่ ===\n");
            String script =
                    "for p in /proc/[0-9]*; do for f in $p/fd/*; do " +
                    "l=$(readlink $f 2>/dev/null); case \"$l\" in /dev/tty*) " +
                    "echo \"$(tr '\\0' ' ' < $p/cmdline 2>/dev/null) -> $l\";; esac; done; done | sort -u";
            String out = exec(new String[]{"su", "-c", script}, 20000);
            sb.append(out.isEmpty() ? "(ไม่พบ)\n" : out);
            for (String line : out.split("\n")) {
                int i = line.lastIndexOf("-> /dev/");
                if (i < 0) continue;
                String port = line.substring(i + 3).trim();
                if (port.contains("ttyGS") || port.contains("console")) continue;
                String lower = line.toLowerCase();
                if (lower.contains("can") || lower.contains("mcu") || lower.contains("car")) {
                    holder = port;
                    break;
                }
                if (holder == null) holder = port;
            }
        }

        sb.append("\n=== System properties ที่เกี่ยวกับ can/mcu ===\n");
        String props = exec(new String[]{"sh", "-c", "getprop | grep -i -E 'can|mcu|uart|tty|car' | head -60"}, 8000);
        sb.append(props.isEmpty() ? "(ไม่พบ)\n" : props);

        sb.append('\n').append(Diag.vendorPackages());

        suggestedPort = holder != null ? holder : firstOpenable;
        sb.append("\nพอร์ตที่แนะนำ: ").append(suggestedPort == null ? "-" : suggestedPort).append('\n');
        return sb.toString();
    }

    /** Runs a command, returns stdout+stderr, gives up after timeoutMs. */
    public static String exec(String[] cmd, long timeoutMs) {
        try {
            final Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            final ByteArrayOutputStream bos = new ByteArrayOutputStream();
            Thread reader = new Thread(new Runnable() {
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
            reader.start();
            if (!p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) p.destroy();
            reader.join(1000);
            synchronized (bos) { return bos.toString("UTF-8"); }
        } catch (Exception e) {
            return "";
        }
    }
}
