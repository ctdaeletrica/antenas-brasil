package br.com.antenasbrasil;

import java.util.ArrayList;
import java.util.List;

/**
 * Alcance estimado por Okumura-Hata / COST-231, com torre de 30 m e celular a 1,5 m, em chão plano;
 * o relevo entra por Relief.
 * A Anatel não publica altura, potência nem azimute no arquivo aberto, então é só ordem de grandeza.
 */
final class Coverage {
    static final int URBAN = 0, SUBURBAN = 1, RURAL = 2;
    static final String[] AREA = {"área urbana densa", "área urbana aberta", "área rural"};
    static final double MAX_LOSS = 140, INDOOR = 15;

    final String gen;
    final int mhz;
    final double strong, limit;

    private Coverage(String gen, int mhz, int area) {
        this.gen = gen;
        this.mhz = mhz;
        limit = meters(mhz, area, MAX_LOSS);
        strong = meters(mhz, area, MAX_LOSS - INDOOR);
    }

    static int area(int placesWithin2Km) {
        return placesWithin2Km >= 15 ? URBAN : placesWithin2Km >= 4 ? SUBURBAN : RURAL;
    }

    static double meters(int mhz, int area, double loss) {
        return 1000 * Math.pow(10, (loss - at1km(mhz, area, Relief.TOWER)) / slope(Relief.TOWER));
    }

    /** Perda em dB à distância dada; o inverso de meters(). */
    static double loss(int mhz, int area, double meters, Relief r) {
        return at1km(mhz, area, r.hb) + slope(r.hb) * Math.log10(Math.max(30, meters) / 1000) + r.shadow(mhz);
    }

    private static double slope(double hb) { return 44.9 - 6.55 * Math.log10(hb); }

    private static double at1km(int mhz, int area, double hb) {
        double lf = Math.log10(mhz), lh = Math.log10(hb);
        double at1km = (mhz <= 1500 ? 69.55 + 26.16 * lf : 46.3 + 33.9 * lf) - 13.82 * lh;
        if (area == SUBURBAN) at1km -= 2 * Math.pow(Math.log10(mhz / 28.0), 2) + 5.4;
        if (area == RURAL) at1km -= 4.78 * lf * lf - 18.33 * lf + 40.94;
        return at1km;
    }

    /** Zero se não for uma frequência possível. */
    static int mhz(String n) {
        n = n.trim();
        return n.matches("[0-9]{3,5}") ? Integer.parseInt(n) : 0;
    }

    /** Uma estimativa por geração, sempre pela faixa mais baixa, que é a que chega mais longe. */
    static List<Coverage> of(String bands, int area) {
        List<Coverage> out = new ArrayList<>();
        for (String part : bands.split(";")) {
            int colon = part.indexOf(':');
            if (colon < 0) continue;
            int low = Integer.MAX_VALUE;
            for (String n : part.substring(colon + 1).replace("MHz", "").split(","))
                if (mhz(n) > 0) low = Math.min(low, mhz(n));
            if (low < Integer.MAX_VALUE) out.add(new Coverage(part.substring(0, colon).trim(), low, area));
        }
        return out;
    }

    static Coverage widest(List<Coverage> list) {
        Coverage best = null;
        for (Coverage c : list) if (best == null || c.limit > best.limit) best = c;
        return best;
    }

    static String text(double m) {
        if (m < 1000) return "~" + Math.max(50, Math.round(m / 50) * 50) + " m";
        return m < 10000 ? String.format(new java.util.Locale("pt", "BR"), "~%.1f km", m / 1000)
            : "~" + Math.round(m / 1000) + " km";
    }
}
