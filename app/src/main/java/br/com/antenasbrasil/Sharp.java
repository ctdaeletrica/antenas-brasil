package br.com.antenasbrasil;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Point;
import android.graphics.Rect;
import android.util.LruCache;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.util.TileSystem;
import org.osmdroid.views.Projection;
import org.osmdroid.views.overlay.Overlay;

/**
 * Satélite na resolução da tela. O mapa comum amplia cada bloco conforme a densidade (2 a 3 vezes), o que é bom
 * para ler nomes de ruas e ruim para foto; aqui entram, por cima, os blocos dos níveis seguintes.
 */
final class Sharp extends Overlay {
    /** Nível mais fino da Esri no Brasil: 19 nas maiores cidades, 17 na maior parte da zona rural. */
    static final int MAX = 19;
    private static final int FLOOR = 12;
    private static final int KEEP = 1500;

    private final String base;
    private final File dir;
    private final Runnable redraw;
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final LruCache<Long, Bitmap> memory = new LruCache<Long, Bitmap>(
        (int) Math.min(64 << 20, Runtime.getRuntime().maxMemory() / 6)) {
        @Override protected int sizeOf(Long k, Bitmap b) { return b.getByteCount(); }
    };
    /** Blocos que a Esri não tem; não adianta pedir de novo. */
    private final Set<Long> missing = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final Set<Long> asked = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private volatile Set<Long> wanted = Collections.emptySet();
    private volatile long failed;
    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(4, 4, 10, TimeUnit.SECONDS, new LinkedBlockingDeque<>());
    private int center;
    private double zoom;

    Sharp(Context c, String base, String cache, Runnable redraw) {
        this.base = base;
        this.redraw = redraw;
        dir = new File(c.getCacheDir(), cache);
        dir.mkdirs();
        pool.allowCoreThreadTimeOut(true);
    }

    /** Nível cujos blocos têm mais ou menos um ponto de foto por ponto de tela. */
    static int level(double zoom, int tileSize) {
        return Math.min(MAX, (int) Math.floor(zoom + Math.log(tileSize / 256.0) / Math.log(2) + .3));
    }

    /** Quantos pontos de tela cada ponto da foto ocupa no centro; acima de 3 a imagem já aparece borrada. */
    double stretch() { return center == 0 ? 1 : TileSystem.getTileSize() / 256.0 * Math.pow(2, zoom - center); }

    @Override public void draw(Canvas c, Projection pj) {
        zoom = pj.getZoomLevel();
        int low = (int) Math.floor(zoom), z = level(zoom, TileSystem.getTileSize());
        int n = 1 << z;
        org.osmdroid.util.BoundingBox b = pj.getBoundingBox();
        int x0 = (int) Math.floor((b.getLonWest() + 180) / 360 * n), x1 = (int) Math.floor((b.getLonEast() + 180) / 360 * n),
            y0 = row(b.getLatNorth(), n), y1 = row(b.getLatSouth(), n);
        if (x1 < x0 || (long) (x1 - x0 + 1) * (y1 - y0 + 1) > 400) { center = 0; return; }
        int mx = (x0 + x1) / 2, my = (y0 + y1) / 2;
        Set<Long> now = new HashSet<>();
        int found = 0;
        if (z > low || z >= 17) for (int x = x0; x <= x1; x++) for (int y = Math.max(0, y0); y <= Math.min(n - 1, y1); y++) {
            int used = tile(c, pj, x, y, z, now);
            if (x == mx && y == my) found = used;
        }
        center = found;
        wanted = now;
    }

