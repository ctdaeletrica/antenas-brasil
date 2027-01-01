package br.com.antenasbrasil;

import android.os.Build;
import android.telephony.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Célula em que o celular está registrado e a estimativa de qual antena da Anatel ela é. */
final class Cell {
    private static final int NA = Integer.MAX_VALUE;

    String gen, operator, code = "";
    int op = -1, mhz, dbm = NA;
    /** Distância em metros pelo avanço de tempo do 4G; -1 quando o aparelho não informa. */
    double timing = -1;
    boolean with5g;

    /** Antena candidata; score é a perda esperada em dB, menor é melhor. */
    static final class Guess {
        final Site site;
        final double score;
        Guess(Site site, double score) { this.site = site; this.score = score; }
    }

    static List<Cell> connected(List<CellInfo> all) {
        List<Cell> out = new ArrayList<>();
        if (all == null) return out;
        boolean nrSecondary = false;
        for (CellInfo i : all) {
            if (Build.VERSION.SDK_INT >= 29 && i instanceof CellInfoNr
                && i.getCellConnectionStatus() == CellInfo.CONNECTION_SECONDARY_SERVING) nrSecondary = true;
            if (!i.isRegistered()) continue;
            Cell c = read(i);
            if (c != null) out.add(c);
        }
        // 5G que se apoia no 4G; com dois chips não dá para saber de qual deles é.
        if (nrSecondary && out.size() == 1 && out.get(0).gen.equals("4G")) out.get(0).with5g = true;
        return out;
    }

    private static Cell read(CellInfo i) {
        Cell c = new Cell();
        String mnc = null;
        CharSequence name = null;
        if (i instanceof CellInfoLte) {
            CellIdentityLte d = ((CellInfoLte) i).getCellIdentity();
            CellSignalStrengthLte s = ((CellInfoLte) i).getCellSignalStrength();
            c.gen = "4G";
            mnc = Build.VERSION.SDK_INT >= 28 ? d.getMncString() : text(d.getMnc());
            if (Build.VERSION.SDK_INT >= 28) name = d.getOperatorAlphaLong();
            c.mhz = lte(d.getEarfcn());
            c.dbm = s.getDbm();
            if (d.getCi() != NA && d.getCi() > 0) c.code = "eNB " + (d.getCi() >> 8) + ", setor " + (d.getCi() & 255);
            int ta = s.getTimingAdvance();
            // Zero é valor padrão em muitos aparelhos; não serve como prova de que a antena está ao lado.
            if (ta > 0 && ta <= 1282) c.timing = ta * 78.12;
        } else if (i instanceof CellInfoWcdma) {
            CellIdentityWcdma d = ((CellInfoWcdma) i).getCellIdentity();
            c.gen = "3G";
            mnc = Build.VERSION.SDK_INT >= 28 ? d.getMncString() : text(d.getMnc());
            if (Build.VERSION.SDK_INT >= 28) name = d.getOperatorAlphaLong();
            c.mhz = wcdma(d.getUarfcn());
            c.dbm = ((CellInfoWcdma) i).getCellSignalStrength().getDbm();
            if (d.getCid() != NA && d.getCid() > 0) c.code = "célula " + d.getCid();
        } else if (i instanceof CellInfoGsm) {
            CellIdentityGsm d = ((CellInfoGsm) i).getCellIdentity();
            c.gen = "2G";
            mnc = Build.VERSION.SDK_INT >= 28 ? d.getMncString() : text(d.getMnc());
            if (Build.VERSION.SDK_INT >= 28) name = d.getOperatorAlphaLong();
            c.mhz = gsm(d.getArfcn());
            c.dbm = ((CellInfoGsm) i).getCellSignalStrength().getDbm();
            if (d.getCid() != NA && d.getCid() > 0) c.code = "célula " + d.getCid();
        } else if (Build.VERSION.SDK_INT >= 29 && i instanceof CellInfoNr) {
            CellIdentityNr d = (CellIdentityNr) ((CellInfoNr) i).getCellIdentity();
            c.gen = "5G";
            mnc = d.getMncString();
            name = d.getOperatorAlphaLong();
            c.mhz = nr(d.getNrarfcn());
            c.dbm = ((CellInfoNr) i).getCellSignalStrength().getDbm();
            if (d.getNci() != Long.MAX_VALUE && d.getNci() > 0) c.code = "NCI " + d.getNci();
        } else return null;
        if (c.dbm >= 0 || c.dbm < -160) c.dbm = NA;
        c.identify(mnc, name);
        return c;
    }

    private static String text(int mnc) { return mnc == NA ? null : String.format(Locale.US, "%02d", mnc); }

