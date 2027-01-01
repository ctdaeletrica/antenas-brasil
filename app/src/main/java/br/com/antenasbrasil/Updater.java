package br.com.antenasbrasil;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.zip.GZIPInputStream;
import org.json.JSONObject;

/** Mantém a base local: instala a que vem no APK e troca pela publicada todo mês no GitHub. */
final class Updater {
    static final long WEEK = 7L * 24 * 3600 * 1000;
    private static final int JOB = 1, MAX_BYTES = 60 << 20, MAX_DB = 200 << 20;
    private Updater() {}

    static File file(Context c) { return new File(c.getNoBackupFilesDir(), "antenas.db"); }
    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("base", 0); }

    static void schedule(Context c) {
        JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js.getPendingJob(JOB) != null) return;
        js.schedule(new JobInfo.Builder(JOB, new ComponentName(c, UpdateJob.class)).setPeriodic(WEEK)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build());
    }

    static boolean due(Context c) {
        return Math.abs(System.currentTimeMillis() - prefs(c).getLong("check", 0)) > WEEK;
    }

    /** Instala a base do APK se não houver outra, ou se a do APK for mais nova. */
    static synchronized File ensure(Context c) throws Exception {
        String bundled;
        try (InputStream in = c.getAssets().open("dados.json")) {
            bundled = new JSONObject(new String(read(in), "UTF-8")).getString("iso");
        }
        File f = file(c);
        if (!f.exists() || prefs(c).getString("iso", "").compareTo(bundled) < 0) {
            byte[] packed;
            try (InputStream in = c.getAssets().open("antenas.bin")) { packed = read(in); }
            install(c, packed, bundled);
        }
        return f;
    }

    /** Verdadeiro se instalou uma base mais nova. */
    static synchronized boolean update(Context c, String manifestUrl) throws Exception {
        JSONObject m = new JSONObject(new String(get(manifestUrl), "UTF-8"));
        String iso = m.getString("iso");
        boolean newer = m.getInt("schema") == 1 && plausible(iso) && iso.compareTo(prefs(c).getString("iso", "")) > 0;
        if (newer) {
            byte[] packed = get(m.getString("url"));
            StringBuilder hex = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(packed)) hex.append(String.format("%02x", b));
            if (!hex.toString().equals(m.getString("sha256"))) throw new IOException("Arquivo incompleto");
            install(c, packed, iso);
        }
        prefs(c).edit().putLong("check", System.currentTimeMillis()).apply();
        return newer;
    }

    /** Data no formato certo e não futura: uma data adiantada faria o app recusar todas as bases seguintes. */
    static boolean plausible(String iso) {
        String limit = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .format(new java.util.Date(System.currentTimeMillis() + 2L * 24 * 3600 * 1000));
        return iso.matches("\\d{4}-\\d{2}-\\d{2}") && iso.compareTo(limit) <= 0;
    }

    private static void install(Context c, byte[] packed, String iso) throws IOException {
        File f = file(c), tmp = new File(f.getPath() + ".tmp");
        try { unpack(packed, tmp, MAX_DB); check(tmp); }
        catch (IOException | RuntimeException e) { tmp.delete(); throw e; }
        if (!tmp.renameTo(f)) throw new IOException("Falha ao gravar a base");
        prefs(c).edit().putString("iso", iso).commit();
    }

    static void unpack(byte[] packed, File tmp, long max) throws IOException {
        try (InputStream in = new GZIPInputStream(new java.io.ByteArrayInputStream(packed));
             FileOutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[1 << 16];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) {
                if ((total += n) > max) throw new IOException("Base grande demais");
                out.write(buf, 0, n);
            }
            out.getFD().sync();
        }
    }

    /** Só troca a base boa depois de conferir a nova. */
    private static void check(File tmp) throws IOException {
        try (SQLiteDatabase d = SQLiteDatabase.openDatabase(tmp.getPath(), null, SQLiteDatabase.OPEN_READONLY);
             Cursor q = d.rawQuery("SELECT COUNT(*),SUM(typeof(s.op)='integer' AND s.op BETWEEN 0 AND 5 "
                 + "AND typeof(s.lat)='real' AND typeof(s.lon)='real' AND s.tech IS NOT NULL AND s.bands IS NOT NULL "
                 + "AND s.address IS NOT NULL AND s.station IS NOT NULL AND o.name IS NOT NULL AND c.name IS NOT NULL AND c.uf IS NOT NULL) "
                 + "FROM site s JOIN city c ON c.id=s.city_id JOIN operator o ON o.id=s.operator_id", null)) {
            q.moveToFirst();
            if (q.getInt(0) < 100000 || q.getInt(0) != q.getInt(1)) throw new IOException("Base incompleta");
        }
    }

    static byte[] get(String url) throws IOException { return get(url, MAX_BYTES); }

    static byte[] get(String url, int max) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(20000);
        h.setReadTimeout(30000);
        h.setRequestProperty("User-Agent", "AntenasBrasil/" + BuildConfig.VERSION_NAME);
        try {
            if (h.getResponseCode() == 404) throw new java.io.FileNotFoundException(url);
            if (h.getResponseCode() != 200) throw new IOException("Servidor respondeu " + h.getResponseCode());
            return read(h.getInputStream(), max);
        } finally { h.disconnect(); }
    }

    private static byte[] read(InputStream in) throws IOException { return read(in, MAX_BYTES); }

    static byte[] read(InputStream in, int max) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] buf = new byte[1 << 16];
        int n;
        while ((n = in.read(buf)) > 0) {
            o.write(buf, 0, n);
            if (o.size() > max) throw new IOException("Arquivo grande demais");
        }
        return o.toByteArray();
    }
}
