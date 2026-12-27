package com.mhx.voice;

/** Real-time male / female voice changer: pitch-synchronous overlap-add with a separate formant shift. Mono 16-bit. */
public final class VoiceChanger {
    private static final int N = 1 << 15, M = N - 1;
    private final float[] in = new float[N], out = new float[N], wt = new float[N];
    private final int rate, tMin, tMax, tUn, delay;
    /** 0 none, 1 girl, 2 boy, 3 smooth, 4 cartoon, 5 alien, 6 elf, 7 heavy */
    private final int preset;
    private static final double[][] P = {       // target Hz, min ratio, max ratio, formant, tone tilt
        {0, 1, 1, 1, 0}, {270, 1.2, 2.1, 1.18, -0.15}, {108, 0.6, 0.9, 0.84, 0.35}, {125, 0.75, 0.95, 0.94, 0.5},
        {340, 1.5, 2.4, 1.35, -0.15}, {150, 0.8, 1.3, 1.1, 0}, {290, 1.3, 2.0, 1.25, -0.35}, {85, 0.5, 0.75, 0.76, 0.5}};
    private final float[] echo = new float[N];
    /** Measured from the uploaded sample (preset 8). */
    public static volatile double customF0 = 0, customTilt = 0;
    private double level = 3000, gain = 1, post = 1;
    /** Sliders of the selected voice: volume 0..100 (50 = normal), noise 0..100, tone -12..12 semitones, sharp -10..10. */
    public static volatile int adjVolume = 50, adjNoise = 0, adjTone = 0, adjSharp = 0;
    private long clock = 0;
    private final java.util.Random rnd = new java.util.Random();
    private long written = 0, emitted = 0;
    private double synth = 0, mark = 0, avgF0 = 150, ratio = 1;
    private int period, hang = 0;
    private boolean voiced = false;
    private float lastIn = 0, hp = 0, low = 0;

    public VoiceChanger(int rate, int preset) {
        this.rate = rate;
        this.preset = preset < 0 || preset > P.length ? 0 : preset;
        tMin = rate / 400; tMax = rate / 80; tUn = rate / 200;
        delay = rate / 20;                                   // 50 ms: every grain has all its input, no cut edges
        period = tUn;
    }

    /** Replaces buf[0..n) with the changed voice. n must be well below 8000. */
    public void process(short[] buf, int n) {
        double e = 0;
        for (int i = 0; i < n; i++) e += (double) buf[i] * buf[i];
        boolean noise = adjNoise > 0 && Math.sqrt(e / n) < adjNoise * 12;   // only room noise in this block
        if (preset != 0) change(buf, n);                     // None keeps the real voice
        double want = (noise ? 1 - adjNoise * 0.0095 : 1) * adjVolume / 50.0;
        double from = post;
        post += (want - post) * (want > post ? 0.6 : 0.15);  // opens fast, closes gently
        if (Math.abs(post - 1) < 0.01 && Math.abs(from - 1) < 0.01) return;
        for (int i = 0; i < n; i++) {
            double v = buf[i] * (from + (post - from) * i / n);
            buf[i] = (short) Math.round(30000 * Math.tanh(v / 30000));
        }
    }

    private void change(short[] buf, int n) {
        for (int i = 0; i < n; i++) {                        // remove rumble / DC
            hp = 0.99f * (hp + buf[i] - lastIn);
            lastIn = buf[i];
            in[(int) ((written + i) & M)] = hp;
        }
        written += n;
        detect();
        boolean custom = preset == P.length;
        double[] cfg = custom ? new double[]{customF0 > 0 ? customF0 : avgF0, 0.5, 2.2, 1, customTilt} : P[preset];
        double want = clamp(cfg[0] / avgF0, cfg[1], cfg[2]);
        want *= Math.pow(2, adjTone / 12.0);
        ratio += (want - ratio) * 0.15;                      // glide, no jumps
        double formant = custom ? clamp(Math.pow(want, 0.3), 0.8, 1.22) : cfg[3];
        formant *= 1 + adjSharp * 0.025;
        long end = written - delay;
        while (true) {
            int t = voiced ? period : tUn;
            double f = voiced ? formant : 1 + (formant - 1) * 0.6;
            double wobble = preset == 6 ? 1 + 0.035 * Math.sin(2 * Math.PI * 5.5 * synth / rate) : 1;
            double step = voiced ? t / (ratio * wobble) : t;
            int half = (int) Math.max(t / f, step);          // grains always overlap, so no holes in the sound
            if (synth - half >= end) break;
            while (mark + t / 2.0 < synth) mark = nextMark(mark, t);
            long s = (long) synth, a = (long) mark;
            for (int j = -half; j < half; j++) {
                long o = s + j;
                if (o < emitted) continue;
                double src = a + j * f;
                long k = (long) Math.floor(src);
                if (k < 1 || k + 2 >= written) continue;
                float fr = (float) (src - k);
                float y0 = in[(int) ((k - 1) & M)], y1 = in[(int) (k & M)], y2 = in[(int) ((k + 1) & M)], y3 = in[(int) ((k + 2) & M)];
                float x = y1 + 0.5f * fr * (y2 - y0 + fr * (2 * y0 - 5 * y1 + 4 * y2 - y3 + fr * (3 * (y1 - y2) + y3 - y0)));   // cubic: less hiss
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
            v += (float) cfg[4] * low;
            long now = clock++;
            if (preset == 5) {                               // alien: metallic ring + short echo
                v *= (float) (0.45 + 0.55 * Math.sin(2 * Math.PI * 75 * now / rate));
                v += 0.35f * echo[(int) ((now - rate / 80) & M)];
            } else if (preset == 6) {                        // elf: light shimmer
                v += 0.18f * echo[(int) ((now - rate / 25) & M)];
            }
            echo[(int) (now & M)] = v;
            v = (float) (31000 * Math.tanh(v / 31000));      // soft limit, no crackle
            buf[i] = (short) Math.round(v);
        }
        stabilise(buf, n);
    }

    /** Keeps quiet and loud speech at about the same loudness; silence and room noise are not boosted. */
    private void stabilise(short[] buf, int n) {
        double e = 0;
        for (int i = 0; i < n; i++) e += (double) buf[i] * buf[i];
        double rms = Math.sqrt(e / n);
        double from = gain;
        if (rms > 350) {                                     // do not pump up room hiss
            level += (rms - level) * (rms > level ? 0.3 : 0.04);
            gain += (clamp(4500 / level, 0.5, 2.5) - gain) * 0.15;
        }
        for (int i = 0; i < n; i++) {
            double v = buf[i] * (from + (gain - from) * i / n);
            buf[i] = (short) Math.round(29000 * Math.tanh(v / 29000));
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
