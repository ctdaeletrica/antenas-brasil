package br.com.antenasbrasil;

import android.graphics.Bitmap;

/** Área alcançada por uma antena com o relevo, em volta dela. */
final class Reach {
    private static final int RAYS = 240, STEPS = 110;

    final double lat, lon, radius;
    /** Raio do círculo de mesma área, o ponto mais longe e a razão entre a área com relevo e a do chão plano. */
    final double strong, limit, farthest, ratio;
    private final float[][] margin = new float[RAYS][STEPS + 1];

    /** Raio a examinar: torre em lugar alto passa do limite calculado para chão plano. */
    static double search(Coverage c) { return Math.min(35000, c.limit * 1.9); }

    Reach(Site s, Coverage c, int area, Relief.Ground g) {
        lat = s.lat;
        lon = s.lon;
        radius = search(c);
        double step = radius / STEPS, dy = step / 110574, dx = dy / Math.cos(Math.toRadians(lat)), far = 0, a1 = 0, a2 = 0;
        for (int r = 0; r < RAYS; r++) {
            double t = 2 * Math.PI * r / RAYS, sy = Math.cos(t) * dy, sx = Math.sin(t) * dx;
            double[] e = new double[STEPS + 1];
            e[0] = g.at(lat, lon);
            double sum = e[0];
            margin[r][0] = 99;
            for (int i = 1; i <= STEPS; i++) {
                sum += e[i] = g.at(lat + sy * i, lon + sx * i);
                double m = Coverage.MAX_LOSS - Coverage.loss(c.mhz, area, i * step,
                    Relief.path(e, i, step, sum / (i + 1), Relief.tolerance(area)));
                margin[r][i] = (float) m;
                if (m >= 0) { a2 += i; far = Math.max(far, i * step); }
                if (m >= Coverage.INDOOR) a1 += i;
            }
        }
        // Cada amostra vale um setor de anel de área 2*pi*i*passo^2/RAYS.
        strong = step * Math.sqrt(2 * a1 / RAYS);
        limit = step * Math.sqrt(2 * a2 / RAYS);
        farthest = far;
        ratio = Math.pow(limit / c.limit, 2);
    }

    double margin(double ray, double step) {
        int r = (int) Math.floor(ray), i = (int) step;
        if (i >= STEPS) return -99;
        double fr = ray - r, fi = step - i;
        float[] a = margin[r % RAYS], b = margin[(r + 1) % RAYS];
        return (a[i] * (1 - fi) + a[i + 1] * fi) * (1 - fr) + (b[i] * (1 - fi) + b[i + 1] * fi) * fr;
    }

    /** Mancha com norte para cima; o quadrado vai de -radius a +radius. */
    Bitmap draw(int size, int color) {
        byte[] level = new byte[size * size];
        double half = size / 2.0;
        for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) {
            double ex = (x + .5 - half) / half, no = (half - y - .5) / half, d = Math.hypot(ex, no);
            if (d >= 1) continue;
            double ray = (Math.atan2(ex, no) / (2 * Math.PI) + 1) % 1 * RAYS, m = margin(ray, d * STEPS);
            level[y * size + x] = (byte) (m >= Coverage.INDOOR ? 2 : m >= 0 ? 1 : 0);
        }
        int[] px = new int[size * size];
        int rgb = color & 0xFFFFFF;
        for (int y = 1; y < size - 1; y++) for (int x = 1; x < size - 1; x++) {
            int i = y * size + x, l = level[i];
            if (l == 0) continue;
            boolean edge = level[i - 1] < l || level[i + 1] < l || level[i - size] < l || level[i + size] < l;
            px[i] = rgb | (edge ? 0xE0 : l == 2 ? 0x66 : 0x2E) << 24;
        }
        return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888);
    }
}
