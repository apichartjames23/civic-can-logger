package th.civic.canlogger;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.content.Intent;
import android.os.IBinder;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Runs in the foreground so logging carries on while YouTube or another app is open. */
public class LoggerService extends Service {

    public static final String EXTRA_MODE = "mode";
    public static final String EXTRA_PORT = "port";
    public static final String EXTRA_BAUD = "baud";
    public static final int MODE_PORT = 0;
    public static final int MODE_PORT_ROOT = 1;
    public static final int MODE_LOGCAT = 2;

    private static final String CHANNEL = "logger";
    private static volatile LoggerService instance;

    private final Object writeLock = new Object();
    private Thread worker;
    private volatile Process proc;
    private volatile boolean stopping;
    private BufferedWriter csv;
    private OutputStream raw;
    private BufferedWriter textLog;
    private long lastFlush;
    private final SimpleDateFormat isoFmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US);

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(1, buildNotification());
        registerSleepWatch();
        if (intent == null || LoggerState.running) return START_NOT_STICKY;
        sleptMode = -1; // a start by hand or at boot clears any pause from sleep
        startSession(intent.getIntExtra(EXTRA_MODE, MODE_PORT), intent.getStringExtra(EXTRA_PORT),
                intent.getIntExtra(EXTRA_BAUD, 0));
        return START_NOT_STICKY;
    }

    private void startSession(final int mode, final String port, final int baud) {
        LoggerState.reset();
        LoggerState.running = true;
        LoggerState.startMs = System.currentTimeMillis();
        stopping = false;
        ObdClient.start(this); // also when the app was started at boot without the screen
        worker = new Thread(new Runnable() {
            @Override public void run() { work(mode, port, baud); }
        }, "can-logger");
        worker.start();
    }

    /** Closes the current drive: GPS off, logcat reader stopped, files closed. */
    private void endSession() {
        stopping = true;
        TripRecorder.stop();
        Process p = proc;
        if (p != null) p.destroy();
        if (worker != null) {
            try { worker.join(2000); } catch (InterruptedException ignored) { }
        }
        worker = null;
        proc = null;
        closeFiles();
        LoggerState.running = false;
        String st = LoggerState.status;
        if (!st.startsWith("ผิดพลาด") && !st.startsWith("ไม่ได้ข้อมูล") && !st.startsWith("การอ่าน")) {
            LoggerState.status = "หยุดแล้ว · ไฟล์อยู่ใน " + (LoggerState.sessionDir == null ? "-" : LoggerState.sessionDir.getName());
        }
    }

    // ----- engine off (head unit goes to sleep) / engine on (wakes up)

    private int sleptMode = -1;
    private String sleptPort;
    private int sleptBaud;
    private BroadcastReceiver sleepWatch;

    private void registerSleepWatch() {
        if (sleepWatch != null) return;
        sleepWatch = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                if (Intent.ACTION_SCREEN_OFF.equals(i.getAction())) onSleep();
                else onWake();
            }
        };
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_USER_PRESENT);
        registerReceiver(sleepWatch, f);
    }

    private void onSleep() {
        ObdClient.stop(); // let the ELM327 go idle
        if (!LoggerState.running) return;
        android.content.SharedPreferences p = getSharedPreferences("cfg", MODE_PRIVATE);
        sleptMode = p.getInt("mode", MODE_LOGCAT);
        sleptPort = p.getString("port", "/dev/ttyS2");
        sleptBaud = p.getInt("baud", 0);
        endSession();
        LoggerState.status = "พักอยู่ (จอปิด) · จะเริ่มทริปใหม่เมื่อสตาร์ทรถ";
    }

    private void onWake() {
        if (sleptMode < 0 || LoggerState.running) return;
        final int m = sleptMode;
        sleptMode = -1;
        startSession(m, sleptPort, sleptBaud);
        // the old Bluetooth thread may still be closing; wait for it off the main thread
        new Thread(new Runnable() {
            @Override public void run() { ObdClient.startFresh(LoggerService.this); }
        }, "obd-wake").start();
    }

    @Override
    public void onDestroy() {
        if (sleepWatch != null) {
            try { unregisterReceiver(sleepWatch); } catch (IllegalArgumentException ignored) { }
            sleepWatch = null;
        }
        endSession();
        instance = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    /** Starts logging with the settings last used on the Logger screen (default: logcat). */
    public static void startWithSavedSettings(android.content.Context c) {
        if (LoggerState.running) return;
        android.content.SharedPreferences p = c.getSharedPreferences("cfg", MODE_PRIVATE);
        Intent i = new Intent(c, LoggerService.class)
                .putExtra(EXTRA_MODE, p.getInt("mode", MODE_LOGCAT))
                .putExtra(EXTRA_PORT, p.getString("port", "/dev/ttyS2"))
                .putExtra(EXTRA_BAUD, p.getInt("baud", 0));
        c.startForegroundService(i);
    }

    /** Writes one OBD reading to the CSV (source "obd", type = PID, note = decoded value). */
    public static void logObd(int pid, String rawHex, double value) {
        LoggerService s = instance;
        if (s == null || !LoggerState.running) return;
        s.writeRow("obd", "obd", pid, rawHex, "1", String.format(Locale.US, "%.2f", value));
    }

    /** Writes a marker row; called from the screen's "ปักหมุด" button. */
    public static boolean mark(String note) {
        LoggerService s = instance;
        if (s == null || !LoggerState.running) return false;
        long n = LoggerState.marks.incrementAndGet();
        s.writeRow("app", "MARK", -1, "", "", "#" + n + " " + note);
        LoggerState.addRecent(time() + "  ★ ปักหมุด #" + n);
        return true;
    }

    // ---------------------------------------------------------------------

    private void work(int mode, String port, int baud) {
        try {
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            File dir = new File(getExternalFilesDir(null), "session_" + stamp);
            if (!dir.mkdirs() && !dir.isDirectory()) throw new IOException("สร้างโฟลเดอร์ไม่ได้: " + dir);
            LoggerState.sessionDir = dir;
            TripRecorder.start(this, dir); // GPS track of this drive

            csv = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(new File(dir, "frames.csv")), "UTF-8"));
            csv.write("time,t_ms,source,dir,type,len,data,chk_ok,note\n");

            BufferedWriter info = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(new File(dir, "info.txt")), "UTF-8"));
            info.write("start: " + isoFmt.format(new Date()) + "\n");
            info.write("mode: " + modeName(mode) + "\nport: " + port + "\nbaud: " + (baud > 0 ? baud : "ไม่เปลี่ยน") + "\n\n");
            info.write(Probe.deviceSummary());
            info.close();

            String[] cmd;
            if (mode == MODE_LOGCAT) {
                textLog = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(new File(dir, "logcat_frames.txt")), "UTF-8"));
                cmd = Probe.canReadLogs(this)
                        ? new String[]{"logcat", "-v", "time"}
                        : new String[]{"su", "-c", "logcat -v time"};
            } else {
                raw = new FileOutputStream(new File(dir, "raw.bin"));
                String sh = (baud > 0 ? "stty -F " + port + " " + baud + " raw -echo 2>/dev/null; " : "") + "exec cat " + port;
                cmd = mode == MODE_PORT_ROOT ? new String[]{"su", "-c", sh} : new String[]{"sh", "-c", sh};
            }

            LoggerState.status = "กำลังบันทึก · " + modeName(mode) + (mode == MODE_LOGCAT ? "" : " · " + port);
            proc = new ProcessBuilder(cmd).start();
            final StringBuilder err = new StringBuilder();
            final InputStream errStream = proc.getErrorStream();
            new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        BufferedReader r = new BufferedReader(new InputStreamReader(errStream));
                        String l;
                        while ((l = r.readLine()) != null) {
                            synchronized (err) { if (err.length() < 500) err.append(l).append(' '); }
                        }
                    } catch (IOException ignored) { }
                }
            }).start();

            if (mode == MODE_LOGCAT) readLogcat(proc.getInputStream());
            else readPort(proc.getInputStream());

            if (!stopping) {
                String e;
                synchronized (err) { e = err.toString().trim(); }
                if (LoggerState.bytes.get() == 0 && LoggerState.frames.get() == 0) {
                    LoggerState.status = "ไม่ได้ข้อมูล: " + (e.isEmpty() ? "คำสั่งจบเอง (อาจไม่มีสิทธิ์อ่านพอร์ต)" : e);
                } else {
                    LoggerState.status = "การอ่านข้อมูลหยุดเอง " + e;
                }
            }
        } catch (Exception e) {
            if (!stopping) LoggerState.status = "ผิดพลาด: " + e.getMessage();
        } finally {
            flush(true);
            if (!stopping) stopSelf();
        }
    }

    private void readPort(InputStream in) throws IOException {
        RaiseParser parser = new RaiseParser(new RaiseParser.Listener() {
            @Override public void onFrame(int type, byte[] data, boolean ok) {
                recordFrame("uart", "rx", type, data, ok);
            }
            @Override public void onAck(int b) { LoggerState.acks.incrementAndGet(); }
            @Override public void onJunk(int b) { LoggerState.junk.incrementAndGet(); }
        });
        byte[] buf = new byte[4096];
        int n;
        while (!stopping && (n = in.read(buf)) > 0) {
            synchronized (writeLock) { raw.write(buf, 0, n); }
            LoggerState.bytes.addAndGet(n);
            parser.feed(buf, n);
            flush(false);
        }
    }

    private void readLogcat(InputStream in) throws IOException {
        BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        String line;
        while (!stopping && (line = r.readLine()) != null) {
            LoggerState.bytes.addAndGet(line.length() + 1);
            List<RaiseParser.TextFrame> found = RaiseParser.findInText(line);
            if (found.isEmpty()) continue;
            synchronized (writeLock) { textLog.write(line); textLog.write('\n'); }
            for (RaiseParser.TextFrame f : found) {
                if (f.data == null) {
                    writeRow("logcat", f.dir, f.type, "", "", "partial: " + f.hex);
                } else {
                    recordFrame("logcat", f.dir, f.type, f.data, f.ok);
                }
            }
            flush(false);
        }
    }

    private void recordFrame(String source, String dir, int type, byte[] data, boolean ok) {
        long now = System.currentTimeMillis();
        String hex = RaiseParser.hex(data);
        if (ok) {
            LoggerState.frames.incrementAndGet();
            CarState.onFrame(dir, type, data);
        } else {
            LoggerState.bad.incrementAndGet();
        }
        LoggerState.onFrame(dir, type, hex, now);
        writeRow(source, dir, type, hex, ok ? "1" : "0", "");
        LoggerState.addRecent(time() + "  " + dir + "  2E " + String.format("%02X %02X", type, data.length)
                + (data.length > 0 ? " " + hex : "") + (ok ? "" : "  ✗chk"));
    }

    private void writeRow(String source, String dir, int type, String hex, String ok, String note) {
        long now = System.currentTimeMillis();
        String typeStr = type < 0 ? "" : String.format("%02X", type);
        String len = hex.isEmpty() ? (type < 0 ? "" : "0") : String.valueOf((hex.length() + 1) / 3);
        String row = isoFmt.format(new Date(now)) + "," + (now - LoggerState.startMs) + "," + source + "," + dir + ","
                + typeStr + "," + len + "," + hex + "," + ok + "," + note.replace(',', ';') + "\n";
        synchronized (writeLock) {
            try {
                if (csv != null) csv.write(row);
            } catch (IOException ignored) { }
        }
    }

    private void flush(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastFlush < 1000) return;
        lastFlush = now;
        synchronized (writeLock) {
            try {
                if (csv != null) csv.flush();
                if (raw != null) raw.flush();
                if (textLog != null) textLog.flush();
            } catch (IOException ignored) { }
        }
    }

    private void closeFiles() {
        synchronized (writeLock) {
            try { if (csv != null) csv.close(); } catch (IOException ignored) { }
            try { if (raw != null) raw.close(); } catch (IOException ignored) { }
            try { if (textLog != null) textLog.close(); } catch (IOException ignored) { }
            csv = null;
            raw = null;
            textLog = null;
        }
    }

    private static String time() {
        return new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date());
    }

    static String modeName(int mode) {
        switch (mode) {
            case MODE_PORT_ROOT: return "Serial (root)";
            case MODE_LOGCAT: return "Logcat";
            default: return "Serial";
        }
    }

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "CAN Logger", NotificationManager.IMPORTANCE_LOW));
        PendingIntent pi = PendingIntent.getActivity(this, 0, new Intent(this, DashboardActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("CAN Logger กำลังบันทึก")
                .setContentText("แตะเพื่อเปิดหน้าจอ")
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }
}
