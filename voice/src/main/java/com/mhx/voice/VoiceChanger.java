package com.mhx.voice;

/** Real-time male / female voice changer (pitch-synchronous overlap-add). Mono 16-bit, about 30 ms delay. */
public final class VoiceChanger {
    private static final int N = 1 << 15, M = N - 1;
    private final float[] in = new float[N], out = new float[N], wt = new float[N];
    private final int rate, tMin, tMax, tUn, delay;
    private final double target;
    private final boolean female;
    private final java.util.Random rnd = new java.util.Random();
    private float lastIn = 0, hp = 0, low = 0;
    private long written = 0, emitted = 0;
    private double synth = 0, mark = 0, avgF0 = 0;
    private int period;
    private boolean voiced = false;

    public VoiceChanger(int rate, boolean female) {
        this.rate = rate;
        target = female ? 200.0 : 115.0;
        this.female = female;
        tMin = rate / 400; tMax = rate / 80; tUn = rate / 200;
        delay = rate / 40;                           // 25 ms
        period = tUn;
    }

    /** Replaces buf[0..n) with the changed voice. n must be well below 8000. */
    public void process(short[] buf, int n) {
        for (int i = 0; i < n; i++) {                // remove rumble / DC before analysing
            hp = 0.985f * (hp + buf[i] - lastIn);
            lastIn = buf[i];
            in[(int) ((written + i) & M)] = hp;
        }
        written += n;
        detect();
        double ratio = 1, formant = 1;
        if (avgF0 > 0) {
            double r = clamp(target / avgF0, 0.58, 1.8);
            formant = clamp(Math.pow(r, 0.3), 0.86, 1.16);
            ratio = voiced ? r : 1;
        }
        long end = written - delay;                 // output is final up to here
        while (synth < end + (voiced ? period : tUn) / formant) {
            int t = voiced ? period : tUn;
            while (mark + t / 2.0 < synth) mark = nextMark(mark, t);
            int half = (int) (t / formant);
            long s = (long) synth, a = (long) mark;
            for (int j = -half; j < half; j++) {
                long o = s + j;
                if (o < emitted) continue;
                double src = a + j * formant;
                long k = (long) Math.floor(src);
                if (k < 0 || k + 1 >= written) continue;
                float fr = (float) (src - k);
                float x = in[(int) (k & M)] * (1 - fr) + in[(int) ((k + 1) & M)] * fr;
                float w = (float) (0.5 + 0.5 * Math.cos(Math.PI * j / half));
                out[(int) (o & M)] += x * w;
                wt[(int) (o & M)] += w;
            }
            // breath / "s" sounds must not repeat at a fixed rate (that buzzes); voices get a tiny natural wobble
            synth += t / ratio * (1 + (rnd.nextDouble() - 0.5) * (voiced ? 0.012 : 0.6));
        }
        for (int i = 0; i < n; i++) {
            long p = written - n + i - delay;
            float v = 0;
            if (p >= 0) {
                int q = (int) (p & M);
                v = out[q] / Math.max(wt[q], 0.6f);
                out[q] = 0; wt[q] = 0;
                emitted = p + 1;
            }
            low += 0.12f * (v - low);                // tone: lighter for female, warmer for male
            v = female ? v - 0.18f * low : v + 0.22f * low;
            buf[i] = (short) Math.max(-32768, Math.min(32767, Math.round(v)));
        }
    }

    /** Next analysis mark: one period later, shifted so the waveform lines up with the previous one. */
    private double nextMark(double prev, int t) {
        long base = (long) prev + t;
        if (!voiced || base + t >= written || prev < t) return base;
        int best = 0; double bestScore = -2;
        for (int d = -t / 5; d <= t / 5; d++) {
            double s = corr((long) prev - t / 2, base + d - t / 2, t, 3);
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
        if (Math.sqrt(energy / (len / 4)) < 150) { voiced = false; return; }
        double[] c = new double[tMax + 1];
        double max = 0;
        for (int t = tMin; t <= tMax; t += 2) {
            c[t] = corr(a, a - t, len, 4);
            if (c[t] > max) max = c[t];
        }
        if (max < (voiced ? 0.42 : 0.55)) { voiced = false; return; }
        int t = tMin;                                // shortest strong peak -> avoids octave errors
        while (t <= tMax && c[t] < max * 0.9) t += 2;
        while (t + 2 <= tMax && c[t + 2] > c[t]) t += 2;
        period = t; voiced = true;
        double f0 = (double) rate / t;
        avgF0 = avgF0 == 0 ? f0 : avgF0 * 0.975 + f0 * 0.025;
    }

    private static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }
}
