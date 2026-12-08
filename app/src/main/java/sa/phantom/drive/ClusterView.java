package sa.phantom.drive;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

/**
 * PHANTOM digital cluster drawn on Canvas (no bitmaps, no allocation in onDraw).
 * Shows only real data: GPS speed, heading, GPS quality and the trip computer.
 * When there is no fix the speed reads "—", never a fake 0.
 */
public final class ClusterView extends View {
    public static final int LUXURY = 0, SPORT = 1, HUD = 2;
    public static final String[] STYLE_NAMES = {"فاخر رقمي", "رياضي", "عرض علوي بسيط"};
    private static final float MAX_KMH = 200f, START = 150f, SWEEP = 240f;

    private int style = LUXURY;
    private float kmh = Float.NaN, bearing = Float.NaN;
    private int quality;
    private String trip = "";
    private int fg = 0xFFFFFFFF, muted = 0xFFA9BBCF, accent = 0xFF62D7FF, track = 0x33FFFFFF, warn = 0xFFFF6B6B;

    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG), big = new Paint(Paint.ANTI_ALIAS_FLAG),
            small = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF(), bar = new RectF();
    private final Path arrow = new Path();
    private final float density;

    public ClusterView(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        arc.setStyle(Paint.Style.STROKE);
        arc.setStrokeCap(Paint.Cap.ROUND);
        big.setTextAlign(Paint.Align.CENTER);
        big.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        small.setTextAlign(Paint.Align.CENTER);
        small.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        fill.setStyle(Paint.Style.FILL);
        setContentDescription("لوحة العدادات");
    }

    public void setColors(int fg, int muted, int accent) {
        this.fg = fg; this.muted = muted; this.accent = accent;
        this.track = (fg & 0x00FFFFFF) | 0x26000000;
        invalidate();
    }

    public void setStyle(int s) { style = Math.max(0, Math.min(2, s)); invalidate(); }

    /** NaN speed = no fix. Bearing NaN = unknown (hidden). Redraws only on change. */
    public void setData(float speedKmh, float bearingDeg, int gpsQuality, String tripLine) {
        boolean same = (Float.isNaN(speedKmh) ? Float.isNaN(kmh) : Math.round(speedKmh) == Math.round(kmh))
                && (Float.isNaN(bearingDeg) ? Float.isNaN(bearing) : Math.abs(bearingDeg - bearing) < 3)
                && gpsQuality == quality && tripLine.equals(trip);
        kmh = speedKmh; bearing = bearingDeg; quality = gpsQuality; trip = tripLine;
        if (!same) invalidate();
    }

    @Override protected void onMeasure(int w, int h) {
        int minH = Math.round(160 * density);
        int width = MeasureSpec.getSize(w);
        int height = MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED ? minH : Math.max(minH, MeasureSpec.getSize(h));
        setMeasuredDimension(width, MeasureSpec.getMode(h) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(h) : height);
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        float tripH = trip.isEmpty() ? 0 : 22 * density;
        float area = Math.min(w, (h - tripH) * 1.25f);
        float cx = w / 2f, cy = (h - tripH) / 2f + area * 0.06f;
        float r = area * 0.42f;
        boolean noFix = Float.isNaN(kmh);
        float v = noFix ? 0 : Math.max(0, Math.min(MAX_KMH, kmh));

        if (style != HUD) {
            float sw = (style == SPORT ? 14 : 6) * density;
            oval.set(cx - r, cy - r, cx + r, cy + r);
            arc.setStrokeWidth(sw);
            arc.setColor(track);
            c.drawArc(oval, START, SWEEP, false, arc);
            if (!noFix && v > 0) {
                arc.setColor(style == SPORT && v > 120 ? warn : accent);
                c.drawArc(oval, START, SWEEP * v / MAX_KMH, false, arc);
            }
            if (style == SPORT) { // ticks every 20 km/h
                arc.setStrokeWidth(2 * density);
                arc.setColor(muted);
                for (int k = 0; k <= 10; k++) {
                    double a = Math.toRadians(START + SWEEP * k / 10f);
                    float r1 = r - sw, r2 = r - sw - 8 * density;
                    c.drawLine(cx + (float) Math.cos(a) * r1, cy + (float) Math.sin(a) * r1,
                            cx + (float) Math.cos(a) * r2, cy + (float) Math.sin(a) * r2, arc);
                }
            }
        }

        // Speed digits
        big.setColor(fg);
        big.setTextSize(r * (style == HUD ? 1.05f : 0.78f));
        c.drawText(noFix ? "—" : String.valueOf(Math.round(v)), cx, cy + big.getTextSize() * 0.32f, big);
        small.setColor(muted);
        small.setTextSize(Math.max(11 * density, r * 0.14f));
        c.drawText(noFix ? "لا توجد إشارة GPS" : "كم/س • GPS", cx, cy + big.getTextSize() * 0.32f + small.getTextSize() * 1.6f, small);

        // Heading (only when the GPS provides it)
        if (!Float.isNaN(bearing)) {
            float ay = cy - r * (style == HUD ? 0.85f : 0.62f), s = Math.max(7 * density, r * 0.09f);
            c.save();
            c.rotate(bearing, cx, ay);
            arrow.reset();
            arrow.moveTo(cx, ay - s);
            arrow.lineTo(cx + s * 0.7f, ay + s);
            arrow.lineTo(cx, ay + s * 0.45f);
            arrow.lineTo(cx - s * 0.7f, ay + s);
            arrow.close();
            fill.setColor(accent);
            c.drawPath(arrow, fill);
            c.restore();
            small.setColor(fg);
            c.drawText(TripComputer.compassAr(bearing), cx, ay + s + small.getTextSize() * 1.3f, small);
        }

        // GPS quality bars (top-left in RTL reading = visual top-right corner area)
        float bw = 4 * density, gap = 3 * density, bx = 10 * density, by = 12 * density;
        for (int k = 0; k < 3; k++) {
            float bh = (k + 1) * 5 * density;
            bar.set(bx + k * (bw + gap), by + 15 * density - bh, bx + k * (bw + gap) + bw, by + 15 * density);
            fill.setColor(k < quality ? accent : track);
            c.drawRoundRect(bar, bw / 2, bw / 2, fill);
        }

        if (!trip.isEmpty()) {
            small.setColor(muted);
            small.setTextSize(Math.max(11 * density, Math.min(14 * density, w / 28f)));
            c.drawText(trip, cx, h - 6 * density, small);
        }
    }
}
