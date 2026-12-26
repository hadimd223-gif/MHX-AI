package com.mhx.voice;

/** Real-time male / female voice changer: pitch-synchronous overlap-add with a separate formant shift. Mono 16-bit. */
public final class VoiceChanger {
    private static final int N = 1 << 15, M = N - 1;
    private final float[] in = new float[N], out = new float[N], wt = new float[N];
    private final int rate, tMin, tMax, tUn, delay;
    private final boolean female;
    private final java.util.Random rnd = new java.util.Random();
    private long written = 0, emitted = 0;
    private double synth = 0, mark = 0, avgF0 = 150, ratio = 1;
    private int period, hang = 0;
    private boolean voiced = false;
    private float lastIn = 0, hp = 0, low = 0;

    public VoiceChanger(int rate, boolean female) {
        this.rate = rate;
        this.female = female;
        tMin = rate / 400; tMax = rate / 80; tUn = rate / 200;
        delay = rate * 3 / 100;                              // 30 ms
        period = tUn;
    }

    /** Replaces buf[0..n) with the changed voice. n must be well below 8000. */
    public void process(short[] buf, int n) {
        for (int i = 0; i < n; i++) {                        // remove rumble / DC
            hp = 0.99f * (hp + buf[i] - lastIn);
            lastIn = buf[i];
            in[(int) ((written + i) & M)] = hp;
        }
        written += n;
        detect();
        // always an audible change: female = higher pitch and smaller throat, male = lower pitch and bigger throat
        double want = female ? clamp(270 / avgF0, 1.2, 2.1) : clamp(108 / avgF0, 0.6, 0.9);
        ratio += (want - ratio) * 0.15;                      // glide, no jumps
        double formant = female ? 1.18 : 0.84;
        long end = written - delay;
        while (true) {
            int t = voiced ? period : tUn;
            double f = voiced ? formant : 1 + (formant - 1) * 0.6;
            double step = voiced ? t / ratio : t;
            int half = (int) Math.max(t / f, step);          // grains always overlap, so no holes in the sound
            if (synth - half >= end) break;
            while (mark + t / 2.0 < synth) mark = nextMark(mark, t);
            long s = (long) synth, a = (long) mark;
            for (int j = -half; j < half; j++) {
                long o = s + j;
                if (o < emitted) continue;
                double src = a + j * f;
                long k = (long) Math.floor(src);
                if (k < 0 || k + 1 >= written) continue;
                float fr = (float) (src - k);
                float x = in[(int) (k & M)] * (1 - fr) + in[(int) ((k + 1) & M)] * fr;
                float w = (float) (0.5 + 0.5 * Math.cos(Math.PI * j / half));
                out[(int) (o & M)] += x * w;
                wt[(int) (o & M)] += w;
            }
            synth += voiced ? step : step * (0.7 + rnd.nextDouble() * 0.6);
        }
        for (int i = 0; i < n; i++) {
            long p = written - n + i - delay;
            float v = 0;
            if (p >= 0) {
                int q = (int) (p & M);
                if (wt[q] > 1e-3f) v = out[q] / Math.max(wt[q], 0.35f);
                out[q] = 0; wt[q] = 0;
                emitted = p + 1;
            }
            low += 0.1f * (v - low);                         // tone: brighter female, warmer male
            v = female ? v - 0.15f * low : v + 0.35f * low;
            v = (float) (31000 * Math.tanh(v / 31000));      // soft limit, no crackle
            buf[i] = (short) Math.round(v);
        }
    }

    /** Next analysis mark: one period later, shifted so the waveform lines up with the previous one. */
    private double nextMark(double prev, int t) {
        long base = (long) prev + t;
        if (!voiced || base + t / 2 >= written || prev < t) return base;
        int len = (int) Math.min(t, written - base - t / 5 + t / 2);
        int best = 0; double bestScore = -2;
        for (int d = -t / 5; d <= t / 5; d++) {
            double s = corr((long) prev - t / 2, base + d - t / 2, len, 3);
            if (s > bestScore) { bestScore = s; best = d; }
        }
        return base + best;
    }

    private double corr(long a, long b, int len, int step) {
        double xy = 0, xx = 1e-9, yy = 1e-9;
        for (int i = 0; i < len; i += step) {
            float x = in[(int) ((a + i) & M)], y = in[(int) ((b + i) & M)];
            xy += x * y; xx += x * x; yy += y * y;
        }
        return xy / Math.sqrt(xx * yy);
    }

    private void detect() {
        int len = tMax * 2;
        if (written < len + tMax) return;
        long a = written - len;
        double energy = 0;
        for (int i = 0; i < len; i += 4) { float x = in[(int) ((a + i) & M)]; energy += x * x; }
        double max = 0;
        double[] c = new double[tMax + 1];
        if (Math.sqrt(energy / (len / 4)) >= 120)
            for (int t = tMin; t <= tMax; t += 2) {
                c[t] = corr(a, a - t, len, 4);
                if (c[t] > max) max = c[t];
            }
        if (max < (voiced ? 0.35 : 0.5)) {                   // short drop-outs do not break a vowel
            if (hang > 0) hang--; else voiced = false;
            return;
        }
        int t = tMin;
        while (t <= tMax && c[t] < max * 0.9) t += 2;
        while (t + 2 <= tMax && c[t + 2] > c[t]) t += 2;
        period = voiced && Math.abs(t - period) < period / 6 ? (period + t) / 2 : t;
        voiced = true; hang = 2;
        avgF0 = avgF0 * 0.95 + (double) rate / period * 0.05;
    }

    private static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }
}
