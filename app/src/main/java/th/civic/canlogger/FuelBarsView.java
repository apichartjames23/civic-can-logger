package th.civic.canlogger;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

import java.util.Locale;

/** km/L per tank: three previous tanks and the current one. A tank well below the others is yellow. */
public class FuelBarsView extends View {

    private final Paint bar = new Paint(), value = new Paint(), label = new Paint();
    private final RectF r = new RectF();
    private double[] vals = new double[0];
    private int warnIdx = -1;
    private static final String[] NAMES = {"ก่อน 3", "ก่อน 2", "ถังก่อน", "ถังนี้"};

    public FuelBarsView(Context c, AttributeSet a) {
        super(c, a);
        float d = getResources().getDisplayMetrics().density;
        bar.setAntiAlias(true);
        value.setAntiAlias(true);
        value.setTextAlign(Paint.Align.CENTER);
        value.setTextSize(13 * d);
        value.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        label.setAntiAlias(true);
        label.setTextAlign(Paint.Align.CENTER);
        label.setTextSize(12 * d);
        label.setColor(Theme.SUB);
    }

    /** Values oldest first, -1 for unknown. */
    public void setValues(double[] v, int warnIndex) {
        vals = v;
        warnIdx = warnIndex;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        int n = vals.length;
        if (n == 0) return;
        float w = getWidth(), h = getHeight();
        float gap = w * 0.06f, bw = (w - gap * (n + 1)) / n;
        float top = value.getTextSize() * 1.6f, bottom = h - label.getTextSize() * 1.8f;
        double max = 1;
        for (double v : vals) max = Math.max(max, v);
        max *= 1.05;
        for (int i = 0; i < n; i++) {
            float x = gap + i * (bw + gap);
            double v = vals[i];
            boolean current = i == n - 1;
            int col = i == warnIdx ? Theme.WARN : current ? Theme.ACCENT : Theme.MUTED;
            if (v > 0) {
                float y = (float) (bottom - (bottom - top) * v / max);
                bar.setColor(col);
                r.set(x, y, x + bw, bottom);
                c.drawRoundRect(r, 8, 8, bar);
                value.setColor(i == warnIdx ? Theme.WARN : current ? Theme.ACCENT : Theme.TEXT);
                c.drawText(String.format(Locale.US, "%.1f", v), x + bw / 2, y - value.getTextSize() * 0.4f, value);
            } else {
                value.setColor(Theme.DIM);
                c.drawText("—", x + bw / 2, bottom - 4, value);
            }
            String name = n == NAMES.length ? NAMES[i] : String.valueOf(i + 1);
            c.drawText(name, x + bw / 2, h - label.getTextSize() * 0.3f, label);
        }
    }
}
