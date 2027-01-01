package br.com.antenasbrasil;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.location.Location;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.osmdroid.views.MapView;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 34, qualifiers = "w400dp-h800dp-xhdpi")
public class AppTest {
    static final boolean[] ALL = {true, true, true, true, true, true};

    @Test public void banco() throws Exception {
        Db d = new Db(RuntimeEnvironment.getApplication());
        int total = 0;
        for (Site s : d.clusters(-35, 6, -75, -28, 3, ALL, null)) total += s.count;
        assertTrue(total > 100000);
        // A soma dos grupos e a consulta detalhada têm de bater na mesma área.
        int n = 0;
        for (Site s : d.clusters(-20.55, -20.40, -54.70, -54.50, .01, ALL, null)) n += s.count;
        assertEquals(n, d.sites(-20.55, -20.40, -54.70, -54.50, ALL, null).size());
        boolean[] vivo = {true, false, false, false, false, false};
        for (Site s : d.sites(-20.55, -20.40, -54.70, -54.50, vivo, null)) assertEquals(0, s.op);
        List<Site> near = d.nearest(-20.4697, -54.6201, 30, ALL, null);
        assertEquals(30, near.size());
        for (int i = 1; i < 30; i++) assertTrue(near.get(i).distance >= near.get(i - 1).distance);
        assertEquals("Campo Grande", d.cities("campo grande").get(0).city);
        assertEquals("São Paulo", d.cities("sao paulo").get(0).city);
        assertTrue(d.cities("d'oeste").size() > 0);
        d.close();
    }

    @Test public void tecnologia() throws Exception {
        Db d = new Db(RuntimeEnvironment.getApplication());
        for (String g : new String[]{"5G", "4G", "3G", "2G"}) {
            int grouped = 0, all = 0;
            for (Site s : d.clusters(-35, 6, -75, -28, 3, ALL, g)) grouped += s.count;
            // Confere contra a lista completa, separando as gerações por igualdade exata.
            for (Site s : d.sites(-35, 6, -75, -28, ALL, null))
                if (java.util.Arrays.asList(s.tech.split("/")).contains(g)) all++;
            assertEquals(all, grouped);
            System.out.println("total " + g + ": " + all);
            for (Site s : d.nearest(-20.4697, -54.6201, 30, ALL, g)) assertTrue(s.tech.contains(g));
        }
        boolean[] vivo = {true, false, false, false, false, false};
        for (Site s : d.sites(-20.55, -20.40, -54.70, -54.50, vivo, "5G")) assertTrue(s.op == 0 && s.tech.contains("5G"));
        d.close();
    }

    static android.telephony.CellInfo lte(String mnc, int ci, int earfcn, int rsrp, int ta) {
        return org.robolectric.shadows.CellInfoLteBuilder.newBuilder().setRegistered(true)
            .setCellIdentity(org.robolectric.shadows.CellIdentityLteBuilder.newBuilder().setMcc("724").setMnc(mnc)
                .setCi(ci).setEarfcn(earfcn).build())
            .setCellSignalStrength(org.robolectric.shadows.CellSignalStrengthLteBuilder.newBuilder().setRsrp(rsrp)
                .setTimingAdvance(ta).build()).build();
    }

    @Test public void celula() throws Exception {
        assertEquals(700, Cell.lte(9410));
        assertEquals(1800, Cell.lte(1300));
        assertEquals(2500, Cell.lte(3100));
        assertEquals(3500, Cell.nr(636666));
        assertEquals(700, Cell.nr(155000));
        assertEquals(850, Cell.wcdma(4400));
        assertEquals(1800, Cell.gsm(600));
        assertEquals(0, Cell.lte(Integer.MAX_VALUE));
        Cell c = Cell.connected(java.util.Collections.singletonList(lte("10", 123456 * 256 + 3, 9410, -88, Integer.MAX_VALUE))).get(0);
        assertEquals("Vivo", c.operator);
        assertEquals(700, c.mhz);
        assertEquals("eNB 123456, setor 3", c.code);
        assertEquals(-88, c.dbm);
        assertEquals(-1, c.timing, 0);
        assertEquals(Signal.STRONG, c.level());
        assertTrue(Cell.connected(null).isEmpty());
        Cell x = new Cell();
        x.identify("99", "Brisanet");
        assertEquals(4, x.op);
        x.identify("29", null);
        assertEquals("Unifique", x.operator);
        x = new Cell();
        x.identify("77", null);
        assertEquals(-1, x.op);
        // Candidatas têm operadora e faixa certas; o avanço de tempo muda a escolha para a distância certa.
        Db d = new Db(RuntimeEnvironment.getApplication());
        List<Site> near = d.within(-20.4697, -54.6201, 0);
        List<Cell.Guess> g = c.guess(near, 0);
        assertTrue(g.size() > 3);
        for (Cell.Guess q : g) assertTrue(q.site.op == 0 && q.site.bands.matches(".*4G: [^;]*\\b700\\b.*"));
        for (int i = 1; i < g.size(); i++) assertTrue(g.get(i).site.distance >= g.get(i - 1).site.distance);
        c.timing = 1560;
        double best = c.guess(near, 0).get(0).site.distance;
        assertTrue("" + best, best > 1000 && best < 2100);
        d.close();
    }

