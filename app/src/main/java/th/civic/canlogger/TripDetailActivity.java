package th.civic.canlogger;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** One trip: route on a map coloured by speed, speed over time, GPX export. */
public class TripDetailActivity extends Activity {

    private File dir;
    private List<TripStore.Point> pts;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String path = getIntent().getStringExtra("dir");
        if (path == null) { finish(); return; }
        dir = new File(path);
        boolean live = LoggerState.running && dir.equals(LoggerState.sessionDir);
        TripStore.Trip t = live ? null : TripStore.readSummary(dir);
        if (t == null) t = TripStore.summarize(dir);
        pts = TripStore.points(dir, 3000);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.BG);
        root.setPadding(dp(12), dp(10), dp(12), dp(10));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView info = new TextView(this);
        info.setTextColor(Theme.TEXT);
        info.setTextSize(15);
        info.setTypeface(Typeface.DEFAULT_BOLD);
        if (t != null) {
            SimpleDateFormat f = new SimpleDateFormat("d MMM yyyy HH:mm", new Locale("th", "TH"));
            info.setText(String.format(Locale.US, "%s · %.1f km · ขับ %d นาที · เฉลี่ย %.0f · สูงสุด %.0f km/h%s",
                    f.format(new Date(t.start)), t.distanceKm, t.movingS / 60, t.avgKmh, t.maxKmh, live ? " · กำลังบันทึก" : ""));
        }
        head.addView(info, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button gmaps = button("Google Maps");
        gmaps.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openInGoogleMaps(); }
        });
        head.addView(gmaps);
        Button gpx = button("ส่งไฟล์ GPX");
        gpx.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { shareGpx(); }
        });
        head.addView(gpx);
        root.addView(head);

        TextView legend = new TextView(this);
        legend.setText(android.text.Html.fromHtml("สีเส้นทาง:  <font color='#34D399'>●</font> ต่ำกว่า 30   "
                + "<font color='#38BDF8'>●</font> 30–60   <font color='#FBBF24'>●</font> 60–90   "
                + "<font color='#F87171'>●</font> 90 km/h ขึ้นไป", android.text.Html.FROM_HTML_MODE_LEGACY));
        legend.setTextColor(Theme.SUB);
        legend.setTextSize(12);
        legend.setPadding(0, dp(2), 0, dp(6));
        root.addView(legend);

        WebView map = new WebView(this);
        WebSettings s = map.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        map.setWebViewClient(new WebViewClient());
        map.loadDataWithBaseURL("https://civicdash.local/", mapHtml(), "text/html", "UTF-8", null);
        root.addView(map, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        SpeedTraceView trace = new SpeedTraceView(this);
        trace.setPoints(pts);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(130));
        tp.topMargin = dp(8);
        root.addView(trace, tp);
        setContentView(root);
    }

    private static String color(float kmh) {
        if (kmh < 30) return "#34D399";
        if (kmh < 60) return "#38BDF8";
        if (kmh < 90) return "#FBBF24";
        return "#F87171";
    }

    /** Leaflet + OpenStreetMap page with the route split into segments by speed colour. */
    private String mapHtml() {
        StringBuilder segs = new StringBuilder("[");
        String cur = null;
        StringBuilder seg = null;
        TripStore.Point prev = null;
        for (TripStore.Point p : pts) {
            String col = color(p.kmh);
            if (!col.equals(cur)) {
                if (seg != null) segs.append(seg).append("]},");
                seg = new StringBuilder("{c:'" + col + "',p:[");
                if (prev != null) seg.append(String.format(Locale.US, "[%.6f,%.6f],", prev.lat, prev.lon));
                cur = col;
            }
            seg.append(String.format(Locale.US, "[%.6f,%.6f],", p.lat, p.lon));
            prev = p;
        }
        if (seg != null) segs.append(seg).append("]}");
        segs.append("]");
        String start = pts.isEmpty() ? "null" : String.format(Locale.US, "[%.6f,%.6f]", pts.get(0).lat, pts.get(0).lon);
        String end = pts.isEmpty() ? "null" : String.format(Locale.US, "[%.6f,%.6f]",
                pts.get(pts.size() - 1).lat, pts.get(pts.size() - 1).lon);
        return "<!doctype html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<link rel='stylesheet' href='https://unpkg.com/leaflet@1.9.4/dist/leaflet.css'>"
                + "<style>html,body,#m{height:100%;margin:0;background:#12161B;color:#8B95A3;font-family:sans-serif}"
                + "#msg{position:absolute;top:40%;width:100%;text-align:center}</style></head><body>"
                + "<div id='m'></div><div id='msg'>กำลังโหลดแผนที่… (ต้องต่ออินเทอร์เน็ต)</div>"
                + "<script src='https://unpkg.com/leaflet@1.9.4/dist/leaflet.js'></script><script>"
                + "var segs=" + segs + ",s=" + start + ",e=" + end + ";"
                + "if(window.L){document.getElementById('msg').style.display='none';"
                + "var m=L.map('m');L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png',"
                + "{maxZoom:19,attribution:'&copy; OpenStreetMap'}).addTo(m);var all=[];"
                + "segs.forEach(function(g){L.polyline(g.p,{color:g.c,weight:5,opacity:.9}).addTo(m);all=all.concat(g.p);});"
                + "if(s){L.circleMarker(s,{radius:8,color:'#fff',fillColor:'#34D399',fillOpacity:1}).addTo(m).bindTooltip('เริ่ม');}"
                + "if(e){L.circleMarker(e,{radius:8,color:'#fff',fillColor:'#F87171',fillOpacity:1}).addTo(m).bindTooltip('จบ');}"
                + "if(all.length>1)m.fitBounds(all,{padding:[24,24]});else if(s)m.setView(s,15);else m.setView([13.75,100.5],10);"
                + "}else{document.getElementById('msg').textContent='โหลดแผนที่ไม่ได้ (ไม่มีอินเทอร์เน็ต) · ส่งไฟล์ GPX ไปเปิดในแอปอื่นได้';}"
                + "</script></body></html>";
    }

    private void shareGpx() {
        File gpx = TripStore.writeGpx(dir);
        Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".files", gpx);
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType("application/gpx+xml")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(send, "ส่งไฟล์เส้นทาง (GPX)"));
        } catch (Exception e) {
            Toast.makeText(this, "ไม่มีแอปสำหรับส่งไฟล์", Toast.LENGTH_LONG).show();
        }
    }

    /** Opens Google Maps with directions from the trip's start to its end. */
    private void openInGoogleMaps() {
        if (pts.size() < 2) return;
        TripStore.Point a = pts.get(0), b = pts.get(pts.size() - 1);
        String url = String.format(Locale.US,
                "https://www.google.com/maps/dir/?api=1&origin=%.6f,%.6f&destination=%.6f,%.6f&travelmode=driving",
                a.lat, a.lon, b.lat, b.lon);
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, "เปิด Google Maps ไม่ได้", Toast.LENGTH_LONG).show();
        }
    }

    private Button button(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        return b;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
