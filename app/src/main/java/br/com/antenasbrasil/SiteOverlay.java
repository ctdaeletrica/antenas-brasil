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
    void setPin(GeoPoint p) { pin = p; }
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
        int dim = selected == null ? -1 : c.saveLayerAlpha(null, 0x70);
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
        for (Site s : items) {
            pj.toPixels(new GeoPoint(s.lat, s.lon), p);
            if (Math.hypot(p.x - t.x, p.y - t.y) <= Math.max(radius(s), 20 * dp)) hit.add(s);
        }
        tap.onTap(hit);
        return !hit.isEmpty();
    }
}
