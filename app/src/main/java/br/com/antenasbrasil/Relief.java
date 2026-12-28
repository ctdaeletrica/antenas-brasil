package br.com.antenasbrasil;

/** Efeito do relevo em um trajeto: altura útil da torre e o morro que mais atrapalha. */
final class Relief {
    interface Ground { double at(double lat, double lon); }

    static final double TOWER = 30, PHONE = 1.5;
    private static final double EARTH = 2 * 8.495e6, NONE = -1e9;
    static final Relief FLAT = new Relief(TOWER, NONE, NONE);

    /** Altura da antena sobre o terreno médio do trajeto. */
    final double hb;
    /** Obstrução sem a frequência: v = k * raiz(2 / comprimento de onda). flat é a do chão plano, já contida no Hata. */
    private final double k, flat;

    private Relief(double hb, double k, double flat) {
        this.hb = hb;
        this.k = k;
        this.flat = flat;
    }

    /** Altitudes a cada step metros, da antena (0) até o celular (last). */
    static Relief path(double[] e, int last, double step, double mean, double tolerance) {
        double tx = e[0] + TOWER, rx = e[last] + PHONE, d = last * step, k = NONE, flat = NONE;
        for (int i = 1; i < last; i++) {
            double d1 = i * step, d2 = d - d1, w = Math.sqrt(d / (d1 * d2)), curve = d1 * d2 / EARTH - tolerance;
            k = Math.max(k, (e[i] + curve - (tx + (rx - tx) * d1 / d)) * w);
            flat = Math.max(flat, (curve - (TOWER + (PHONE - TOWER) * d1 / d)) * w);
        }
        // Torre no alto ganha alcance; em baixada o prejuízo já vem da obstrução.
        return new Relief(Math.max(TOWER, Math.min(100, tx - mean)), k, flat);
    }

    /** O modelo de altitude inclui parte dos prédios e árvores: ignora saliências pequenas. */
    static double tolerance(int area) { return area == Coverage.RURAL ? 5 : 10; }

    static Relief between(Ground g, double lat1, double lon1, double lat2, double lon2, double meters, double pixel, int area) {
        int n = (int) Math.max(1, Math.min(200, Math.ceil(meters / pixel)));
        double[] e = new double[n + 1];
        double sum = 0;
        for (int i = 0; i <= n; i++) {
            e[i] = g.at(lat1 + (lat2 - lat1) * i / n, lon1 + (lon2 - lon1) * i / n);
            sum += e[i];
        }
        return path(e, n, meters / n, sum / (n + 1), tolerance(area));
    }

    /** Perda extra por difração em gume de faca (ITU-R P.526). */
    double shadow(int mhz) {
        double f = Math.sqrt(2 * mhz / 299.792458);
        return Math.max(0, knife(k * f) - knife(flat * f));
    }

    private static double knife(double v) {
        return v <= -.78 ? 0 : 6.9 + 20 * Math.log10(Math.sqrt((v - .1) * (v - .1) + 1) + v - .1);
    }
}
