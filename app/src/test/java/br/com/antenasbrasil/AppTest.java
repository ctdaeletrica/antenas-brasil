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
            json[0] = String.format(fmt, "2099-01-01", "00");
            assertThrows(java.io.IOException.class, () -> Updater.update(c, base + "/d.json"));
            json[0] = String.format(fmt, "2099-01-01", real);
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
            List<Signal> r = d.signalAt(x[0], x[1], area);
            System.out.println("sinal " + x[0] + "," + x[1] + " " + Coverage.AREA[area] + ": " + Signal.summary(r));
            for (Signal s : r) System.out.println("sinal    " + s.operator + " " + Signal.LONG[s.level()] + " [" + s.detail() + "] "
                + (s.site() == null ? "-" : Geo.distance(s.site().distance)));
        }
        List<Signal> city = d.signalAt(-20.4697, -54.6201, Coverage.URBAN);
        for (int i = 0; i < 3; i++) assertEquals(Signal.STRONG, city.get(i).level());
        List<Signal> none = d.signalAt(-5.5, -67.5, Coverage.RURAL);
        assertEquals(3, none.size());
        for (Signal s : none) assertEquals(Signal.NONE, s.level());
        d.close();
        // A nota tem de concordar com os círculos do mapa.
        for (int a = 0; a < 3; a++) for (int f : new int[]{700, 1800, 3500}) {
            assertEquals(140, Coverage.loss(f, a, Coverage.meters(f, a, 140)), .001);
            assertEquals(125, Coverage.loss(f, a, Coverage.meters(f, a, 125)), .001);
        }
    }

    @Test public void endereco() throws Exception {
        android.content.Context c = RuntimeEnvironment.getApplication();
        org.robolectric.shadows.ShadowGeocoder.setIsPresent(false);
        okhttp3.mockwebserver.MockWebServer h = new okhttp3.mockwebserver.MockWebServer();
        h.enqueue(new okhttp3.mockwebserver.MockResponse().setBody("[{\"lat\":\"-20.46\",\"lon\":\"-54.61\",\"addresstype\":\"road\","
            + "\"display_name\":\"Rua 14 de Julho, Campo Grande\"},{\"lat\":\"40\",\"lon\":\"-8\",\"display_name\":\"Portugal\"}]"));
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

    void percorrer(String p) throws Exception {
        // Evita rede no teste: finge que a verificação semanal já ocorreu.
        RuntimeEnvironment.getApplication().getSharedPreferences("base", 0).edit()
            .putLong("check", System.currentTimeMillis()).commit();
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().visible().get();
        settle();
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
        assertEquals("Sinal provável aqui", ((TextView) a.findViewById(R.id.title)).getText().toString());
        shot(root, p + "6-sinal");
        m.invoke(a, java.util.Collections.singletonList(new Places("Zona rural de Jaraguari, MS", -20.20, -54.60, true)));
        settle();
        shot(root, p + "7-rural");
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
    }

    @Test public void telas() throws Exception { percorrer("claro-"); }

    @Test @Config(sdk = 34, qualifiers = "w400dp-h800dp-night-xhdpi")
    public void telasEscuras() throws Exception { percorrer("escuro-"); }
}
