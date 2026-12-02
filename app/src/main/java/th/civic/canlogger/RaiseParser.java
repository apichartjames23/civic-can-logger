package th.civic.canlogger;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Raise (RZC) CAN box UART protocol:
 *   0x2E | type | len | data[len] | checksum
 *   checksum = 0xFF - ((type + len + sum(data)) & 0xFF)
 * The receiver answers 0xFF (ACK) or 0xF0 (NACK).
 */
public class RaiseParser {

    public interface Listener {
        void onFrame(int type, byte[] data, boolean ok);
        void onAck(int b);
        void onJunk(int b);
    }

    private static final int S_HEAD = 0, S_TYPE = 1, S_LEN = 2, S_DATA = 3, S_CHK = 4;

    private final Listener listener;
    private int state = S_HEAD;
    private int type, len, idx;
    private byte[] data;

    public RaiseParser(Listener listener) {
        this.listener = listener;
    }

    public void feed(byte[] buf, int n) {
        for (int i = 0; i < n; i++) feed(buf[i] & 0xFF);
    }

    public void feed(int b) {
        switch (state) {
            case S_HEAD:
                if (b == 0x2E) state = S_TYPE;
                else if (b == 0xFF || b == 0xF0) listener.onAck(b);
                else listener.onJunk(b);
                break;
            case S_TYPE:
                type = b;
                state = S_LEN;
                break;
            case S_LEN:
                len = b;
                data = new byte[len];
                idx = 0;
                state = (len == 0) ? S_CHK : S_DATA;
                break;
            case S_DATA:
                data[idx++] = (byte) b;
                if (idx >= len) state = S_CHK;
                break;
            case S_CHK:
                listener.onFrame(type, data, b == checksum(type, data));
                state = S_HEAD;
                break;
            default:
                state = S_HEAD;
        }
    }

    public static int checksum(int type, byte[] data) {
        int s = type + data.length;
        for (byte x : data) s += x & 0xFF;
        return (~s) & 0xFF;
    }

    public static String hex(byte[] d) {
        StringBuilder sb = new StringBuilder(d.length * 3);
        for (int i = 0; i < d.length; i++) {
            if (i > 0) sb.append(' ');
            sb.append(String.format("%02X", d[i] & 0xFF));
        }
        return sb.toString();
    }

    // ---- Frames printed as text, e.g. by the head unit's own canbus app in logcat ----

    /** A frame found in a line of text. data is null when the line holds only part of a frame. */
    public static class TextFrame {
        public String dir;
        public int type;
        public byte[] data;
        public boolean ok;
        public String hex;
    }

    private static final Pattern FRAME_IN_TEXT =
            Pattern.compile("(?<![0-9A-Fa-f])2E((?:[ ,]+[0-9A-Fa-f]{2}(?![0-9A-Fa-f]))+)");

    public static List<TextFrame> findInText(String line) {
        List<TextFrame> out = new ArrayList<>();
        Matcher m = FRAME_IN_TEXT.matcher(line);
        while (m.find()) {
            String[] parts = m.group(1).trim().split("[ ,]+");
            int[] b = new int[parts.length];
            for (int i = 0; i < parts.length; i++) b[i] = Integer.parseInt(parts[i], 16);
            if (b.length < 3) continue;
            TextFrame f = new TextFrame();
            f.type = b[0];
            int len = b[1];
            f.hex = "2E " + m.group(1).trim().replaceAll("[ ,]+", " ").toUpperCase();
            String before = line.substring(0, m.start());
            if (before.contains("->")) f.dir = "tx";
            else if (before.contains("<-")) f.dir = "rx";
            else f.dir = "?";
            if (b.length >= len + 3) {
                f.data = new byte[len];
                for (int i = 0; i < len; i++) f.data[i] = (byte) b[2 + i];
                f.ok = b[2 + len] == checksum(f.type, f.data);
            }
            out.add(f);
        }
        // Hex written without spaces, e.g. "2E240201 00D8" → "2E24020100D8". Kept only when the checksum matches.
        Matcher m2 = FRAME_NO_SPACES.matcher(line);
        while (m2.find()) {
            String h = m2.group(1);
            if (h.length() % 2 != 0) h = h.substring(0, h.length() - 1);
            int n = h.length() / 2;
            int[] b = new int[n];
            for (int i = 0; i < n; i++) b[i] = Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
            int len = b[1];
            if (n < len + 3) continue;
            TextFrame f = new TextFrame();
            f.type = b[0];
            f.data = new byte[len];
            for (int i = 0; i < len; i++) f.data[i] = (byte) b[2 + i];
            f.ok = b[2 + len] == checksum(f.type, f.data);
            if (!f.ok) continue;
            f.hex = "2E " + hex(java.util.Arrays.copyOf(toBytes(b), len + 3));
            String before = line.substring(0, m2.start());
            f.dir = before.contains("->") ? "tx" : before.contains("<-") ? "rx" : "?";
            out.add(f);
        }
        return out;
    }

    private static final Pattern FRAME_NO_SPACES =
            Pattern.compile("(?<![0-9A-Fa-f])2[Ee]([0-9A-Fa-f]{6,})(?![0-9A-Fa-f])");

    private static byte[] toBytes(int[] b) {
        byte[] r = new byte[b.length];
        for (int i = 0; i < b.length; i++) r[i] = (byte) b[i];
        return r;
    }
}