    @Test public void relevo() {
        Site s = new Site();
        s.lat = -20; s.lon = -50;
        Coverage c = Coverage.of("4G: 700 MHz", 2).get(0);
        // Terreno plano, em qualquer altitude, tem de dar o mesmo que o círculo.
        for (double h : new double[]{0, 900}) {
            Reach flat = new Reach(s, c, 2, (a, b) -> h);
            assertEquals(1, flat.ratio, .04);
            assertEquals(c.strong, flat.strong, c.strong * .04);
        }
        // Serra de 300 m a leste, 5 km adiante: sombra atrás dela, nada muda a oeste.
        double wall = -50 + 5000 / (111320 * Math.cos(Math.toRadians(20)));
        Reach r = new Reach(s, c, 2, (a, b) -> Math.abs(b - wall) < .004 ? 300 : 0);
        assertTrue(r.ratio > .5 && r.ratio < .95);
        double at = 9000 / r.radius * 110;
        assertTrue(r.margin(60, at) < 0);
        assertTrue(r.margin(180, at) > 0);
        // Torre no alto de um morro alcança mais.
        Reach top = new Reach(s, c, 2, (a, b) -> Math.max(0, 200 - 4 * Math.hypot(a + 20, b + 50) * 11000));
        assertTrue(top.ratio > 1.2);
        // Frequência alta sofre mais com o obstáculo.
        double[] e = {0, 0, 0, 80, 0, 0, 0};
        Relief k = Relief.path(e, 6, 500, 10, 5);
        assertTrue(k.shadow(3500) > k.shadow(700) && k.shadow(700) > 10);
    }

    @Test public void relevoReal() throws Exception {
        android.content.Context c = RuntimeEnvironment.getApplication();
        Db d = new Db(c);
        double[][] p = {{-20.4697, -54.6201}, {-22.5050, -43.1786}, {-22.9519, -43.2105}, {-20.20, -54.60}, {-22.41, -42.98}, {-15.79, -47.88}};
        String[] n = {"Campo Grande", "Petropolis", "Corcovado", "Jaraguari", "Teresopolis", "Brasilia"};
        for (int i = 0; i < p.length; i++) {
            Site s = d.nearest(p[i][0], p[i][1], 1, ALL, "4G").get(0);
            int area = Coverage.area(d.placesNear(s.lat, s.lon));
            for (Coverage v : Coverage.of(s.bands, area)) {
                if (!v.gen.equals("4G")) continue;
                Terrain t;
                try { t = Terrain.load(c, Terrain.URL, s.lat, s.lon, Reach.search(v)); }
                catch (Exception e) { org.junit.Assume.assumeNoException("sem rede", e); return; }
                long t0 = System.nanoTime();
                Reach r = new Reach(s, v, area, t);
                r.draw(420, 0xFF6A1B9A);
                System.out.println("relevo " + n[i] + " alt " + Math.round(t.at(s.lat, s.lon)) + " " + v.mhz + " " + Coverage.AREA[area] + " plano "
                    + Coverage.text(v.strong) + "/" + Coverage.text(v.limit) + " real " + Coverage.text(r.strong) + "/" + Coverage.text(r.limit)
                    + " max " + Coverage.text(r.farthest) + " razao " + Math.round(r.ratio * 100) + "% " + (System.nanoTime() - t0) / 1000000 + "ms");
            }
            int here = Coverage.area(d.placesNear(p[i][0], p[i][1]));
            List<Site> near = d.within(p[i][0], p[i][1], here);
            String flat = notas(Signal.at(near, here));
            long t0 = System.nanoTime();
            Terrain.load(c, Terrain.URL, p[i][0], p[i][1], Signal.radiusKm(here) * 1000).apply(near, p[i][0], p[i][1], here);
            System.out.println("relevo   sinal plano:" + flat + " | com relevo:" + notas(Signal.at(near, here)) + " " + near.size()
                + " antenas " + (System.nanoTime() - t0) / 1000000 + "ms");
        }
        d.close();
    }

    static String notas(List<Signal> l) {
        StringBuilder b = new StringBuilder();
        for (Signal s : l) b.append(' ').append(s.operator).append('=').append(Signal.SHORT[s.level()]).append(Math.round(s.best()));
        return b.toString();
    }