    /**
     * Desenha o bloco, ou o pedaço do nível anterior se ele não existe ou ainda não chegou. Devolve o nível mais fino
     * que existe ou que ainda pode existir. Desce até FLOOR porque o osmdroid só amplia o que já tem guardado: ao pular
     * direto para um ponto do interior, onde não há foto de perto, ele deixaria o fundo vazio.
     */
    private int tile(Canvas c, Projection pj, int x, int y, int z, Set<Long> now) {
        Rect dst = new Rect();
        Point p = pj.toPixels(new GeoPoint(lat(y, z), lon(x, z)), null);
        dst.left = p.x;
        dst.top = p.y;
        pj.toPixels(new GeoPoint(lat(y + 1, z), lon(x + 1, z)), p);
        dst.right = p.x;
        dst.bottom = p.y;
        for (int k = z; k >= FLOOR; k--) {
            int d = z - k, px = x >> d, py = y >> d;
            long key = key(px, py, k);
            Bitmap b = memory.get(key);
            if (b != null) {
                int s = 256 >> d, l = (x - (px << d)) * s, t = (y - (py << d)) * s;
                c.drawBitmap(b, new Rect(l, t, l + s, t + s), dst, paint);
                return k;
            }
            if (missing.contains(key)) continue;
            now.add(key);
            ask(key, px, py, k);
            // Enquanto carrega, aproveita o anterior só se já estiver na memória.
            for (int j = k - 1; j >= FLOOR; j--) {
                d = z - j;
                b = memory.get(key(x >> d, y >> d, j));
                if (b == null) continue;
                int s = 256 >> d, l = (x - (x >> d << d)) * s, t = (y - (y >> d << d)) * s;
                c.drawBitmap(b, new Rect(l, t, l + s, t + s), dst, paint);
                return k;
            }
            return k;
        }
        return 0;
    }

    private void ask(long key, int x, int y, int z) {
        // Sem internet, espera um pouco antes de insistir.
        if (System.currentTimeMillis() - failed < 5000 || pool.isShutdown() || !asked.add(key)) return;
        pool.execute(() -> {
            try {
                // O mapa pode ter andado enquanto o pedido esperava na fila.
                if (!wanted.isEmpty() && !wanted.contains(key)) return;
                Bitmap b = load(x, y, z);
                if (b == null) missing.add(key); else memory.put(key, b);
            } catch (Exception e) {
                failed = System.currentTimeMillis();
                // Sem isto a foto ficaria pela metade até alguém mexer no mapa.
                ui.removeCallbacks(redraw);
                ui.postDelayed(redraw, 5200);
            }
            finally {
                asked.remove(key);
                redraw.run();
            }
        });
    }

    private Bitmap load(int x, int y, int z) throws Exception {
        File f = new File(dir, z + "_" + x + "_" + y);
        if (f.exists()) {
            Bitmap b = BitmapFactory.decodeFile(f.getPath());
            if (b != null) {
                f.setLastModified(System.currentTimeMillis());
                return b;
            }
        }
        byte[] data;
        try { data = Updater.get(base + z + "/" + y + "/" + x + "?blankTile=false"); }
        catch (FileNotFoundException e) { return null; }
        Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length);
        if (b == null || b.getWidth() != 256) return null;
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(data); }
        tmp.renameTo(f);
        return b;
    }

    void close() {
        pool.shutdownNow();
        ui.removeCallbacks(redraw);
        // Perto de 25 MB em disco; sai o que não é visto há mais tempo.
        new Thread(() -> {
            File[] all = dir.listFiles();
            if (all == null || all.length <= KEEP) return;
            long[] age = new long[all.length];
            for (int i = 0; i < all.length; i++) age[i] = all[i].lastModified();
            long[] sorted = age.clone();
            Arrays.sort(sorted);
            for (int i = 0; i < all.length; i++) if (age[i] < sorted[all.length - KEEP]) all[i].delete();
        }).start();
    }

    private static long key(int x, int y, int z) { return (long) z << 56 | (long) x << 28 | y; }
    private static double lon(int x, int z) { return x * 360.0 / (1 << z) - 180; }
    private static double lat(int y, int z) { return Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2.0 * y / (1 << z))))); }
    private static int row(double lat, int n) {
        double s = Math.sin(Math.toRadians(Math.max(-85, Math.min(85, lat))));
        return (int) Math.floor((.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI)) * n);
    }
}
