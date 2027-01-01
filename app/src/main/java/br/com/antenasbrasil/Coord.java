package br.com.antenasbrasil;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Lê latitude e longitude digitadas ou coladas: decimal com ponto ou vírgula, graus e minutos, link do Google Maps. */
final class Coord {
    private static final String N = "\\d++(?:[.,]\\d++)?+";
    private static final String VALUE = "([-+]?" + N + ")\\s*+(?:°\\s*+(?:(" + N + ")\\s*+'(?!')\\s*+(?:(" + N + ")\\s*+(?:\"|'')\\s*+)?+)?+)?+";
    private static final Pattern AFTER = Pattern.compile(VALUE + "([NSWE])?+[\\s,;]*+" + VALUE + "([NSWE])?+");
    private static final Pattern BEFORE = Pattern.compile("([NSWE])\\s*+" + VALUE + "[\\s,;]*+([NSWE])\\s*+" + VALUE);
    private static final Pattern[] LINK = {
        Pattern.compile("!3d(-?\\d+\\.\\d+)!4d(-?\\d+\\.\\d+)"),
        Pattern.compile("(?:[?&](?:q|query|ll|center|destination)=|geo:)(-?\\d+\\.\\d+)(?:,|%2C)\\+?(-?\\d+\\.\\d+)", Pattern.CASE_INSENSITIVE),
        Pattern.compile("@(-?\\d+\\.\\d+),(-?\\d+\\.\\d+)")};

    /** Folga para link comprido; texto enorme travaria a tela. */
    static final int MAX = 2000;

    final double lat, lon;

    private Coord(double lat, double lon) { this.lat = lat; this.lon = lon; }

    static String text(double lat, double lon) { return String.format(Locale.US, "%.6f, %.6f", lat, lon); }

    private static String clean(String t) {
        return t.trim().toUpperCase(Locale.ROOT).replaceAll("[−–—]", "-").replaceAll("[º˚]", "°")
            .replaceAll("[′’‘´`]", "'").replaceAll("[″”“]", "\"")
            .replaceAll("\\b(LATITUDE|LONGITUDE|LAT|LONG|LON|LNG)\\b|[:=()]", " ")
            .replace("OESTE", "W").replace("LESTE", "E").replace("NORTE", "N").replace("SUL", "S")
            .replace('O', 'W').replace('L', 'E').replaceAll("([-+])\\s+(?=\\d)", "$1").trim();
    }

    /** Parece coordenada, mesmo que incompleta ou fora do Brasil; evita procurar como se fosse rua. */
    static boolean like(String t) {
        if (t.length() > MAX) return false;
        String s = clean(t);
        return s.matches("[-+\\d.,;°'\"NSWE\\s]*\\d[-+\\d.,;°'\"NSWE\\s]*") && !t.trim().matches("\\d{2}\\.?\\d{3}-?\\d{0,3}")
            && s.matches("[-+].*|.*°.*|[NSWE]?\\s*\\d{1,2}[.,]\\d.*");
    }

    /** Nulo se não for uma coordenada dentro do Brasil. */
    static Coord parse(String t) {
        if (t.length() > MAX) return null;
        for (Pattern p : LINK) {
            Matcher m = p.matcher(t);
            if (m.find()) return inside(Double.parseDouble(m.group(1)), Double.parseDouble(m.group(2)));
        }
        if (!like(t)) return null;
        String s = clean(t);
        Matcher m = BEFORE.matcher(s);
        int a = 2, b = 6, la = 1, lb = 5;
        if (!m.matches()) {
            m = AFTER.matcher(s);
            if (!m.matches()) return null;
            a = 1; b = 5; la = 4; lb = 8;
        }
        double x = value(m, a), y = value(m, b);
        String hx = m.group(la), hy = m.group(lb);
        if (Double.isNaN(x) || Double.isNaN(y)) return null;
        if (hx != null && hy != null) {
            x = "SW".contains(hx) ? -Math.abs(x) : Math.abs(x);
            y = "SW".contains(hy) ? -Math.abs(y) : Math.abs(y);
            boolean first = "NS".contains(hx);
            if (first == "NS".contains(hy)) return null;
            return first ? inside(x, y) : inside(y, x);
        }
        if (hx != null || hy != null) return null;
        // Todo o Brasil fica a oeste: sem nenhum sinal, quem digitou esqueceu o menos.
        boolean sx = signed(m.group(a)), sy = signed(m.group(b));
        if (!sx && !sy) { x = -x; y = -y; }
        Coord c = inside(x, y);
        return c != null ? c : inside(y, x);
    }

    private static boolean signed(String n) { return n.startsWith("-") || n.startsWith("+"); }

    private static double value(Matcher m, int g) {
        double d = num(m.group(g)), min = num(m.group(g + 1)), sec = num(m.group(g + 2));
        if (min >= 60 || sec >= 60) return Double.NaN;
        double v = Math.abs(d) + min / 60 + sec / 3600;
        return m.group(g).startsWith("-") ? -v : v;
    }

    private static double num(String n) { return n == null ? 0 : Double.parseDouble(n.replace(',', '.')); }

    private static Coord inside(double lat, double lon) {
        return lat < -34 || lat > 5.5 || lon < -74.1 || lon > -28.5 ? null : new Coord(lat, lon);
    }
}
