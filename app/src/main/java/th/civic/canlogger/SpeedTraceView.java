package th.civic.canlogger;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;

import java.util.List;
import java.util.Locale;

/** Speed over the whole trip, with grid lines every 20 km/h. */
public class SpeedTraceView extends View {

    private final Paint line = new Paint(), grid = new Paint(), text = new Paint();
    private final Path path = new Path();
    private List<TripStore.Point> pts;

    public SpeedTraceView(Context c) {
        this(c, null);
    }

    public SpeedTraceView(Context c, AttributeSet a) {
        super(c, a);
        float d = getResources().getDisplayMetrics().density;
        line.setColor(Theme.ACCENT);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(2f * d);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setAntiAlias(true);
        grid.setColor(Theme.LINE);
        grid.setStrokeWidth(d);
        text.setColor(Theme.SUB);
        text.setTextSize(11 * d);
        text.setAntiAlias(true);
    }

    public void setPoints(List<TripStore.Point> p) {
        pts = p;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        if (pts == null || pts.size() < 2) {
            c.drawText("ไม่มีข้อมูลความเร็ว", 8, h / 2, text);
            return;
        }
        float max = 20;
        for (TripStore.Point p : pts) max = Math.max(max, p.kmh);
        max = (float) (Math.ceil(max / 20.0) * 20);
        float top = text.getTextSize() * 1.4f;
        for (int v = 20; v <= max; v += 20) {
            float y = h - (h - top) * v / max;
            c.drawLine(0, y, w, y, grid);
            c.drawText(String.valueOf(v), 4, y - 3, text);
        }
        long t0 = pts.get(0).t, span = Math.max(1, pts.get(pts.size() - 1).t - t0);
        path.reset();
        for (int i = 0; i < pts.size(); i++) {
            TripStore.Point p = pts.get(i);
            float x = w * (p.t - t0) / (float) span;
            float y = h - (h - top) * Math.min(p.kmh, max) / max;
            if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
        }
        c.drawPath(path, line);
        c.drawText(String.format(Locale.US, "km/h · %d นาที", span / 60000), w - text.measureText("km/h · 000 นาที") - 4, top - 4, text);
    }
}
