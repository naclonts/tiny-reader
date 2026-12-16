package app.tinyreader;

import android.app.*;
import android.content.*;
import android.content.res.AssetFileDescriptor;
import android.content.pm.ServiceInfo;
import android.os.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.concurrent.*;

/** Owns speech generation independently of the editor, including across screen locks. */
public final class GenerationService extends Service {
    private static final String CHANNEL="generation";
    private static final int ID=19;
    private static final ExecutorService worker=Executors.newSingleThreadExecutor();
    private static final Handler main=new Handler(Looper.getMainLooper());

    // Main-thread state. Detach the activity while it is paused.
    static Pending current;
    static int percent;
    static boolean paused;
    static Runnable listener;
    static String message;
    static File completed;
    private static volatile boolean cancel;
    private Future<?> task;
    private PowerManager.WakeLock wake;
    private volatile boolean destroyed;

    private static void update() { if(listener!=null) listener.run(); }

    static void launch(Context context,Pending job) {
        if(current!=null && !paused) return;
        current=job;
        paused=false;
        cancel=false;
        percent=job.savedPercent();
        completed=null;
        message=percent>0 ? "Resuming recording · "+percent+"%" : "Loading Kitten "+job.model.label+"…";
        try {
            context.startForegroundService(new Intent(context,GenerationService.class));
        } catch(RuntimeException e) {
            paused=true;
            message="Couldn’t start background recording. Tap Resume to retry.";
        }
        update();
    }

    static void cancel() {
        if(current==null) return;
        if(paused) {
            try {
                current.discard();
                current=null;
                paused=false;
                message="Recording cancelled.";
            } catch(IOException e) { message="Couldn’t remove saved progress."; }
        } else {
            cancel=true;
            message="Stopping after this phrase…";
        }
        update();
    }

    private Notification notification() {
        PendingIntent open=PendingIntent.getActivity(this,0,
                new Intent(this,Reader.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this,CHANNEL)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Tiny Reader · Creating audio")
                .setContentText(percent==0?"Preparing recording…":percent+"% complete")
                .setProgress(100,percent,percent==0)
                .setContentIntent(open).setOnlyAlertOnce(true).setOngoing(true).build();
    }

    @Override public void onCreate() {
        super.onCreate();
        NotificationChannel channel=new NotificationChannel(CHANNEL,"Recording progress",NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }

    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        if(task!=null) return START_STICKY;
        try {
            if(Build.VERSION.SDK_INT>=29) {
                int type=Build.VERSION.SDK_INT>=35 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
                        : ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC;
                startForeground(ID,notification(),type);
            } else startForeground(ID,notification());
            if(current==null) {
                current=Pending.load(getFilesDir());
                if(current==null) { stopSelf(); return START_NOT_STICKY; }
                cancel=false;
                percent=current.savedPercent();
                message="Resuming recording · "+percent+"%";
            }
            paused=false;
            Pending job=current;
            wake=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                    "TinyReader:Generation");
            wake.acquire(TimeUnit.HOURS.toMillis(6));
            task=worker.submit(()->run(job));
            update();
            return START_STICKY;
        } catch(IOException | RuntimeException e) {
            finish(null,"Couldn’t resume recording. Check storage and retry.",current!=null);
            return START_NOT_STICKY;
        }
    }

    private ByteBuffer mapWeights(Kitten.Model model) throws IOException {
        try(AssetFileDescriptor fd=getAssets().openFd(model.weights);
            FileInputStream stream=new FileInputStream(fd.getFileDescriptor())) {
            return stream.getChannel().map(FileChannel.MapMode.READ_ONLY,fd.getStartOffset(),fd.getLength());
        }
    }

    private void progress(Pending job,int value) {
        main.post(()->{
            int progress=Math.min(99,value);
            if(destroyed || cancel || current!=job || progress<=percent) return;
            percent=progress;
            message="Otis · "+job.model.label+" · "+progress+"%";
            getSystemService(NotificationManager.class).notify(ID,notification());
            if(wake!=null && !wake.isHeld()) wake.acquire(TimeUnit.HOURS.toMillis(6));
            update();
        });
    }

    private void run(Pending job) {
        try {
            if(cancel || destroyed) throw new CancellationException();
            long seconds;
            Wav.Details details;
            try(Speech engine=new Kitten(getAssets()::open,job.model,mapWeights(job.model))) {
                details=new Wav.Details(engine.model(),engine.voice(),job.source,job.text);
                seconds=Aac.generate(engine,job,()->cancel || destroyed,p->progress(job,p));
            }
            if(cancel || destroyed || Thread.currentThread().isInterrupted()) throw new CancellationException();
            File audio=Library.publishTo(job.target,job.previous!=null,job.output,seconds,details);
            // The recording is committed even if cleanup has to be retried on next launch.
            try { job.discard(); } catch(IOException ignored) { }
            main.post(()->finish(audio,"Saved to Recordings.",false));
        } catch(Exception e) {
            job.output.delete();
            if(destroyed) return; // Unplanned shutdown: preserve every completed phrase.
            if(cancel) {
                try {
                    job.discard();
                    main.post(()->finish(null,"Recording cancelled.",false));
                    return;
                } catch(IOException ignored) { }
            }
            main.post(()->finish(null,"Recording paused. Check storage, then resume.",true));
        }
    }

    private void finish(File audio,String result,boolean retry) {
        if(destroyed) return;
        if(!retry) current=null;
        paused=retry;
        message=result;
        completed=audio;
        task=null;
        cancel=false;
        releaseWake();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        update();
    }

    private void releaseWake() {
        if(wake!=null && wake.isHeld()) wake.release();
        wake=null;
    }

    @Override public void onDestroy() {
        destroyed=true;
        if(task!=null) {
            task.cancel(true);
            paused=current!=null;
            message="Recording interrupted. Progress saved.";
            update();
        }
        releaseWake();
        super.onDestroy();
    }

    @Override public void onTimeout(int startId,int type) { stopSelf(); }
    @Override public IBinder onBind(Intent intent) { return null; }
}
