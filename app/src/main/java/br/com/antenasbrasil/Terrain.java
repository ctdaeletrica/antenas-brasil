package br.com.antenasbrasil;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Altitudes em volta de um ponto, dos Terrain Tiles públicos (SRTM no Brasil), guardadas em cache. */
final class Terrain implements Relief.Ground {
    static final String URL = "https://elevation-tiles-prod.s3.amazonaws.com/terrarium/";
    private static final int SIZE = 256, KEEP = 400;
    /** Um bloco de mapa normal tem menos de 200 KB. */
    static final int MAX_TILE = 2 << 20;
    private static final double WORLD = 40075016.7;
    private static Terrain last;

    private final int zoom;
    private final double lat, lon, radius;
    private final Map<Long, float[]> tiles = new HashMap<>();
    /** Metros por ponto de altitude. */
    final double pixel;

    private Terrain(double lat, double lon, double radius) {
        this.lat = lat;
        this.lon = lon;
        this.radius = radius;
        // O zoom mais fino em que o círculo ainda cabe em 3 x 3 blocos.
        double width = WORLD * Math.cos(Math.toRadians(lat));
        zoom = (int) Math.max(5, Math.min(12, Math.floor(Math.log(width / radius) / Math.log(2))));
        pixel = width / (SIZE << zoom);
    }

    /** Baixa só o que falta. Lança exceção sem rede; não chamar na thread da tela. */
    static synchronized Terrain load(Context c, String base, double lat, double lon, double radius) throws Exception {
        if (last != null && last.covers(lat, lon, radius)) return last;
        Terrain t = new Terrain(lat, lon, radius);
        double dy = radius / 110574, dx = dy / Math.cos(Math.toRadians(lat));
        int x0 = (int) Math.floor(t.x(lon - dx)) / SIZE, x1 = (int) Math.floor(t.x(lon + dx)) / SIZE,
            y0 = (int) Math.floor(t.y(lat + dy)) / SIZE, y1 = (int) Math.floor(t.y(lat - dy)) / SIZE;
        File dir = new File(c.getCacheDir(), "relevo");
        dir.mkdirs();
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            Map<Long, Future<float[]>> jobs = new HashMap<>();
            for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) {
                final String name = t.zoom + "/" + x + "/" + y + ".png";
                jobs.put(key(x, y), pool.submit(() -> tile(new File(dir, name.replace('/', '_')), base + name)));
            }
            for (Map.Entry<Long, Future<float[]>> j : jobs.entrySet()) t.tiles.put(j.getKey(), j.getValue().get());
        } finally { pool.shutdownNow(); }
        trim(dir);
        return last = t;
    }

    private boolean covers(double la, double lo, double r) {
        Site s = new Site();
        s.lat = la;
        s.lon = lo;
        Geo.fill(s, lat, lon);
        return s.distance + r <= radius * 1.001 && radius <= r * 2.5;
    }

    /** Nulo se não for uma imagem de 256 x 256; confere o tamanho antes de ocupar memória com ela. */
    static Bitmap decode(byte[] data) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, o);
        return o.outWidth != SIZE || o.outHeight != SIZE ? null : BitmapFactory.decodeByteArray(data, 0, data.length);
    }

    static Bitmap decode(File f) throws IOException {
        if (!f.exists() || f.length() > MAX_TILE) return null;
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) { return decode(Updater.read(in, MAX_TILE)); }
    }

    private static float[] tile(File f, String url) throws IOException {
        Bitmap b = decode(f);
        if (b == null) {
            byte[] png = Updater.get(url, MAX_TILE);
            b = decode(png);
            if (b == null) throw new IOException("Relevo inválido");
            File tmp = new File(f.getPath() + ".tmp");
            try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(png); }
            tmp.renameTo(f);
        }
        int[] p = new int[SIZE * SIZE];
        b.getPixels(p, 0, SIZE, 0, 0, SIZE, SIZE);
        float[] e = new float[p.length];
        // O mar vem com profundidade negativa; para o rádio a superfície é zero.
        for (int i = 0; i < p.length; i++)
            e[i] = Math.max(0, (p[i] >> 16 & 255) * 256 + (p[i] >> 8 & 255) + (p[i] & 255) / 256f - 32768);
        return e;
    }

    private static void trim(File dir) {
        File[] all = dir.listFiles();
        if (all == null || all.length <= KEEP) return;
        Arrays.sort(all, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (int i = 0; i < all.length - KEEP; i++) all[i].delete();
    }

    private static long key(int x, int y) { return (long) x << 32 | y; }
    private double x(double lo) { return (lo + 180) / 360 * (SIZE << zoom); }
    private double y(double la) {
        double s = Math.sin(Math.toRadians(la));
        return (.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI)) * (SIZE << zoom);
    }

    private double cell(int x, int y) {
        float[] t = tiles.get(key(x / SIZE, y / SIZE));
        return t == null ? Double.NaN : t[y % SIZE * SIZE + x % SIZE];
    }

    @Override public double at(double la, double lo) {
        double x = x(lo) - .5, y = y(la) - .5, fx = x - Math.floor(x), fy = y - Math.floor(y);
        int i = (int) Math.floor(x), j = (int) Math.floor(y);
        double a = cell(i, j), b = cell(i + 1, j), c = cell(i, j + 1), d = cell(i + 1, j + 1);
        double e = (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy;
        return !Double.isNaN(e) ? e : !Double.isNaN(a) ? a : !Double.isNaN(b) ? b : !Double.isNaN(c) ? c : Double.isNaN(d) ? 0 : d;
    }

    /** Anota em cada antena o relevo até o ponto. */
    void apply(List<Site> near, double la, double lo, int area) {
        for (Site s : near) s.relief = Relief.between(this, s.lat, s.lon, la, lo, s.distance, pixel, area);
    }
}
