package com.mhx.panel;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.TextView;
import java.util.Random;

/**
 * Shared "navy + gold tech" theme used by the login screen, the home screen, the loader and the floating window:
 * chamfered gold frames, metallic buttons with a moving light sweep, circuit background with sparks, ring gauges.
 */
final class TechUi {
    private TechUi() {}

    static final int NAVY0 = 0xFF050D1B, NAVY1 = 0xFF0A1A33, NAVY2 = 0xFF12294A;
    static final int GOLD0 = 0xFFFFF0B8, GOLD1 = 0xFFFFD36B, GOLD2 = 0xFFE8B64B, GOLD3 = 0xFFB07A1C, GOLD4 = 0xFF6B4812;
    static final int CYAN = 0xFF4FD8FF, GREEN = 0xFF37E6A0, RED = 0xFFE5483B;
    static final int SILVER0 = 0xFFF7FAFF, SILVER1 = 0xFFC7D2E3, SILVER2 = 0xFF7F8CA3;

    static float dp(Context c, float v) { return v * c.getResources().getDisplayMetrics().density; }

    static Path chamfer(RectF r, float cut) {
        Path p = new Path();
        p.moveTo(r.left + cut, r.top);
        p.lineTo(r.right - cut, r.top);
        p.lineTo(r.right, r.top + cut);
        p.lineTo(r.right, r.bottom - cut);
        p.lineTo(r.right - cut, r.bottom);
        p.lineTo(r.left + cut, r.bottom);
        p.lineTo(r.left, r.bottom - cut);
        p.lineTo(r.left, r.top + cut);
        p.close();
        return p;
    }