    @Test public void satelite() throws Exception {
        assertEquals(18, Sharp.level(17, 512));
        assertEquals(18, Sharp.level(17, 704));
        assertEquals(17, Sharp.level(17, 256));
        assertEquals(19, Sharp.level(19, 768));
        // Um 404 é "não existe", outros erros são falha passageira.
        okhttp3.mockwebserver.MockWebServer h = new okhttp3.mockwebserver.MockWebServer();
        h.enqueue(new okhttp3.mockwebserver.MockResponse().setResponseCode(404));
        h.enqueue(new okhttp3.mockwebserver.MockResponse().setResponseCode(500));
        h.start();
        String u = h.url("/x").toString();
        assertThrows(java.io.FileNotFoundException.class, () -> Updater.get(u));
        java.io.IOException e = assertThrows(java.io.IOException.class, () -> Updater.get(u));
        assertFalse(e instanceof java.io.FileNotFoundException);
        h.shutdown();
    }

    static void coord(double la, double lo, String... texts) {
        for (String t : texts) {
            Coord c = Coord.parse(t);
            assertNotNull(t, c);
            assertEquals(t, la, c.lat, 2e-4);
            assertEquals(t, lo, c.lon, 2e-4);
        }
    }

    @Test public void coordenada() {
        coord(-7.0770, -41.4670, "-7.0770, -41.4670", "-7.0770 -41.4670", "-7.0770,-41.4670", "-7,0770, -41,4670", "-7,0770,-41,4670",
            "-7,0770 -41,4670", "(-7.0770; -41.4670)", "7.0770, 41.4670", "\u22127.0770, \u221241.4670", "- 7.0770, - 41.4670",
            "7.0770 S, 41.4670 W", "7.0770S 41.4670O", "S 7.0770 W 41.4670", "Lat: -7.0770 Long: -41.4670", "-41.4670, -7.0770",
            "7\u00b004'37.2\"S 41\u00b028'01.2\"W", "7\u00ba 04\u2032 37,2\u2033 S, 41\u00ba 28\u2032 01,2\u2033 O", "-7\u00b04.62', -41\u00b028.02'",
            "https://www.google.com/maps/@-7.0770,-41.4670,17z", "https://www.google.com/maps/place/X/@-7.1,-41.5,17z/data=!3d-7.0770!4d-41.4670",
            "https://maps.google.com/?q=-7.0770,-41.4670", "geo:-7.0770,-41.4670?z=17");
        coord(2.8200, -60.6700, "2.8200, -60.6700", "2.8200 N 60.6700 W");
        coord(-10, -45, "-10, -45");
        for (String t : new String[]{"", "-7", "-7.0770", "-7.0770, ", "-10, -7", "79002-333", "79.002-333", "79002333", "64600-000",
            "Rua 14 de Julho, 1500", "1500", "Rua 7.5, 41", "40.7, -74.0", "7.07 S, 41.46 S", "7\u00b074'00\"S 41\u00b028'00\"W", "Picos"})
            assertNull(t, Coord.parse(t));
        for (String t : new String[]{"-7", "-7.0770, ", "-10, -7", "7.07"}) assertTrue(t, Coord.like(t));
        for (String t : new String[]{"79002-333", "79.002-333", "64600", "1500", "Rua 14 de Julho, 1500", "Picos", "Sol", "Leo"})
            assertFalse(t, Coord.like(t));
    }

    private static void png(java.io.ByteArrayOutputStream o, int w, int h) throws Exception {
        java.io.ByteArrayOutputStream z = new java.io.ByteArrayOutputStream();
        try (java.util.zip.DeflaterOutputStream d = new java.util.zip.DeflaterOutputStream(z)) { d.write(new byte[(w + 1) * h]); }
        o.write(new byte[]{(byte) 137, 80, 78, 71, 13, 10, 26, 10});
        byte[] head = java.nio.ByteBuffer.allocate(13).putInt(w).putInt(h).put(new byte[]{8, 0, 0, 0, 0}).array();
        Object[][] parts = {{"IHDR", head}, {"IDAT", z.toByteArray()}, {"IEND", new byte[0]}};
        for (Object[] p : parts) {
            byte[] name = ((String) p[0]).getBytes(), body = (byte[]) p[1];
            java.util.zip.CRC32 crc = new java.util.zip.CRC32();
            crc.update(name);
            crc.update(body);
            o.write(java.nio.ByteBuffer.allocate(12 + body.length).putInt(body.length).put(name).put(body).putInt((int) crc.getValue()).array());
        }
    }

