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
    private static final int JOB = 1, MAX_BYTES = 60 << 20;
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
        boolean newer = m.getInt("schema") == 1 && m.getString("iso").compareTo(prefs(c).getString("iso", "")) > 0;
        if (newer) {
            byte[] packed = get(m.getString("url"));
            StringBuilder hex = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(packed)) hex.append(String.format("%02x", b));
            if (!hex.toString().equals(m.getString("sha256"))) throw new IOException("Arquivo incompleto");
            install(c, packed, m.getString("iso"));
        }
        prefs(c).edit().putLong("check", System.currentTimeMillis()).apply();
        return newer;
    }

    private static void install(Context c, byte[] packed, String iso) throws IOException {
        File f = file(c), tmp = new File(f.getPath() + ".tmp");
        try (InputStream in = new GZIPInputStream(new java.io.ByteArrayInputStream(packed));
             FileOutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.getFD().sync();
        }
        // Só troca a base boa depois de conferir a nova.
        try (SQLiteDatabase d = SQLiteDatabase.openDatabase(tmp.getPath(), null, SQLiteDatabase.OPEN_READONLY);
             Cursor q = d.rawQuery("SELECT COUNT(*) FROM site JOIN city ON city.id=site.city_id", null)) {
            q.moveToFirst();
            if (q.getInt(0) < 100000) throw new IOException("Base incompleta");
        }
        if (!tmp.renameTo(f)) throw new IOException("Falha ao gravar a base");
        prefs(c).edit().putString("iso", iso).commit();
    }

    static byte[] get(String url) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(20000);
        h.setReadTimeout(30000);
        h.setRequestProperty("User-Agent", "AntenasBrasil/" + BuildConfig.VERSION_NAME);
        try {
            if (h.getResponseCode() == 404) throw new java.io.FileNotFoundException(url);
            if (h.getResponseCode() != 200) throw new IOException("Servidor respondeu " + h.getResponseCode());
            return read(h.getInputStream());
        } finally { h.disconnect(); }
    }

    private static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] buf = new byte[1 << 16];
        int n;
        while ((n = in.read(buf)) > 0) {
            o.write(buf, 0, n);
            if (o.size() > MAX_BYTES) throw new IOException("Arquivo grande demais");
        }
        return o.toByteArray();
    }
}
