package br.com.antenasbrasil;

import android.content.Context;
import android.location.Address;
import android.location.Geocoder;
import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/** Endereço ou CEP para coordenada: serviço do próprio Android e, se faltar, o OpenStreetMap. */
final class Places {
    static final String OSM = "https://nominatim.openstreetmap.org";

    final String name;
    final double lat, lon;
    /** O serviço só achou o bairro ou a cidade, não a rua. */
    final boolean rough;

    Places(String name, double lat, double lon, boolean rough) {
        this.name = name;
        this.lat = lat;
        this.lon = lon;
        this.rough = rough;
    }

    static List<Places> find(Context c, String text, String osm) throws Exception {
        String q = text.trim();
        if (q.matches("\\d{8}")) q = q.substring(0, 5) + "-" + q.substring(5);
        List<Places> out = new ArrayList<>();
        if (Geocoder.isPresent()) {
            try {
                List<Address> r = new Geocoder(c, new Locale("pt", "BR"))
                    .getFromLocationName(q + ", Brasil", 5, -34, -74.1, 5.5, -28.5);
                if (r != null) for (Address a : r)
                    add(out, a.getAddressLine(0), a.getLatitude(), a.getLongitude(),
                        a.getThoroughfare() == null && a.getPostalCode() == null);
            } catch (IOException e) { out.clear(); }
        }
        if (!out.isEmpty()) return out;
        JSONArray r = new JSONArray(new String(Updater.get(osm + "/search?format=jsonv2&limit=5&countrycodes=br"
            + "&accept-language=pt-BR&q=" + URLEncoder.encode(q, "UTF-8")), "UTF-8"));
        for (int i = 0; i < r.length(); i++) {
            JSONObject o = r.getJSONObject(i);
            String type = o.optString("addresstype");
            add(out, o.getString("display_name"), o.getDouble("lat"), o.getDouble("lon"),
                type.matches("city|town|village|municipality|state|region|country|suburb|city_district"));
        }
        return out;
    }

    private static void add(List<Places> out, String name, double lat, double lon, boolean rough) {
        // Escrito assim para recusar também NaN.
        if (name == null || !(lat >= -34 && lat <= 5.5 && lon >= -74.1 && lon <= -28.5)) return;
        for (Places p : out) if (p.name.equals(name)) return;
        out.add(new Places(name, lat, lon, rough));
    }
}
