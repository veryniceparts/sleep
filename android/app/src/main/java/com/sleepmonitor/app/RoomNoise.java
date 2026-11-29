package com.sleepmonitor.app;

/**
 * Room-noise subtraction (fan, humidifier): the same computation as bandPowers / levelAboveNoise in app.js.
 * A calibrated background is the power in 24 pitch bands (60 Hz – 8 kHz); the level of a frame is measured
 * above it (spectral subtraction with a safety margin). Not thread-safe: one instance per audio thread.
 */
final class RoomNoise {
    static final int BANDS = 24;
    static final double OVERSUB = 3; // same as NOISE_OVERSUB in app.js
    private static final double[] EDGES = new double[BANDS + 1];
    static { for (int i = 0; i <= BANDS; i++) EDGES[i] = 60 * Math.pow(8000.0 / 60, i / (double) BANDS); }

    private double[] re, im, win;
    private double w2;
    private final double[] bands = new double[BANDS];

    /** Power per band of the first power-of-two samples of buf[0..n) (16-bit PCM) at the given sample rate. */
    double[] bandPowers(short[] buf, int n, int rate) {
        int size = 1;
        while (size * 2 <= n && size < 8192) size *= 2;
        if (re == null || re.length != size) {
            re = new double[size]; im = new double[size]; win = new double[size]; w2 = 0;
            for (int i = 0; i < size; i++) { win[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / (size - 1)); w2 += win[i] * win[i]; }
        }
        for (int i = 0; i < size; i++) { re[i] = buf[i] / 32768.0 * win[i]; im[i] = 0; }
        fft(re, im);
        double df = rate / (double) size;
        for (int b = 0; b < BANDS; b++) {
            int k0 = Math.max(1, (int) Math.ceil(EDGES[b] / df)), k1 = Math.min(size / 2 - 1, (int) Math.floor(EDGES[b + 1] / df));
            double p = 0;
            for (int k = k0; k <= k1; k++) p += re[k] * re[k] + im[k] * im[k];
            bands[b] = k1 >= k0 ? (2 * p) / (w2 * size) : 0;
        }
        return bands;
    }

    /** Level in relative dB (0 = silence, ~100 = full scale) of what is above the room noise. */
    static double levelAbove(double[] bp, double[] profile) {
        double p = 0;
        for (int b = 0; b < BANDS; b++) { double d = bp[b] - OVERSUB * profile[b]; if (d > 0) p += d; }
        return Math.max(0, 20 * Math.log10(Math.sqrt(p) + 1e-10) + 100);
    }

    private static void fft(double[] re, double[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) { double t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = -2 * Math.PI / len, wr = Math.cos(ang), wi = Math.sin(ang);
            for (int i = 0; i < n; i += len) {
                double cr = 1, ci = 0;
                for (int k = 0; k < len / 2; k++) {
                    int a = i + k, b = a + len / 2;
                    double xr = re[b] * cr - im[b] * ci, xi = re[b] * ci + im[b] * cr;
                    re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi;
                    double t = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = t;
                }
            }
        }
    }
}
