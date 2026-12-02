package th.civic.canlogger;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/** Alert limits and steering-key mapping. Everything is saved to the device. */
public class SettingsActivity extends Activity {

    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinearLayout root;
    private EditText coolMax, iatMax, iatSpeed, ltftMax, stftMax, voltMin, voltMax;
    private Switch coolOn, iatOn, trimOn, voltOn, beep;
    private TextView lastKeyText, nextText, prevText, learnText;
    private int learning; // 0 none, 1 next, 2 prev
    private long learnStart;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            update();
            handler.postDelayed(this, 200);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Alerts.ensureLoaded(this);
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Theme.BG);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(16), dp(20), dp(24));
        sv.addView(root);
        setContentView(sv);

        title("ตั้งค่า", 22);

        section("การเตือน", "ค่าที่ตั้งจะเก็บไว้ในเครื่อง ดับเครื่องหรือปิดแอปแล้วยังอยู่");
        coolOn = sw("น้ำหล่อเย็นร้อน", Alerts.coolOn);
        coolMax = num("เตือนเมื่อเกิน (°C)", Alerts.coolMax);
        iatOn = sw("อากาศเข้าร้อน", Alerts.iatOn);
        iatMax = num("เตือนเมื่อเกิน (°C)", Alerts.iatMax);
        iatSpeed = num("เฉพาะตอนวิ่งเร็วกว่า (km/h)", Alerts.iatMinSpeed);
        trimOn = sw("Fuel trim ผิดปกติ", Alerts.trimOn);
        ltftMax = num("LTFT เกิน ± (%)", Alerts.ltftMax);
        stftMax = num("STFT เกิน ± (%)", Alerts.stftMax);
        voltOn = sw("แรงดันแบตเตอรี่ (ตอนติดเครื่อง)", Alerts.voltOn);
        voltMin = num("ต่ำกว่า (V)", Alerts.voltMin);
        voltMax = num("สูงกว่า (V)", Alerts.voltMax);
        beep = sw("เสียงเตือนเมื่อเริ่มมีการเตือน", Alerts.beep);

        Button reset = button("คืนค่าเริ่มต้น");
        reset.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                coolMax.setText("105"); iatMax.setText("60"); iatSpeed.setText("30");
                ltftMax.setText("10"); stftMax.setText("15"); voltMin.setText("12.4"); voltMax.setText("15");
                coolOn.setChecked(true); iatOn.setChecked(true); trimOn.setChecked(true);
                voltOn.setChecked(true); beep.setChecked(true);
            }
        });

        section("ปุ่มบนพวงมาลัย → YouTube",
                "กด \"เรียนรู้\" แล้วกดปุ่มบนพวงมาลัยที่ต้องการภายใน 10 วินาที\n"
                        + "ปุ่ม Next/Prev ที่จอส่งเป็นปุ่มสื่อของ Android ใช้ได้อยู่แล้วโดยไม่ต้องตั้ง\n"
                        + "ระวัง: ถ้าเลือกปุ่มเสียง (VOL) เสียงจะยังเปลี่ยนตามเดิมด้วย");
        lastKeyText = text("", 15, Theme.TEXT);
        nextText = keyRow("ถัดไป (Next)", 1);
        prevText = keyRow("ก่อนหน้า (Prev)", 2);
        learnText = text("", 15, Theme.WARN);

        Button save = button("บันทึก");
        save.setTextColor(Theme.OK);
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                saveAll();
                Toast.makeText(SettingsActivity.this, "บันทึกแล้ว", Toast.LENGTH_SHORT).show();
                finish();
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(tick);
        saveAll();
        super.onPause();
    }

    private void saveAll() {
        Alerts.coolOn = coolOn.isChecked();
        Alerts.iatOn = iatOn.isChecked();
        Alerts.trimOn = trimOn.isChecked();
        Alerts.voltOn = voltOn.isChecked();
        Alerts.beep = beep.isChecked();
        Alerts.coolMax = f(coolMax, Alerts.coolMax);
        Alerts.iatMax = f(iatMax, Alerts.iatMax);
        Alerts.iatMinSpeed = f(iatSpeed, Alerts.iatMinSpeed);
        Alerts.ltftMax = Math.abs(f(ltftMax, Alerts.ltftMax));
        Alerts.stftMax = Math.abs(f(stftMax, Alerts.stftMax));
        Alerts.voltMin = f(voltMin, Alerts.voltMin);
        Alerts.voltMax = f(voltMax, Alerts.voltMax);
        Alerts.save(this);
    }

    private void update() {
        lastKeyText.setText("ปุ่มล่าสุดที่กด: " + (CarState.lastKeyCode < 0 ? "—"
                : CarState.keyName(CarState.lastKeyCode) + String.format(Locale.US, "  (รหัส %02X)", CarState.lastKeyCode)));
        nextText.setText(Alerts.keyNext < 0 ? "ยังไม่ตั้ง" : CarState.keyName(Alerts.keyNext));
        prevText.setText(Alerts.keyPrev < 0 ? "ยังไม่ตั้ง" : CarState.keyName(Alerts.keyPrev));
        if (learning != 0) {
            long now = System.currentTimeMillis();
            if (CarState.lastKeyMs > learnStart && CarState.lastKeyCode >= 0) {
                if (learning == 1) Alerts.keyNext = CarState.lastKeyCode;
                else Alerts.keyPrev = CarState.lastKeyCode;
                Alerts.save(this);
                learnText.setText("ได้แล้ว: " + CarState.keyName(CarState.lastKeyCode));
                learning = 0;
            } else if (now - learnStart > 10000) {
                learnText.setText("หมดเวลา ไม่ได้รับปุ่มจากพวงมาลัย (ตรวจว่าข้อมูล CAN เข้าอยู่)");
                learning = 0;
            } else {
                learnText.setText("กดปุ่มบนพวงมาลัยตอนนี้… " + (10 - (now - learnStart) / 1000) + " วิ");
            }
        }
    }

    // ------------------------------------------------------------ small UI builders

    private TextView keyRow(String label, final int which) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, 0);
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextColor(Theme.SUB);
        l.setTextSize(15);
        row.addView(l, new LinearLayout.LayoutParams(dp(170), LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView v = new TextView(this);
        v.setTextColor(Theme.TEXT);
        v.setTextSize(16);
        row.addView(v, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button learn = new Button(this);
        learn.setText("เรียนรู้");
        learn.setAllCaps(false);
        learn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View b) {
                learning = which;
                learnStart = System.currentTimeMillis();
            }
        });
        row.addView(learn, new LinearLayout.LayoutParams(dp(120), dp(52)));
        Button clear = new Button(this);
        clear.setText("ล้าง");
        clear.setAllCaps(false);
        clear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View b) {
                if (which == 1) Alerts.keyNext = -1; else Alerts.keyPrev = -1;
                Alerts.save(SettingsActivity.this);
            }
        });
        row.addView(clear, new LinearLayout.LayoutParams(dp(90), dp(52)));
        root.addView(row);
        return v;
    }

    private void title(String s, int sp) {
        TextView t = text(s, sp, Theme.TEXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
    }

    private void section(String name, String sub) {
        TextView t = text(name, 18, Theme.ACCENT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(18), 0, dp(2));
        text(sub, 13, Theme.SUB);
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        root.addView(t);
        return t;
    }

    private Switch sw(String label, boolean on) {
        Switch s = new Switch(this);
        s.setText(label);
        s.setTextSize(16);
        s.setTextColor(Theme.TEXT);
        s.setChecked(on);
        s.setPadding(0, dp(12), 0, dp(4));
        root.addView(s, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(56)));
        return s;
    }

    private EditText num(String label, float value) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(24), 0, 0, 0);
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextColor(Theme.SUB);
        l.setTextSize(15);
        row.addView(l, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        e.setText(trim(value));
        e.setTextColor(Theme.TEXT);
        e.setTextSize(17);
        e.setGravity(Gravity.END);
        e.setSelectAllOnFocus(true);
        row.addView(e, new LinearLayout.LayoutParams(dp(140), dp(52)));
        root.addView(row);
        return e;
    }

    private Button button(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(16);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(56));
        lp.topMargin = dp(12);
        root.addView(b, lp);
        return b;
    }

    private static String trim(float v) {
        return v == Math.round(v) ? String.valueOf(Math.round(v)) : String.valueOf(v);
    }

    private static float f(EditText e, float fallback) {
        try {
            return Float.parseFloat(e.getText().toString().trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