    /* ───────────── gold tech frame (cards) ───────────── */
    static class Frame extends Drawable {
        private final float cut, sw;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG),
                inner = new Paint(Paint.ANTI_ALIAS_FLAG), br = new Paint(Paint.ANTI_ALIAS_FLAG), glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private Path outer;
        Frame(Context c, float cutDp) {
            cut = dp(c, cutDp); sw = dp(c, 1.8f);
            line.setStyle(Paint.Style.STROKE); line.setStrokeWidth(sw);
            inner.setStyle(Paint.Style.STROKE); inner.setStrokeWidth(dp(c, 1f)); inner.setColor(0x334FD8FF);
            br.setStyle(Paint.Style.STROKE); br.setStrokeWidth(dp(c, 3.2f)); br.setColor(GOLD1); br.setStrokeCap(Paint.Cap.ROUND); br.setStrokeJoin(Paint.Join.ROUND);
        }
        @Override protected void onBoundsChange(android.graphics.Rect b) {
            r.set(b.left + sw, b.top + sw, b.right - sw, b.bottom - sw);
            outer = chamfer(r, cut);
            fill.setShader(new LinearGradient(0, b.top, 0, b.bottom, new int[]{0xF2182B4A, 0xF20B172E}, null, Shader.TileMode.CLAMP));
            line.setShader(new LinearGradient(0, b.top, 0, b.bottom, new int[]{GOLD0, GOLD2, GOLD4, GOLD2, GOLD1}, new float[]{0, .25f, .55f, .8f, 1}, Shader.TileMode.CLAMP));
            float cx = b.exactCenterX(), gw = Math.min(b.width() * 0.35f, 220f);
            glow.setShader(new LinearGradient(cx - gw, 0, cx + gw, 0, new int[]{0x00FFE08A, 0xFFFFE08A, 0x00FFE08A}, null, Shader.TileMode.CLAMP));
            glow.setStyle(Paint.Style.STROKE); glow.setStrokeWidth(sw * 1.8f);
        }
        @Override public void draw(Canvas c) {
            if (outer == null) return;
            c.drawPath(outer, fill);
            RectF in = new RectF(r); float g = sw * 3f; in.inset(g, g);
            c.drawPath(chamfer(in, Math.max(2f, cut - g)), inner);
            c.drawPath(outer, line);
            // glowing notches on the top and bottom edge
            c.drawLine(getBounds().exactCenterX() - 80, r.top, getBounds().exactCenterX() + 80, r.top, glow);
            c.drawLine(getBounds().exactCenterX() - 80, r.bottom, getBounds().exactCenterX() + 80, r.bottom, glow);
            // bright corner brackets
            float L = cut * 1.7f;
            Path p = new Path();
            p.moveTo(r.left, r.top + L); p.lineTo(r.left, r.top + cut); p.lineTo(r.left + cut, r.top); p.lineTo(r.left + L, r.top);
            p.moveTo(r.right - L, r.top); p.lineTo(r.right - cut, r.top); p.lineTo(r.right, r.top + cut); p.lineTo(r.right, r.top + L);
            p.moveTo(r.right, r.bottom - L); p.lineTo(r.right, r.bottom - cut); p.lineTo(r.right - cut, r.bottom); p.lineTo(r.right - L, r.bottom);
            p.moveTo(r.left + L, r.bottom); p.lineTo(r.left + cut, r.bottom); p.lineTo(r.left, r.bottom - cut); p.lineTo(r.left, r.bottom - L);
            c.drawPath(p, br);
        }
        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(ColorFilter f) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /* ───────────── metallic chamfered button (gold / red / steel) with a travelling light sweep ───────────── */
    static class Metal extends Drawable {
        static final int GOLD = 0, REDK = 1, STEEL = 2, PILL = 3;
        private final int kind; private final float cut, bw;
        private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG), body = new Paint(Paint.ANTI_ALIAS_FLAG),
                hi = new Paint(Paint.ANTI_ALIAS_FLAG), shine = new Paint(Paint.ANTI_ALIAS_FLAG), dk = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF(), in = new RectF();
        private Path pOuter, pInner;
        float phase = -1f;                       // 0..1 = sweeping, <0 = idle
        Metal(Context c, int kind, float cutDp) {
            this.kind = kind; cut = dp(c, cutDp); bw = dp(c, kind == STEEL || kind == PILL ? 2.2f : 3f);
            hi.setStyle(Paint.Style.STROKE); hi.setStrokeWidth(dp(c, 1.2f));
            dk.setStyle(Paint.Style.STROKE); dk.setStrokeWidth(dp(c, 1f)); dk.setColor(0x33000000);
        }
        @Override protected void onBoundsChange(android.graphics.Rect b) {
            r.set(b); r.inset(1, 1);
            in.set(r); in.inset(bw, bw);
            boolean pill = kind == PILL;
            pOuter = new Path(); pInner = new Path();
            if (pill) { pOuter.addRoundRect(r, r.height() / 2f, r.height() / 2f, Path.Direction.CW); pInner.addRoundRect(in, in.height() / 2f, in.height() / 2f, Path.Direction.CW); }
            else { pOuter = chamfer(r, cut); pInner = chamfer(in, Math.max(2f, cut - bw)); }
            int[] bc = kind == GOLD ? new int[]{SILVER0, SILVER2, 0xFF3F485A, SILVER1}
                    : kind == REDK ? new int[]{GOLD0, GOLD2, GOLD4, GOLD1}
                    : new int[]{0xFFE9C46A, 0xFF8A6A2A, 0xFF4B3A18, 0xFFD9AE4F};
            border.setShader(new LinearGradient(0, b.top, 0, b.bottom, bc, new float[]{0, .35f, .7f, 1}, Shader.TileMode.CLAMP));
            int[] fc = kind == GOLD ? new int[]{0xFFFFE08A, 0xFFF0B93C, 0xFFC98A22, 0xFF8A5A14}
                    : kind == REDK ? new int[]{0xFFFF6B57, 0xFFD6362A, 0xFF9E1F17, 0xFF5E0F0B}
                    : new int[]{0xFF566078, 0xFF3A4358, 0xFF273044, 0xFF1B2232};
            body.setShader(new LinearGradient(0, in.top, 0, in.bottom, fc, new float[]{0, .38f, .72f, 1}, Shader.TileMode.CLAMP));
            hi.setShader(new LinearGradient(in.left, 0, in.right, 0, new int[]{0x00FFFFFF, 0xCCFFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
        }
        @Override public void draw(Canvas c) {
            if (pOuter == null) return;
            c.drawPath(pOuter, border);
            c.drawPath(pInner, body);
            // top bevel light + faint engraved circuit lines
            float y1 = in.top + in.height() * 0.1f;
            c.drawLine(in.left + cut, y1, in.right - cut, y1, hi);
            if (kind != PILL) {
                float y = in.top + in.height() * 0.5f, a = in.left + in.width() * 0.07f, bb = in.left + in.width() * 0.2f;
                c.drawLine(a, y, bb, y, dk); c.drawLine(in.right - (bb - in.left), y, in.right - (a - in.left), y, dk);
            }
            if (phase >= 0f && phase <= 1f) {
                int save = c.save();
                c.clipPath(pInner);
                float band = in.width() * 0.35f;
                float x = in.left - band + (in.width() + band * 2f) * phase;
                shine.setShader(new LinearGradient(x, 0, x + band, 0, new int[]{0x00FFFFFF, 0x66FFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
                Path s = new Path();
                s.moveTo(x + band * 0.25f, in.top); s.lineTo(x + band * 1.25f, in.top); s.lineTo(x + band * 0.75f, in.bottom); s.lineTo(x - band * 0.25f, in.bottom); s.close();
                c.drawPath(s, shine);
                c.restoreToCount(save);
            }
        }
        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(ColorFilter f) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Makes the light sweep run across a Metal background every few seconds (stops when the view goes away). */
    static void shine(final View v, final Metal m, final long delayMs) {
        final ValueAnimator va = ValueAnimator.ofFloat(0f, 1.6f);
        va.setDuration(3600); va.setStartDelay(delayMs); va.setRepeatCount(ValueAnimator.INFINITE); va.setInterpolator(new LinearInterpolator());
        va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                float t = (Float) a.getAnimatedValue();
                m.phase = t > 1f ? -1f : t;
                v.invalidate();
            }
        });
        v.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View x) { if (!va.isStarted()) va.start(); }
            @Override public void onViewDetachedFromWindow(View x) { va.cancel(); }
        });
        if (v.isAttachedToWindow()) va.start();
    }

