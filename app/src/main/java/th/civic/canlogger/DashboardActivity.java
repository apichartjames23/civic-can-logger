package th.civic.canlogger;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.widget.FrameLayout;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** v2: Overview / Drive / YouTube / Engine pages with a tab bar. Logging and OBD run in the background. */
public class DashboardActivity extends Activity {

    private static final String YT_HOME = "https://m.youtube.com/";
    private static final int TAB_OVERVIEW = 0, TAB_DRIVE = 1, TAB_YOUTUBE = 2, TAB_ENGINE = 3;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat hhmm = new SimpleDateFormat("HH:mm", Locale.US);
    private LayoutInflater inflater;

    // shell
    private TextView clock, chipCan, chipObd, chipRec, chipAlert, chipGps;
    private boolean alertActive;
    private ToneGenerator tone;
    private MediaSession session;
    private long lastKeyActionMs;
    private View[] pages;
    private Button[] tabs;
    private int currentTab = TAB_OVERVIEW;

    // overview
    private GaugeView ovGauge;
    private CarTopView ovCar;
    private TextView ovTurnL, ovTurnR, ovDoorPill, ovLaunchSub, ovEngineStatus, ovFuelSub, ovFuelNote;
    private TextView[] ovBodyRows, ovLaunch, ovEngine;
    private ChartView ovChart;
    private FuelBarsView ovFuelBars;

    // drive
    private TextView drSpeed, drTurnL, drTurnR, drRpm, drThr, drLaunchSub;
    private RpmBarView drRpmBar;
    private TextView[] drLaunch, drTiles;

    // youtube
    private WebView yt;
    private boolean ytLoaded, ytFull;
    private EditText ytSearch;
    private TextView ytTitle, ytSpeed, ytTurnL, ytTurnR, ytRpm, ytThr, ytStatus, ytLaunchVal, ytFuelVal;
    private RpmBarView ytRpmBar;
    private View ytSide, topBar;
    private TextView[] ytTiles;

    // engine
    private TextView enStatus, enObd, enBody, enFrames;
    private TextView[] enGrid;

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
        inflater = LayoutInflater.from(this);
        Alerts.load(this);

        bindShell();
        bindOverview();
        bindDrive();
        bindYoutube();
        bindEngine();

