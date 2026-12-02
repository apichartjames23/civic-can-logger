package th.civic.canlogger;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicLong;

/** Live state shared between the logging service and the screen. */
public class LoggerState {

    public static class TypeStat {
        public long count;
        public String last = "";
        public long changedAt;
    }

    public static volatile boolean running;
    public static volatile String status = "พร้อม";
    public static volatile long startMs;
    public static volatile File sessionDir;

    public static final AtomicLong bytes = new AtomicLong();
    public static final AtomicLong frames = new AtomicLong();
    public static final AtomicLong bad = new AtomicLong();
    public static final AtomicLong acks = new AtomicLong();
    public static final AtomicLong junk = new AtomicLong();
    public static final AtomicLong marks = new AtomicLong();

    private static final Map<String, TypeStat> types = new TreeMap<>();
    private static final ArrayDeque<String> recent = new ArrayDeque<>();

    public static void reset() {
        bytes.set(0);
        frames.set(0);
        bad.set(0);
        acks.set(0);
        junk.set(0);
        marks.set(0);
        synchronized (types) { types.clear(); }
        synchronized (recent) { recent.clear(); }
    }

    public static void onFrame(String dir, int type, String dataHex, long now) {
        String key = dir + " " + String.format("%02X", type);
        // 0x7D carries several kinds of data; its first data byte says which, so list each kind on its own.
        if (type == 0x7D && dataHex.length() >= 2) key += "." + dataHex.substring(0, 2);
        synchronized (types) {
            TypeStat s = types.get(key);
            if (s == null) {
                s = new TypeStat();
                types.put(key, s);
                s.changedAt = now;
            } else if (!s.last.equals(dataHex)) {
                s.changedAt = now;
            }
            s.count++;
            s.last = dataHex;
        }
    }

    public static void addRecent(String line) {
        synchronized (recent) {
            recent.addFirst(line);
            while (recent.size() > 40) recent.removeLast();
        }
    }

    public static String typesText(long now) {
        StringBuilder sb = new StringBuilder();
        synchronized (types) {
            for (Map.Entry<String, TypeStat> e : types.entrySet()) {
                TypeStat s = e.getValue();
                boolean fresh = now - s.changedAt < 2000;
                sb.append(fresh ? "● " : "  ")
                  .append(e.getKey())
                  .append(String.format("  ×%-6d ", s.count))
                  .append(s.last.length() > 50 ? s.last.substring(0, 50) + " …" : s.last)
                  .append('\n');
            }
        }
        return sb.toString();
    }

    public static String recentText() {
        List<String> copy;
        synchronized (recent) { copy = new ArrayList<>(recent); }
        StringBuilder sb = new StringBuilder();
        for (String s : copy) sb.append(s).append('\n');
        return sb.toString();
    }
}
