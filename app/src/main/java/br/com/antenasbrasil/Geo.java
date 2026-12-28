package br.com.antenasbrasil;

import java.util.Locale;

final class Geo {
    private Geo() {}

    /** Distância (m) e azimute verdadeiro (graus) do ponto até a antena. */
    static void fill(Site s, double lat, double lon) {
        double p1 = Math.toRadians(lat), p2 = Math.toRadians(s.lat);
        double dl = Math.toRadians(s.lon - lon), dp = p2 - p1;
        double a = Math.pow(Math.sin(dp / 2), 2)
            + Math.cos(p1) * Math.cos(p2) * Math.pow(Math.sin(dl / 2), 2);
        s.distance = 2 * 6371008.8 * Math.asin(Math.min(1, Math.sqrt(a)));
        double b = Math.toDegrees(Math.atan2(Math.sin(dl) * Math.cos(p2),
            Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl)));
        s.bearing = (b + 360) % 360;
    }

    static String text(Site s) {
        Locale br = new Locale("pt", "BR");
        String d = s.distance < 1000 ? Math.round(s.distance) + " m"
            : String.format(br, "%.1f km", s.distance / 1000);
        String[] r = {"N", "NE", "L", "SE", "S", "SO", "O", "NO"};
        return d + " · " + Math.round(s.bearing) % 360 + "° " + r[(int) Math.round(s.bearing / 45) % 8];
    }
}
