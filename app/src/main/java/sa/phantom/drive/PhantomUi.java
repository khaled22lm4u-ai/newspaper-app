package sa.phantom.drive;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * PHANTOM design system: the reusable components (text, buttons, tiles, pills, cards,
 * icons, layout helpers) built from the current palette, scale and performance profile.
 * A new instance is made for every render so tokens always match the active theme.
 */
final class PhantomUi {
    static final Typeface LIGHT = Typeface.create("sans-serif-light", Typeface.NORMAL);
    static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    private final Context ctx;
    final float ui;
    final ThemeSpec.Palette pal;
    final int radius;
    final boolean eco, motion, ambient, day;

    PhantomUi(Context ctx, float ui, ThemeSpec.Palette pal, int radius, boolean eco, boolean motion, boolean ambient, boolean day) {
        this.ctx = ctx; this.ui = ui; this.pal = pal; this.radius = radius;
        this.eco = eco; this.motion = motion; this.ambient = ambient; this.day = day;
    }

    int dp(float n) { return Math.round(n * ui * ctx.getResources().getDisplayMetrics().density); }

    int rawDp(float n) { return Math.round(n * ctx.getResources().getDisplayMetrics().density); }

    TextView text(String s, float sp, int color) {
        TextView v = new TextView(ctx);
        v.setText(s);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * ui);
        v.setTextColor(color);
        v.setGravity(Gravity.CENTER);
        v.setIncludeFontPadding(false);
        v.setPadding(dp(6), dp(4), dp(6), dp(4));
        return v;
    }

    GradientDrawable shape(int fill, int stroke, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(rawDp(radiusDp));
        if (stroke != 0 && !eco) g.setStroke(rawDp(1), stroke);
        return g;
    }

    GradientDrawable.Orientation orientation(int angle) {
        switch (((angle % 360) + 360) % 360) {
            case 0: return GradientDrawable.Orientation.LEFT_RIGHT;
            case 45: return GradientDrawable.Orientation.BL_TR;
            case 90: return GradientDrawable.Orientation.BOTTOM_TOP;
            case 180: return GradientDrawable.Orientation.RIGHT_LEFT;
            case 225: return GradientDrawable.Orientation.TR_BL;
            case 270: return GradientDrawable.Orientation.TOP_BOTTOM;
            case 315: return GradientDrawable.Orientation.TL_BR;
            default: return GradientDrawable.Orientation.BR_TL;
        }
    }

    Drawable icon(int res, int color, float sizeDp) {
        try {
            Drawable d = ctx.getDrawable(res);
            if (d == null) return null;
            d = d.mutate();
            d.setTint(color);
            int sz = dp(sizeDp);
            d.setBounds(0, 0, sz, sz);
            return d;
        } catch (Exception e) { return null; }
    }

    /** Large touch target (≥52dp). primary=true fills with the accent colour. */
    TextView button(String label, boolean primary, final Runnable click) {
        TextView v = text(label, 16, primary ? pal.onAccent : pal.fg);
        v.setMinHeight(Math.max(rawDp(48), dp(52)));
        v.setTypeface(MEDIUM);
        int fill = primary ? pal.accent : ThemeSpec.Colors.withAlpha(pal.fg, 0x12);
        v.setBackground(shape(fill, 0, Math.min(radius, 14)));
        v.setFocusable(true);
        v.setClickable(true);
        v.setOnClickListener(w -> click.run());
        pressFeedback(v);
        return v;
    }

    /** Icon above a short label — the car-launcher tile style. Empty label = icon only. */
    TextView tile(int res, String label, boolean primary, Runnable click) {
        TextView b = button(label, primary, click);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13 * ui);
        Drawable d = icon(res, primary ? pal.onAccent : pal.fg, label.isEmpty() ? 28 : 24);
        if (d != null) {
            b.setCompoundDrawables(null, d, null, null);
            b.setCompoundDrawablePadding(dp(3));
        }
        b.setPadding(dp(4), dp(8), dp(4), dp(7));
        if (!label.isEmpty()) b.setContentDescription(label);
        return b;
    }

    /** Translucent rounded pill used on top of the live map. */
    TextView pill(int res, String label, boolean primary, Runnable click) {
        TextView b = text(label, 14, primary ? pal.onAccent : 0xFFFFFFFF);
        b.setTypeface(MEDIUM);
        b.setSingleLine(true);
        b.setBackground(shape(primary ? pal.accent : 0xCC0B1220, 0, 22));
        b.setMinHeight(Math.max(rawDp(48), dp(48)));
        b.setPadding(dp(14), dp(6), dp(14), dp(6));
        Drawable d = icon(res, primary ? pal.onAccent : 0xFFFFFFFF, 20);
        if (d != null) {
            b.setCompoundDrawablesRelative(d, null, null, null);
            b.setCompoundDrawablePadding(dp(6));
        }
        b.setFocusable(true);
        b.setClickable(true);
        b.setOnClickListener(w -> click.run());
        pressFeedback(b);
        if (label.isEmpty()) { b.setPadding(dp(12), dp(6), dp(12), dp(6)); }
        return b;
    }

    LinearLayout row() {
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    LinearLayout column() {
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    void add(LinearLayout parent, View v) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(dp(4), dp(4), dp(4), dp(4));
        parent.addView(v, p);
    }

    void weighted(LinearLayout parent, View v, float w) {
        boolean horizontal = parent.getOrientation() == LinearLayout.HORIZONTAL;
        LinearLayout.LayoutParams p = horizontal
                ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, w)
                : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, w);
        p.setMargins(dp(5), dp(5), dp(5), dp(5));
        parent.addView(v, p);
    }

    LinearLayout buttonRow(TextView... buttons) {
        LinearLayout r = row();
        for (TextView b : buttons) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            p.setMargins(dp(4), dp(4), dp(4), dp(4));
            r.addView(b, p);
        }
        return r;
    }

    /** Short press feedback (scale) for touch targets; disabled in ECO. */
    void pressFeedback(View v) {
        if (!motion) return;
        v.setOnTouchListener((w, e) -> {
            int a = e.getActionMasked();
            if (a == android.view.MotionEvent.ACTION_DOWN)
                w.animate().scaleX(0.96f).scaleY(0.96f).setDuration(70).start();
            else if (a == android.view.MotionEvent.ACTION_UP || a == android.view.MotionEvent.ACTION_CANCEL)
                w.animate().scaleX(1f).scaleY(1f).setDuration(110).start();
            return false; // keep normal click handling
        });
    }

    /** Card surface: subtle top-lit gradient (ambient light) when the performance mode allows it. */
    GradientDrawable panelBg(int fill, int stroke) {
        if (!ambient) return shape(fill, stroke, radius);
        int a = fill >>> 24;
        int top = ThemeSpec.Colors.withAlpha(ThemeSpec.Colors.mix(ThemeSpec.Colors.opaque(fill), 0xFFFFFFFF, day ? 0.5f : 0.06f), a);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, fill});
        g.setCornerRadius(rawDp(radius));
        if (stroke != 0) g.setStroke(rawDp(1), stroke);
        return g;
    }

    TextView title(String s) {
        TextView t = text(s, 14, pal.muted);
        t.setTypeface(MEDIUM);
        t.setLetterSpacing(0.06f);
        t.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        return t;
    }

    TextView section(String s) {
        TextView t = text(s, 16, pal.accent);
        t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        t.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        t.setPadding(dp(8), dp(14), dp(8), dp(2));
        return t;
    }

    TextView chip(String label, boolean selected, Runnable r) {
        TextView b = button(label, selected, r);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15 * ui);
        return b;
    }

    FrameLayout.LayoutParams at(int gravity, int w, int h, int margin) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(w, h, gravity);
        p.setMargins(margin, margin, margin, margin);
        return p;
    }

    void grid(LinearLayout parent, List<View> views, int cols) {
        for (int k = 0; k < views.size(); k += cols) {
            LinearLayout r = row();
            for (int j = k; j < k + cols; j++) {
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                p.setMargins(dp(4), dp(4), dp(4), dp(4));
                r.addView(j < views.size() ? views.get(j) : new View(ctx), p);
            }
            parent.addView(r);
        }
    }

    View swatch(int c1, int c2, int stroke, String label, final Runnable r) {
        TextView v = text(label, 13, ThemeSpec.Colors.luminance(c1) >= 0.5 ? 0xFF142035 : 0xFFFFFFFF);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.BR_TL, new int[]{c1, c2});
        g.setCornerRadius(rawDp(12));
        g.setStroke(rawDp(3), stroke);
        v.setBackground(g);
        v.setMinHeight(Math.max(rawDp(48), dp(58)));
        v.setFocusable(true);
        v.setOnClickListener(w -> r.run());
        return v;
    }

    TextView bigTile(int res, String label, Runnable r) {
        TextView b = tile(res, label, false, r);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17 * ui);
        Drawable d = icon(res, pal.fg, 40);
        if (d != null) b.setCompoundDrawables(null, d, null, null);
        b.setGravity(Gravity.CENTER);
        return b;
    }

}
