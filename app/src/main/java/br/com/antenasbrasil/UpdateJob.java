package br.com.antenasbrasil;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** Verificação semanal em segundo plano, mesmo com o app fechado. */
public class UpdateJob extends JobService {
    @Override public boolean onStartJob(JobParameters p) {
        new Thread(() -> {
            boolean retry = false;
            try { Updater.update(getApplicationContext(), BuildConfig.DATA_URL); }
            catch (Exception e) { retry = true; }
            jobFinished(p, retry);
        }).start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters p) { return true; }
}