    /** Arquivos estragados ou feitos de má-fé, vindos da internet ou da área de transferência. */
    @Test public void entradaHostil() throws Exception {
        java.io.ByteArrayOutputStream z = new java.io.ByteArrayOutputStream();
        try (java.util.zip.GZIPOutputStream g = new java.util.zip.GZIPOutputStream(z)) { g.write(new byte[5 << 20]); }
        File f = File.createTempFile("bomba", null);
        assertThrows(java.io.IOException.class, () -> Updater.unpack(z.toByteArray(), f, 1 << 20));
        assertTrue(f.length() <= 1 << 20);
        Updater.unpack(z.toByteArray(), f, 5 << 20);
        assertEquals(5 << 20, f.length());
        for (int[] wh : new int[][]{{256, 256}, {256, 4000}, {300, 256}}) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            png(o, wh[0], wh[1]);
            assertEquals(wh[1] == 256 && wh[0] == 256, Terrain.decode(o.toByteArray()) != null);
        }
        assertNull(Terrain.decode(new byte[]{1, 2, 3}));
        assertTrue(Coverage.of("4G: 7_00, 2147483648, abc MHz; 3G: ", 0).isEmpty());
        assertEquals(700, Coverage.of("4G: x, 700 MHz", 0).get(0).mhz);
        String huge = new String(new char[3000000]).replace('\0', '1') + "x";
        long t = System.nanoTime();
        assertNull(Coord.parse(huge));
        assertFalse(Coord.like(huge));
        assertNull(Coord.parse(huge.substring(0, Coord.MAX - 1) + "x"));
        assertTrue((System.nanoTime() - t) / 1e9 < 2);
    }

    @Test public void azimute() {
        Site s = new Site();
        s.lat = -20; s.lon = -53;
        Geo.fill(s, -20, -54);
        assertEquals(104490, s.distance, 100);
        assertEquals(90, s.bearing, 1);
        s.lat = -19; s.lon = -54;
        Geo.fill(s, -20, -54);
        assertEquals(0, s.bearing, .01);
    }

    static void settle() throws Exception {
        for (int i = 0; i < 12; i++) {
            Thread.sleep(150);
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300));
        }
    }

    static MapView find(View v) {
        if (v instanceof MapView) return (MapView) v;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            MapView m = find(((ViewGroup) v).getChildAt(i));
            if (m != null) return m;
        }
        return null;
    }

    static void shot(View v, String name) throws Exception {
        Bitmap b = Bitmap.createBitmap(v.getWidth(), v.getHeight(), Bitmap.Config.ARGB_8888);
        v.draw(new Canvas(b));
        File dir = new File("build/telas");
        dir.mkdirs();
        try (FileOutputStream o = new FileOutputStream(new File(dir, name + ".png"))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, o);
        }
    }

    @Test public void alcance() {
        // Faixa baixa vai mais longe, campo mais que cidade, e o forte fica dentro do limite.
        for (int a = 0; a < 3; a++) {
            List<Coverage> c = Coverage.of("5G: 3500 MHz; 4G: 700, 1800, 2100 MHz; 2G: 1800 MHz", a);
            assertEquals(3, c.size());
            assertEquals(700, c.get(1).mhz);
            assertSame(c.get(1), Coverage.widest(c));
            for (Coverage x : c) assertTrue(x.strong < x.limit);
            System.out.println(Coverage.AREA[a] + " 700: " + Coverage.text(c.get(1).strong) + "/" + Coverage.text(c.get(1).limit)
                + " 1800: " + Coverage.text(c.get(2).strong) + "/" + Coverage.text(c.get(2).limit)
                + " 3500: " + Coverage.text(c.get(0).strong) + "/" + Coverage.text(c.get(0).limit));
        }
        assertTrue(Coverage.meters(700, 2, 140) > Coverage.meters(700, 0, 140));
        assertTrue(Coverage.of("", 0).isEmpty());
    }

    @Test public void atualizacao() throws Exception {
        android.content.Context c = RuntimeEnvironment.getApplication();
        Updater.ensure(c);
        byte[] bin = java.nio.file.Files.readAllBytes(new File("src/main/assets/antenas.bin").toPath());
        String real = new org.json.JSONObject(new String(java.nio.file.Files.readAllBytes(
            new File("src/main/assets/dados.json").toPath()))).getString("sha256");
        String[] json = {""};
        okhttp3.mockwebserver.MockWebServer h = new okhttp3.mockwebserver.MockWebServer();
        h.setDispatcher(new okhttp3.mockwebserver.Dispatcher() {
            @Override public okhttp3.mockwebserver.MockResponse dispatch(okhttp3.mockwebserver.RecordedRequest r) {
                boolean j = r.getPath().endsWith("json");
                return new okhttp3.mockwebserver.MockResponse().setBody(
                    new okio.Buffer().write(j ? json[0].getBytes() : bin));
            }
        });
        h.start();
        String base = "http://127.0.0.1:" + h.getPort();
        try {
            String fmt = "{\"schema\":1,\"iso\":\"%s\",\"sha256\":\"%s\",\"url\":\"" + base + "/a.bin\"}";
            json[0] = String.format(fmt, "2020-01-01", real);
            assertFalse(Updater.update(c, base + "/d.json"));
            String tomorrow = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                .format(new java.util.Date(System.currentTimeMillis() + 24L * 3600 * 1000));
            // Data adiantada travaria as próximas atualizações: o app ignora.
            for (String bad : new String[]{"2099-01-01", "2107-12-31", "9", "amanhã"}) {
                json[0] = String.format(fmt, bad, real);
                assertFalse(bad, Updater.update(c, base + "/d.json"));
            }
            json[0] = String.format(fmt, tomorrow, "00");
            assertThrows(java.io.IOException.class, () -> Updater.update(c, base + "/d.json"));
            json[0] = String.format(fmt, tomorrow, real);
            assertTrue(Updater.update(c, base + "/d.json"));
            assertFalse(Updater.update(c, base + "/d.json"));
            Updater.ensure(c);
            Db d = new Db(c);
            assertFalse(d.meta("total").isEmpty());
            d.close();
        } finally { h.shutdown(); }
    }

    @Test public void sinal() throws Exception {
        Db d = new Db(RuntimeEnvironment.getApplication());
        // Lugares: centro de Campo Grande, chácara ao norte, meio do Pantanal, interior do Amazonas.
        double[][] p = {{-20.4697, -54.6201}, {-20.20, -54.60}, {-18.40, -56.80}, {-5.5, -67.5}};
        for (double[] x : p) {
            int area = Coverage.area(d.placesNear(x[0], x[1]));
            List<Signal> r = Signal.at(d.within(x[0], x[1], area), area);
            System.out.println("sinal " + x[0] + "," + x[1] + " " + Coverage.AREA[area] + ": " + Signal.summary(r));
            for (Signal s : r) System.out.println("sinal    " + s.operator + " " + Signal.LONG[s.level()] + " [" + s.detail() + "] "
                + (s.site() == null ? "-" : Geo.distance(s.site().distance)));
        }
        List<Signal> city = Signal.at(d.within(-20.4697, -54.6201, 0), 0);
        for (int i = 0; i < 3; i++) assertEquals(Signal.STRONG, city.get(i).level());
        List<Signal> none = Signal.at(d.within(-5.5, -67.5, 2), 2);
        assertEquals(3, none.size());
        for (Signal s : none) assertEquals(Signal.NONE, s.level());
        d.close();
        // A nota tem de concordar com os círculos do mapa.
        for (int a = 0; a < 3; a++) for (int f : new int[]{700, 1800, 3500}) {
            assertEquals(140, Coverage.loss(f, a, Coverage.meters(f, a, 140), Relief.FLAT), .001);
            assertEquals(125, Coverage.loss(f, a, Coverage.meters(f, a, 125), Relief.FLAT), .001);
        }
    }

    @Test public void endereco() throws Exception {
        android.content.Context c = RuntimeEnvironment.getApplication();
        org.robolectric.shadows.ShadowGeocoder.setIsPresent(false);
        okhttp3.mockwebserver.MockWebServer h = new okhttp3.mockwebserver.MockWebServer();
        h.enqueue(new okhttp3.mockwebserver.MockResponse().setBody("[{\"lat\":\"-20.46\",\"lon\":\"-54.61\",\"addresstype\":\"road\","
            + "\"display_name\":\"Rua 14 de Julho, Campo Grande\"},{\"lat\":\"40\",\"lon\":\"-8\",\"display_name\":\"Portugal\"},{\"lat\":\"NaN\",\"lon\":\"NaN\",\"display_name\":\"Nada\"}]"));
        h.enqueue(new okhttp3.mockwebserver.MockResponse().setBody("[]"));
        h.start();
        try {
            String base = "http://127.0.0.1:" + h.getPort();
            List<Places> r = Places.find(c, "Rua 14 de Julho, 1500", base);
            assertEquals(1, r.size());
            assertFalse(r.get(0).rough);
            assertTrue(h.takeRequest().getPath().contains("q=Rua+14+de+Julho%2C+1500"));
            assertTrue(Places.find(c, "79002333", base).isEmpty());
            assertTrue(h.takeRequest().getPath().endsWith("q=79002-333"));
        } finally {
            h.shutdown();
            org.robolectric.shadows.ShadowGeocoder.setIsPresent(true);
        }
    }

    static android.widget.LinearLayout body(MainActivity a) { return a.findViewById(R.id.body); }

    static void fundo(MainActivity a, int item) {
        a.findViewById(R.id.layer).performClick();
        android.widget.PopupMenu m = org.robolectric.shadows.ShadowPopupMenu.getLatestPopupMenu();
        Shadows.shadowOf(m).getOnMenuItemClickListener().onMenuItemClick(m.getMenu().getItem(item));
    }

    static void percorrer(String p) throws Exception {
        // Evita rede no teste: finge que a verificação semanal já ocorreu.
        RuntimeEnvironment.getApplication().getSharedPreferences("base", 0).edit()
            .putLong("check", System.currentTimeMillis()).commit();
        // Como nas versões anteriores: mapa guardado no armazenamento que outros apps podem ler.
        android.content.Context app = RuntimeEnvironment.getApplication();
        File old = new File(app.getExternalFilesDir(null), "osmdroid/tiles");
        assertTrue(new File(old, "x").mkdirs());
        app.getSharedPreferences("osmdroid", 0).edit().putString("osmdroid.basePath", old.getParent())
            .putString("osmdroid.cachePath", old.getPath()).commit();
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().visible().get();
        settle();
        org.osmdroid.config.IConfigurationProvider conf = org.osmdroid.config.Configuration.getInstance();
        for (File f : new File[]{conf.getOsmdroidBasePath(), conf.getOsmdroidTileCache()})
            assertTrue(f.getPath(), f.getPath().startsWith(app.getCacheDir().getPath()));
        if (old.getPath().contains(app.getPackageName())) assertFalse(old.exists());
        System.out.println("pasta antiga " + old + " apagada: " + !old.exists());
        View root = a.getWindow().getDecorView();
        shot(root, p + "1-brasil");
        ((TextView) a.findViewById(R.id.search)).setText("campo gr");
        settle();
        assertTrue(((android.widget.ListView) a.findViewById(R.id.cities)).getCount() > 0);
        shot(root, p + "2-busca");
        ((TextView) a.findViewById(R.id.search)).setText("");
        Location l = new Location("gps");
        l.setLatitude(-20.4697); l.setLongitude(-54.6201); l.setTime(System.currentTimeMillis());
        for (String n : new String[]{"listOnFix", "centerOnFix"}) {
            java.lang.reflect.Field f = MainActivity.class.getDeclaredField(n);
            f.setAccessible(true);
            f.set(a, true);
        }
        a.onLocationChanged(l);
        settle();
        assertEquals(60, body(a).getChildCount());
        shot(root, p + "3-proximas");
        body(a).getChildAt(0).performClick();
        settle();
        shot(root, p + "4-alcance");
        assertEquals("Vivo", ((TextView) a.findViewById(R.id.title)).getText().toString());
        a.getOnBackPressedDispatcher().onBackPressed();
        settle();
        assertEquals(View.VISIBLE, a.findViewById(R.id.buttons).getVisibility());
        shot(root, p + "5-cidade");
        java.lang.reflect.Method m = MainActivity.class.getDeclaredMethod("places", List.class);
        m.setAccessible(true);
        ((TextView) a.findViewById(R.id.search)).setText("Rua 14 de Julho, 1500");
        settle();
        m.invoke(a, java.util.Collections.singletonList(
            new Places("Rua 14 de Julho, 1500, Centro, Campo Grande, MS", -20.4640, -54.6165, false)));
        settle();
        MapView mp = a.findViewById(R.id.map);
        View pin = a.findViewById(R.id.pin);
        assertEquals(View.VISIBLE, pin.getVisibility());
        assertEquals(View.GONE, a.findViewById(R.id.buttons).getVisibility());
        // A ponta do pino tem de cair no centro do mapa, que é o ponto analisado.
        assertEquals(mp.getHeight() / 2f, pin.getY() + pin.getHeight(), 2);
        assertEquals(mp.getWidth() / 2f, pin.getX() + pin.getWidth() / 2f, 2);
        assertEquals(-20.4640, mp.getMapCenter().getLatitude(), 1e-4);
        shot(root, p + "5b-pino");
        mp.scrollBy(150, -200);
        settle();
        double la = mp.getMapCenter().getLatitude(), lo = mp.getMapCenter().getLongitude();
        assertTrue(la > -20.4640 && lo > -54.6165);
        a.findViewById(R.id.adjust_ok).performClick();
        settle();
        assertEquals("Sinal provável aqui", ((TextView) a.findViewById(R.id.title)).getText().toString());
        String where = ((TextView) a.findViewById(R.id.subtitle)).getText().toString();
        assertTrue(where, where.startsWith("Pino a ") && where.contains("Rua 14 de Julho"));
        assertEquals(View.GONE, pin.getVisibility());
        for (int i = 0; i < 2; i++) { shot(root, p + "6-sinal"); settle(); }
        java.lang.reflect.Field of = MainActivity.class.getDeclaredField("overlay");
        of.setAccessible(true);
        SiteOverlay ov = (SiteOverlay) of.get(a);
        assertEquals(3, ov.beams().size());
        Site b0 = ov.beams().get(0).site;
        String far = ov.beams().get(0).text;
        assertTrue(far, far.endsWith(Geo.distance(b0.distance)));
        // As antenas ficam dentro da área livre do mapa.
        for (SiteOverlay.Beam x : ov.beams()) {
            android.graphics.Point q = mp.getProjection().toPixels(new org.osmdroid.util.GeoPoint(x.site.lat, x.site.lon), null);
            assertTrue(x.text + q, q.x > 0 && q.x < mp.getWidth() && q.y > a.findViewById(R.id.filters).getBottom()
                && q.y < mp.getHeight() * .56);
        }
        // Detalhes de uma antena e volta, com a distância até o pino, não até o aparelho.
        body(a).getChildAt(3).performClick();
        settle();
        assertEquals(1, ov.beams().size());
        shot(root, p + "6x-antena");
        a.getOnBackPressedDispatcher().onBackPressed();
        settle();
        assertEquals("Sinal provável aqui", ((TextView) a.findViewById(R.id.title)).getText().toString());
        assertEquals(3, ov.beams().size());
        assertEquals(far, ov.beams().get(0).text);
        // "Mover o pino" volta exatamente ao ponto analisado; voltar cancela.
        body(a).getChildAt(1).performClick();
        settle();
        assertEquals(la, mp.getMapCenter().getLatitude(), 1e-4);
        assertEquals(lo, mp.getMapCenter().getLongitude(), 1e-4);
        assertEquals(View.VISIBLE, pin.getVisibility());
        a.getOnBackPressedDispatcher().onBackPressed();
        settle();
        assertEquals(View.GONE, pin.getVisibility());
        assertEquals(View.VISIBLE, a.findViewById(R.id.buttons).getVisibility());
        m.invoke(a, java.util.Collections.singletonList(new Places("Zona rural de Jaraguari, MS", -20.20, -54.60, true)));
        settle();
        // Satélite funciona com o pino em ajuste e volta ao mapa de ruas.
        int layers = mp.getOverlays().size();
        fundo(a, 1);
        mp.getController().setZoom(17.0);
        for (int i = 0; i < 4; i++) { shot(root, p + "6b-satelite"); settle(); }
        assertEquals("esri-satelite", mp.getTileProvider().getTileSource().name());
        assertEquals(layers + 3, mp.getOverlays().size());
        assertTrue(mp.getOverlays().get(layers + 2) instanceof SiteOverlay);
        assertEquals(View.VISIBLE, pin.getVisibility());
        shot(root, p + "6b-satelite");
        mp.getController().setCenter(new org.osmdroid.util.GeoPoint(-20.4640, -54.6165));
        for (int i = 0; i < 4; i++) { shot(root, p + "6c-satelite"); settle(); }
        shot(root, p + "6c-satelite");
        // Coordenada digitada na busca e no cartão do pino.
        TextView sb = a.findViewById(R.id.search);
        sb.setText("-7.0770, -4");
        settle();
        shot(root, p + "6f-incompleta");
        sb.setText("-7.0770, -41.4670");
        settle();
        shot(root, p + "6g-coordenada");
        sb.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        settle();
        assertEquals(-7.0770, mp.getMapCenter().getLatitude(), 1e-4);
        assertEquals(-41.4670, mp.getMapCenter().getLongitude(), 1e-4);
        fundo(a, 2);
        assertEquals("esri-satelite2", mp.getTileProvider().getTileSource().name());
        assertEquals(layers + 3, mp.getOverlays().size());
        for (int i = 0; i < 4; i++) { shot(root, p + "6h-piaui"); settle(); }
        a.findViewById(R.id.adjust_google).performClick();
        String url = Shadows.shadowOf(a).getNextStartedActivity().getDataString();
        assertTrue(url, url.matches(".*center=-7\\.07[67]\\d+%2C-41\\.46[67]\\d+&zoom=19&basemap=satellite"));
        a.getSystemService(android.content.ClipboardManager.class).setPrimaryClip(
            android.content.ClipData.newPlainText("", "-7.03670, -41.37670"));
        a.findViewById(R.id.adjust_coord).performClick();
        settle();
        androidx.appcompat.app.AlertDialog dl = (androidx.appcompat.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
        dl.getButton(-1).performClick();
        settle();
        assertTrue(dl.isShowing());
        dl.getButton(-3).performClick();
        settle();
        assertNull(((TextView) dl.findViewById(R.id.coord)).getError());
        shot(dl.getWindow().getDecorView(), p + "6i-dialogo");
        dl.getButton(-1).performClick();
        settle();
        assertFalse(dl.isShowing());
        assertEquals(-7.0367, mp.getMapCenter().getLatitude(), 1e-4);
        assertTrue(((TextView) a.findViewById(R.id.adjust_at)).getText().toString().startsWith("-7.036"));
        // Zona rural só tem foto até o nível 17: bem de perto o app avisa.
        mp.getController().setCenter(new org.osmdroid.util.GeoPoint(-7.0405, -41.3740));
        mp.getController().setZoom(18.8);
        for (int i = 0; i < 5; i++) { shot(root, p + "6d-limite"); settle(); }
        java.lang.reflect.Field sf = MainActivity.class.getDeclaredField("sharp");
        sf.setAccessible(true);
        assertEquals(Math.pow(2, 1.8) * org.osmdroid.util.TileSystem.getTileSize() / 256, ((Sharp) sf.get(a)).stretch(), .1);
        assertTrue(((TextView) a.findViewById(R.id.status)).getText().toString().contains("limite"));
        mp.getController().setZoom(16.0);
        for (int i = 0; i < 6; i++) { shot(root, p + "6e-longe"); settle(); }
        assertFalse(((TextView) a.findViewById(R.id.status)).getText().toString().contains("limite"));
        fundo(a, 0);
        assertEquals(layers, mp.getOverlays().size());
        assertEquals("Mapnik", mp.getTileProvider().getTileSource().name());
        m.invoke(a, java.util.Collections.singletonList(new Places("Zona rural de Jaraguari, MS", -20.20, -54.60, true)));
        settle();
        a.findViewById(R.id.adjust_ok).performClick();
        settle();
        assertTrue(((TextView) a.findViewById(R.id.subtitle)).getText().toString().startsWith("Local aproximado"));
        for (int i = 0; i < 3; i++) { shot(root, p + "7-rural"); settle(); }
        java.lang.reflect.Method sg = MainActivity.class.getDeclaredMethod("signal", double.class, double.class, String.class);
        sg.setAccessible(true);
        fundo(a, 2);
        sg.invoke(a, -7.0367, -41.3767, "Sussuapara");
        settle();
        for (int i = 0; i < 6; i++) { shot(root, p + "7b-sussuapara"); settle(); }
        assertFalse(ov.beams().isEmpty());
        // Fechar o painel mantém as linhas; um novo pino apaga.
        a.findViewById(R.id.close).performClick();
        settle();
        assertFalse(ov.beams().isEmpty());
        shot(root, p + "7c-fechado");
        a.findViewById(R.id.mark).performClick();
        assertTrue(ov.beams().isEmpty());
        fundo(a, 0);
        a.getOnBackPressedDispatcher().onBackPressed();
        ((ViewGroup) a.findViewById(R.id.chips)).getChildAt(0).performClick();
        android.widget.PopupMenu menu = org.robolectric.shadows.ShadowPopupMenu.getLatestPopupMenu();
        assertEquals(5, menu.getMenu().size());
        Shadows.shadowOf(menu).getOnMenuItemClickListener().onMenuItemClick(menu.getMenu().getItem(1));
        m = null;
        MapView map = a.findViewById(R.id.map);
        map.getController().setZoom(12.5);
        settle();
        String st = ((TextView) a.findViewById(R.id.status)).getText().toString();
        assertTrue(st, st.contains("5G"));
        shot(root, p + "8-5g");
        java.lang.reflect.Method det = MainActivity.class.getDeclaredMethod("details", Site.class);
        det.setAccessible(true);
        Db d = new Db(a);
        det.invoke(a, d.nearest(-20.4697, -54.6201, 1, ALL, "5G").get(0));
        d.close();
        settle();
        shot(root, p + "9-alcance5g");
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION,
            android.Manifest.permission.ACCESS_COARSE_LOCATION);
        android.telephony.TelephonyManager tm = a.getSystemService(android.telephony.TelephonyManager.class);
        java.util.List<android.telephony.CellInfo> infos = java.util.Arrays.asList(
            lte("10", 123456 * 256 + 3, 9410, -88, Integer.MAX_VALUE), lte("05", 5000 * 256 + 1, 1300, -104, 6));
        Shadows.shadowOf(tm).setAllCellInfo(infos);
        Shadows.shadowOf(tm).setCallbackCellInfos(infos);
        a.findViewById(R.id.mine).performClick();
        settle();
        assertEquals("Minha antena", ((TextView) a.findViewById(R.id.title)).getText().toString());
        shot(root, p + "a-conexao");
        android.view.ViewGroup b = body(a);
        assertTrue(((TextView) b.getChildAt(0)).getText().toString().startsWith("Vivo  4G"));
        // Rede cai: o painel atualiza sozinho.
        Shadows.shadowOf(tm).setAllCellInfo(new java.util.ArrayList<>());
        Shadows.shadowOf(tm).setCallbackCellInfos(new java.util.ArrayList<>());
        for (int i = 0; i < 3; i++) settle();
        assertEquals("Sem leitura da rede", ((TextView) a.findViewById(R.id.subtitle)).getText().toString());
        a.getOnBackPressedDispatcher().onBackPressed();
        settle();
        shot(root, p + "b-inicio");
        d = new Db(a);
        det.invoke(a, d.nearest(-22.5050, -43.1786, 1, ALL, "4G").get(0));
        d.close();
        for (int i = 0; i < 3; i++) settle();
        ((com.google.android.material.chip.Chip) ((ViewGroup) body(a).getChildAt(1)).getChildAt(1)).setChecked(true);
        for (int i = 0; i < 3; i++) settle();
        shot(root, p + "c-relevo");
    }

    @Test public void telas() throws Exception { percorrer("claro-"); }
}
