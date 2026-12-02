package th.civic.canlogger;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    private static final Pattern PORT_OK = Pattern.compile("^/dev/[A-Za-z0-9_]+$");

    private TextView probeText, stats, types, recent, obdStatus;
    private Spinner obdDevice;
    private String[] obdList = new String[0];
    private Spinner mode;
    private EditText port, baud;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            refresh();
            handler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        ((TextView) findViewById(R.id.deviceInfo)).setText(Probe.deviceSummary());
        probeText = findViewById(R.id.probeText);
        stats = findViewById(R.id.stats);
        types = findViewById(R.id.types);
        recent = findViewById(R.id.recent);
        mode = findViewById(R.id.mode);
        port = findViewById(R.id.port);
        baud = findViewById(R.id.baud);

        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, new String[]{
                "Serial port (ไม่ใช้ root)",
                "Serial port (ใช้ root)",
                "Logcat — อ่านจากแอป canbus ของจอ (ต้อง root หรือสิทธิ์ READ_LOGS)"
        });
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        mode.setAdapter(adapter);
        android.content.SharedPreferences prefs = getSharedPreferences("cfg", MODE_PRIVATE);
        mode.setSelection(prefs.getInt("mode", LoggerService.MODE_LOGCAT));
        port.setText(prefs.getString("port", "/dev/ttyS2"));
        baud.setText(String.valueOf(prefs.getInt("baud", 0)));

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }

        findViewById(R.id.btnProbe).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { probe((Button) v); }
        });
        obdStatus = findViewById(R.id.obdStatus);
        obdDevice = findViewById(R.id.obdDevice);
        loadObdDevices();
        findViewById(R.id.btnObd).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                int i = obdDevice.getSelectedItemPosition();
                if (i < 0 || i >= obdList.length) {
                    toast("ไม่มีอุปกรณ์ที่จับคู่ไว้");
                    return;
                }
                String mac = obdList[i].substring(obdList[i].lastIndexOf('|') + 1).trim();
                getSharedPreferences("cfg", MODE_PRIVATE).edit().putString("obd_mac", mac).apply();
                ObdClient.restart(MainActivity.this);
                toast("กำลังเชื่อมต่อ " + obdList[i]);
            }
        });
        findViewById(R.id.btnPortTest).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (LoggerState.running) {
                    toast("หยุดบันทึกก่อน แล้วค่อยทดสอบพอร์ต");
                    return;
                }
                runDiag((Button) v, "กำลังทดสอบพอร์ต… ประมาณ 15 วินาที (ระหว่างนี้ปุ่มพวงมาลัยอาจไม่ตอบสนอง)", 0);
            }
        });
        findViewById(R.id.btnLogcatDump).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                runDiag((Button) v, "กำลังดึง logcat…", 1);
            }
        });
        findViewById(R.id.btnStart).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { start(); }
        });
        findViewById(R.id.btnStop).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { stopService(new Intent(MainActivity.this, LoggerService.class)); }
        });
        findViewById(R.id.btnMark).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean ok = LoggerService.mark("pin");
                toast(ok ? "ปักหมุดแล้ว #" + LoggerState.marks.get() : "ยังไม่ได้เริ่มบันทึก");
            }
        });
        findViewById(R.id.btnShare).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { share(); }
        });
        findViewById(R.id.btnSave).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { saveToDownloads(); }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadObdDevices();
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(tick);
        super.onPause();
    }

    private void probe(final Button btn) {
        btn.setEnabled(false);
        probeText.setText("กำลังตรวจ… (ถ้ามีหน้าต่างขอสิทธิ์ root ให้กดอนุญาต)");
        new Thread(new Runnable() {
            @Override public void run() {
                final String report = Probe.run(MainActivity.this);
                final boolean root = report.contains("Root: มี");
                final boolean logs = Probe.canReadLogs(MainActivity.this);
                try {
                    FileOutputStream out = new FileOutputStream(new File(getExternalFilesDir(null), "device_report.txt"));
                    out.write(report.getBytes("UTF-8"));
                    out.close();
                } catch (Exception ignored) { }
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        String hint = "";
                        if (!root && !logs) {
                            hint = "\nไม่มี root: ลองโหมด Serial (ไม่ใช้ root) ก่อน ถ้าไม่ได้ข้อมูล ให้สิทธิ์อ่าน log ผ่าน ADB:\n"
                                    + "adb shell pm grant th.civic.canlogger android.permission.READ_LOGS\nแล้วใช้โหมด Logcat\n";
                        }
                        probeText.setText(report + hint);
                        if (Probe.suggestedPort != null) port.setText(Probe.suggestedPort);
                        if (root) mode.setSelection(LoggerService.MODE_PORT_ROOT);
                        else if (logs) mode.setSelection(LoggerService.MODE_LOGCAT);
                        btn.setEnabled(true);
                    }
                });
            }
        }).start();
    }

    private void loadObdDevices() {
        obdList = ObdClient.bondedList();
        String[] shown = obdList.length == 0 ? new String[]{"(ยังไม่มีอุปกรณ์ที่จับคู่)"} : obdList;
        ArrayAdapter<String> a = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, shown);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        obdDevice.setAdapter(a);
        String mac = getSharedPreferences("cfg", MODE_PRIVATE).getString("obd_mac", null);
        for (int i = 0; i < obdList.length; i++) {
            if (mac != null && obdList[i].endsWith(mac)) obdDevice.setSelection(i);
        }
    }

    private void runDiag(final Button btn, String waiting, final int which) {
        btn.setEnabled(false);
        probeText.setText(waiting);
        new Thread(new Runnable() {
            @Override public void run() {
                final String r = which == 0 ? Diag.portTest(MainActivity.this, 3000) : Diag.logcatDump(MainActivity.this);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        probeText.setText(r + "\nกด 'ส่งไฟล์' เพื่อส่งผลนี้พร้อมไฟล์ดิบ");
                        btn.setEnabled(true);
                    }
                });
            }
        }).start();
    }

    private void start() {
        if (LoggerState.running) {
            toast("กำลังบันทึกอยู่แล้ว");
            return;
        }
        int m = mode.getSelectedItemPosition();
        String p = port.getText().toString().trim();
        if (m != LoggerService.MODE_LOGCAT && !PORT_OK.matcher(p).matches()) {
            toast("ชื่อพอร์ตไม่ถูกต้อง เช่น /dev/ttyS3");
            return;
        }
        int b = 0;
        try { b = Integer.parseInt(baud.getText().toString().trim()); } catch (NumberFormatException ignored) { }
        getSharedPreferences("cfg", MODE_PRIVATE).edit()
                .putInt("mode", m).putString("port", p).putInt("baud", b).apply();
        Intent i = new Intent(this, LoggerService.class)
                .putExtra(LoggerService.EXTRA_MODE, m)
                .putExtra(LoggerService.EXTRA_PORT, p)
                .putExtra(LoggerService.EXTRA_BAUD, b);
        startForegroundService(i);
    }

    private File zipLatest() {
        File dir = LoggerState.sessionDir;
        if (LoggerState.running) toast("ยังบันทึกอยู่ ไฟล์จะมีข้อมูลถึงตอนนี้");
        try {
            return FileUtil.zipSession(this, dir);
        } catch (Exception e) {
            toast("สร้างไฟล์ zip ไม่ได้: " + e.getMessage());
            return null;
        }
    }

    private void share() {
        File zip = zipLatest();
        if (zip == null) return;
        Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".files", zip);
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType("application/zip")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(send, "ส่งไฟล์บันทึก"));
        } catch (Exception e) {
            toast("ไม่มีแอปสำหรับส่งไฟล์ ลองปุ่ม 'บันทึกลง Download'");
        }
    }

    private void saveToDownloads() {
        File zip = zipLatest();
        if (zip == null) return;
        try {
            toast("บันทึกแล้ว: " + FileUtil.saveToDownloads(this, zip));
        } catch (Exception e) {
            toast("บันทึกไม่ได้: " + e.getMessage());
        }
    }

    private void refresh() {
        long now = System.currentTimeMillis();
        StringBuilder sb = new StringBuilder();
        sb.append("สถานะ: ").append(LoggerState.status).append('\n');
        if (LoggerState.startMs > 0) {
            long sec = (now - LoggerState.startMs) / 1000;
            if (LoggerState.running) {
                sb.append(String.format("เวลา %02d:%02d:%02d · ", sec / 3600, (sec / 60) % 60, sec % 60));
            }
            sb.append("ข้อมูล ").append(LoggerState.bytes.get()).append(" ไบต์ · เฟรมดี ")
              .append(LoggerState.frames.get()).append(" · checksum ผิด ").append(LoggerState.bad.get())
              .append(" · ACK ").append(LoggerState.acks.get())
              .append(" · ไบต์อื่น ").append(LoggerState.junk.get())
              .append(" · หมุด ").append(LoggerState.marks.get());
        }
        stats.setText(sb.toString());
        obdStatus.setText(ObdClient.status + (ObdClient.connected ? " · " + ObdClient.readsPerSec + " ค่า/วิ" : ""));
        types.setText(LoggerState.typesText(now));
        recent.setText(LoggerState.recentText());
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
