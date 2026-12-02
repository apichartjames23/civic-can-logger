package th.civic.canlogger;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;

/** Speed (blue), rpm (orange) and throttle (purple) over the last 60 seconds. */
public class ChartView extends View {

    private static final long WINDOW_MS = 60000;
    private static final float MAX_SPEED = 120f, MAX_RPM = 6000f, MAX_THR = 100f;

    private final Paint grid = new Paint(), speedP = new Paint(), rpmP = new Paint(), thrP = new Paint(), text = new Paint();
    private final long[] t = new long[CarState.HIST];
    private final float[] sp = new float[CarState.HIST], rp = new float[CarState.HIST], th = new float[CarState.HIST];
    private final Path path = new Path();

    public ChartView(Context c, AttributeSet a) {
        super(c, a);
        float d = getResources().getDisplayMetrics().density;
        grid.setColor(Theme.LINE);
        grid.setStrokeWidth(d);
        speedP.setColor(Theme.ACCENT);
        speedP.setStrokeWidth(2.5f * d);
        speedP.setStyle(Paint.Style.STROKE);
        speedP.setStrokeJoin(Paint.Join.ROUND);
        speedP.setAntiAlias(true);
        rpmP.set(speedP);
        rpmP.setColor(Theme.RPM);
        rpmP.setStrokeWidth(2f * d);
        thrP.set(speedP);
        thrP.setColor(Theme.THROTTLE);
        thrP.setStrokeWidth(1.6f * d);
        text.setColor(Theme.DIM);
        text.setTextSize(10 * d);
        text.setAntiAlias(true);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        for (int i = 1; i < 4; i++) c.drawLine(0, h * i / 4, w, h * i / 4, grid);
        c.drawText("120 km/h · 6000 rpm · 100%", 4, text.getTextSize(), text);

        int n = CarState.copyHistory(t, sp, rp, th);
        if (n < 2) return;
        long end = System.currentTimeMillis();
        drawLine(c, n, end, w, h, th, MAX_THR, thrP);
        drawLine(c, n, end, w, h, rp, MAX_RPM, rpmP);
        drawLine(c, n, end, w, h, sp, MAX_SPEED, speedP);
    }

    private void drawLine(Canvas c, int n, long end, float w, float h, float[] v, float max, Paint p) {
        path.reset();
        boolean started = false;
        for (int i = 0; i < n; i++) {
            long age = end - t[i];
            if (age > WINDOW_MS || v[i] < 0) {
                started = false;
                continue;
            }
            float x = w * (1f - age / (float) WINDOW_MS);
            float y = h - h * Math.min(v[i], max) / max;
            if (!started) { path.moveTo(x, y); started = true; } else path.lineTo(x, y);
        }
        c.drawPath(path, p);
    }
}
