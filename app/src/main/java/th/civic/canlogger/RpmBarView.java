package th.civic.canlogger;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/** Horizontal rpm bar 0-7000 with 1000-rpm ticks; 6-7 thousand marked red. */
public class RpmBarView extends View {

    private static final float MAX = 7000f;
    private final Paint track = new Paint(), fill = new Paint(), tick = new Paint();
    private final RectF r = new RectF();
    private int rpm = -1;

    public RpmBarView(Context c, AttributeSet a) {
        super(c, a);
        float d = getResources().getDisplayMetrics().density;
        track.setColor(Theme.LINE);
        track.setAntiAlias(true);
        fill.setColor(Theme.RPM);
        fill.setAntiAlias(true);
        tick.setAntiAlias(true);
        tick.setTextAlign(Paint.Align.CENTER);
        tick.setTextSize(12 * d);
    }

    public void setRpm(int v) {
        if (v != rpm) {
            rpm = v;
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        float barH = Math.min(h * 0.45f, 16 * getResources().getDisplayMetrics().density);
        float rad = barH / 2;
        r.set(0, 0, w, barH);
        c.drawRoundRect(r, rad, rad, track);
        if (rpm > 0) {
            r.set(0, 0, Math.max(barH, w * Math.min(rpm, MAX) / MAX), barH);
            fill.setColor(rpm >= 6000 ? Theme.BAD : Theme.RPM);
            c.drawRoundRect(r, rad, rad, fill);
        }
        float ty = barH + tick.getTextSize() * 1.4f;
        for (int k = 0; k <= 7; k++) {
            tick.setColor(k >= 6 ? Theme.BAD : Theme.DIM);
            float x = Math.max(tick.getTextSize() / 2, Math.min(w - tick.getTextSize() / 2, w * k / 7f));
            c.drawText(String.valueOf(k), x, ty, tick);
        }
    }
}
