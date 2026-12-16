package app.tinyreader;

import android.app.job.*;
import android.content.*;
import java.util.concurrent.TimeUnit;

public class Expiry extends JobService {

    static void schedule(Context c) {
        JobScheduler jobs=c.getSystemService(JobScheduler.class);
        if(jobs.getPendingJob(1)==null)
            jobs.schedule(new JobInfo.Builder(1,new ComponentName(c,Expiry.class))
                    .setPersisted(true).setPeriodic(TimeUnit.HOURS.toMillis(6)).build());
    }

    public boolean onStartJob(JobParameters job) {
        new Thread(()->{
            Library.scan(getFilesDir());
            jobFinished(job,false);
        }).start();
        return true;
    }
    public boolean onStopJob(JobParameters job) { return true; }
}
