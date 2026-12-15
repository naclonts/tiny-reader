package app.tinyreader;

import android.app.job.*;
import android.content.*;
import java.io.File;
import java.util.concurrent.TimeUnit;

public class Expiry extends JobService {
    static final long LIMIT=TimeUnit.DAYS.toMillis(30);

    static void schedule(Context c) {
        JobScheduler jobs=c.getSystemService(JobScheduler.class);
        if(jobs.getPendingJob(1)==null)
            jobs.schedule(new JobInfo.Builder(1,new ComponentName(c,Expiry.class))
                    .setPersisted(true).setPeriodic(TimeUnit.HOURS.toMillis(6)).build());
    }

    static File[] recordings(Context c) {
        File[] files=c.getFilesDir().listFiles((dir,name)->name.endsWith(".wav"));
        return files==null ? new File[0] : files;
    }

    static boolean expired(File f) {
        return System.currentTimeMillis()-f.lastModified()>=LIMIT;
    }

    public boolean onStartJob(JobParameters job) {
        new Thread(()->{
            for(File f:recordings(this)) if(expired(f)) f.delete();
            jobFinished(job,false);
        }).start();
        return true;
    }
    public boolean onStopJob(JobParameters job) { return true; }
}
