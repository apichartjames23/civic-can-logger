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
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Split screen: YouTube on the left, car data on the right. Logging runs in the background. */
public class DashboardActivity extends Activity {

    private static final String YT_HOME = "https://m.youtube.com/";
    private static final int ON = 0xFFFFB547;
    private static final int OFF = 0xFF232A32;

    private WebView yt;
    private TextView clock, status, speed, speedNote, doorRaw, fuel, frames;
    private Button btnRec;
    private final TextView[] bits = new TextView[16];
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
        speedNote = findViewById(R.id.speedNote);
        doorRaw = findViewById(R.id.doorRaw);
        fuel = findViewById(R.id.fuel);
        frames = findViewById(R.id.frames);
        btnRec = findViewById(R.id.btnRec);

        buildBitChips((LinearLayout) findViewById(R.id.doorBits0), 0);
        buildBitChips((LinearLayout) findViewById(R.id.doorBits1), 8);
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
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }
        // Record automatically whenever the dashboard is opened.
        LoggerService.startWithSavedSettings(this);
    }

    private void buildBitChips(LinearLayout row, int startBit) {
        for (int i = 0; i < 8; i++) {
            int bit = startBit + i;
            TextView t = new TextView(this);
            t.setText((bit < 8 ? "B0." : "B1.") + (7 - i));
            t.setTextSize(11);
            t.setTextColor(0xFFE6E9EE);
            t.setGravity(Gravity.CENTER);
            t.setBackgroundResource(R.drawable.chip);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(28), 1f);
            lp.setMarginEnd(dp(3));
            row.addView(t, lp);
            // chips are shown MSB first: index startBit + i holds byte (bit/8), bit (7 - i)
            bits[bit] = t;
        }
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

        // Speed (not decoded yet)
        int v = CarState.speedKmh;
        speed.setText(v < 0 ? "—" : String.valueOf(v));
        speedNote.setText(v < 0 ? "km/h · รอถอดรหัสเฟรมความเร็ว" : "km/h");

        // Door bits
        byte[] d = CarState.door;
        if (d == null) {
            doorRaw.setText("ยังไม่ได้รับ");
        } else {
            for (int i = 0; i < 16; i++) {
                int byteIdx = i / 8;
                int bitIdx = 7 - (i % 8);
                boolean on = byteIdx < d.length && ((d[byteIdx] >> bitIdx) & 1) == 1;
                bits[i].getBackground().mutate().setTint(on ? ON : OFF);
                bits[i].setTextColor(on ? 0xFF0B0D10 : 0xFFE6E9EE);
            }
            boolean fresh = now - CarState.doorChangedMs < 2000;
            doorRaw.setText((fresh ? "● " : "") + "ข้อมูล: " + RaiseParser.hex(d));
        }

        // Fuel history (hypothesis)
        double[] dist = CarState.fuelDistKm;
        double[] eco = CarState.fuelKmL;
        if (dist == null || eco == null) {
            fuel.setText(CarState.fuelRaw == null ? "ยังไม่ได้รับ" : "ข้อมูล: " + CarState.fuelRaw);
        } else {
            StringBuilder f = new StringBuilder();
            for (int i = 0; i < dist.length; i++) {
                f.append(String.format(Locale.US, "#%d  %8.1f km   %5.1f km/L\n", i + 1, dist[i], eco[i]));
            }
            f.append("ข้อมูล: ").append(CarState.fuelRaw);
            fuel.setText(f.toString());
        }

        frames.setText(LoggerState.typesText(now));
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