        // Bluetooth search needs location permission up to Android 11, and scan/connect from Android 12
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS",
                    "android.permission.BLUETOOTH_CONNECT", "android.permission.BLUETOOTH_SCAN"}, 1);
        } else if (Build.VERSION.SDK_INT >= 31) {
            requestPermissions(new String[]{"android.permission.BLUETOOTH_CONNECT", "android.permission.BLUETOOTH_SCAN"}, 1);
        } else {
            requestPermissions(new String[]{"android.permission.ACCESS_FINE_LOCATION",
                    "android.permission.ACCESS_COARSE_LOCATION"}, 1);
        }
        ObdClient.start(this);
        LoggerService.startWithSavedSettings(this);

        selectTab(prefs().getInt("tab", TAB_OVERVIEW));

        // Steering wheel keys read from the CAN box (frame 0x20)
        CarState.keyListener = new CarState.KeyListener() {
            @Override public void onKey(final int code) {
                handler.post(new Runnable() {
                    @Override public void run() { onSteeringKey(code); }
                });
            }
        };
    }

    private void openSettings() {
        startActivity(new Intent(this, SettingsActivity.class));
    }

    // ------------------------------------------------------------ steering keys / media keys -> YouTube

    private void onSteeringKey(int code) {
        if (code == Alerts.keyNext) ytCommand(1);
        else if (code == Alerts.keyPrev) ytCommand(-1);
    }

    /** 1 = next, -1 = previous, 0 = play/pause. */
    private void ytCommand(int what) {
        if (!ytLoaded) return;
        long now = System.currentTimeMillis();
        if (now - lastKeyActionMs < 400) return; // one press can arrive as several frames
        lastKeyActionMs = now;
        String js;
        if (what > 0) {
            js = "(function(){var p=document.getElementById('movie_player');"
                    + "if(p&&typeof p.nextVideo==='function'){p.nextVideo();return 'api';}"
                    + "var b=document.querySelector('.player-controls-next-button,.ytp-next-button,button[aria-label*=\"Next\"],button[aria-label*=\"ถัดไป\"]');"
                    + "if(b){b.click();return 'btn';}"
                    + "var v=document.querySelector('video');if(v&&v.duration){v.currentTime=v.duration-0.3;return 'end';}return 'none';})()";
        } else if (what < 0) {
            js = "(function(){var v=document.querySelector('video');"
                    + "if(v&&v.currentTime>5){v.currentTime=0;return 'restart';}"
                    + "var p=document.getElementById('movie_player');"
                    + "if(p&&typeof p.previousVideo==='function'){p.previousVideo();return 'api';}"
                    + "var b=document.querySelector('.player-controls-prev-button,.ytp-prev-button,button[aria-label*=\"Previous\"],button[aria-label*=\"ก่อนหน้า\"]');"
                    + "if(b){b.click();return 'btn';}history.back();return 'back';})()";
        } else {
            js = "(function(){var v=document.querySelector('video');if(!v)return 'none';"
                    + "if(v.paused){v.play();return 'play';}v.pause();return 'pause';})()";
        }
        yt.evaluateJavascript(js, null);
        toast(what > 0 ? "▶▶ เพลงถัดไป" : what < 0 ? "◀◀ เพลงก่อนหน้า" : "⏯");
    }

    private void startMediaSession() {
        if (session != null) return;
        session = new MediaSession(this, "CivicDash");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onSkipToNext() { ytCommand(1); }
            @Override public void onSkipToPrevious() { ytCommand(-1); }
            @Override public void onPlay() { ytCommand(0); }
            @Override public void onPause() { ytCommand(0); }
        });
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
                .setState(PlaybackState.STATE_PLAYING, 0, 1f)
                .build());
        session.setActive(true);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (ytLoaded) {
            if (keyCode == KeyEvent.KEYCODE_MEDIA_NEXT) { ytCommand(1); return true; }
            if (keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS) { ytCommand(-1); return true; }
            if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) { ytCommand(0); return true; }
        }
        return super.onKeyDown(keyCode, event);
    }

    // ------------------------------------------------------------ binding

    private void bindShell() {
        topBar = findViewById(R.id.topBar);
        clock = findViewById(R.id.clock);
        chipCan = findViewById(R.id.chipCan);
        chipObd = findViewById(R.id.chipObd);
        chipRec = findViewById(R.id.chipRec);
        chipAlert = findViewById(R.id.chipAlert);
        chipGps = findViewById(R.id.chipGps);
        chipGps.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(DashboardActivity.this, TripsActivity.class)); }
        });
        click(R.id.btnSettings, new Runnable() { public void run() { openSettings(); } });
        chipAlert.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openSettings(); }
        });
        pages = new View[]{findViewById(R.id.pageOverview), findViewById(R.id.pageDrive),
                findViewById(R.id.pageYoutube), findViewById(R.id.pageEngine)};
        tabs = new Button[]{findViewById(R.id.tabOverview), findViewById(R.id.tabDrive),
                findViewById(R.id.tabYoutube), findViewById(R.id.tabEngine)};
        for (int i = 0; i < tabs.length; i++) {
            final int idx = i;
            tabs[i].setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { selectTab(idx); }
            });
        }
        findViewById(R.id.tabHistory).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(DashboardActivity.this, TripsActivity.class));
            }
        });
        click(R.id.tabNight, new Runnable() { public void run() { setNight(true); } });
        findViewById(R.id.btnPin).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean ok = LoggerService.mark("pin");
                toast(ok ? "ปักหมุดแล้ว #" + LoggerState.marks.get() : "ยังไม่ได้บันทึกอยู่ (แตะ REC เพื่อเริ่ม)");
            }
        });
        chipRec.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (LoggerState.running) stopService(new Intent(DashboardActivity.this, LoggerService.class));
                else LoggerService.startWithSavedSettings(DashboardActivity.this);
            }
        });
    }

    private void bindOverview() {
        ovGauge = findViewById(R.id.ovGauge);
        ovCar = findViewById(R.id.ovCar);
        ovTurnL = findViewById(R.id.ovTurnL);
        ovTurnR = findViewById(R.id.ovTurnR);
        ovDoorPill = findViewById(R.id.ovDoorPill);
        ovLaunchSub = findViewById(R.id.ovLaunchSub);
        ovEngineStatus = findViewById(R.id.ovEngineStatus);
        ovFuelSub = findViewById(R.id.ovFuelSub);
        ovFuelNote = findViewById(R.id.ovFuelNote);
        ovChart = findViewById(R.id.ovChart);
        ovFuelBars = findViewById(R.id.ovFuelBars);
        ovBodyRows = rows((LinearLayout) findViewById(R.id.ovBody),
                new String[]{"ไฟหน้า", "เข็มขัดคนขับ", "ฝาท้าย/ฝากระโปรง"}, 13);
        ovLaunch = grid((LinearLayout) findViewById(R.id.ovLaunchTiles), 3,
                new String[]{"0–20", "0–40", "0–60"}, 20, false);
        ovEngine = grid((LinearLayout) findViewById(R.id.ovEngineGrid), 2,
                new String[]{"คันเร่ง", "ภาระเครื่อง", "น้ำหล่อเย็น", "อากาศเข้า",
                        "Fuel trim สั้น / ยาว", "แบตเตอรี่", "MAP · MAF", "จุดระเบิด"}, 18, true);
    }

    private void bindDrive() {
        drSpeed = findViewById(R.id.drSpeed);
        drTurnL = findViewById(R.id.drTurnL);
        drTurnR = findViewById(R.id.drTurnR);
        drRpm = findViewById(R.id.drRpm);
        drThr = findViewById(R.id.drThr);
        drLaunchSub = findViewById(R.id.drLaunchSub);
        drRpmBar = findViewById(R.id.drRpmBar);
        drLaunch = rows((LinearLayout) findViewById(R.id.drLaunch), new String[]{"0–20", "0–40", "0–60"}, 26);
        drTiles = grid((LinearLayout) findViewById(R.id.drTiles), 2,
                new String[]{"น้ำหล่อเย็น", "อากาศเข้า", "แบตเตอรี่", "ถังนี้"}, 30, true);
    }

    private void bindYoutube() {
        yt = findViewById(R.id.ytWeb);
        ytSearch = findViewById(R.id.ytSearch);
        ytTitle = findViewById(R.id.ytTitle);
        ytSpeed = findViewById(R.id.ytSpeed);
        ytTurnL = findViewById(R.id.ytTurnL);
        ytTurnR = findViewById(R.id.ytTurnR);
        ytRpm = findViewById(R.id.ytRpm);
        ytThr = findViewById(R.id.ytThr);
        ytStatus = findViewById(R.id.ytStatus);
        ytRpmBar = findViewById(R.id.ytRpmBar);
        ytSide = findViewById(R.id.ytSide);
        ytTiles = grid((LinearLayout) findViewById(R.id.ytTiles), 2,
                new String[]{"น้ำหล่อเย็น", "อากาศเข้า", "แบตเตอรี่", "Fuel trim ยาว"}, 22, true);
        View rl = findViewById(R.id.ytRowLaunch), rf = findViewById(R.id.ytRowFuel);
        ((TextView) rl.findViewById(R.id.rowLabel)).setText("ออกตัวล่าสุด 0–60");
        ((TextView) rf.findViewById(R.id.rowLabel)).setText("ถังนี้");
        ytLaunchVal = rl.findViewById(R.id.rowValue);
        ytFuelVal = rf.findViewById(R.id.rowValue);
        ytLaunchVal.setTextSize(18);
        ytFuelVal.setTextSize(18);

        WebSettings s = yt.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(yt, true);
        yt.setWebViewClient(new WebViewClient());
        yt.setWebChromeClient(new WebChromeClient() {
            @Override public void onReceivedTitle(WebView view, String title) {
                ytTitle.setText(title);
            }
        });

        click(R.id.ytBack, new Runnable() { public void run() { if (yt.canGoBack()) yt.goBack(); } });
        click(R.id.ytHome, new Runnable() { public void run() { yt.loadUrl(YT_HOME); } });
        click(R.id.ytPlaylist, new Runnable() { public void run() { yt.loadUrl("https://m.youtube.com/feed/library"); } });
        click(R.id.ytFull, new Runnable() { public void run() { setYtFull(!ytFull); } });
        ytSearch.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, KeyEvent e) {
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE
                        || (e != null && e.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                    ytGo(ytSearch.getText().toString().trim());
                    return true;
                }
                return false;
            }
        });
    }

    private void bindEngine() {
        enStatus = findViewById(R.id.enStatus);
        enObd = findViewById(R.id.enObd);
        enBody = findViewById(R.id.enBody);
        enFrames = findViewById(R.id.enFrames);
        enGrid = grid((LinearLayout) findViewById(R.id.enGrid), 2,
                new String[]{"คันเร่ง", "ภาระเครื่อง", "น้ำหล่อเย็น", "อากาศเข้า", "Fuel trim สั้น (STFT)",
                        "Fuel trim ยาว (LTFT)", "MAP", "MAF", "จุดระเบิด", "แบตเตอรี่"}, 26, true);
    }

    /** Builds rows of tiles; returns the value TextViews in order. */
    private TextView[] grid(LinearLayout container, int cols, String[] labels, float valueSp, boolean fillHeight) {
        TextView[] out = new TextView[labels.length];
        int rowsN = (labels.length + cols - 1) / cols;
        int gap = dp(8);
        for (int r = 0; r < rowsN; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rp = fillHeight
                    ? new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
                    : new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT);
            if (r > 0) rp.topMargin = gap;
            container.addView(row, rp);
            for (int c = 0; c < cols; c++) {
                int i = r * cols + c;
                View tile = inflater.inflate(R.layout.item_tile, row, false);
                LinearLayout.LayoutParams tp = (LinearLayout.LayoutParams) tile.getLayoutParams();
                if (c > 0) tp.setMarginStart(gap);
                row.addView(tile, tp);
                if (i >= labels.length) {
                    tile.setVisibility(View.INVISIBLE);
                    continue;
                }
                ((TextView) tile.findViewById(R.id.tileLabel)).setText(labels[i]);
                TextView v = tile.findViewById(R.id.tileValue);
                v.setTextSize(valueSp);
                // Shrink the number to fit the tile (head-unit screens are small)
                v.setAutoSizeTextTypeUniformWithConfiguration(9, Math.round(valueSp), 1, android.util.TypedValue.COMPLEX_UNIT_SP);
                out[i] = v;
            }
        }
        return out;
    }

    /** Builds label/value rows; returns the value TextViews in order. */
    private TextView[] rows(LinearLayout container, String[] labels, float valueSp) {
        TextView[] out = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            View row = inflater.inflate(R.layout.item_row, container, false);
            ((TextView) row.findViewById(R.id.rowLabel)).setText(labels[i]);
            out[i] = row.findViewById(R.id.rowValue);
            out[i].setTextSize(valueSp);
            container.addView(row);
        }
        return out;
    }

    // ------------------------------------------------------------ tabs, youtube

    private void selectTab(int idx) {
        if (idx < 0 || idx >= pages.length) idx = TAB_OVERVIEW;
        currentTab = idx;
        for (int i = 0; i < pages.length; i++) {
            pages[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
            tabs[i].setBackgroundResource(i == idx ? R.drawable.tab_on : android.R.color.transparent);
            tabs[i].setTextColor(i == idx ? Theme.TEXT : Theme.SUB);
        }
        if (idx == TAB_YOUTUBE && !ytLoaded) {
            ytLoaded = true;
            yt.loadUrl(YT_HOME);
            startMediaSession();
        }
        if (idx != TAB_YOUTUBE && ytFull) setYtFull(false);
        prefs().edit().putInt("tab", idx).apply();
    }

    private void ytGo(String q) {
        if (q.isEmpty()) return;
        String url;
        if (q.startsWith("http://") || q.startsWith("https://")) url = q;
        else if (q.contains("youtu.be/") || q.contains("youtube.com/")) url = "https://" + q;
        else url = "https://m.youtube.com/results?search_query=" + Uri.encode(q);
        yt.loadUrl(url);
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(ytSearch.getWindowToken(), 0);
        ytSearch.clearFocus();
    }

    private void setYtFull(boolean full) {
        ytFull = full;
        ytSide.setVisibility(full ? View.GONE : View.VISIBLE);
        topBar.setVisibility(full ? View.GONE : View.VISIBLE);
    }

    // ------------------------------------------------------------ night clock

    private FrameLayout night;
    private TextView nightClock, nightAlert;

    /** Black screen with only the clock; everything else keeps running underneath. Tap to leave. */
    private void setNight(boolean on) {
        if (night == null) {
            night = new FrameLayout(this);
            night.setBackgroundColor(0xFF000000);
            night.setClickable(true);
            night.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { setNight(false); }
            });
            nightClock = new TextView(this);
            nightClock.setTextColor(0xFF4A525C);
            nightClock.setTextSize(TypedValue.COMPLEX_UNIT_PX, getResources().getDisplayMetrics().heightPixels * 0.40f);
            nightClock.setIncludeFontPadding(false);
            nightClock.setGravity(Gravity.CENTER);
            night.addView(nightClock, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            nightAlert = new TextView(this);
            nightAlert.setTextColor(0xFFF87171);
            nightAlert.setTextSize(20);
            nightAlert.setBackgroundColor(0xFF2A0F10);
            nightAlert.setPadding(dp(22), dp(10), dp(22), dp(10));
            nightAlert.setVisibility(View.GONE);
            FrameLayout.LayoutParams ap = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            ap.topMargin = dp(20);
            night.addView(nightAlert, ap);
            night.setVisibility(View.GONE);
            ((FrameLayout) findViewById(android.R.id.content)).addView(night,
                    new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        }
        night.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on) {
            nightClock.setText(hhmm.format(new Date()));
            night.bringToFront();
        }
    }

    private boolean nightOn() {
        return night != null && night.getVisibility() == View.VISIBLE;
    }

    @Override
    public void onBackPressed() {
        if (nightOn()) { setNight(false); return; }
        if (currentTab == TAB_YOUTUBE) {
            if (ytFull) { setYtFull(false); return; }
            if (yt.canGoBack()) { yt.goBack(); return; }
        }
        super.onBackPressed();
    }

    @Override
    protected void onResume() {
        super.onResume();
        Alerts.load(this); // settings may have changed
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        // The WebView is not paused, so a video keeps playing on other tabs.
        handler.removeCallbacks(tick);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        CarState.keyListener = null;
        if (session != null) session.release();
        if (tone != null) tone.release();
        yt.destroy();
        super.onDestroy();
    }

    // ------------------------------------------------------------ refresh

    private void refresh() {
        long now = System.currentTimeMillis();
        clock.setText(hhmm.format(new Date(now)));

        // chips
        boolean canLive = now - CarState.lastFrameMs < 3000;
        chipCan.setText("● CAN");
        chipCan.setTextColor(canLive ? Theme.OK : Theme.SUB);
        chipObd.setText(ObdClient.connected ? "● OBD " + ObdClient.readsPerSec + "/s" : "○ OBD");
        chipObd.setTextColor(ObdClient.connected ? Theme.OK : Theme.SUB);
        boolean fix = TripRecorder.hasFix();
        chipGps.setText(fix ? String.format(Locale.US, "● GPS %.1f km", TripRecorder.distanceKm) : "○ GPS");
        chipGps.setTextColor(fix ? Theme.OK : Theme.SUB);
        if (LoggerState.running) {
            long sec = (now - LoggerState.startMs) / 1000;
            chipRec.setText(String.format(Locale.US, "● REC %02d:%02d:%02d", sec / 3600, (sec / 60) % 60, sec % 60));
            chipRec.setTextColor(Theme.BAD);
        } else {
            chipRec.setText("○ ไม่ได้บันทึก");
            chipRec.setTextColor(Theme.SUB);
        }

        double speed = CarState.speedKmh;
        int rpm = CarState.rpm;
        double thr = CarState.obd(0x11);
        String speedTxt = speed < 0 ? "—" : String.valueOf(Math.round(speed));
        String rpmTxt = rpm < 0 ? "— rpm" : String.format(Locale.US, "%,d rpm", rpm);
        String thrTxt = Double.isNaN(thr) ? "คันเร่ง —" : String.format(Locale.US, "คันเร่ง %.0f%%", thr);

        boolean blink = now - CarState.turnSeenMs < 900;
        int left = blink && (CarState.turnLastOn & 0x10) != 0 ? Theme.OK : Theme.LINE;
        int right = blink && (CarState.turnLastOn & 0x08) != 0 ? Theme.OK : Theme.LINE;

        byte[] body = CarState.body;
        int doorBits = body == null ? -1 : body[0] & 0xFF;
        String doors = CarState.doorsText();
        boolean anyOpen = doorBits > 0 && (doorBits & 0xFC) != 0;

        double cool = CarState.obd(0x05), iat = CarState.obd(0x0F), volt = CarState.obd(0x42);
        double stft = CarState.obd(0x06), ltft = CarState.obd(0x07), load = CarState.obd(0x04);
        double map = CarState.obd(0x0B), maf = CarState.obd(0x10), timing = CarState.obd(0x0E);
        String[] health = health(speed, rpm, cool, iat, stft, ltft, volt);
        alertChip(health);
        if (nightOn()) {
            nightClock.setText(hhmm.format(new Date(now)));
            boolean warn = "warn".equals(health[1]);
            nightAlert.setVisibility(warn ? View.VISIBLE : View.GONE);
            if (warn) nightAlert.setText("⚠ " + health[0].replace("ตรวจสอบ: ", ""));
        }

        CarState.Launch last = CarState.lastLaunch, best = CarState.bestLaunch;

        // ---- overview
        if (currentTab == TAB_OVERVIEW) {
            ovGauge.set(speed, rpm);
            ovTurnL.setTextColor(left);
            ovTurnR.setTextColor(right);
            ovCar.setDoorBits(doorBits);
            ovDoorPill.setText(body == null ? "ยังไม่มีข้อมูล" : anyOpen ? doors.replace("เปิด: ", "") + " เปิด" : "ประตูปิดครบ");
            ovDoorPill.setTextColor(anyOpen ? Theme.WARN : Theme.OK);
            ovBodyRows[0].setText(body == null ? "—" : CarState.headlights() ? "เปิด" : "ปิด");
            ovBodyRows[0].setTextColor(CarState.headlights() ? Theme.INFO : Theme.TEXT);
            ovBodyRows[1].setText(body == null ? "—" : CarState.seatbelt() ? "คาดแล้ว" : "ไม่คาด");
            ovBodyRows[1].setTextColor(body != null && !CarState.seatbelt() ? Theme.WARN : Theme.OK);
            boolean bootOrBonnet = doorBits > 0 && (doorBits & 0x0C) != 0;
            ovBodyRows[2].setText(body == null ? "—" : bootOrBonnet ? "เปิด" : "ปิด");
            ovBodyRows[2].setTextColor(bootOrBonnet ? Theme.WARN : Theme.TEXT);

            if (last == null) {
                for (TextView t : ovLaunch) t.setText("—");
                ovLaunchSub.setText("รอออกตัวจากหยุดนิ่ง");
            } else {
                ovLaunch[0].setText(sec(last.t20));
                ovLaunch[1].setText(sec(last.t40));
                ovLaunch[2].setText(sec(last.t60));
                ovLaunch[2].setTextColor(last.t60 > 0 ? Theme.OK : Theme.TEXT);
                ovLaunchSub.setText("คันเร่งสูงสุด " + (last.maxThrottle < 0 ? "—" : Math.round(last.maxThrottle) + "%")
                        + " · รอบ " + String.format(Locale.US, "%,d", last.maxRpm));
            }

            ovEngine[0].setText(fmt(thr, "%.0f%%"));
            ovEngine[1].setText(fmt(load, "%.0f%%"));
            ovEngine[2].setText(fmt(cool, "%.0f°C"));
            ovEngine[3].setText(fmt(iat, "%.0f°C"));
            ovEngine[4].setText(fmt(stft, "%+.1f") + " / " + fmt(ltft, "%+.1f%%"));
            ovEngine[5].setText(fmt(volt, "%.1f V"));
            ovEngine[6].setText(fmt(map, "%.0f kPa") + " · " + fmt(maf, "%.1f g/s"));
            ovEngine[7].setText(fmt(timing, "%.0f°"));
            pill(ovEngineStatus, health);
            ovChart.invalidate();
            fuel();
        }

        // ---- drive
        if (currentTab == TAB_DRIVE) {
            drSpeed.setText(speedTxt);
            drTurnL.setTextColor(left);
            drTurnR.setTextColor(right);
            drRpm.setText(rpmTxt);
            drThr.setText(thrTxt);
            drRpmBar.setRpm(rpm);
            drLaunch[0].setText(last == null ? "—" : sec(last.t20) + " s");
            drLaunch[1].setText(last == null ? "—" : sec(last.t40) + " s");
            drLaunch[2].setText(last == null ? "—" : sec(last.t60) + " s");
            drLaunch[2].setTextColor(last != null && last.t60 > 0 ? Theme.OK : Theme.TEXT);
            drLaunchSub.setText(best == null ? "ยังไม่มีการออกตัวจากหยุดนิ่ง"
                    : "ดีสุด 0–60 " + sec(best.t60) + " s · คันเร่งสูงสุด "
                    + (last == null || last.maxThrottle < 0 ? "—" : Math.round(last.maxThrottle) + "%"));
            drTiles[0].setText(fmt(cool, "%.0f°"));
            drTiles[1].setText(fmt(iat, "%.0f°"));
            drTiles[2].setText(fmt(volt, "%.1fV"));
            drTiles[3].setText(CarState.tripAKmL < 0 ? "—" : String.format(Locale.US, "%.1f km/L", CarState.tripAKmL));
            drTiles[1].setTextColor(iat > 60 && speed > 30 ? Theme.WARN : Theme.TEXT);
        }

        // ---- youtube (side panel)
        if (currentTab == TAB_YOUTUBE && !ytFull) {
            ytSpeed.setText(speedTxt);
            ytTurnL.setTextColor(left);
            ytTurnR.setTextColor(right);
            ytRpm.setText(rpmTxt);
            ytThr.setText(thrTxt);
            ytRpmBar.setRpm(rpm);
            String st = body == null ? "ยังไม่มีข้อมูลตัวรถ"
                    : (anyOpen ? doors : "ประตูปิดครบ") + " · " + (CarState.seatbelt() ? "เข็มขัดคาดแล้ว" : "ไม่คาดเข็มขัด")
                    + (CarState.headlights() ? " · ไฟหน้าเปิด" : "");
            ytStatus.setText("●  " + st);
            ytStatus.setTextColor(anyOpen || (body != null && !CarState.seatbelt()) ? Theme.WARN : Theme.TEXT);
            ytTiles[0].setText(fmt(cool, "%.0f°"));
            ytTiles[1].setText(fmt(iat, "%.0f°"));
            ytTiles[2].setText(fmt(volt, "%.1fV"));
            ytTiles[3].setText(fmt(ltft, "%+.1f%%"));
            ytLaunchVal.setText(last == null ? "—" : sec(last.t60) + " s");
            ytLaunchVal.setTextColor(last != null && last.t60 > 0 ? Theme.OK : Theme.TEXT);
            ytFuelVal.setText(CarState.tripAKm < 0 ? "—"
                    : String.format(Locale.US, "%.1f km · %s km/L", CarState.tripAKm, kml(CarState.tripAKmL)));
        }

        // ---- engine
        if (currentTab == TAB_ENGINE) {
            pill(enStatus, health);
            enObd.setText(ObdClient.status + (ObdClient.connected ? " · " + ObdClient.readsPerSec + " ค่า/วิ"
                    + (ObdClient.mode == 2 ? " · หลายค่าต่อคำสั่ง" : ObdClient.mode == 1 ? " · โหมดเร็ว" : "") : ""));
            enGrid[0].setText(fmt(thr, "%.0f%%"));
            enGrid[1].setText(fmt(load, "%.0f%%"));
            enGrid[2].setText(fmt(cool, "%.0f°C"));
            enGrid[3].setText(fmt(iat, "%.0f°C"));
            enGrid[4].setText(fmt(stft, "%+.1f%%"));
            enGrid[5].setText(fmt(ltft, "%+.1f%%"));
            enGrid[6].setText(fmt(map, "%.0f kPa"));
            enGrid[7].setText(fmt(maf, "%.1f g/s"));
            enGrid[8].setText(fmt(timing, "%.0f°"));
            enGrid[9].setText(fmt(volt, "%.2f V"));
            enBody.setText(body == null ? "ยังไม่มีข้อมูลตัวรถ"
                    : "ประตู: " + doors + "\nไฟหน้า " + (CarState.headlights() ? "เปิด" : "ปิด")
                    + " · เข็มขัด " + (CarState.seatbelt() ? "คาด" : "ไม่คาด")
                    + (CarState.lastKey == null ? "" : " · ปุ่มล่าสุด " + CarState.lastKey)
                    + (CarState.boxVersion == null ? "" : "\nกล่อง: " + CarState.boxVersion)
                    + "\n[24: " + RaiseParser.hex(body) + "]");
            enFrames.setText(LoggerState.typesText(now));
        }
    }

    private void fuel() {
        double[] hk = CarState.histKmL;
        double cur = CarState.tripAKmL;
        if (hk == null) {
            ovFuelBars.setValues(new double[0], -1);
            ovFuelSub.setText("รอข้อมูลจากรถ");
            ovFuelNote.setText("");
            return;
        }
        double[] v = {hk[2], hk[1], hk[0], cur};
        ovFuelSub.setText(CarState.tripAKm < 0 ? "" :
                String.format(Locale.US, "ถังนี้ %.1f km · %s km/L", CarState.tripAKm, kml(cur)));
        // Flag the past tank that is clearly worse than the others (more than 10 % below their average)
        int warn = -1;
        String note = "km/L ต่อถัง (ค่าจากหน้าปัด)";
        double worst = 0;
        for (int i = 0; i < 3; i++) {
            if (v[i] <= 0) continue;
            double sum = 0;
            int n = 0;
            for (int j = 0; j < 3; j++) {
                if (j != i && v[j] > 0) { sum += v[j]; n++; }
            }
            if (n == 0) continue;
            double worse = (sum / n) / v[i] - 1;
            if (worse > 0.10 && worse > worst) {
                worst = worse;
                warn = i;
            }
        }
        if (warn >= 0) {
            String[] names = {"ก่อน 3", "ก่อน 2", "ถังก่อน"};
            note = String.format(Locale.US, "%s กินน้ำมันขึ้น ~%.0f%% จากถังอื่น", names[warn], worst * 100);
        }
        ovFuelBars.setValues(v, warn);
        ovFuelNote.setText(note);
        ovFuelNote.setTextColor(warn >= 0 ? Theme.WARN : Theme.SUB);
    }

    /** When each alert kind was first seen in a row; an alert shows only after 5 s, so one bad reading does not alarm. */
    private final java.util.HashMap<String, Long> alertSince = new java.util.HashMap<>();

    /** Returns {text, "ok"|"warn"|"none"} for the engine status pill, using the user's limits. */
    private String[] health(double speed, int rpm, double cool, double iat, double stft, double ltft, double volt) {
        if (!ObdClient.connected && Double.isNaN(cool)) return new String[]{"ยังไม่มีข้อมูล OBD", "none"};
        long now = System.currentTimeMillis();
        List<String> raw = Alerts.check(speed, rpm, cool, iat, stft, ltft, volt);
        java.util.HashSet<String> kinds = new java.util.HashSet<>();
        List<String> issues = new ArrayList<>();
        for (String t : raw) {
            String kind = t.split(" ")[0];
            kinds.add(kind);
            Long since = alertSince.get(kind);
            if (since == null) alertSince.put(kind, now);
            else if (now - since >= 5000) issues.add(t);
        }
        alertSince.keySet().retainAll(kinds);
        if (issues.isEmpty()) return new String[]{"ปกติทั้งหมด", "ok"};
        StringBuilder sb = new StringBuilder("ตรวจสอบ: ");
        for (int i = 0; i < issues.size(); i++) sb.append(i > 0 ? ", " : "").append(issues.get(i));
        return new String[]{sb.toString(), "warn"};
    }

    /** Top-bar alert chip and a beep when an alert starts. */
    private void alertChip(String[] h) {
        boolean warn = "warn".equals(h[1]);
        chipAlert.setVisibility(warn ? View.VISIBLE : View.GONE);
        if (warn) {
            chipAlert.setText("⚠ " + h[0].replace("ตรวจสอบ: ", ""));
            Drawable bg = chipAlert.getBackground();
            if (bg != null) bg.mutate().setTint(Theme.WARN);
        }
        if (warn && !alertActive && Alerts.beep) {
            try {
                if (tone == null) tone = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90);
                tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 500);
            } catch (RuntimeException ignored) { }
        }
        alertActive = warn;
    }

    private void pill(TextView t, String[] h) {
        t.setText(h[0]);
        int col = "ok".equals(h[1]) ? Theme.OK : "warn".equals(h[1]) ? Theme.WARN : Theme.SUB;
        t.setTextColor(col);
        Drawable bg = t.getBackground();
        if (bg != null) bg.mutate().setTint("ok".equals(h[1]) ? 0xFF0F2A20 : "warn".equals(h[1]) ? 0xFF2A2210 : Theme.TILE);
    }

    // ------------------------------------------------------------ helpers

    private static String fmt(double v, String f) {
        return Double.isNaN(v) ? "—" : String.format(Locale.US, f, v);
    }

    private static String sec(double s) {
        return CarState.fmt(s);
    }

    private static String kml(double v) {
        return v < 0 ? "—" : String.format(Locale.US, "%.1f", v);
    }

    private void click(int id, final Runnable r) {
        findViewById(id).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { r.run(); }
        });
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("cfg", MODE_PRIVATE);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
