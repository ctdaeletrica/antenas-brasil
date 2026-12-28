package br.com.antenasbrasil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Sinal provável de uma operadora em um ponto, pela melhor antena de cada geração. */
final class Signal {
    static final int NONE = 0, WEAK = 1, MEDIUM = 2, STRONG = 3;
    static final String[] SHORT = {"não pega", "fraco", "médio", "forte"};
    static final String[] LONG = {"Provavelmente não pega", "Sinal fraco", "Sinal médio", "Sinal forte"};

    final String operator;
    final int op;
    /** Folga em dB por geração, da mais nova para a mais antiga. */
    final Map<String, Double> margin = new TreeMap<>(Collections.reverseOrder());
    private final Map<String, Site> from = new TreeMap<>();

    private Signal(String operator, int op) {
        this.operator = operator;
        this.op = op;
    }

    /** Raio além do qual nenhuma faixa chega, no tipo de área dado. */
    static double radiusKm(int area) { return area == Coverage.URBAN ? 6 : area == Coverage.SUBURBAN ? 12 : 30; }

    static int level(double m) { return m >= Coverage.INDOOR ? STRONG : m >= 5 ? MEDIUM : m >= 0 ? WEAK : NONE; }

    /** 4G e 5G decidem a nota; 2G e 3G só contam quando não há nenhum dos dois. */
    private String main() {
        String best = null;
        for (String g : margin.keySet())
            if (g.compareTo("4G") >= 0 && margin.get(g) >= 0 && (best == null || margin.get(g) > margin.get(best))) best = g;
        if (best != null) return best;
        for (String g : margin.keySet()) if (best == null || margin.get(g) > margin.get(best)) best = g;
        return best;
    }

    double best() { return margin.isEmpty() ? -999 : margin.get(main()); }
    int level() { return level(best()); }
    Site site() { return margin.isEmpty() ? null : from.get(main()); }
    boolean oldOnly() { return level() > NONE && main().compareTo("4G") < 0; }

    String detail() {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, Double> e : margin.entrySet()) {
            if (level(e.getValue()) == NONE) continue;
            if (b.length() > 0) b.append("  ·  ");
            b.append(e.getKey()).append(' ').append(SHORT[level(e.getValue())]);
        }
        return b.toString();
    }

    /** Vivo, Claro e TIM sempre aparecem; as regionais só onde devem pegar. */
    static List<Signal> at(List<Site> near, int area) {
        Map<String, Signal> by = new TreeMap<>();
        for (int i = 0; i < 3; i++) by.put(Ops.NAMES[i], new Signal(Ops.NAMES[i], i));
        for (Site s : near) {
            String name = s.op == Ops.NAMES.length - 1 ? s.operator : Ops.NAMES[s.op];
            Signal x = by.get(name);
            if (x == null) by.put(name, x = new Signal(name, s.op));
            for (Coverage c : Coverage.of(s.bands, area)) {
                double m = Coverage.MAX_LOSS - Coverage.loss(c.mhz, area, s.distance, s.relief);
                Double old = x.margin.get(c.gen);
                if (old == null || m > old) {
                    x.margin.put(c.gen, m);
                    x.from.put(c.gen, s);
                }
            }
        }
        List<Signal> out = new ArrayList<>();
        for (Signal x : by.values()) if (x.op < 3 || x.level() > NONE) out.add(x);
        Collections.sort(out, (a, b) -> a.level() != b.level() ? b.level() - a.level()
            : a.oldOnly() != b.oldOnly() ? (a.oldOnly() ? 1 : -1) : Double.compare(b.best(), a.best()));
        return out;
    }

    static String summary(List<Signal> list) {
        int top = NONE;
        for (Signal s : list) if (!s.oldOnly()) top = Math.max(top, s.level());
        List<String> names = new ArrayList<>();
        for (Signal s : list) if (s.level() == top && !s.oldOnly()) names.add(s.operator);
        if (top == NONE) {
            for (Signal s : list) if (s.level() > NONE)
                return "Aqui só deve haver 2G ou 3G, sem internet rápida.";
            return "Provavelmente nenhuma operadora pega bem aqui.";
        }
        String who = names.size() == 1 ? names.get(0) : String.join(", ", names.subList(0, names.size() - 1))
            + " e " + names.get(names.size() - 1);
        boolean many = names.size() > 1;
        return top == STRONG ? who + (many ? " devem" : " deve") + " pegar bem aqui, até dentro de casa."
            : top == MEDIUM ? who + (many ? " devem" : " deve") + " pegar na rua, mas " + (many ? "podem" : "pode") + " falhar dentro de casa."
            : "No máximo sinal fraco, ao ar livre: " + who + ".";
    }
}
