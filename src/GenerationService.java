package app.tinyreader;

import android.app.*;
import android.content.*;
import android.content.res.AssetFileDescriptor;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.*;
import java.util.concurrent.*;

/** One foreground service drains the durable queue, including across screen locks. */
public class GenerationService extends Service {
    private static final String CHANNEL="generation", READY="ready";
    private static final int ID=19, READY_ID=21;
    private static final ExecutorService worker=Executors.newSingleThreadExecutor();
    private static final Handler main=new Handler(Looper.getMainLooper());

    // Queue changes happen on the main thread. Only the selected job goes to the worker.
    private static final List<Pending> jobs=new ArrayList<>();
    private static boolean loaded;
    static Pending current;
    static int percent;
    static File completed;
    interface Listener {
        void changed();
        void progress();
    }
    static Listener listener;
    private Future<?> task;
    private PowerManager.WakeLock wake;
    private volatile boolean destroyed;

    static List<Pending> queue() { return Collections.unmodifiableList(jobs); }
    static boolean queued(File entry) {
        for(Pending job:jobs) if(job.target.equals(entry)) return true;
        return false;
    }

    private static void update() { if(listener!=null) listener.changed(); }

    private static void restore(Context context) throws IOException {
        if(loaded) return;
        jobs.addAll(Pending.load(context.getFilesDir()));
        loaded=true;
    }

    private static boolean selectNext() {
        if(current!=null) return true;
        for(Pending job:jobs) {
            if(job.failed) continue;
            current=job;
            percent=job.savedPercent();
            return true;
        }
        return false;
    }

    static void resume(Context context) throws IOException {
        restore(context);
        start(context);
    }

    private static void start(Context context) {
        if(current!=null || !selectNext()) return;
        try {
            context.startForegroundService(new Intent(context,GenerationService.class));
        } catch(RuntimeException e) {
            current.failed=true;
            current=null;
        }
    }

    static void enqueue(Context context,Pending job) {
        jobs.add(job);
        start(context);
        update();
    }

    static void retry(Context context,Pending job) throws IOException {
        if(!job.failed || !jobs.contains(job)) return;
        job.setFailed(false);
        job.cancelled=false;
        start(context);
        update();
    }

    static void cancel(Pending job) throws IOException {
        if(!jobs.contains(job)) return;
        if(job==current) job.cancelled=true;
        else {
            job.discard();
            jobs.remove(job);
        }
        update();
    }

    private PendingIntent openReader(File audio) {
        Intent open=new Intent(this,Reader.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if(audio!=null) open.setData(Uri.fromParts(READY,audio.getName(),null));
        return PendingIntent.getActivity(this,ID,open,PendingIntent.FLAG_IMMUTABLE);
    }

    static File readyAudio(Context context,Intent intent) {
        Uri data=intent.getData();
        if(data==null || !READY.equals(data.getScheme())) return null;
        String name=data.getSchemeSpecificPart();
        if(name==null || name.contains("/") || !name.endsWith(".m4a")) return null;
        File file=new File(context.getFilesDir(),name);
        return file.isFile() && !Library.expired(file) ? file : null;
    }

    private Notification notification() {
        return new Notification.Builder(this,CHANNEL)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Tiny Reader · Creating audio")
                .setContentText(percent==0?"Preparing recording…":percent+"% complete")
                .setProgress(100,percent,percent==0)
                .setContentIntent(openReader(null)).setOnlyAlertOnce(true).setOngoing(true).build();
    }

    private void notifyReady(File audio) {
        NotificationManager manager=getSystemService(NotificationManager.class);
        if(!manager.areNotificationsEnabled()) return;
        Notification notification=new Notification.Builder(this,READY)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("Recording ready")
                .setContentText(Library.title(audio))
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setContentIntent(openReader(audio)).setAutoCancel(true).build();
        manager.notify(audio.getName(),READY_ID,notification);
    }

    static void dismiss(Context context,File audio) {
        if(audio.equals(completed)) completed=null;
        context.getSystemService(NotificationManager.class).cancel(audio.getName(),READY_ID);
    }

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager manager=getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,"Recording progress",NotificationManager.IMPORTANCE_LOW));
        manager.createNotificationChannel(new NotificationChannel(READY,"Recordings ready",NotificationManager.IMPORTANCE_DEFAULT));
    }

    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        if(task!=null) return START_STICKY;
        try {
            if(Build.VERSION.SDK_INT>=29) {
                int type=Build.VERSION.SDK_INT>=35 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
                        : ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC;
                startForeground(ID,notification(),type);
            } else startForeground(ID,notification());
            restore(this);
            next();
            return task==null ? START_NOT_STICKY : START_STICKY;
        } catch(IOException | RuntimeException e) {
            if(current!=null) current.failed=true;
            current=null;
            stop();
            update();
            return START_NOT_STICKY;
        }
    }

    private void next() {
        if(selectNext()) {
            if(wake==null) wake=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                    "TinyReader:Generation");
            if(!wake.isHeld()) wake.acquire(TimeUnit.HOURS.toMillis(6));
            getSystemService(NotificationManager.class).notify(ID,notification());
            Pending job=current;
            task=worker.submit(()->run(job));
        } else stop();
        update();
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
            if(destroyed || job.cancelled || current!=job || progress<=percent) return;
            percent=progress;
            getSystemService(NotificationManager.class).notify(ID,notification());
            if(wake!=null && !wake.isHeld()) wake.acquire(TimeUnit.HOURS.toMillis(6));
            if(listener!=null) listener.progress();
        });
    }

    long synthesize(Pending job,String text) throws Exception {
        try(Speech engine=new Kitten(getAssets()::open,job.model,mapWeights(job.model))) {
            return Aac.generate(engine,job,text,()->job.cancelled || destroyed,p->progress(job,p));
        }
    }

    private void run(Pending job) {
        try {
            if(job.cancelled || destroyed) throw new CancellationException();
            String text=job.text();
            long seconds=synthesize(job,text);
            if(job.cancelled || destroyed || Thread.currentThread().isInterrupted()) throw new CancellationException();
            File audio=Library.publishTo(job.target,job.regenerate,job.output,seconds,
                    new Wav.Details(job.model.description(),"Otis",job.source,text));
            try { job.discard(); } catch(IOException ignored) { }
            main.post(()->finish(job,audio,false));
        } catch(Exception e) {
            job.output.delete();
            if(destroyed) return;
            if(job.cancelled) {
                try {
                    job.discard();
                    main.post(()->finish(job,null,false));
                    return;
                } catch(IOException ignored) { }
            }
            main.post(()->finish(job,null,true));
        }
    }

    private void finish(Pending job,File audio,boolean retry) {
        if(destroyed || job!=current) return;
        if(retry) {
            try { job.setFailed(true); }
            catch(IOException e) { job.failed=true; }
        } else jobs.remove(job);
        current=null;
        task=null;
        if(audio!=null) {
            completed=audio;
            notifyReady(audio);
        }
        next();
    }

    private void stop() {
        releaseWake();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void releaseWake() {
        if(wake!=null && wake.isHeld()) wake.release();
        wake=null;
    }

    @Override public void onDestroy() {
        destroyed=true;
        if(task!=null) {
            task.cancel(true);
            if(current!=null) current.failed=true;
            current=null;
            update();
        }
        releaseWake();
        super.onDestroy();
    }

    @Override public void onTimeout(int startId,int type) { stopSelf(); }
    @Override public IBinder onBind(Intent intent) { return null; }
}
