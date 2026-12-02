package th.civic.canlogger;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

import java.util.Locale;

/** Two 270° rings: speed inside (blue), rpm outside (orange), numbers in the middle. */
public class GaugeView extends View {

    private static final float START = 135f, SWEEP = 270f;
    private static final float MAX_SPEED = 180f, MAX_RPM = 7000f;

    private final Paint track = new Paint(), speedP = new Paint(), rpmP = new Paint();
    private final Paint big = new Paint(), unit = new Paint(), rpmText = new Paint();
    private final RectF r = new RectF();
    private double speed = -1;
    private int rpm = -1;

    public GaugeView(Context c, AttributeSet a) {
        super(c, a);
        for (Paint p : new Paint[]{track, speedP, rpmP}) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setAntiAlias(true);
        }
        track.setColor(Theme.LINE);
        speedP.setColor(Theme.ACCENT);
        rpmP.setColor(Theme.RPM);
        Typeface bold = Typeface.create("sans-serif", Typeface.BOLD);
        big.setTypeface(bold);
        big.setColor(Theme.TEXT);
        big.setTextAlign(Paint.Align.CENTER);
        big.setAntiAlias(true);
        unit.setColor(Theme.SUB);
        unit.setTextAlign(Paint.Align.CENTER);
        unit.setAntiAlias(true);
        rpmText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        rpmText.setColor(Theme.RPM);
        rpmText.setTextAlign(Paint.Align.CENTER);
        rpmText.setAntiAlias(true);
    }

    public void set(double speedKmh, int rpmValue) {
        if (speedKmh != speed || rpmValue != rpm) {
            speed = speedKmh;
            rpm = rpmValue;
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        float size = Math.min(getWidth(), getHeight());
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        float outerW = size * 0.028f, innerW = size * 0.055f;
        float rOut = size / 2f - outerW;
        float rIn = rOut - outerW - innerW * 0.9f;

        track.setStrokeWidth(outerW);
        rpmP.setStrokeWidth(outerW);
        r.set(cx - rOut, cy - rOut, cx + rOut, cy + rOut);
        c.drawArc(r, START, SWEEP, false, track);
        if (rpm > 0) c.drawArc(r, START, SWEEP * Math.min(rpm, MAX_RPM) / MAX_RPM, false, rpmP);

        track.setStrokeWidth(innerW);
        speedP.setStrokeWidth(innerW);
        r.set(cx - rIn, cy - rIn, cx + rIn, cy + rIn);
        c.drawArc(r, START, SWEEP, false, track);
        if (speed > 0) c.drawArc(r, START, (float) (SWEEP * Math.min(speed, MAX_SPEED) / MAX_SPEED), false, speedP);

        big.setTextSize(size * 0.32f);
        unit.setTextSize(size * 0.05f);
        rpmText.setTextSize(size * 0.068f);
        String s = speed < 0 ? "—" : String.valueOf(Math.round(speed));
        c.drawText(s, cx, cy + size * 0.06f, big);
        c.drawText("km/h", cx, cy + size * 0.13f, unit);
        c.drawText(rpm < 0 ? "— rpm" : String.format(Locale.US, "%,d rpm", rpm), cx, cy + size * 0.25f, rpmText);
    }
}