    /** silver (or gold) metallic text with a soft glow */
    static void metalText(TextView t, boolean gold) {
        float h = t.getTextSize();
        int[] cols = gold ? new int[]{GOLD0, GOLD1, GOLD3, GOLD1} : new int[]{SILVER0, SILVER1, SILVER2, 0xFFE3EBF7};
        t.getPaint().setShader(new LinearGradient(0, 0, 0, h * 1.15f, cols, new float[]{0, .4f, .75f, 1}, Shader.TileMode.CLAMP));
        t.setShadowLayer(dp(t.getContext(), 6), 0, dp(t.getContext(), 1.5f), gold ? 0x99FFB23E : 0x884FD8FF);
        t.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
        t.invalidate();
    }

    /* ───────────── circuit background with drifting sparks ───────────── */
    static class Bg extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), sp = new Paint(Paint.ANTI_ALIAS_FLAG), cp = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path[] traces = new Path[16];
        private final float[][] nodes = new float[16][2];
        private final float[][] spark = new float[26][4];     // x, y, speed, size
        private float t;
        private ValueAnimator va;
        Bg(Context c) {
            super(c);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(c, 1f));
            cp.setStyle(Paint.Style.FILL);
        }
        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            Random rnd = new Random(11);
            float u = dp(getContext(), 1);
            for (int i = 0; i < traces.length; i++) {
                Path q = new Path();
                float x = rnd.nextFloat() * w, y = rnd.nextFloat() * h;
                q.moveTo(x, y);
                int segs = 3 + rnd.nextInt(3);
                for (int s = 0; s < segs; s++) {
                    float l = (30 + rnd.nextInt(90)) * u;
                    int d = rnd.nextInt(4);
                    if (d == 0) x += l; else if (d == 1) x -= l; else if (d == 2) y += l; else y -= l;
                    if (rnd.nextBoolean()) { float k = (14 + rnd.nextInt(30)) * u; x += rnd.nextBoolean() ? k : -k; y += rnd.nextBoolean() ? k : -k; }
                    q.lineTo(x, y);
                }
                traces[i] = q; nodes[i][0] = x; nodes[i][1] = y;
            }
            for (float[] s : spark) { s[0] = rnd.nextFloat() * w; s[1] = rnd.nextFloat() * h; s[2] = 0.15f + rnd.nextFloat() * 0.5f; s[3] = (0.8f + rnd.nextFloat() * 1.8f) * u; }
        }
        void start() {
            if (va != null && va.isRunning()) return;
            va = ValueAnimator.ofFloat(0f, 1f);
            va.setDuration(9000); va.setRepeatCount(ValueAnimator.INFINITE); va.setInterpolator(new LinearInterpolator());
            va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator a) { t = (Float) a.getAnimatedValue(); invalidate(); }
            });
            va.start();
        }
        void stop() { if (va != null) va.cancel(); }
        @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); start(); }
        @Override protected void onDetachedFromWindow() { stop(); super.onDetachedFromWindow(); }
        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            p.setShader(null);
            sp.setShader(new LinearGradient(0, 0, 0, h, new int[]{0xFF0B1E3A, 0xFF07142A, 0xFF050D1B}, new float[]{0, .5f, 1}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, sp);
            sp.setShader(new RadialGradient(w * 0.5f, h * 0.2f, w * 0.9f, 0x331A5CA8, 0x00000000, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, sp);
            sp.setShader(new RadialGradient(w * (0.2f + 0.1f * (float) Math.sin(t * 6.283f)), h * 0.85f, w * 0.8f, 0x22FFB23E, 0x00000000, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, sp);
            sp.setShader(null);
            for (int i = 0; i < traces.length; i++) {
                if (traces[i] == null) continue;
                boolean gold = i % 4 == 0;
                float tw = 0.5f + 0.5f * (float) Math.sin(t * 6.283f + i);
                p.setColor(gold ? Color.argb((int) (26 + 22 * tw), 255, 200, 90) : Color.argb((int) (22 + 20 * tw), 79, 216, 255));
                c.drawPath(traces[i], p);
                cp.setColor(gold ? Color.argb((int) (80 + 60 * tw), 255, 211, 107) : Color.argb((int) (70 + 60 * tw), 79, 216, 255));
                c.drawCircle(nodes[i][0], nodes[i][1], dp(getContext(), 2.2f), cp);
            }
            for (int i = 0; i < spark.length; i++) {
                float[] s = spark[i];
                float y = (s[1] - t * h * s[2] * 1.2f) % h; if (y < 0) y += h;
                float a = 0.5f + 0.5f * (float) Math.sin(t * 12.566f * s[2] + i);
                cp.setColor(Color.argb((int) (40 + 150 * a), 255, 214, 130));
                c.drawCircle(s[0] + 6f * (float) Math.sin(t * 6.283f + i), y, s[3], cp);
            }
            // vignette
            sp.setShader(new RadialGradient(w / 2f, h / 2f, Math.max(w, h) * 0.75f, 0x00000000, 0xAA02060E, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, sp);
        }
    }

    /* ───────────── ring gauge (ping / refresh rate) ───────────── */
    static class Ring extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG), deco = new Paint(Paint.ANTI_ALIAS_FLAG),
                big = new Paint(Paint.ANTI_ALIAS_FLAG), small = new Paint(Paint.ANTI_ALIAS_FLAG), lab = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float frac = 0f, shown = 0f; private String bigT = "--", smallT = "", labT = ""; private int c1, c2;
        private ValueAnimator va;
        Ring(Context c, int color1, int color2) {
            super(c); c1 = color1; c2 = color2;
            float u = dp(c, 1);
            track.setStyle(Paint.Style.STROKE); track.setStrokeWidth(8 * u); track.setColor(0x22FFFFFF);
            arc.setStyle(Paint.Style.STROKE); arc.setStrokeWidth(8 * u); arc.setStrokeCap(Paint.Cap.ROUND);
            deco.setStyle(Paint.Style.STROKE); deco.setStrokeWidth(1.2f * u); deco.setColor(0x66E8B64B);
            big.setColor(Color.WHITE); big.setTextAlign(Paint.Align.CENTER); big.setTypeface(Typeface.DEFAULT_BOLD); big.setTextSize(24 * u);
            small.setColor(c1); small.setTextAlign(Paint.Align.CENTER); small.setTypeface(Typeface.DEFAULT_BOLD); small.setTextSize(9.5f * u); small.setLetterSpacing(0.12f);
            lab.setColor(0xFFB8C4D8); lab.setTextAlign(Paint.Align.CENTER); lab.setTextSize(8.5f * u); lab.setLetterSpacing(0.1f);
        }
        void set(float fraction, String bigText, String smallText, String label) {
            bigT = bigText; smallT = smallText; labT = label;
            final float to = Math.max(0f, Math.min(1f, fraction));
            if (va != null) va.cancel();
            va = ValueAnimator.ofFloat(shown, to); va.setDuration(900);
            va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() { @Override public void onAnimationUpdate(ValueAnimator a) { shown = (Float) a.getAnimatedValue(); invalidate(); } });
            va.start(); frac = to; invalidate();
        }
        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            arc.setShader(new SweepGradient(w / 2f, h / 2f, new int[]{c2, c1, c2}, null));
        }
        @Override protected void onDraw(Canvas c) {
            float u = dp(getContext(), 1), cx = getWidth() / 2f, cy = getHeight() / 2f, rr = Math.min(cx, cy) - 9 * u;
            c.drawCircle(cx, cy, rr + 7 * u, deco);
            RectF o = new RectF(cx - rr, cy - rr, cx + rr, cy + rr);
            c.drawCircle(cx, cy, rr, track);
            int sv = c.save(); c.rotate(-90, cx, cy);
            c.drawArc(o, 0, 360f * shown, false, arc);
            c.restoreToCount(sv);
            c.drawText(bigT, cx, cy + 4 * u, big);
            c.drawText(smallT, cx, cy + 20 * u, small);
            c.drawText(labT, cx, cy - 20 * u, lab);
        }
    }

    /* ───────────── rotating dashed halo behind the emblem ───────────── */
    static class Halo extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), g = new Paint(Paint.ANTI_ALIAS_FLAG);
        Halo(Context c) {
            super(c);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(c, 2f)); p.setColor(0xAAE8B64B);
            p.setPathEffect(new android.graphics.DashPathEffect(new float[]{dp(c, 26), dp(c, 9), dp(c, 6), dp(c, 9)}, 0));
        }
        @Override protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, r = Math.min(cx, cy) - dp(getContext(), 4);
            g.setShader(new RadialGradient(cx, cy, r, 0x554FD8FF, 0x00000000, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, r, g);
            c.drawCircle(cx, cy, r - dp(getContext(), 2), p);
        }
    }

    /* ───────────── small rotating globe (server status) ───────────── */
    static class Globe extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), f = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float t; private ValueAnimator va; boolean ok = true;
        Globe(Context c) { super(c); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(c, 1.1f)); }
        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            va = ValueAnimator.ofFloat(0f, 1f); va.setDuration(9000); va.setRepeatCount(ValueAnimator.INFINITE); va.setInterpolator(new LinearInterpolator());
            va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() { @Override public void onAnimationUpdate(ValueAnimator a) { t = (Float) a.getAnimatedValue(); invalidate(); } });
            va.start();
        }
        @Override protected void onDetachedFromWindow() { if (va != null) va.cancel(); super.onDetachedFromWindow(); }
        @Override protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, r = Math.min(cx, cy) - 3;
            f.setShader(new RadialGradient(cx - r * 0.3f, cy - r * 0.3f, r * 1.4f, ok ? 0xFF2B8CC4 : 0xFF6B7380, 0xFF08203A, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, r, f);
            p.setColor(ok ? 0x884FD8FF : 0x66AAAAAA);
            c.drawCircle(cx, cy, r, p);
            for (int i = 0; i < 3; i++) {
                float k = (float) Math.cos((t + i / 3f) * 3.1416f);
                c.drawOval(new RectF(cx - r * Math.abs(k), cy - r, cx + r * Math.abs(k), cy + r), p);
            }
            c.drawLine(cx - r, cy, cx + r, cy, p);
            c.drawOval(new RectF(cx - r, cy - r * 0.5f, cx + r, cy + r * 0.5f), p);
        }
    }

    /** gold ring + dark centre used for the small round badges (crown, gear, lock) */
    static class Badge extends Drawable {
        private final Paint b = new Paint(Paint.ANTI_ALIAS_FLAG), f = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean hex;
        Badge(Context c, boolean hexagon) { hex = hexagon; b.setStyle(Paint.Style.STROKE); b.setStrokeWidth(dp(c, 2f)); }
        @Override protected void onBoundsChange(android.graphics.Rect r) {
            b.setShader(new LinearGradient(0, r.top, 0, r.bottom, new int[]{GOLD0, GOLD2, GOLD4, GOLD1}, null, Shader.TileMode.CLAMP));
            f.setShader(new LinearGradient(0, r.top, 0, r.bottom, new int[]{0xFF1B2F52, 0xFF0A1730}, null, Shader.TileMode.CLAMP));
        }
        @Override public void draw(Canvas c) {
            RectF r = new RectF(getBounds()); r.inset(3, 3);
            Path p = new Path();
            if (hex) {
                float cx = r.centerX(), cy = r.centerY(), rad = Math.min(r.width(), r.height()) / 2f;
                for (int i = 0; i < 6; i++) { double a = Math.toRadians(60 * i - 30); float x = cx + (float) (rad * Math.cos(a)), y = cy + (float) (rad * Math.sin(a)); if (i == 0) p.moveTo(x, y); else p.lineTo(x, y); }
                p.close();
            } else p.addOval(r, Path.Direction.CW);
            c.drawPath(p, f); c.drawPath(p, b);
        }
        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(ColorFilter cf) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /* ───────────── gold progress bar ───────────── */
    static class Bar extends View {
        private final Paint t = new Paint(Paint.ANTI_ALIAS_FLAG), f = new Paint(Paint.ANTI_ALIAS_FLAG), g = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float shown = 0f; private ValueAnimator va;
        Bar(Context c) { super(c); t.setColor(0x33FFFFFF); }
        void set(int pct) {
            final float to = Math.max(0, Math.min(100, pct)) / 100f;
            if (va != null) va.cancel();
            va = ValueAnimator.ofFloat(shown, to); va.setDuration(260);
            va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() { @Override public void onAnimationUpdate(ValueAnimator a) { shown = (Float) a.getAnimatedValue(); invalidate(); } });
            va.start();
        }
        @Override protected void onDraw(Canvas c) {
            float h = getHeight(), w = getWidth(), r = h / 2f;
            c.drawRoundRect(new RectF(0, 0, w, h), r, r, t);
            float fw = Math.max(h, w * shown);
            f.setShader(new LinearGradient(0, 0, fw, 0, new int[]{GOLD3, GOLD1, GOLD0}, null, Shader.TileMode.CLAMP));
            g.setShader(null); g.setColor(0x55FFD36B);
            c.drawRoundRect(new RectF(0, -2, fw, h + 2), r, r, g);
            c.drawRoundRect(new RectF(0, 0, fw, h), r, r, f);
        }
    }

    /** Full-screen "loading" screen in the same theme: emblem, rotating halo, title, percent, gold bar, file line. */
    static class Loader extends android.widget.FrameLayout {
        final TextView title, pct, file, info; final Bar bar; private final View halo;
        private android.animation.ObjectAnimator spin;
        Loader(Context c) {
            super(c);
            setClickable(true);
            addView(new Bg(c), new LayoutParams(-1, -1));
            android.widget.LinearLayout col = new android.widget.LinearLayout(c);
            col.setOrientation(android.widget.LinearLayout.VERTICAL); col.setGravity(android.view.Gravity.CENTER);
            col.setPadding((int) dp(c, 28), 0, (int) dp(c, 28), 0);
            android.widget.FrameLayout eb = new android.widget.FrameLayout(c);
            halo = new Halo(c);
            eb.addView(halo, new LayoutParams((int) dp(c, 210), (int) dp(c, 210), android.view.Gravity.CENTER));
            android.widget.ImageView em = new android.widget.ImageView(c);
            em.setImageResource(R.drawable.emblem); em.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            eb.addView(em, new LayoutParams((int) dp(c, 190), (int) dp(c, 125), android.view.Gravity.CENTER));
            col.addView(eb, new android.widget.LinearLayout.LayoutParams((int) dp(c, 210), (int) dp(c, 210)));
            title = new TextView(c); title.setText("LOADING"); title.setTextSize(21); title.setLetterSpacing(0.18f); title.setGravity(android.view.Gravity.CENTER);
            metalText(title, true);
            android.widget.LinearLayout.LayoutParams tl = new android.widget.LinearLayout.LayoutParams(-2, -2); tl.topMargin = (int) dp(c, 18);
            col.addView(title, tl);
            pct = new TextView(c); pct.setText("0%"); pct.setTextSize(38); pct.setTypeface(Typeface.DEFAULT_BOLD); pct.setTextColor(Color.WHITE);
            pct.setShadowLayer(dp(c, 8), 0, 0, 0xAA4FD8FF);
            col.addView(pct, new android.widget.LinearLayout.LayoutParams(-2, -2));
            bar = new Bar(c);
            android.widget.LinearLayout.LayoutParams bl = new android.widget.LinearLayout.LayoutParams(-1, (int) dp(c, 10)); bl.topMargin = (int) dp(c, 10);
            col.addView(bar, bl);
            file = new TextView(c); file.setTextColor(SILVER1); file.setTextSize(13); file.setGravity(android.view.Gravity.CENTER); file.setMaxLines(2);
            android.widget.LinearLayout.LayoutParams fl = new android.widget.LinearLayout.LayoutParams(-1, -2); fl.topMargin = (int) dp(c, 14);
            col.addView(file, fl);
            info = new TextView(c); info.setTextColor(CYAN); info.setTextSize(11); info.setLetterSpacing(0.1f); info.setGravity(android.view.Gravity.CENTER);
            android.widget.LinearLayout.LayoutParams il = new android.widget.LinearLayout.LayoutParams(-1, -2); il.topMargin = (int) dp(c, 6);
            col.addView(info, il);
            addView(col, new LayoutParams(-1, -1));
        }
        void setProgress(int p) { bar.set(p); }
        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            spin = android.animation.ObjectAnimator.ofFloat(halo, "rotation", 0f, 360f);
            spin.setDuration(9000); spin.setRepeatCount(ValueAnimator.INFINITE); spin.setInterpolator(new LinearInterpolator()); spin.start();
        }
        @Override protected void onDetachedFromWindow() { if (spin != null) spin.cancel(); super.onDetachedFromWindow(); }
    }
}
