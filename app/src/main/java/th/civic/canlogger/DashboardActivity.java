package th.civic.canlogger;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Split screen: YouTube on the left, car data on the right. Logging runs in the background. */
public class DashboardActivity extends Activity {

    private static final String YT_HOME = "https://m.youtube.com/";
    private static final int TURN_ON = 0xFF3DDC97;
    private static final int TURN_OFF = 0xFF232A32;

    private WebView yt;
    private TextView clock, status, speed, rpmText, turnL, turnR, launch, trip, body, frames, obd;
    private ProgressBar rpmBar;
    private View chart;
    private Button btnRec;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat hhmm = new SimpleDateFormat("HH:mm", Locale.US);

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            refresh();
            handler.postDelayed(this, 250);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_dashboard);

        clock = findViewById(R.id.clock);
        status = findViewById(R.id.status);
        speed = findViewById(R.id.speed);
        rpmText = findViewById(R.id.rpm);
        rpmBar = findViewById(R.id.rpmBar);
        turnL = findViewById(R.id.turnL);
        turnR = findViewById(R.id.turnR);
        launch = findViewById(R.id.launch);
        trip = findViewById(R.id.trip);
        body = findViewById(R.id.body);
        frames = findViewById(R.id.frames);
        obd = findViewById(R.id.obd);
        btnRec = findViewById(R.id.btnRec);
        chart = findViewById(R.id.chart);
        setupYouTube(savedInstanceState);

        findViewById(R.id.btnPin).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean ok = LoggerService.mark("pin");
                Toast.makeText(DashboardActivity.this,
                        ok ? "ปักหมุดแล้ว #" + LoggerState.marks.get() : "ยังไม่ได้บันทึกอยู่",
                        Toast.LENGTH_SHORT).show();
            }
        });
        btnRec.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (LoggerState.running) stopService(new Intent(DashboardActivity.this, LoggerService.class));
                else LoggerService.startWithSavedSettings(DashboardActivity.this);
            }
        });
        findViewById(R.id.btnLogger).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(DashboardActivity.this, MainActivity.class));
            }
        });

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS",
                    "android.permission.BLUETOOTH_CONNECT"}, 1);
        } else if (Build.VERSION.SDK_INT >= 31) {
            requestPermissions(new String[]{"android.permission.BLUETOOTH_CONNECT"}, 1);
        }
        ObdClient.start(this);
        // Record automatically whenever the dashboard is opened.
        LoggerService.startWithSavedSettings(this);
    }

    private void setupYouTube(Bundle saved) {
        yt = findViewById(R.id.youtube);
        WebSettings s = yt.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(yt, true);
        yt.setWebViewClient(new WebViewClient());
        yt.setWebChromeClient(new WebChromeClient());
        if (saved == null || yt.restoreState(saved) == null) yt.loadUrl(YT_HOME);

        findViewById(R.id.ytBack).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (yt.canGoBack()) yt.goBack(); }
        });
        findViewById(R.id.ytHome).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { yt.loadUrl(YT_HOME); }
        });
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        yt.saveState(out);
    }

    @Override
    public void onBackPressed() {
        if (yt.canGoBack()) yt.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        // The WebView is deliberately not paused, so the video keeps playing.
        handler.removeCallbacks(tick);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        yt.destroy();
        super.onDestroy();
    }

    private void refresh() {
        long now = System.currentTimeMillis();
        clock.setText(hhmm.format(new Date(now)));

        // Status line
        StringBuilder st = new StringBuilder();
        boolean live = now - CarState.lastFrameMs < 3000;
        st.append(live ? "CAN ● " + CarState.fps + " เฟรม/วิ" : "CAN ○ ไม่มีข้อมูล");
        if (LoggerState.running) {
            long sec = (now - LoggerState.startMs) / 1000;
            st.append(String.format(Locale.US, "  ·  REC %02d:%02d:%02d", sec / 3600, (sec / 60) % 60, sec % 60));
        } else {
            st.append("  ·  ไม่ได้บันทึก");
        }
        status.setText(st.toString());
        status.setTextColor(live ? 0xFF3DDC97 : 0xFF9AA4B2);
        btnRec.setText(LoggerState.running ? "หยุดบันทึก" : "เริ่มบันทึก ●");

        // Speed and rpm (confirmed)
        double v = CarState.speedKmh;
        speed.setText(v < 0 ? "—" : String.valueOf(Math.round(v)));
        int r = CarState.rpm;
        rpmText.setText(r < 0 ? "— rpm" : String.format(Locale.US, "%,d rpm", r));
        rpmBar.setProgress(Math.max(r, 0));

        // Turn signals: bit 0x10 / 0x08 (which side is which still to confirm)
        boolean blinking = now - CarState.turnSeenMs < 900;
        turnL.setTextColor(blinking && (CarState.turnLastOn & 0x10) != 0 ? TURN_ON : TURN_OFF);
        turnR.setTextColor(blinking && (CarState.turnLastOn & 0x08) != 0 ? TURN_ON : TURN_OFF);

        // Launch timing
        CarState.Launch last = CarState.lastLaunch, best = CarState.bestLaunch;
        if (last == null) {
            launch.setText("รอออกตัวจากหยุดนิ่ง\n(จับ 0-20 / 0-40 / 0-60 km/h)");
        } else {
            launch.setText(String.format(Locale.US,
                    "         ล่าสุด   ดีสุด\n0-20   %6s  %6s\n0-40   %6s  %6s\n0-60   %6s  %6s\nรอบสูงสุด %,d rpm\nคันเร่งสูงสุด %s",
                    CarState.fmt(last.t20), CarState.fmt(best.t20),
                    CarState.fmt(last.t40), CarState.fmt(best.t40),
                    CarState.fmt(last.t60), CarState.fmt(best.t60), last.maxRpm,
                    last.maxThrottle < 0 ? "— (ต้องมี OBD)" : Math.round(last.maxThrottle) + "%"));
        }

        // Fuel / trip
        StringBuilder f = new StringBuilder();
        if (CarState.driveKm >= 0) {
            f.append(String.format(Locale.US, "รอบนี้?     %6.1f km   %5s km/L\n", CarState.driveKm, kmlText(CarState.driveKmL)));
        }
        if (CarState.tripAKm >= 0) {
            f.append(String.format(Locale.US, "Trip A      %6.1f km   %5s km/L\n", CarState.tripAKm, kmlText(CarState.tripAKmL)));
            double[] hk = CarState.histKm, hl = CarState.histKmL;
            if (hk != null) {
                for (int i = 0; i < hk.length; i++) {
                    f.append(String.format(Locale.US, "ก่อนหน้า %d  %6.1f km   %5s km/L\n", i + 1, hk[i], kmlText(hl[i])));
                }
            }
        }
        trip.setText(f.length() == 0 ? "รอข้อมูลน้ำมัน" : f.toString().trim());

        byte[] bd = CarState.body;
        if (bd == null) {
            body.setText("ตัวรถ: —");
        } else {
            String key = CarState.lastKey != null && now - CarState.lastKeyMs < 5000 ? "  ·  ปุ่ม " + CarState.lastKey : "";
            body.setText("ไฟหน้า " + (CarState.headlights() ? "เปิด" : "ปิด")
                    + "  ·  เข็มขัด " + (CarState.seatbelt() ? "คาด" : "ไม่คาด") + "?"
                    + "  ·  ประตู " + (CarState.doorOpen() ? "เปิด" : "ปิด") + "?"
                    + key + "   [24: " + RaiseParser.hex(bd) + "]");
        }
        obd.setText(obdText());
        chart.invalidate();
        frames.setText(LoggerState.typesText(now));
    }

    private static String obdText() {
        StringBuilder sb = new StringBuilder(ObdClient.status);
        if (ObdClient.connected) sb.append("  ·  ").append(ObdClient.readsPerSec).append(" ค่า/วิ");
        sb.append('\n')
          .append(String.format(Locale.US, "คันเร่ง %5s   ภาระ %5s   น้ำ %5s\n",
                  v(0x11, "%.0f%%"), v(0x04, "%.0f%%"), v(0x05, "%.0f°C")))
          .append(String.format(Locale.US, "อากาศเข้า %4s   STFT %6s   LTFT %6s\n",
                  v(0x0F, "%.0f°C"), v(0x06, "%+.1f%%"), v(0x07, "%+.1f%%")))
          .append(String.format(Locale.US, "MAP %7s   MAF %9s   จุดระเบิด %5s   แบต %6s",
                  v(0x0B, "%.0fkPa"), v(0x10, "%.1fg/s"), v(0x0E, "%.0f°"), v(0x42, "%.1fV")));
        return sb.toString();
    }

    private static String v(int pid, String fmt) {
        double x = CarState.obd(pid);
        return Double.isNaN(x) ? "—" : String.format(Locale.US, fmt, x);
    }

    private static String kmlText(double v) {
        return v < 0 ? "—" : String.format(Locale.US, "%.1f", v);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