    void identify(String mnc, CharSequence name) {
        String n = name == null ? "" : name.toString().toLowerCase(Locale.ROOT);
        String brand = null;
        switch (mnc == null ? "" : mnc) {
            case "02": case "03": case "04": brand = "TIM"; break;
            case "05": case "38": case "39": brand = "Claro"; break;
            case "06": case "10": case "11": case "23": brand = "Vivo"; break;
            case "32": case "33": case "34": brand = "Algar"; break;
            case "15": brand = "Sercomtel"; break;
            case "29": brand = "Unifique"; break;
            default:
                for (String k : new String[]{"Brisanet", "Unifique", "Sercomtel", "Algar", "Claro", "Vivo", "iez", "TIM"})
                    if (n.contains(k.toLowerCase(Locale.ROOT))) { brand = k.equals("iez") ? "iez! telecom" : k; break; }
        }
        if (brand != null) {
            op = Ops.NAMES.length - 1;
            for (int i = 0; i < Ops.NAMES.length - 1; i++) if (Ops.NAMES[i].equals(brand)) op = i;
        }
        operator = brand != null ? brand : n.isEmpty() ? "Operadora não identificada" : name.toString();
    }

    static int lte(int n) {
        return n < 600 && n >= 0 ? 2100 : in(n, 1200, 1949) ? 1800 : in(n, 2400, 2649) ? 850 : in(n, 2750, 3449) ? 2500
            : in(n, 3450, 3799) ? 900 : in(n, 9210, 9659) ? 700 : in(n, 9870, 9919) ? 450 : in(n, 37750, 38249) ? 2500
            : in(n, 38650, 39649) ? 2300 : in(n, 39650, 41589) ? 2500 : 0;
    }

    static int wcdma(int n) {
        return in(n, 10562, 10838) ? 2100 : in(n, 4357, 4458) ? 850 : in(n, 2937, 3088) ? 900 : 0;
    }

    static int gsm(int n) {
        return in(n, 128, 251) ? 850 : in(n, 512, 885) ? 1800 : in(n, 0, 124) || in(n, 975, 1023) ? 900 : 0;
    }

    static int nr(int n) {
        if (n <= 0 || n == NA) return 0;
        double f = n < 600000 ? n * .005 : n < 2016667 ? 3000 + (n - 600000) * .015 : 24250.08 + (n - 2016667) * .06;
        return f > 24000 ? 26000 : f >= 3300 && f <= 3800 ? 3500 : f >= 2496 && f <= 2690 ? 2500 : f >= 2300 && f <= 2400 ? 2300
            : f >= 2110 && f <= 2170 ? 2100 : f >= 1805 && f <= 1880 ? 1800 : f >= 758 && f <= 803 ? 700 : 0;
    }

    private static boolean in(int n, int a, int b) { return n >= a && n <= b; }

    boolean hasDbm() { return dbm != NA; }

    /** Mesma escala de Signal; cada geração mede uma grandeza diferente. */
    int level() {
        int strong = gen.equals("2G") ? -80 : gen.equals("3G") ? -85 : -95;
        return !hasDbm() ? Signal.NONE : dbm >= strong ? Signal.STRONG : dbm >= strong - 15 ? Signal.MEDIUM : Signal.WEAK;
    }

    /** Antenas da mesma operadora, tecnologia e faixa, da mais para a menos provável. */
    List<Guess> guess(List<Site> near, int area) {
        List<Guess> out = new ArrayList<>();
        // Sem nenhuma na faixa informada, aceita qualquer faixa da mesma tecnologia.
        for (int pass = 0; pass < 2 && out.isEmpty(); pass++) for (Site s : near) {
            String brand = s.op == Ops.NAMES.length - 1 ? s.operator : Ops.NAMES[s.op];
            if (op < 0 || !brand.equals(operator)) continue;
            for (String part : s.bands.split("; ")) {
                if (!part.startsWith(gen + ":")) continue;
                int f = 0;
                for (String b : part.substring(3).replace("MHz", "").split(",")) {
                    int v = Coverage.mhz(b);
                    if (v == 0) continue;
                    if (v == mhz && pass == 0 || pass == 1 && (f == 0 || v < f)) f = v;
                }
                if (f == 0) continue;
                double loss = Coverage.loss(f, area, s.distance, s.relief);
                if (timing > 0) loss += 6 * Math.abs(s.distance - timing) / Math.max(150, timing * .2);
                out.add(new Guess(s, loss));
            }
        }
        Collections.sort(out, (a, b) -> Double.compare(a.score, b.score));
        return out;
    }

    /** A primeira se destaca das outras (8 dB equivalem a uns 70% a mais de distância). */
    static boolean clear(List<Guess> g) { return g.size() == 1 || g.size() > 1 && g.get(1).score - g.get(0).score >= 8; }
}
