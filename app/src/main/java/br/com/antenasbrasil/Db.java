package br.com.antenasbrasil;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

final class Db {
    private static final String COLS =
        "s.lat,s.lon,s.op,s.station,o.name,s.tech,s.bands,s.address,c.name,c.uf";
    private static final String FROM =
        " FROM site s JOIN operator o ON o.id=s.operator_id JOIN city c ON c.id=s.city_id ";
    private static final boolean[] ALL = {true, true, true, true, true, true};
    private final SQLiteDatabase db;

    Db(Context ctx) throws Exception {
        db = SQLiteDatabase.openDatabase(Updater.ensure(ctx).getPath(), null,
            SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
    }

    void close() { db.close(); }

    String meta(String key) {
        try (Cursor c = db.rawQuery("SELECT value FROM meta WHERE key=?", new String[]{key})) {
            return c.moveToFirst() ? c.getString(0) : "";
        }
    }

    /** Condição de operadoras ligadas e, se gen não for nulo, de quem tem aquela tecnologia. */
    private static String ops(boolean[] on, String gen) {
        StringBuilder b = new StringBuilder("(-1");
        for (int i = 0; i < on.length; i++) if (on[i]) b.append(',').append(i);
        b.append(')');
        if (gen != null) b.append(" AND s.tech LIKE '%").append(gen).append("%'");
        return b.append(' ').toString();
    }

    private static String box(double s, double n, double w, double e) {
        return String.format(Locale.US, " s.lat BETWEEN %f AND %f AND s.lon BETWEEN %f AND %f ", s, n, w, e);
    }

    /** Agrupa por célula de grade, com a contagem de cada operadora em mix. */
    Collection<Site> clusters(double s, double n, double w, double e, double cell, boolean[] on, String gen) {
        String g = String.format(Locale.US,
            "CAST((s.lat+90)/%f AS INT) gy, CAST((s.lon+180)/%f AS INT) gx", cell, cell);
        Map<Long, Site> out = new HashMap<>();
        try (Cursor c = db.rawQuery("SELECT " + g + ",s.op op,COUNT(*),SUM(s.lat),SUM(s.lon) FROM site s WHERE"
                + box(s, n, w, e) + "AND s.op IN " + ops(on, gen) + " GROUP BY gy,gx,s.op", null)) {
            while (c.moveToNext()) {
                long k = c.getLong(0) << 32 | c.getLong(1);
                Site x = out.get(k);
                if (x == null) {
                    out.put(k, x = new Site());
                    x.count = 0;
                    x.mix = new int[Ops.NAMES.length];
                }
                x.op = c.getInt(2);
                x.mix[x.op] = c.getInt(3);
                x.count += c.getInt(3);
                x.lat += c.getDouble(4);
                x.lon += c.getDouble(5);
            }
        }
        for (Site x : out.values()) { x.lat /= x.count; x.lon /= x.count; }
        return out.values();
    }

    /** Quantos locais distintos com antena há num raio de 2 km; mede a densidade urbana. */
    int placesNear(double lat, double lon) {
        double dy = 2 / 110.5, dx = dy / Math.cos(Math.toRadians(lat));
        Set<String> places = new HashSet<>();
        for (Site x : sites(lat - dy, lat + dy, lon - dx, lon + dx, ALL, null)) {
            Geo.fill(x, lat, lon);
            // Células de ~100 m juntam operadoras que dividem a mesma torre.
            if (x.distance <= 2000) places.add(Math.round(x.lat * 1000) + "/" + Math.round(x.lon * 1000));
        }
        return places.size();
    }

    List<Site> sites(double s, double n, double w, double e, boolean[] on, String gen) {
        List<Site> out = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT " + COLS + FROM + "WHERE" + box(s, n, w, e)
                + "AND s.op IN " + ops(on, gen), null)) {
            while (c.moveToNext()) {
                Site x = new Site();
                x.lat = c.getDouble(0); x.lon = c.getDouble(1); x.op = c.getInt(2);
                x.station = c.getString(3); x.operator = c.getString(4); x.tech = c.getString(5);
                x.bands = c.getString(6); x.address = c.getString(7);
                x.city = c.getString(8); x.uf = c.getString(9);
                out.add(x);
            }
        }
        return out;
    }

    /** As mais próximas: amplia o raio até o resultado ser garantidamente completo. */
    List<Site> nearest(double lat, double lon, int limit, boolean[] on, String gen) {
        List<Site> hit = new ArrayList<>();
        for (double km = 2; km <= 512; km *= 2) {
            double dy = km / 110.5, dx = km / (110.5 * Math.max(0.2, Math.cos(Math.toRadians(lat))));
            hit.clear();
            for (Site x : sites(lat - dy, lat + dy, lon - dx, lon + dx, on, gen)) {
                Geo.fill(x, lat, lon);
                if (x.distance <= km * 1000) hit.add(x);
            }
            if (hit.size() >= limit) break;
        }
        Collections.sort(hit, (a, b) -> Double.compare(a.distance, b.distance));
        return new ArrayList<>(hit.subList(0, Math.min(limit, hit.size())));
    }

    /** Sinal provável de cada operadora no ponto. */
    List<Signal> signalAt(double lat, double lon, int area) { return Signal.at(within(lat, lon, area), area); }

    /** Antenas que, naquele tipo de área, podem alcançar o ponto. */
    List<Site> within(double lat, double lon, int area) {
        double km = Signal.radiusKm(area), dy = km / 110.5, dx = dy / Math.cos(Math.toRadians(lat));
        List<Site> near = new ArrayList<>();
        for (Site x : sites(lat - dy, lat + dy, lon - dx, lon + dx, ALL, null)) {
            Geo.fill(x, lat, lon);
            if (x.distance <= km * 1000) near.add(x);
        }
        return near;
    }

    static String fold(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
            .toLowerCase(Locale.ROOT).trim();
    }

    List<Site> cities(String text) {
        String q = fold(text).replace("%", "").replace("_", "");
        List<Site> out = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT name,uf,lat,lon,sites FROM city WHERE key LIKE ? "
                + "ORDER BY key LIKE ? DESC, sites DESC LIMIT 30", new String[]{"%" + q + "%", q + "%"})) {
            while (c.moveToNext()) {
                Site x = new Site();
                x.city = c.getString(0); x.uf = c.getString(1);
                x.lat = c.getDouble(2); x.lon = c.getDouble(3); x.count = c.getInt(4);
                out.add(x);
            }
        }
        return out;
    }
}
