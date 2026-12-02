package th.civic.canlogger;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/**
 * Car seen from above (front at the top, right-hand drive). Open doors are drawn yellow.
 * Door bits are those of frame 0x24 byte 0 (see CarState.doorsText).
 */
public class CarTopView extends View {

    private final Paint body = new Paint(), stroke = new Paint(), glass = new Paint(), door = new Paint();
    private final RectF r = new RectF();
    private int bits = -1;

    public CarTopView(Context c, AttributeSet a) {
        super(c, a);
        body.setColor(Theme.TILE);
        body.setAntiAlias(true);
        stroke.setColor(Theme.MUTED);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setAntiAlias(true);
        glass.setColor(Theme.LINE);
        glass.setAntiAlias(true);
        door.setStrokeCap(Paint.Cap.ROUND);
        door.setAntiAlias(true);
    }

    public void setDoorBits(int b) {
        if (b != bits) {
            bits = b;
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        float h = getHeight(), w = getWidth();
        // Car drawn in 120x180 design units, with room at the sides for open doors
        float u = Math.min(w / 172f, h / 184f); // design unit in px
        float cw = 120 * u, ch = 180 * u;
        float left = (w - cw) / 2f, top = (h - ch) / 2f;
        stroke.setStrokeWidth(2 * u);
        door.setStrokeWidth(5 * u);

        r.set(left + 20 * u, top + 8 * u, left + 100 * u, top + 172 * u);
        c.drawRoundRect(r, 30 * u, 30 * u, body);
        c.drawRoundRect(r, 30 * u, 30 * u, stroke);
        boolean bonnet = on(0x04), boot = on(0x08);
        glass.setColor(bonnet ? Theme.WARN : Theme.LINE);
        r.set(left + 28 * u, top + 12 * u, left + 92 * u, top + 38 * u);
        c.drawRoundRect(r, 10 * u, 10 * u, glass);
        glass.setColor(Theme.MUTED);
        r.set(left + 30 * u, top + 56 * u, left + 90 * u, top + 84 * u);
        c.drawRoundRect(r, 7 * u, 7 * u, glass);
        r.set(left + 32 * u, top + 130 * u, left + 88 * u, top + 150 * u);
        c.drawRoundRect(r, 6 * u, 6 * u, glass);
        glass.setColor(boot ? Theme.WARN : Theme.LINE);
        r.set(left + 36 * u, top + 156 * u, left + 84 * u, top + 168 * u);
        c.drawRoundRect(r, 5 * u, 5 * u, glass);

        // Doors: right side = driver (RHD)
        drawDoor(c, on(0x40), left + 100 * u, top + 88 * u, top + 120 * u, +1, u); // driver, front right
        drawDoor(c, on(0x10), left + 20 * u, top + 88 * u, top + 120 * u, -1, u);  // passenger, front left
        drawDoor(c, on(0x20), left + 20 * u, top + 124 * u, top + 150 * u, -1, u); // rear left
        drawDoor(c, on(0x80), left + 100 * u, top + 124 * u, top + 150 * u, +1, u); // rear right
    }

    private void drawDoor(Canvas c, boolean open, float x, float y1, float y2, int side, float u) {
        if (open) {
            door.setColor(Theme.WARN);
            c.drawLine(x, y1, x + side * 26 * u, y1 - 15 * u, door);
        } else {
            door.setColor(0xFF3A434D);
            c.drawLine(x, y1, x, y2, door);
        }
    }

    private boolean on(int mask) {
        return bits >= 0 && (bits & mask) != 0;
    }
}
