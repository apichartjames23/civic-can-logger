package th.civic.canlogger;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** List of recorded drives: distance, time, average and top speed. Tap one for the map. */
public class TripsActivity extends Activity {

    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinearLayout list;
    private TextView live, totals, storage;
    private final SimpleDateFormat day = new SimpleDateFormat("EEE d MMM yyyy", new Locale("th", "TH"));
    private final SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.US);

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            updateLive();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.BG);
        root.setPadding(dp(16), dp(12), dp(16), dp(12));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("การเดินทาง");
        title.setTextColor(Theme.TEXT);
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button logger = new Button(this);
        logger.setText("Logger / ส่งไฟล์");
        logger.setAllCaps(false);
        logger.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(TripsActivity.this, MainActivity.class)); }
        });
        head.addView(logger);
        root.addView(head);

        live = new TextView(this);
        live.setTextColor(Theme.OK);
        live.setTextSize(15);
        live.setPadding(0, dp(6), 0, 0);
        root.addView(live);
        totals = new TextView(this);
        totals.setTextColor(Theme.SUB);
        totals.setTextSize(13);
        totals.setPadding(0, dp(2), 0, dp(2));
        root.addView(totals);
        storage = new TextView(this);
        storage.setTextColor(Theme.SUB);
        storage.setTextSize(13);
        storage.setPadding(0, 0, 0, dp(8));
        root.addView(storage);

        ScrollView sv = new ScrollView(this);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        load();
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(tick);
        super.onPause();
    }

    private void updateLive() {
        String gps = TripRecorder.status;
        if (LoggerState.running) {
            long sec = (System.currentTimeMillis() - TripRecorder.startMs) / 1000;
            live.setText(String.format(Locale.US, "● กำลังบันทึก · %.1f km · %d นาที · สูงสุด %.0f km/h   (%s)",
                    TripRecorder.distanceKm, sec / 60, TripRecorder.maxKmh, gps));
            live.setTextColor(TripRecorder.hasFix() ? Theme.OK : Theme.WARN);
        } else {
            live.setText("○ ไม่ได้บันทึก (แตะ REC ที่หน้าหลักเพื่อเริ่ม)   " + gps);
            live.setTextColor(Theme.SUB);
        }
    }

    private void load() {
        list.removeAllViews();
        File base = getExternalFilesDir(null);
        if (base == null) return;
        List<TripStore.Trip> trips = TripStore.list(base, LoggerState.running ? LoggerState.sessionDir : null);
        Calendar now = Calendar.getInstance();
        double month = 0;
        int monthTrips = 0;
        for (TripStore.Trip t : trips) {
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(t.start);
            if (c.get(Calendar.YEAR) == now.get(Calendar.YEAR) && c.get(Calendar.MONTH) == now.get(Calendar.MONTH)) {
                month += t.distanceKm;
                monthTrips++;
            }
            list.addView(row(t));
        }
        showStorage(base);
        totals.setText(String.format(Locale.US, "เดือนนี้ %d ทริป · %.1f km   ·   ทั้งหมด %d ทริป", monthTrips, month, trips.size()));
        if (trips.isEmpty()) {
            TextView e = new TextView(this);
            e.setText("ยังไม่มีทริปที่มีข้อมูล GPS\nแอปจะบันทึกเองระหว่างขับ (ต้องเปิด Location ของจอ และอนุญาตตำแหน่งให้แอป)");
            e.setTextColor(Theme.SUB);
            e.setTextSize(15);
            e.setPadding(0, dp(24), 0, 0);
            list.addView(e);
        }
    }

    /** Free space on the head unit and how much the app's recordings take. */
    private void showStorage(final File base) {
        new Thread(new Runnable() {
            @Override public void run() {
                long free = 0, total = 0;
                try {
                    StatFs fs = new StatFs(base.getAbsolutePath());
                    free = fs.getAvailableBytes();
                    total = fs.getTotalBytes();
                } catch (IllegalArgumentException ignored) { }
                final long used = sizeOf(base), f = free, t = total;
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (t <= 0) { storage.setText("พื้นที่เก็บข้อมูล: อ่านไม่ได้"); return; }
                        storage.setText("พื้นที่ว่าง " + size(f) + " จาก " + size(t)
                                + "   ·   ข้อมูลของแอป " + size(used)
                                + (f < 1024L * 1024 * 1024 ? "   ⚠ เหลือน้อย ลบทริปเก่าได้" : ""));
                        storage.setTextColor(f < 1024L * 1024 * 1024 ? Theme.WARN : Theme.SUB);
                    }
                });
            }
        }).start();
    }

    private static long sizeOf(File f) {
        File[] kids = f.listFiles();
        if (kids == null) return f.length();
        long n = 0;
        for (File k : kids) n += sizeOf(k);
        return n;
    }

    private static String size(long b) {
        if (b >= 1024L * 1024 * 1024) return String.format(Locale.US, "%.1f GB", b / 1073741824.0);
        if (b >= 1024L * 1024) return String.format(Locale.US, "%.0f MB", b / 1048576.0);
        return String.format(Locale.US, "%.0f KB", b / 1024.0);
    }

    private View row(final TripStore.Trip t) {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.HORIZONTAL);
        outer.setGravity(Gravity.CENTER_VERTICAL);
        outer.setBackgroundResource(R.drawable.card);
        outer.setPadding(dp(14), dp(10), dp(10), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        outer.setLayoutParams(lp);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        outer.addView(card, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView a = new TextView(this);
        a.setText(day.format(new Date(t.start)) + "   " + hm.format(new Date(t.start)) + "–" + hm.format(new Date(t.end))
                + (t.live ? "   ● กำลังบันทึก" : ""));
        a.setTextColor(t.live ? Theme.OK : Theme.TEXT);
        a.setTextSize(16);
        a.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(a);

        TextView b = new TextView(this);
        long drive = t.movingS / 60, total = (t.end - t.start) / 60000;
        b.setText(String.format(Locale.US, "%.1f km   ·   ขับ %d นาที (รวม %d)   ·   เฉลี่ย %.0f km/h   ·   สูงสุด %.0f km/h",
                t.distanceKm, drive, total, t.avgKmh, t.maxKmh));
        b.setTextColor(Theme.SUB);
        b.setTextSize(14);
        card.addView(b);

        outer.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(TripsActivity.this, TripDetailActivity.class)
                        .putExtra("dir", t.dir.getAbsolutePath()));
            }
        });

        if (!t.live) { // the drive being recorded cannot be deleted
            Button del = new Button(this);
            del.setText("ลบ");
            del.setAllCaps(false);
            del.setTextColor(Theme.BAD);
            del.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { confirmDelete(t); }
            });
            outer.addView(del, new LinearLayout.LayoutParams(dp(96), dp(52)));
        }
        return outer;
    }

    private void confirmDelete(final TripStore.Trip t) {
        String when = day.format(new Date(t.start)) + "  " + hm.format(new Date(t.start)) + "–" + hm.format(new Date(t.end));
        new AlertDialog.Builder(this)
                .setTitle("ลบทริปนี้?")
                .setMessage(String.format(Locale.US, "%s\n%.1f km\n\nเส้นทาง GPS และข้อมูล CAN/OBD ของรอบนี้จะหายทั้งหมด กู้คืนไม่ได้", when, t.distanceKm))
                .setPositiveButton("ลบ", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        if (LoggerState.running && t.dir.equals(LoggerState.sessionDir)) return;
                        File base = getExternalFilesDir(null);
                        if (base == null || !base.equals(t.dir.getParentFile())) return; // only our own trip folders
                        boolean ok = deleteTree(t.dir);
                        Toast.makeText(TripsActivity.this, ok ? "ลบทริปแล้ว" : "ลบไม่ครบ ลองใหม่อีกครั้ง", Toast.LENGTH_SHORT).show();
                        load();
                    }
                })
                .setNegativeButton("ยกเลิก", null)
                .show();
    }

    private static boolean deleteTree(File f) {
        boolean ok = true;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) ok &= deleteTree(k);
        return f.delete() && ok;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
