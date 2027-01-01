package br.com.antenasbrasil;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.osmdroid.events.MapListener;
import org.osmdroid.events.ScrollEvent;
import org.osmdroid.events.ZoomEvent;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.BoundingBox;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.util.TileSystem;
import org.osmdroid.views.CustomZoomButtonsController;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.TilesOverlay;

public class MainActivity extends AppCompatActivity implements LocationListener {
    private static final String[] GENS = {null, "5G", "4G", "3G", "2G"};
    private static final Locale BR = new Locale("pt", "BR");
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    /** Relevo: baixa e calcula fora da fila do banco. */
    private final ExecutorService relief = Executors.newSingleThreadExecutor();
    private volatile long reliefFailed;
    private final boolean[] on = new boolean[Ops.NAMES.length];
    private final Runnable reload = this::load;
    private MapView map;
    private SiteOverlay overlay;
    private TextView status;
    private EditText search;
    private LinearLayout body;
    private BottomSheetBehavior<View> sheet;
    private OnBackPressedCallback back;
    private volatile Db db;
    private Location me;
    private boolean centerOnFix, listOnFix, connOnFix, updating, live, resumed, adjusting, night, satellite;
    /** 0 ruas, 1 satélite, 2 satélite com a outra coleção de fotos. */
    private int ground;
    private Sharp sharp;
    private final Sharp[] sharps = new Sharp[3];
    private final List<org.osmdroid.views.overlay.Overlay> labels = new ArrayList<>();
    private final List<org.osmdroid.tileprovider.MapTileProviderBase> labelTiles = new ArrayList<>();
    /** Endereço de onde partiu o ajuste do pino; nulo quando o ponto foi escolhido direto no mapa. */
    private Places origin;
    /** Reabre o resultado do ponto marcado; again é o mesmo, só enquanto se vê uma antena dele. */
    private Runnable result, again;
    private volatile int request;
    private int pick;
    private volatile int reachJob;
    private String gen, count = "";
    private ArrayAdapter<String> rows;
    private final List<Runnable> choices = new ArrayList<>();
    private float dp;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(null);
        dp = getResources().getDisplayMetrics().density;
        Arrays.fill(on, true);
        privateTiles();
        org.osmdroid.config.Configuration.getInstance().setUserAgentValue(getPackageName());
        night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView()).setAppearanceLightStatusBars(!night);
        WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView()).setAppearanceLightNavigationBars(!night);
        setContentView(R.layout.main);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root), (v, w) -> {
            Insets i = w.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            findViewById(R.id.overlay).setPadding(i.left, i.top, i.right, i.bottom);
            findViewById(R.id.scroll).setPadding(0, 0, 0, i.bottom);
            return w;
        });
        setupMap();
        setupSheet();
        setupSearch();
        chips();
        status = findViewById(R.id.status);
        findViewById(R.id.locate).setOnClickListener(v -> locate(false));
        findViewById(R.id.near).setOnClickListener(v -> locate(true));
        findViewById(R.id.mine).setOnClickListener(v -> connection());
        findViewById(R.id.mark).setOnClickListener(v -> adjust(null, null));
        findViewById(R.id.adjust_cancel).setOnClickListener(v -> endAdjust());
        findViewById(R.id.adjust_ok).setOnClickListener(v -> confirmPin());
        findViewById(R.id.adjust_coord).setOnClickListener(v -> askCoord());
        findViewById(R.id.adjust_google).setOnClickListener(v -> google());
        findViewById(R.id.credit).setOnClickListener(v -> open(satellite
            ? "https://www.arcgis.com/home/item.html?id=10df2279f9684e4a9f6a7f08febac2a9" : "https://www.openstreetmap.org/copyright"));
        openDb(null);
        Updater.schedule(getApplicationContext());
        if (Updater.due(this)) update(false);
    }

    private int px(int v) { return Math.round(v * dp); }
    private boolean gone() { return isFinishing() || isDestroyed(); }
    private void say(String t) { if (!gone()) Snackbar.make(findViewById(R.id.overlay), t, Snackbar.LENGTH_LONG).show(); }

    /** Troca o fundo entre mapa de ruas e satélite; a escolha fica salva. */
    private void background(int kind) {
        ground = kind;
        boolean sat = satellite = kind > 0;
        TilesOverlay tiles = map.getOverlayManager().getTilesOverlay();
        map.setTileSource(kind == 1 ? Esri.IMAGERY : sat ? Esri.IMAGERY2 : TileSourceFactory.MAPNIK);
        int empty = sat ? 0xFF2B3A33 : getColor(R.color.map_bg);
        tiles.setLoadingBackgroundColor(empty);
        tiles.setLoadingLineColor(empty);
        tiles.setColorFilter(night && !sat ? TilesOverlay.INVERT_COLORS : null);
        map.getOverlays().removeAll(labels);
        if (sat) {
            // Os provedores das camadas só nascem quando alguém liga o satélite.
            if (sharps[kind] == null) sharps[kind] = new Sharp(getApplicationContext(), kind == 1 ? Esri.PHOTOS : Esri.PHOTOS2,
                kind == 1 ? "satelite" : "satelite2", () -> {
                map.postInvalidate();
                ui.post(this::hint);
            });
            sharp = sharps[kind];
            if (labels.isEmpty()) labels.add(sharp); else labels.set(0, sharp);
            if (labels.size() == 1) for (Esri src : new Esri[]{Esri.ROADS, Esri.NAMES}) {
                org.osmdroid.tileprovider.MapTileProviderBasic p = new org.osmdroid.tileprovider.MapTileProviderBasic(getApplicationContext(), src);
                p.getTileRequestCompleteHandlers().add(map.getTileRequestCompleteHandler());
                TilesOverlay o = new TilesOverlay(p, this);
                o.setLoadingBackgroundColor(Color.TRANSPARENT);
                o.setLoadingLineColor(Color.TRANSPARENT);
                labelTiles.add(p);
                labels.add(o);
            }
            map.getOverlays().addAll(0, labels);
        }
        overlay.setDark(night || sat);
        if (status != null) hint();
        ((TextView) findViewById(R.id.credit)).setText(sat ? Esri.CREDIT : "© OpenStreetMap");
        com.google.android.material.floatingactionbutton.FloatingActionButton b = findViewById(R.id.layer);
        b.setBackgroundTintList(ColorStateList.valueOf(getColor(sat ? R.color.ink : R.color.surface)));
        b.setImageTintList(ColorStateList.valueOf(getColor(sat ? R.color.on_ink : R.color.ink)));
        b.setContentDescription("Tipo de mapa: " + (sat ? "satélite" : "ruas"));
        map.invalidate();
    }

    private void setupMap() {
        map = findViewById(R.id.map);
        map.setMultiTouchControls(true);
        map.setTilesScaledToDpi(true);
        map.setMinZoomLevel(3.5);
        map.setMaxZoomLevel(19.0);
        map.getZoomController().setVisibility(CustomZoomButtonsController.Visibility.NEVER);
        map.getController().setZoom(3.9);
        map.getController().setCenter(new GeoPoint(-14.5, -53.0));
        overlay = new SiteOverlay(dp, Color.WHITE, 0xFF14262E, night, this::tapped);
        overlay.setHold((lat, lon) -> {
            endSearch();
            if (adjusting) return;
            origin = null;
            signal(lat, lon, "Ponto marcado no mapa");
        });
        overlay.setPinTap(() -> { if (!adjusting && result != null) result.run(); });
        map.getOverlays().add(overlay);
        android.content.SharedPreferences sp = getSharedPreferences("tela", 0);
        background(Math.max(0, Math.min(2, sp.getInt("fundo", sp.getBoolean("satelite", false) ? 1 : 0))));
        findViewById(R.id.layer).setOnClickListener(v -> {
            android.widget.PopupMenu m = new android.widget.PopupMenu(this, v);
            String[] names = {"Mapa de ruas", "Satélite", "Satélite, outra foto"};
            for (int i = 0; i < names.length; i++)
                m.getMenu().add(0, i, i, names[i]).setCheckable(true).setChecked(ground == i);
            m.setOnMenuItemClickListener(it -> {
                background(it.getItemId());
                getSharedPreferences("tela", 0).edit().putInt("fundo", ground).apply();
                return true;
            });
            m.show();
        });
        map.addMapListener(new MapListener() {
            @Override public boolean onScroll(ScrollEvent e) { schedule(); where(); return false; }
            @Override public boolean onZoom(ZoomEvent e) { schedule(); where(); return false; }
        });
        map.addOnFirstLayoutListener((v, l, t, r, b) -> schedule());
    }

    private void setupSheet() {
        body = findViewById(R.id.body);
        View v = findViewById(R.id.sheet);
        sheet = BottomSheetBehavior.from(v);
        sheet.setPeekHeight(Math.round(getResources().getDisplayMetrics().heightPixels * .44f));
        sheet.setMaxHeight(Math.round(getResources().getDisplayMetrics().heightPixels * .85f));
        sheet.setState(BottomSheetBehavior.STATE_HIDDEN);
        back = new OnBackPressedCallback(false) {
            @Override public void handleOnBackPressed() {
                if (findViewById(R.id.results).getVisibility() == View.VISIBLE) endSearch();
                else if (adjusting) endAdjust();
                else if (again != null) again.run();
                else closeSheet();
            }
        };
        getOnBackPressedDispatcher().addCallback(this, back);
        sheet.addBottomSheetCallback(new BottomSheetBehavior.BottomSheetCallback() {
            @Override public void onStateChanged(View s, int st) {
                if (st == BottomSheetBehavior.STATE_HIDDEN) sheetClosed();
            }
            @Override public void onSlide(View s, float o) {}
        });
        findViewById(R.id.close).setOnClickListener(x -> closeSheet());
    }

    private void closeSheet() {
        sheet.setState(BottomSheetBehavior.STATE_HIDDEN);
        sheetClosed();
    }

    private void sheetClosed() {
        stopLive();
        again = null;
        pick++;
        overlay.select(null, null);
        map.setMapCenterOffset(0, 0);
        findViewById(R.id.buttons).setVisibility(adjusting ? View.GONE : View.VISIBLE);
        back.setEnabled(adjusting);
        map.invalidate();
    }

    private void openSheet(String title, String subtitle, int op) {
        stopLive();
        again = null;
        overlay.setBeams(java.util.Collections.emptyList());
        TextView t = findViewById(R.id.title), s = findViewById(R.id.subtitle), b = findViewById(R.id.badge);
        t.setText(title);
        s.setText(subtitle);
        s.setVisibility(subtitle.isEmpty() ? View.GONE : View.VISIBLE);
        b.setVisibility(op < 0 ? View.GONE : View.VISIBLE);
        if (op >= 0) badge(b, op);
        body.removeAllViews();
        findViewById(R.id.scroll).scrollTo(0, 0);
        findViewById(R.id.buttons).setVisibility(View.GONE);
        back.setEnabled(true);
        sheet.setState(BottomSheetBehavior.STATE_COLLAPSED);
    }

    private static void badge(TextView b, int op) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(Ops.COLORS[op]);
        b.setBackground(g);
        b.setText(Ops.SHORT[op]);
    }

    private void chips() {
        ChipGroup g = findViewById(R.id.chips);
        int[][] states = {{android.R.attr.state_checked}, {}};
        Chip tech = new Chip(this);
        tech.setCloseIconResource(R.drawable.ic_down);
        tech.setCloseIconVisible(true);
        tech.setChipStrokeWidth(dp);
        tech.setChipCornerRadius(18 * dp);
        paintTech(tech);
        View.OnClickListener menu = v -> {
            android.widget.PopupMenu m = new android.widget.PopupMenu(this, tech);
            for (int i = 0; i < GENS.length; i++)
                m.getMenu().add(0, i, i, i == 0 ? "Todas as tecnologias" : "Só com " + GENS[i])
                    .setCheckable(true).setChecked(java.util.Objects.equals(GENS[i], gen));
            m.setOnMenuItemClickListener(it -> {
                gen = GENS[it.getItemId()];
                paintTech(tech);
                load();
                return true;
            });
            m.show();
        };
        tech.setOnClickListener(menu);
        tech.setOnCloseIconClickListener(menu);
        g.addView(tech);
        for (int i = 0; i < Ops.NAMES.length; i++) {
            final int k = i;
            Chip c = new Chip(this);
            c.setText(Ops.NAMES[k]);
            c.setCheckable(true);
            c.setChecked(true);
            c.setChipBackgroundColor(new ColorStateList(states, new int[]{Ops.COLORS[k], getColor(R.color.surface)}));
            c.setTextColor(new ColorStateList(states, new int[]{Color.WHITE, getColor(R.color.muted)}));
            c.setCheckedIconTint(ColorStateList.valueOf(Color.WHITE));
            c.setChipStrokeWidth(dp);
            c.setChipStrokeColor(new ColorStateList(states, new int[]{Ops.COLORS[k], getColor(R.color.line)}));
            c.setChipCornerRadius(18 * dp);
            c.setOnCheckedChangeListener((v, checked) -> { on[k] = checked; load(); });
            g.addView(c);
        }
    }

    private void paintTech(Chip c) {
        int back = getColor(gen == null ? R.color.surface : R.color.ink), front = getColor(gen == null ? R.color.text : R.color.on_ink);
        c.setText(gen == null ? "2G a 5G" : "Só " + gen);
        c.setContentDescription("Filtrar por tecnologia: " + (gen == null ? "todas" : gen));
        c.setCloseIconContentDescription("Escolher tecnologia");
        c.setChipBackgroundColor(ColorStateList.valueOf(back));
        c.setTextColor(front);
        c.setCloseIconTint(ColorStateList.valueOf(front));
        c.setChipStrokeColor(ColorStateList.valueOf(getColor(gen == null ? R.color.line : R.color.ink)));
    }

    private void setupSearch() {
        search = findViewById(R.id.search);
        ListView lv = findViewById(R.id.cities);
        ImageButton action = findViewById(R.id.action);
        rows = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1);
        lv.setAdapter(rows);
        action.setOnClickListener(v -> { if (search.length() > 0) endSearch(); else about(); });
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                String q = s.toString();
                action.setImageResource(q.isEmpty() ? R.drawable.ic_info : R.drawable.ic_close);
                action.setContentDescription(q.isEmpty() ? "Sobre o app" : "Limpar busca");
                boolean show = q.trim().length() >= 2 && db != null;
                findViewById(R.id.results).setVisibility(show ? View.VISIBLE : View.GONE);
                findViewById(R.id.filters).setVisibility(show ? View.GONE : View.VISIBLE);
                findViewById(R.id.info).setVisibility(show ? View.GONE : View.VISIBLE);
                back.setEnabled(show || adjusting || sheet.getState() != BottomSheetBehavior.STATE_HIDDEN);
                if (!show) return;
                io.execute(() -> {
                    List<Site> r = db.cities(q);
                    ui.post(() -> { if (q.equals(search.getText().toString())) suggest(q, r); });
                });
            }
        });
        lv.setOnItemClickListener((p, v, i, l) -> { if (i < choices.size()) choices.get(i).run(); });
        // Enter: número ou vírgula indica endereço; senão, a primeira cidade da lista.
        search.setOnEditorActionListener((v, a, e) -> {
            String q = search.getText().toString();
            if (q.trim().length() < 2) return true;
            if (choices.size() < 2 || q.matches(".*[\\d,].*")) address(q);
            else choices.get(1).run();
            return true;
        });
    }

    private void rows(List<String> names, List<Runnable> actions) {
        choices.clear();
        choices.addAll(actions);
        rows.clear();
        rows.addAll(names);
        ListView lv = findViewById(R.id.cities);
        int h = 0;
        for (int i = 0; i < names.size() && h < px(300); i++) {
            View v = rows.getView(i, null, lv);
            v.measure(View.MeasureSpec.makeMeasureSpec(map.getWidth() - px(32), View.MeasureSpec.EXACTLY), 0);
            h += v.getMeasuredHeight() + 1;
        }
        lv.getLayoutParams().height = Math.min(px(300), h);
        lv.requestLayout();
    }

    private void suggest(String q, List<Site> cities) {
        List<String> names = new ArrayList<>();
        List<Runnable> run = new ArrayList<>();
        Coord c = Coord.parse(q);
        if (c != null) {
            rows(java.util.Collections.singletonList("Ir para a coordenada " + Coord.text(c.lat, c.lon)),
                java.util.Collections.singletonList(() -> pick(c)));
            return;
        }
        if (Coord.like(q)) {
            rows(java.util.Collections.singletonList("Digite a latitude e a longitude de um ponto no Brasil. " + EXAMPLE), run);
            return;
        }
        names.add("Ver o sinal em “" + q.trim() + "”");
        run.add(() -> address(q));
        for (Site x : cities) {
            names.add(String.format(BR, "%s, %s  ·  %,d antenas", x.city, x.uf, x.count));
            run.add(() -> go(x));
        }
        rows(names, run);
    }

    private static final String EXAMPLE = "Exemplo: -7.0770, -41.4670";

    private void pick(Coord c) { pick(new Places("Coordenada " + Coord.text(c.lat, c.lon), c.lat, c.lon, false)); }

    /** Mostra no cartão a coordenada exata embaixo do pino. */
    private void where() {
        if (adjusting) ((TextView) findViewById(R.id.adjust_at)).setText(
            Coord.text(map.getMapCenter().getLatitude(), map.getMapCenter().getLongitude()));
    }

    private void askCoord() {
        EditText t = new EditText(this);
        t.setId(R.id.coord);
        t.setHint("-7.0770, -41.4670");
        t.setSingleLine(true);
        t.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        android.widget.FrameLayout box = new android.widget.FrameLayout(this);
        box.setPadding(px(22), px(4), px(22), 0);
        box.addView(t);
        androidx.appcompat.app.AlertDialog d = new MaterialAlertDialogBuilder(this).setTitle("Latitude e longitude")
            .setMessage("Digite ou cole as duas, separadas por vírgula. No Google Maps, segure o dedo no ponto e copie os números que aparecem.")
            .setView(box).setPositiveButton("Ir para o ponto", null).setNeutralButton("Colar", null)
            .setNegativeButton("Cancelar", null).create();
        d.show();
        // Ligados depois do show para o diálogo não fechar quando o texto está errado.
        d.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
            Coord c = Coord.parse(t.getText().toString());
            if (c == null) { t.setError("Não entendi, ou fica fora do Brasil. " + EXAMPLE); return; }
            d.dismiss();
            pick(c);
        });
        d.getButton(android.content.DialogInterface.BUTTON_NEUTRAL).setOnClickListener(v -> {
            ClipData clip = getSystemService(ClipboardManager.class).getPrimaryClip();
            // Só texto: um endereço de arquivo de outro app não é aberto.
            CharSequence s = clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).getText();
            if (s == null || s.length() == 0) { t.setError("Nada copiado ainda"); return; }
            if (s.length() > Coord.MAX) { t.setError("O texto copiado é grande demais. " + EXAMPLE); return; }
            t.setError(null);
            t.setText(s.toString().trim());
            t.setSelection(t.length());
        });
    }

    /** Abre o satélite do Google no mesmo ponto; o usuário copia a coordenada de lá e cola aqui. */
    private void google() {
        open(String.format(Locale.US, "https://www.google.com/maps/@?api=1&map_action=map&center=%.6f%%2C%.6f&zoom=19&basemap=satellite",
            map.getMapCenter().getLatitude(), map.getMapCenter().getLongitude()));
    }

    private void address(String q) {
        Coord c = Coord.parse(q);
        if (c != null) { pick(c); return; }
        if (Coord.like(q)) return;
        rows(java.util.Collections.singletonList("Procurando o endereço…"), new ArrayList<>());
        Context app = getApplicationContext();
        new Thread(() -> {
            List<Places> found = null;
            try { found = Places.find(app, q, Places.OSM); } catch (Exception e) { /* sem rede: found fica nulo */ }
            final List<Places> r = found;
            ui.post(() -> { if (!gone() && q.equals(search.getText().toString())) places(r); });
        }).start();
    }

    private void places(List<Places> r) {
        if (r == null || r.isEmpty()) {
            rows(java.util.Collections.singletonList(r == null ? "Sem conexão para procurar o endereço. "
                + "Você também pode segurar o dedo no ponto do mapa."
                : "Endereço não encontrado. Inclua a cidade, por exemplo: Rua 14 de Julho 1500, Campo Grande"),
                new ArrayList<>());
            return;
        }
        if (r.size() == 1) { pick(r.get(0)); return; }
        List<String> names = new ArrayList<>();
        List<Runnable> run = new ArrayList<>();
        for (Places p : r) { names.add(p.name); run.add(() -> pick(p)); }
        rows(names, run);
    }

    private void pick(Places p) {
        endSearch();
        adjust(new GeoPoint(p.lat, p.lon), p);
    }

    /** Pino fixo no centro e o mapa se move embaixo dele. at nulo começa de onde o mapa está. */
    private void adjust(GeoPoint at, Places from) {
        if (db == null) return;
        GeoPoint start = at != null ? at : new GeoPoint(map.getMapCenter().getLatitude(), map.getMapCenter().getLongitude());
        centerOnFix = listOnFix = connOnFix = false;
        adjusting = true;
        origin = from;
        closeSheet();
        overlay.setPin(null);
        findViewById(R.id.pin).setVisibility(View.VISIBLE);
        findViewById(R.id.adjust).setVisibility(View.VISIBLE);
        ((TextView) findViewById(R.id.adjust_name)).setText(from == null ? "Aproxime com dois dedos para acertar a posição."
            : from.rough ? "Só achei a região, não a rua: " + from.name : from.name);
        if (at != null) map.getController().setZoom(from != null && from.rough ? 14.0 : satellite ? 17.0 : 17.5);
        map.getController().setCenter(start);
        where();
        map.invalidate();
    }

    private void endAdjust() {
        adjusting = false;
        findViewById(R.id.pin).setVisibility(View.GONE);
        findViewById(R.id.adjust).setVisibility(View.GONE);
        sheetClosed();
    }

    private void confirmPin() {
        double lat = map.getMapCenter().getLatitude(), lon = map.getMapCenter().getLongitude();
        endSearch();
        endAdjust();
        String name = "Ponto marcado no mapa";
        if (origin != null) {
            Site s = new Site();
            s.lat = origin.lat;
            s.lon = origin.lon;
            Geo.fill(s, lat, lon);
            if (s.distance < 20) name = (origin.rough ? "Local aproximado: " : "") + origin.name;
            else if (s.distance < 5000) name = "Pino a " + Geo.distance(s.distance) + " de " + origin.name;
            else origin = null;
        }
        signal(lat, lon, name);
    }

    /** Diz se cada operadora deve pegar no ponto. */
    private void signal(double lat, double lon, String name) {
        if (db == null) return;
        overlay.select(null, null);
        overlay.setPin(new GeoPoint(lat, lon));
        openSheet("Sinal provável aqui", name, -1);
        body.addView(label("Calculando com o relevo da região…", 15, R.color.muted, false));
        frame(new GeoPoint(lat, lon), 15);
        final int id = ++pick;
        io.execute(() -> {
            int area = Coverage.area(db.placesNear(lat, lon));
            List<Site> near = db.within(lat, lon, area);
            onRelief(() -> {
                boolean hills = hills(near, lat, lon, area);
                List<Signal> r = Signal.at(near, area);
                ui.post(() -> { if (id == pick && !gone()) signal(new GeoPoint(lat, lon), name, area, hills, r); });
            });
        });
    }

    private void onRelief(Runnable r) {
        try { relief.execute(r); } catch (java.util.concurrent.RejectedExecutionException e) { /* tela fechada */ }
    }

    /** Anota o relevo nas antenas; falso se não deu para baixar as altitudes. */
    private boolean hills(List<Site> near, double lat, double lon, int area) {
        if (near.isEmpty()) return true;
        // Depois de uma falha espera um minuto, para o painel ao vivo não travar sem internet.
        if (System.currentTimeMillis() - reliefFailed < 60000) return false;
        try {
            Terrain.load(getApplicationContext(), Terrain.URL, lat, lon, Signal.radiusKm(area) * 1000).apply(near, lat, lon, area);
            return true;
        } catch (Exception e) {
            reliefFailed = System.currentTimeMillis();
            return false;
        }
    }

    private void signal(GeoPoint at, String name, int area, boolean hills, List<Signal> list) {
        openSheet("Sinal provável aqui", name, -1);
        result = () -> signal(at, name, area, hills, list);
        List<SiteOverlay.Beam> beams = new ArrayList<>();
        TextView sum = label(Signal.summary(list), 16, R.color.text, true);
        sum.setPadding(0, 0, 0, px(8));
        body.addView(sum);
        MaterialButton move = new MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        move.setText("Mover o pino");
        move.setIconResource(R.drawable.ic_pin);
        move.setOnClickListener(v -> adjust(at, origin));
        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-2, -2);
        ml.bottomMargin = px(8);
        body.addView(move, ml);
        for (Signal s : list) {
            divider();
            Site from = s.site();
            // Ver os detalhes de uma antena recalcula a distância até você; aqui vale a do ponto marcado.
            if (from != null) Geo.fill(from, at.getLatitude(), at.getLongitude());
            boolean hit = s.level() > Signal.NONE;
            LinearLayout row = row(s.op, s.operator, hit ? s.detail() : from == null
                ? "Nenhuma antena em " + Math.round(Signal.radiusKm(area)) + " km" : "Longe demais ou atrás de morro",
                from == null ? "" : Geo.text(from).replace(" · ", "\n"));
            LinearLayout mid = (LinearLayout) row.getChildAt(1);
            LinearLayout line = new LinearLayout(this);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(0, px(2), 0, px(2));
            LinearLayout bars = new LinearLayout(this);
            bars.setGravity(Gravity.BOTTOM);
            for (int i = 1; i <= 3; i++) {
                View b = new View(this);
                b.setBackgroundColor(getColor(i <= s.level() ? R.color.ink : R.color.line));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(5), px(4 + 4 * i));
                lp.setMarginEnd(px(2));
                bars.addView(b, lp);
            }
            line.addView(bars);
            TextView t = label(Signal.LONG[s.level()] + (s.oldOnly() ? ", só 2G/3G" : ""), 15, R.color.text, false);
            t.setPadding(px(6), 0, 0, 0);
            line.addView(t);
            mid.addView(line, 1);
            if (from != null) {
                mid.addView(label((hit ? "Antena provável: " : "Antena menos distante: ")
                    + (from.address.isEmpty() ? from.city : from.address), 13, R.color.muted, false));
                String who = s.operator.length() > 14 ? s.operator.substring(0, 13).trim() + "…" : s.operator;
                beams.add(new SiteOverlay.Beam(from, who + "  " + Geo.distance(from.distance), hit));
                row.setOnClickListener(v -> fromPin(from));
            }
            body.addView(row);
        }
        divider();
        TextView note = label("Estimativa pela distância, frequência" + (hills ? " e relevo" : "") + " das antenas, para "
            + Coverage.AREA[area] + ". " + (hills ? "" : "Sem internet para baixar o relevo, os morros ficaram de fora. ")
            + "Não considera prédios, direção da antena nem rede cheia. Antes de trocar de operadora, teste com um "
            + "chip no local.\n\nA linha no mapa mostra a antena provável, mas o celular pode usar outra. Toque em uma operadora para ver a antena dela. Segure o dedo no mapa para testar outro ponto.",
            13, R.color.muted, false);
        note.setPadding(0, px(10), 0, 0);
        body.addView(note);
        overlay.setBeams(beams);
        fitBeams(at, beams, area == Coverage.RURAL ? 11.5 : 15);
    }

    /** Enquadra o pino e as antenas que devem atender; se nenhuma atende, a menos distante. */
    private void fitBeams(GeoPoint at, List<SiteOverlay.Beam> beams, double none) {
        List<Site> show = new ArrayList<>();
        Site close = null;
        for (SiteOverlay.Beam b : beams) {
            if (b.reaches) show.add(b.site);
            if (close == null || b.site.distance < close.distance) close = b.site;
        }
        if (show.isEmpty() && close != null) show.add(close);
        if (show.isEmpty()) { frame(at, none); return; }
        double s = at.getLatitude(), n = s, w = at.getLongitude(), e = w;
        for (Site x : show) {
            s = Math.min(s, x.lat); n = Math.max(n, x.lat);
            w = Math.min(w, x.lon); e = Math.max(e, x.lon);
        }
        int free = map.getHeight() - sheet.getPeekHeight(), top = findViewById(R.id.info).getTop() + px(44);
        // Margem para o marcador e a etiqueta da distância não saírem da tela.
        double roomX = Math.max(px(80), map.getWidth() - px(130)), roomY = Math.max(px(80), free - top - px(96));
        double high = (n - s) / Math.cos(Math.toRadians((n + s) / 2));
        double size = Math.max(Math.max((e - w) / roomX, high / roomY), 1e-9);
        double zoom = Math.log(360 / (size * TileSystem.getTileSize())) / Math.log(2);
        frame(new GeoPoint((n + s) / 2, (e + w) / 2), Math.max(5, Math.min(17, zoom)), top);
    }

    /** Detalhes de uma antena do resultado, ainda ligada ao pino e com caminho de volta. */
    private void fromPin(Site s) {
        List<SiteOverlay.Beam> one = new ArrayList<>();
        for (SiteOverlay.Beam b : overlay.beams()) if (b.site == s) one.add(b);
        Runnable to = result;
        details(s, () -> {
            overlay.setBeams(one);
            again = to;
            MaterialButton b = new MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
            b.setText("Voltar às operadoras");
            b.setOnClickListener(v -> to.run());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.bottomMargin = px(8);
            body.addView(b, 0, lp);
        });
    }

    private void go(Site city) {
        endSearch();
        closeSheet();
        overlay.setPin(null);
        origin = null;
        map.getController().setZoom(13.0);
        map.getController().setCenter(new GeoPoint(city.lat, city.lon));
    }

    /** Guarda o mapa na pasta privada do app; a biblioteca pode escolher o cartão, que outros apps leem no Android antigo. */
    private void privateTiles() {
        org.osmdroid.config.IConfigurationProvider conf = org.osmdroid.config.Configuration.getInstance();
        android.content.SharedPreferences prefs = getSharedPreferences("osmdroid", 0);
        String before = prefs.getString("osmdroid.cachePath", "");
        java.io.File base = new java.io.File(getCacheDir(), "mapa"), tiles = new java.io.File(base, "tiles");
        tiles.mkdirs();
        prefs.edit().putString("osmdroid.basePath", base.getPath()).putString("osmdroid.cachePath", tiles.getPath()).commit();
        conf.load(this, prefs);
        // Apaga o que as versões anteriores guardaram fora daqui.
        if (!before.isEmpty() && !before.equals(tiles.getPath()) && before.contains(getPackageName()))
            new Thread(() -> wipe(new java.io.File(before))).start();
    }

    private static void wipe(java.io.File f) {
        java.io.File[] in = f.listFiles();
        if (in != null) for (java.io.File x : in) wipe(x);
        f.delete();
    }

    private void endSearch() {
        search.setText("");
        search.clearFocus();
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(search.getWindowToken(), 0);
    }

    private void openDb(String done) {
        io.execute(() -> {
            try {
                Db old = db;
                db = new Db(getApplicationContext());
                if (old != null) old.close();
                ui.post(() -> { load(); if (done != null) say(done); });
            } catch (Exception e) {
                ui.post(() -> status.setText("Erro ao abrir a base: " + e.getMessage()));
            }
        });
    }

    private void update(boolean asked) {
        if (updating) return;
        updating = true;
        if (asked) say("Procurando dados novos…");
        Context app = getApplicationContext();
        new Thread(() -> {
            String msg = null;
            boolean fresh = false;
            try {
                Updater.ensure(app);
                fresh = Updater.update(app, BuildConfig.DATA_URL);
                if (!fresh && asked) msg = "Você já tem os dados mais recentes.";
            } catch (Exception e) {
                if (asked) msg = "Não consegui atualizar agora. Tente mais tarde.";
            }
            final boolean f = fresh;
            final String m = msg;
            ui.post(() -> {
                updating = false;
                if (gone()) return;
                if (f) openDb("Base de antenas atualizada.");
                else if (m != null) say(m);
            });
        }).start();
    }

    private void schedule() {
        ui.removeCallbacks(reload);
        ui.postDelayed(reload, 180);
    }

    private void load() {
        if (db == null || map.getWidth() == 0 || gone()) return;
        final int id = ++request;
        final double zoom = map.getZoomLevelDouble();
        BoundingBox b = map.getBoundingBox();
        double my = b.getLatitudeSpan() * .1, mx = b.getLongitudeSpan() * .1;
        final double s = b.getLatSouth() - my, n = b.getLatNorth() + my,
            w = b.getLonWest() - mx, e = b.getLonEast() + mx;
        final double cell = b.getLongitudeSpan() / map.getWidth() * px(62);
        final boolean[] sel = on.clone();
        final String tech = gen;
        io.execute(() -> {
            if (id != request) return;
            Collection<Site> list = zoom >= 14.5 ? db.sites(s, n, w, e, sel, tech) : db.clusters(s, n, w, e, cell, sel, tech);
            int total = 0;
            for (Site x : list) total += x.count;
            final int t = total;
            ui.post(() -> {
                if (id != request) return;
                overlay.setItems(list);
                String what = tech == null ? "" : " " + tech;
                count = t == 0 ? "Nenhuma antena" + what + " nesta área" : t == 1 ? "1 antena" + what + " nesta área"
                    : String.format(BR, "%,d antenas%s nesta área", t, what);
                hint();
                map.invalidate();
            });
        });
    }

    private void hint() {
        if (gone() || count.isEmpty()) return;
        String t = count + (satellite && sharp.stretch() > 3.2 ? (ground == 1 ? "\nFoto no limite. Tente “outra foto” nas camadas"
            : "\nFoto no limite de detalhe, afaste um pouco") : "");
        if (!t.contentEquals(status.getText())) status.setText(t);
    }

    private void tapped(List<Site> hit) {
        endSearch();
        if (adjusting) return;
        if (hit.isEmpty()) {
            // Com o painel já fechado, um toque no vazio limpa o pino e as linhas.
            if (sheet.getState() == BottomSheetBehavior.STATE_HIDDEN) overlay.setPin(null);
            closeSheet();
            return;
        }
        if (hit.size() == 1) for (SiteOverlay.Beam b : overlay.beams()) if (b.site == hit.get(0)) { fromPin(b.site); return; }
        List<Site> single = new ArrayList<>();
        for (Site s : hit) if (s.station != null) single.add(s);
        if (single.isEmpty()) {
            Site s = hit.get(0);
            map.getController().animateTo(new GeoPoint(s.lat, s.lon),
                Math.min(16, map.getZoomLevelDouble() + 2.5), 500L);
        } else if (single.size() == 1) details(single.get(0));
        else choose(single.size() + " antenas neste ponto", single);
    }

    private TextView label(String t, int sp, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(sp);
        v.setTextColor(getColor(color));
        if (bold) v.setTypeface(v.getTypeface(), android.graphics.Typeface.BOLD);
        return v;
    }

    private void divider() {
        View v = new View(this);
        v.setBackgroundColor(getColor(R.color.line));
        body.addView(v, new LinearLayout.LayoutParams(-1, Math.max(1, px(1))));
    }

    private LinearLayout row(int op, String title, String sub, String end) {
        TypedValue ripple = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, px(12), 0, px(12));
        row.setBackgroundResource(ripple.resourceId);
        TextView b = label("", 16, R.color.on_ink, true);
        b.setTextColor(Color.WHITE);
        b.setGravity(Gravity.CENTER);
        badge(b, op);
        row.addView(b, new LinearLayout.LayoutParams(px(38), px(38)));
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.addView(label(title, 16, R.color.text, true));
        mid.addView(label(sub, 13, R.color.muted, false));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.setMargins(px(14), 0, px(12), 0);
        row.addView(mid, lp);
        TextView d = label(end, 13, R.color.text, false);
        d.setGravity(Gravity.END);
        row.addView(d);
        return row;
    }

    private void choose(String title, List<Site> list) {
        overlay.select(null, null);
        pick++;
        openSheet(title, "Toque em uma para ver o alcance", -1);
        for (Site s : list) {
            if (me != null) Geo.fill(s, me.getLatitude(), me.getLongitude());
            LinearLayout row = row(s.op, title(s), s.address.isEmpty() ? s.city : s.address,
                me == null ? "" : Geo.text(s).replace(" · ", "\n"));
            row.setOnClickListener(v -> details(s));
            body.addView(row);
            divider();
        }
    }

    private static String title(Site s) {
        return brand(s) + (s.tech.isEmpty() ? "" : "  " + s.tech.replace("/", " "));
    }

    private static String brand(Site s) {
        return s.op == Ops.NAMES.length - 1 ? s.operator : Ops.NAMES[s.op];
    }

    private void details(Site s) { details(s, () -> {}); }

    private void details(Site s, Runnable then) {
        final int id = ++pick;
        io.execute(() -> {
            int area = Coverage.area(db.placesNear(s.lat, s.lon));
            ui.post(() -> { if (id == pick && !gone()) { details(s, area); then.run(); } });
        });
    }

    private void details(Site s, int area) {
        if (me != null) Geo.fill(s, me.getLatitude(), me.getLongitude());
        openSheet(brand(s), (s.address.isEmpty() ? "" : s.address + "\n") + s.city + ", " + s.uf, s.op);
        List<Coverage> list = Coverage.of(s.bands, area);
        if (list.isEmpty()) show(s, null);
        else coverage(s, area, list);

        LinearLayout actions = new LinearLayout(this);
        MaterialButton go = new MaterialButton(this);
        go.setText("Abrir rota");
        go.setOnClickListener(v -> open(String.format(Locale.US, "geo:%f,%f?q=%f,%f", s.lat, s.lon, s.lat, s.lon)));
        MaterialButton copy = new MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        copy.setText("Copiar local");
        copy.setOnClickListener(v -> {
            ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Antena",
                String.format(Locale.US, "%.6f, %.6f", s.lat, s.lon)));
            say("Coordenadas copiadas");
        });
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, -2, 1), half2 = new LinearLayout.LayoutParams(0, -2, 1);
        half2.setMarginStart(px(12));
        actions.addView(go, half);
        actions.addView(copy, half2);
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-1, -2);
        al.setMargins(0, px(12), 0, px(8));
        body.addView(actions, al);

        if (me != null) fact("Distância até você", Geo.text(s) + " (norte verdadeiro)");
        fact("Frequências", s.bands.replace("; ", "\n"));
        fact("Empresa", s.operator);
        fact("Coordenadas", String.format(Locale.US, "%.6f, %.6f", s.lat, s.lon));
        fact("Estação na Anatel", s.station);
    }

    private void coverage(Site s, int area, List<Coverage> list) {
        body.addView(label("Alcance estimado", 16, R.color.text, true));
        ChipGroup g = new ChipGroup(this);
        g.setSingleSelection(true);
        g.setSelectionRequired(true);
        g.setChipSpacingVertical(0);
        TextView strong = legend(s.op, true), limit = legend(s.op, false);
        TextView hills = label("", 14, R.color.text, false);
        Coverage first = Coverage.widest(list);
        for (Coverage c : list) if (c.gen.equals(gen)) first = c;
        for (Coverage c : list) {
            Chip chip = new Chip(this);
            chip.setId(View.generateViewId());
            chip.setText(c.gen + " · " + c.mhz + " MHz");
            chip.setCheckable(true);
            chip.setCheckedIconVisible(false);
            chip.setChipBackgroundColor(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{getColor(R.color.ink), getColor(R.color.soft)}));
            chip.setTextColor(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{getColor(R.color.on_ink), getColor(R.color.text)}));
            chip.setChipStrokeWidth(0);
            chip.setOnCheckedChangeListener((v, checked) -> {
                if (!checked) return;
                strong.setText("Sinal forte, até dentro de casa: " + Coverage.text(c.strong));
                limit.setText("Limite, ao ar livre: " + Coverage.text(c.limit));
                show(s, c);
                reach(s, c, area, strong, limit, hills);
            });
            g.addView(chip);
            if (c == first) chip.setChecked(true);
        }
        body.addView(g);
        body.addView((View) strong.getParent());
        body.addView((View) limit.getParent());
        hills.setPadding(0, px(6), 0, 0);
        body.addView(hills);
        TextView note = label("Estimativa para " + Coverage.AREA[area] + ", supondo torre de 30 m. Prédios, árvores, potência "
            + "e direção da antena mudam o alcance real" + (area == Coverage.RURAL ? "."
            : ", e na cidade o celular costuma trocar para uma antena vizinha antes do limite."), 13, R.color.muted, false);
        note.setPadding(0, px(6), 0, 0);
        body.addView(note);
    }

    /** Troca os círculos pela mancha com relevo assim que as altitudes chegam. */
    private void reach(Site s, Coverage c, int area, TextView strong, TextView limit, TextView hills) {
        final int id = pick, job = ++reachJob, color = overlay.stainColor(s.op);
        hills.setText("Calculando o relevo…");
        onRelief(() -> {
            if (job != reachJob) return;
            Reach r = null;
            android.graphics.Bitmap b = null;
            try {
                r = new Reach(s, c, area, Terrain.load(getApplicationContext(), Terrain.URL, s.lat, s.lon, Reach.search(c)));
                b = r.draw(420, color);
            } catch (Exception e) { /* sem rede: ficam os círculos de chão plano */ }
            final Reach done = r;
            final android.graphics.Bitmap stain = b;
            ui.post(() -> {
                if (id != pick || job != reachJob || gone()) return;
                if (done == null) {
                    hills.setText("Sem internet para baixar o relevo: os círculos valem para terreno plano.");
                    return;
                }
                overlay.setReach(done, stain);
                strong.setText("Sinal forte, até dentro de casa: " + Coverage.text(done.strong) + " em média");
                limit.setText("Limite, ao ar livre: " + Coverage.text(done.limit) + " em média, até "
                    + Coverage.text(done.farthest).substring(1) + " no melhor lado");
                long p = Math.round((done.ratio - 1) * 100);
                hills.setText(p <= -5 ? "Os morros tiram cerca de " + -p + "% da área que ela cobriria em terreno plano."
                    : p >= 5 ? "Por estar em lugar alto, cobre cerca de " + p + "% mais área do que em terreno plano."
                    : "O relevo quase não muda o alcance aqui.");
                map.getController().setZoom(Math.max(5, Math.min(17, fit(s.lat, Math.max(done.farthest, done.limit)))));
                map.getController().setCenter(new GeoPoint(s.lat, s.lon));
                map.invalidate();
            });
        });
    }

    /** Linha com a amostra do círculo; devolve o texto a preencher. */
    private TextView legend(int op, boolean strong) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, px(3), 0, px(3));
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(Ops.COLORS[op] & 0xFFFFFF | (strong ? 0x66000000 : 0x2A000000));
        if (strong) d.setStroke(px(2), Ops.COLORS[op]); else d.setStroke(px(2), Ops.COLORS[op], 3 * dp, 2 * dp);
        View dot = new View(this);
        dot.setBackground(d);
        row.addView(dot, new LinearLayout.LayoutParams(px(18), px(18)));
        TextView t = label("", 15, R.color.text, false);
        t.setPadding(px(10), 0, 0, 0);
        row.addView(t);
        return t;
    }

    private void fact(String k, String v) {
        if (v == null || v.trim().isEmpty()) return;
        divider();
        TextView a = label(k, 13, R.color.muted, false), b = label(v, 15, R.color.text, false);
        a.setPadding(0, px(10), 0, 0);
        b.setPadding(0, 0, 0, px(10));
        b.setTextIsSelectable(true);
        body.addView(a);
        body.addView(b);
    }

    /** Desenha o alcance e enquadra o círculo no espaço livre acima do painel. */
    private void show(Site s, Coverage c) {
        overlay.select(s, c);
        double zoom = 16;
        if (c != null) {
            zoom = fit(s.lat, c.limit);
        }
        frame(new GeoPoint(s.lat, s.lon), Math.max(5, Math.min(17, zoom)));
    }

    /** Zoom em que um círculo desse raio cabe acima do painel. */
    private double fit(double lat, double meters) {
        int free = map.getHeight() - sheet.getPeekHeight(), top = findViewById(R.id.filters).getBottom();
        double room = Math.min(map.getWidth(), free - top) * .92;
        return Math.log(Math.cos(Math.toRadians(lat)) * 40075016.7 * room / (2 * meters * TileSystem.getTileSize())) / Math.log(2);
    }

    /** Centraliza o ponto na parte do mapa que o painel não cobre. */
    private void frame(GeoPoint p, double zoom) { frame(p, zoom, findViewById(R.id.filters).getBottom()); }

    private void frame(GeoPoint p, double zoom, int top) {
        int free = map.getHeight() - sheet.getPeekHeight();
        map.setMapCenterOffset(0, (free + top) / 2 - map.getHeight() / 2);
        map.getController().setZoom(zoom);
        map.getController().setCenter(p);
        map.invalidate();
    }

    private void open(String uri) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(uri))); }
        catch (android.content.ActivityNotFoundException e) { say("Nenhum app instalado para abrir isso"); }
    }

    private void about() {
        if (db == null) return;
        io.execute(() -> {
            String t = db.meta("total") + " antenas licenciadas\nDados de " + db.meta("date")
                + "\nFonte: Anatel, dados abertos (CC-BY)\n\nO app procura dados novos toda semana e baixa a base "
                + "publicada a cada mês (cerca de 7 MB).\n\nUma antena licenciada pode estar desligada, e a mais "
                + "próxima nem sempre é a que atende o seu aparelho. O alcance é uma estimativa de cálculo, não uma "
                + "medição.\n\nAo buscar um endereço, o texto é enviado ao serviço de localização do Android (Google) ou, se ele "
                + "não responder, ao OpenStreetMap.\n\nMapa: © colaboradores do OpenStreetMap. Satélite: Esri, Vantor, Earthstar Geographics e "
                + "comunidade GIS; a imagem pode ter alguns anos. Relevo: Terrain Tiles (Mapzen/AWS), com dados SRTM da NASA/USGS, "
                + "GMTED2010 e ETOPO1. App independente, sem vínculo com a Anatel ou "
                + "as operadoras.";
            ui.post(() -> {
                if (!gone()) new MaterialAlertDialogBuilder(this).setTitle("Antenas Brasil " + BuildConfig.VERSION_NAME)
                    .setMessage(t).setPositiveButton("Fechar", null)
                    .setNeutralButton("Atualizar agora", (d, i) -> update(true)).show();
            });
        });
    }

    private void connection() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            connOnFix = true;
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION}, 2);
            return;
        }
        locate(false);
        connOnFix = true;
        if (me != null) onLocationChanged(me);
    }

    private final Runnable tick = () -> readCells(false);

    private void stopLive() {
        live = false;
        ui.removeCallbacks(tick);
        overlay.setLinks(java.util.Collections.emptyList());
    }

    /** Lê a rede e repete a cada 5 s enquanto o painel estiver aberto. */
    private void readCells(boolean first) {
        if (gone() || me == null || db == null || !first && !(live && resumed)) return;
        if (first) {
            overlay.setPin(null);
            openSheet("Minha antena", "Lendo a rede do celular…", -1);
            live = true;
        }
        android.telephony.TelephonyManager tm = (android.telephony.TelephonyManager) getSystemService(TELEPHONY_SERVICE);
        try {
            if (tm == null) showCells(new ArrayList<>(), first);
            else if (android.os.Build.VERSION.SDK_INT >= 29) {
                boolean[] answered = {false};
                tm.requestCellInfoUpdate(getMainExecutor(), new android.telephony.TelephonyManager.CellInfoCallback() {
                    @Override public void onCellInfo(List<android.telephony.CellInfo> l) {
                        if (answered[0]) return;
                        answered[0] = true;
                        showCells(Cell.connected(l), first);
                    }
                    @Override public void onError(int code, Throwable t) { cached(answered, tm, first); }
                });
                // Há aparelhos que nunca respondem ao pedido; usa a última leitura do sistema.
                ui.postDelayed(() -> cached(answered, tm, first), 3000);
            } else showCells(Cell.connected(tm.getAllCellInfo()), first);
        } catch (SecurityException | UnsupportedOperationException e) { showCells(new ArrayList<>(), first); }
    }

    private void cached(boolean[] answered, android.telephony.TelephonyManager tm, boolean first) {
        if (answered[0] || gone()) return;
        answered[0] = true;
        List<Cell> l;
        try { l = Cell.connected(tm.getAllCellInfo()); }
        catch (SecurityException | UnsupportedOperationException e) { l = new ArrayList<>(); }
        showCells(l, first);
    }

    private void showCells(List<Cell> cells, boolean first) {
        if (!live || gone()) return;
        final int id = pick;
        final double lat = me.getLatitude(), lon = me.getLongitude();
        io.execute(() -> {
            int area = Coverage.area(db.placesNear(lat, lon));
            List<Site> near = db.within(lat, lon, area);
            onRelief(() -> {
                hills(near, lat, lon, area);
                List<List<Cell.Guess>> guesses = new ArrayList<>();
                for (Cell c : cells) guesses.add(c.guess(near, area));
                ui.post(() -> {
                    if (!live || id != pick || gone()) return;
                    renderCells(cells, guesses, first);
                    ui.removeCallbacks(tick);
                    ui.postDelayed(tick, 5000);
                });
            });
        });
    }

    private void renderCells(List<Cell> cells, List<List<Cell.Guess>> guesses, boolean first) {
        body.removeAllViews();
        TextView sub = findViewById(R.id.subtitle);
        if (cells.isEmpty()) {
            sub.setText("Sem leitura da rede");
            body.addView(label("O celular não informou nenhuma conexão. Confira se há chip, se o modo avião está desligado "
                + "e se a localização está ligada.", 15, R.color.text, false));
            overlay.setLinks(java.util.Collections.emptyList());
            overlay.select(null, null);
            map.invalidate();
            return;
        }
        sub.setText(cells.size() > 1 ? "Um bloco para cada chip, atualizado a cada 5 s" : "Atualizado a cada 5 s");
        List<Site> links = new ArrayList<>();
        for (int k = 0; k < cells.size(); k++) {
            Cell c = cells.get(k);
            List<Cell.Guess> g = guesses.get(k);
            boolean clear = Cell.clear(g);
            if (k > 0) divider();
            TextView net = label(c.operator + "  " + c.gen + (c.with5g ? " + 5G" : "")
                + (c.hasDbm() ? "  ·  " + Signal.LONG[c.level()] : ""), 17, R.color.text, true);
            net.setPadding(0, k > 0 ? px(14) : 0, 0, 0);
            body.addView(net);
            List<String> facts = new ArrayList<>();
            if (c.hasDbm()) facts.add(c.dbm + " dBm");
            if (c.mhz > 0) facts.add(c.mhz + " MHz");
            if (!c.code.isEmpty()) facts.add(c.code);
            if (c.timing > 0) facts.add("a uns " + Geo.distance(c.timing));
            body.addView(label(String.join("  ·  ", facts), 14, R.color.muted, false));
            TextView head = label(g.isEmpty() ? c.op < 0 ? "Não reconheci a rede, então não dá para apontar a antena."
                : "Nenhuma antena " + c.gen + " da " + c.operator + " na base perto daqui. Pode ser rede compartilhada com outra operadora."
                : clear ? "Antena mais provável" : "Deve ser uma destas, a primeira é a mais provável", 15, R.color.text, !g.isEmpty());
            head.setPadding(0, px(12), 0, 0);
            body.addView(head);
            for (int i = 0; i < g.size() && i < (clear ? 1 : 3); i++) {
                Site s = g.get(i).site;
                if (i > 0) divider();
                LinearLayout row = row(s.op, title(s), s.address.isEmpty() ? s.city : s.address, Geo.text(s).replace(" · ", "\n"));
                row.setOnClickListener(v -> details(s));
                body.addView(row);
                if (k == 0) links.add(s);
            }
        }
        divider();
        TextView note = label("Operadora, tecnologia, frequência e sinal são lidos do celular. A antena é deduzida pela distância,"
            + " pelo relevo e pela frequência, porque a Anatel não publica o código da célula. O celular nem sempre usa a mais próxima.",
            13, R.color.muted, false);
        note.setPadding(0, px(10), 0, 0);
        body.addView(note);
        overlay.setLinks(links);
        overlay.select(links.isEmpty() ? null : links.get(0), null);
        if (first) {
            double far = 300;
            for (Site s : links) far = Math.max(far, s.distance);
            frame(new GeoPoint(me.getLatitude(), me.getLongitude()), Math.min(17, fit(me.getLatitude(), far * 1.15)));
        }
        map.invalidate();
    }

    private void locate(boolean list) {
        connOnFix = false;
        listOnFix = list;
        centerOnFix = true;
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION}, 1);
            return;
        }
        startGps(true);
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        super.onRequestPermissionsResult(code, p, r);
        if (code == 2) {
            boolean ask = connOnFix;
            connOnFix = false;
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
                say("Para ler a antena, o Android exige a localização precisa.");
            else if (ask) connection();
            return;
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED)
            startGps(true);
        else say("Sem a permissão de localização, use a busca por cidade.");
    }

    private void startGps(boolean tell) {
        LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        boolean any = false;
        Location best = me;
        try {
            for (String p : lm.getProviders(true)) {
                if (p.equals(LocationManager.PASSIVE_PROVIDER)) continue;
                if (p.equals(LocationManager.GPS_PROVIDER) && checkSelfPermission(
                    Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) continue;
                lm.requestLocationUpdates(p, 3000, 5, this);
                any = true;
                Location l = lm.getLastKnownLocation(p);
                if (l != null && System.currentTimeMillis() - l.getTime() < 120000
                    && (best == null || l.getTime() > best.getTime())) best = l;
            }
        } catch (SecurityException e) { any = false; }
        if (!tell) return;
        if (!any) say("Ligue a localização do celular.");
        else if (best != null) onLocationChanged(best);
        else say("Procurando sua localização…");
    }

    @Override public void onLocationChanged(Location l) {
        // Não troca um GPS recente por uma posição de rede bem pior.
        if (me != null && l != me && l.getTime() - me.getTime() < 20000
            && l.getAccuracy() > me.getAccuracy() * 2) return;
        me = l;
        GeoPoint g = new GeoPoint(l.getLatitude(), l.getLongitude());
        overlay.setMe(g);
        if (centerOnFix) {
            centerOnFix = false;
            closeSheet();
            map.getController().setZoom(15.0);
            map.getController().setCenter(g);
        }
        map.invalidate();
        if (connOnFix && db != null) {
            connOnFix = false;
            readCells(true);
            return;
        }
        if (listOnFix && db != null) {
            listOnFix = false;
            boolean[] sel = on.clone();
            String tech = gen;
            io.execute(() -> {
                List<Site> r = db.nearest(l.getLatitude(), l.getLongitude(), 30, sel, tech);
                ui.post(() -> {
                    if (gone()) return;
                    if (r.isEmpty()) say("Nenhuma antena encontrada.");
                    else {
                        choose(tech == null ? "Mais próximas de você" : tech + " mais próximas de você", r);
                        frame(g, 15);
                    }
                });
            });
        }
    }

    @Override public void onStatusChanged(String p, int s, Bundle b) {}
    @Override public void onProviderEnabled(String p) {}
    @Override public void onProviderDisabled(String p) {}

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        map.onResume();
        if (me != null) startGps(false);
        if (live) ui.post(tick);
    }

    @Override protected void onPause() {
        super.onPause();
        resumed = false;
        ui.removeCallbacks(tick);
        map.onPause();
        ((LocationManager) getSystemService(Context.LOCATION_SERVICE)).removeUpdates(this);
    }

    @Override protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        io.execute(() -> { if (db != null) db.close(); });
        io.shutdown();
        relief.shutdownNow();
        for (org.osmdroid.tileprovider.MapTileProviderBase p : labelTiles) p.detach();
        for (Sharp s : sharps) if (s != null) s.close();
        super.onDestroy();
    }
}
