package br.com.antenasbrasil;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Point;
import android.graphics.RectF;
import android.view.MotionEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.Projection;
import org.osmdroid.views.overlay.Overlay;

final class SiteOverlay extends Overlay {
    interface Tap { void onTap(List<Site> hit); }
    /** Antena provável de uma operadora para o ponto marcado, com a distância que vai escrita no mapa. */
    static final class Beam {
        final Site site;
        final String text;
        final boolean reaches;
        Beam(Site site, String text, boolean reaches) { this.site = site; this.text = text; this.reaches = reaches; }
    }
    interface Hold { void onHold(double lat, double lon); }

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG),
        arc = new Paint(Paint.ANTI_ALIAS_FLAG), dash = new Paint(Paint.ANTI_ALIAS_FLAG),
        text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;
    private final int surface, ink;
    private boolean night;
    private final Tap tap;
    private Collection<Site> items = Collections.emptyList();
    private Site selected;
    private Coverage coverage;
    private Reach reach;
    private android.graphics.Bitmap stain;
    private final Paint smooth = new Paint(Paint.FILTER_BITMAP_FLAG);
    private GeoPoint me, pin;
    private List<Site> links = Collections.emptyList();
    private Hold hold;
    private List<Beam> beams = Collections.emptyList();
    private Runnable pinTap;

    SiteOverlay(float dp, int surface, int ink, boolean night, Tap tap) {
        this.night = night;
        this.dp = dp;
        this.surface = surface;
        this.ink = ink;
        this.tap = tap;
        for (Paint p : new Paint[]{ring, arc, dash}) p.setStyle(Paint.Style.STROKE);
        ring.setColor(Color.WHITE);
        ring.setStrokeWidth(2 * dp);
        arc.setStrokeWidth(5 * dp);
        dash.setStrokeWidth(2 * dp);
        text.setTextAlign(Paint.Align.CENTER);
        text.setFakeBoldText(true);
    }

    void setItems(Collection<Site> list) { items = list; }
    /** Fundo escuro (modo noturno ou satélite) pede linhas claras. */
    void setDark(boolean dark) { night = dark; }
    void setMe(GeoPoint p) { me = p; }
    /** Liga você às antenas candidatas; a primeira é a mais provável. */
    void setLinks(List<Site> l) { links = l; }
    /** Trocar o pino apaga as ligações do ponto anterior. */
    void setPin(GeoPoint p) { pin = p; beams = Collections.emptyList(); }
    /** Liga o pino à antena provável de cada operadora. */
    void setBeams(List<Beam> l) { beams = l; }
    List<Beam> beams() { return beams; }
    void setPinTap(Runnable r) { pinTap = r; }
    void setHold(Hold h) { hold = h; }
    void select(Site s, Coverage c) { selected = s; coverage = c; setReach(null, null); }
    /** Mancha com relevo no lugar dos círculos. */
    void setReach(Reach r, android.graphics.Bitmap b) { reach = r; stain = b; }
    int stainColor(int op) { return night ? androidx.core.graphics.ColorUtils.blendARGB(Ops.COLORS[op], Color.WHITE, .5f) : Ops.COLORS[op]; }

    private float radius(Site s) {
        return s.count == 1 ? 12 * dp : (15 + 2.6f * (float) Math.log10(s.count)) * dp;
    }

    private static String label(int n) {
        return n < 1000 ? String.valueOf(n) : n < 10000
            ? String.format(java.util.Locale.GERMANY, "%.1f mil", n / 1000f) : n / 1000 + " mil";
    }

    private static int alpha(int color, int a) { return color & 0xFFFFFF | a << 24; }

    @Override public void draw(Canvas c, Projection pj) {
        Point p = new Point();
        if (reach != null) {
            pj.toPixels(new GeoPoint(reach.lat, reach.lon), p);
            float h = pj.metersToPixels((float) reach.radius, reach.lat, pj.getZoomLevel());
            c.drawBitmap(stain, null, new RectF(p.x - h, p.y - h, p.x + h, p.y + h), smooth);
        } else if (selected != null && coverage != null) {
            pj.toPixels(new GeoPoint(selected.lat, selected.lon), p);
            int color = Ops.COLORS[selected.op];
            if (night) color = androidx.core.graphics.ColorUtils.blendARGB(color, Color.WHITE, .5f);
            float far = pj.metersToPixels((float) coverage.limit, selected.lat, pj.getZoomLevel());
            float near = pj.metersToPixels((float) coverage.strong, selected.lat, pj.getZoomLevel());
            fill.setColor(alpha(color, 0x2A));
            c.drawCircle(p.x, p.y, far, fill);
            fill.setColor(alpha(color, 0x4A));
            c.drawCircle(p.x, p.y, near, fill);
            dash.setColor(color);
            dash.setPathEffect(new DashPathEffect(new float[]{8 * dp, 6 * dp}, 0));
            c.drawCircle(p.x, p.y, far, dash);
            dash.setPathEffect(null);
            c.drawCircle(p.x, p.y, near, dash);
        }
        // Com uma antena escolhida o resto fica em segundo plano para o alcance aparecer.
        int dim = selected == null && beams.isEmpty() ? -1 : c.saveLayerAlpha(null, 0x70);
        for (Site s : items) {
            pj.toPixels(new GeoPoint(s.lat, s.lon), p);
            if (s.count == 1) marker(c, s, p, radius(s)); else donut(c, s, p);
        }
        if (dim >= 0) c.restoreToCount(dim);
        if (me != null) for (int i = links.size() - 1; i >= 0; i--) {
            Site s = links.get(i);
            Point q = pj.toPixels(me, null);
            pj.toPixels(new GeoPoint(s.lat, s.lon), p);
            dash.setColor(night ? androidx.core.graphics.ColorUtils.blendARGB(Ops.COLORS[s.op], Color.WHITE, .5f) : Ops.COLORS[s.op]);
            dash.setAlpha(i == 0 ? 255 : 130);
            dash.setStrokeWidth((i == 0 ? 3.5f : 2) * dp);
            dash.setPathEffect(i == 0 ? null : new DashPathEffect(new float[]{6 * dp, 6 * dp}, 0));
            c.drawLine(q.x, q.y, p.x, p.y, dash);
            if (i > 0) marker(c, s, p, 13 * dp);
        }
        beams(c, pj);
        dash.setStrokeWidth(2 * dp);
        if (selected != null) {
            pj.toPixels(new GeoPoint(selected.lat, selected.lon), p);
            marker(c, selected, p, 17 * dp);
        }
        if (pin != null) {
            pj.toPixels(pin, p);
            float h = 26 * dp, r = 11 * dp;
            android.graphics.Path drop = new android.graphics.Path();
            drop.moveTo(p.x, p.y);
            drop.lineTo(p.x - r * .86f, p.y - h + r * .5f);
            drop.lineTo(p.x + r * .86f, p.y - h + r * .5f);
            drop.close();
            fill.setColor(0xFFFFB300);
            c.drawPath(drop, fill);
            c.drawCircle(p.x, p.y - h, r, fill);
            fill.setColor(0xFF14262E);
            c.drawCircle(p.x, p.y - h, 4 * dp, fill);
        }
        if (me != null) {
            pj.toPixels(me, p);
            fill.setColor(0x401E88E5);
            c.drawCircle(p.x, p.y, 20 * dp, fill);
            fill.setColor(0xFF1E88E5);
            c.drawCircle(p.x, p.y, 7 * dp, fill);
            c.drawCircle(p.x, p.y, 7 * dp, ring);
        }
    }

    /** Linhas do pino às antenas e, junto de cada antena, a operadora e a distância. */
    private void beams(Canvas c, Projection pj) {
        if (pin == null || beams.isEmpty()) return;
        Point from = pj.toPixels(pin, null);
        for (int i = beams.size() - 1; i >= 0; i--) {
            Beam b = beams.get(i);
            Point q = pj.toPixels(new GeoPoint(b.site.lat, b.site.lon), null);
            dash.setPathEffect(b.reaches ? null : new DashPathEffect(new float[]{5 * dp, 6 * dp}, 0));
            if (b.reaches) {
                dash.setColor(night ? 0xB0000000 : 0xE0FFFFFF);
                dash.setStrokeWidth(6.5f * dp);
                c.drawLine(from.x, from.y, q.x, q.y, dash);
            }
            dash.setColor(stainColor(b.site.op));
            dash.setAlpha(b.reaches ? 255 : 170);
            dash.setStrokeWidth((b.reaches ? 3.5f : 2) * dp);
            c.drawLine(from.x, from.y, q.x, q.y, dash);
        }
        dash.setPathEffect(null);
        List<RectF> busy = new ArrayList<>();
        android.graphics.Rect screen = c.getClipBounds();
        busy.add(new RectF(from.x - 13 * dp, from.y - 40 * dp, from.x + 13 * dp, from.y));
        List<Point> at = spots(pj);
        float r = 14 * dp;
        for (int i = 0; i < beams.size(); i++) {
            Point q = at.get(i);
            marker(c, beams.get(i).site, q, r);
            busy.add(new RectF(q.x - r, q.y - r, q.x + r, q.y + r));
        }
        for (int i = 0; i < beams.size(); i++) {
            Beam b = beams.get(i);
            Point q = at.get(i);
            text.setTextSize(13 * dp);
            float w = text.measureText(b.text) / 2 + 8 * dp, h = 11 * dp, dy = r + h + 3 * dp, dx = r + w + 3 * dp;
            // Escolhe um lugar livre em volta da antena; se tudo estiver ocupado, desce.
            float[][] tries = {{0, dy}, {0, -dy}, {dx, 0}, {-dx, 0}, {dx, dy}, {-dx, dy}, {dx, -dy}, {-dx, -dy},
                {0, dy + 24 * dp}, {0, -dy - 24 * dp}, {0, dy + 48 * dp}, {0, dy + 72 * dp}};
            RectF box = null;
            for (float[] t : tries) {
                box = new RectF(q.x + t[0] - w, q.y + t[1] - h, q.x + t[0] + w, q.y + t[1] + h);
                // Antena à vista perto da borda: a etiqueta não pode sair da tela.
                if (screen.contains(q.x, q.y)) box.offset(Math.max(0, screen.left + 4 * dp - box.left)
                    - Math.max(0, box.right - screen.right + 4 * dp), 0);
                boolean free = true;
                for (RectF o : busy) if (RectF.intersects(o, box)) { free = false; break; }
                if (free) break;
            }
            busy.add(box);
            fill.setColor(Color.WHITE);
            c.drawRoundRect(box, h, h, fill);
            dash.setColor(Ops.COLORS[b.site.op]);
            dash.setStrokeWidth(1.5f * dp);
            c.drawRoundRect(box, h, h, dash);
            text.setColor(0xFF14262E);
            c.drawText(b.text, box.centerX(), box.centerY() + 4.6f * dp, text);
        }
    }

    /** Onde desenhar cada antena: as que dividem a mesma torre ficam lado a lado. */
    private List<Point> spots(Projection pj) {
        List<Point> at = new ArrayList<>();
        for (Beam b : beams) {
            Point q = pj.toPixels(new GeoPoint(b.site.lat, b.site.lon), null);
            for (int i = 0; i < at.size(); i++)
                if (Math.hypot(at.get(i).x - q.x, at.get(i).y - q.y) < 27 * dp) {
                    q.x = at.get(i).x + Math.round(29 * dp);
                    i = -1;
                }
            at.add(q);
        }
        return at;
    }

    private void marker(Canvas c, Site s, Point p, float r) {
        fill.setColor(Ops.COLORS[s.op]);
        c.drawCircle(p.x, p.y, r, fill);
        c.drawCircle(p.x, p.y, r, ring);
        text.setColor(Color.WHITE);
        text.setTextSize(r * 1.08f);
        c.drawText(Ops.SHORT[s.op], p.x, p.y + r * .38f, text);
    }

    /** Grupo: o anel mostra a proporção de cada operadora. */
    private void donut(Canvas c, Site s, Point p) {
        float r = radius(s), start = -90;
        fill.setColor(surface);
        c.drawCircle(p.x, p.y, r + 2.5f * dp, fill);
        RectF box = new RectF(p.x - r, p.y - r, p.x + r, p.y + r);
        for (int i = 0; i < s.mix.length; i++) {
            if (s.mix[i] == 0) continue;
            float sweep = 360f * s.mix[i] / s.count;
            arc.setColor(Ops.COLORS[i]);
            c.drawArc(box, start, sweep, false, arc);
            start += sweep;
        }
        String t = label(s.count);
        text.setColor(ink);
        text.setTextSize(11 * dp);
        float room = 2 * (r - 4 * dp), width = text.measureText(t);
        if (width > room) text.setTextSize(11 * dp * room / width);
        c.drawText(t, p.x, p.y + 4 * dp, text);
    }

    @Override public boolean onLongPress(MotionEvent e, MapView map) {
        if (hold == null) return false;
        org.osmdroid.api.IGeoPoint g = map.getProjection().fromPixels((int) e.getX(), (int) e.getY());
        hold.onHold(g.getLatitude(), g.getLongitude());
        return true;
    }

    @Override public boolean onSingleTapConfirmed(MotionEvent e, MapView map) {
        Projection pj = map.getProjection();
        // O mapa pode estar girado; compara no mesmo espaço em que os pontos são desenhados.
        Point t = pj.unrotateAndScalePoint((int) e.getX(), (int) e.getY(), null), p = new Point();
        List<Site> hit = new ArrayList<>();
        List<Point> at = spots(pj);
        for (int i = 0; i < at.size(); i++) if (Math.hypot(at.get(i).x - t.x, at.get(i).y - t.y) <= 18 * dp) {
            tap.onTap(Collections.singletonList(beams.get(i).site));
            return true;
        }
        if (pin != null && pinTap != null && !beams.isEmpty()) {
            pj.toPixels(pin, p);
            if (Math.hypot(p.x - t.x, p.y - 22 * dp - t.y) <= 22 * dp) { pinTap.run(); return true; }
        }
        for (Site s : items) {
            pj.toPixels(new GeoPoint(s.lat, s.lon), p);
            if (Math.hypot(p.x - t.x, p.y - t.y) <= Math.max(radius(s), 20 * dp)) hit.add(s);
        }
        tap.onTap(hit);
        return !hit.isEmpty();
    }
}
