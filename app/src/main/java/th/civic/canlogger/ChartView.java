package th.civic.canlogger;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;

/** Speed (blue) and rpm (orange) over the last 60 seconds. */
public class ChartView extends View {

    private static final long WINDOW_MS = 60000;
    private static final float MAX_SPEED = 120f, MAX_RPM = 6000f;

    private final Paint grid = new Paint(), speedP = new Paint(), rpmP = new Paint(), text = new Paint();
    private final long[] t = new long[CarState.HIST];
    private final float[] sp = new float[CarState.HIST], rp = new float[CarState.HIST];
    private final Path path = new Path();

    public ChartView(Context c, AttributeSet a) {
        super(c, a);
        float d = getResources().getDisplayMetrics().density;
        grid.setColor(0xFF232A32);
        grid.setStrokeWidth(d);
        speedP.setColor(0xFF4CC2FF);
        speedP.setStrokeWidth(2.5f * d);
        speedP.setStyle(Paint.Style.STROKE);
        speedP.setAntiAlias(true);
        rpmP.set(speedP);
        rpmP.setColor(0xFFFF8A3D);
        rpmP.setStrokeWidth(2f * d);
        text.setColor(0xFF6B7480);
        text.setTextSize(10 * d);
        text.setAntiAlias(true);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        for (int i = 1; i < 4; i++) c.drawLine(0, h * i / 4, w, h * i / 4, grid);
        c.drawText("120 km/h · 6000 rpm", 4, text.getTextSize(), text);

        int n = CarState.copyHistory(t, sp, rp);
        if (n < 2) return;
        long end = System.currentTimeMillis();
        drawLine(c, n, end, w, h, sp, MAX_SPEED, speedP);
        drawLine(c, n, end, w, h, rp, MAX_RPM, rpmP);
    }

    private void drawLine(Canvas c, int n, long end, float w, float h, float[] v, float max, Paint p) {
        path.reset();
        boolean started = false;
        for (int i = 0; i < n; i++) {
            long age = end - t[i];
            if (age > WINDOW_MS) continue;
            float x = w * (1f - age / (float) WINDOW_MS);
            float y = h - h * Math.min(v[i], max) / max;
            if (!started) { path.moveTo(x, y); started = true; } else path.lineTo(x, y);
        }
        if (started) c.drawPath(path, p);
    }
}
