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
    static int restorePercent=-1;
    static File completed;
    interface Listener {
        void changed();
        void progress();
    }
    static Listener listener;
    // Independent of the Activity. Lock-screen playback must also see cancellation and publication.
    interface Monitor {
        void changed();
        boolean published(Pending job,File audio);
    }
    static Monitor listening;
    private Future<?> task;
    private PowerManager.WakeLock wake;
    private volatile boolean destroyed;

    static List<Pending> queue() { return Collections.unmodifiableList(jobs); }
    static boolean queued(File entry) {
        for(Pending job:jobs) if(job.target.equals(entry)) return true;
        return false;
    }

    private static void update() {
        if(listening!=null) listening.changed();
        if(listener!=null) listener.changed();
    }

    private static void restore(Context context) throws IOException {
        if(loaded) return;
        List<Pending> restored=Pending.load(context.getFilesDir());
        current=null;
        jobs.clear();
        jobs.addAll(restored);
        loaded=true;
        for(Pending job:restored) if(job.savedPhrases>0) worker.execute(()->{
            job.live.restore(job.savedPhrases);
            main.post(()->{ if(jobs.contains(job)) update(); });
        });
    }

    private static boolean selectNext() {
        if(current!=null) return true;
        for(Pending job:jobs) {
            if(job.failed() || job.paused) continue;
            current=job;
            percent=job.progress;
            restorePercent=job.savedPhrases>0 ? 0 : -1;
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
            current.fail(Failure.describe(Failure.Stage.START,e,current.dir.getUsableSpace()));
            current=null;
        }
    }

    static void enqueue(Context context,Pending job) {
        jobs.add(job);
        start(context);
        update();
    }

    private static Set<Pending> pausedJobs() {
        Set<Pending> paused=new HashSet<>();
        for(Pending job:jobs) if(job.paused) paused.add(job);
        return paused;
    }

    // A null selection applies to all runnable entries. Keep failures on explicit Retry.
    static void setPaused(Context context,Pending selection,boolean pause) throws IOException {
        Set<Pending> paused=pausedJobs();
        for(Pending job:jobs) {
            if(selection!=null && job!=selection) continue;
            // The worker must observe a pause before it can be resumed.
            if(job.cancelled || job.failed() || (job==current && job.paused)) continue;
            if(pause) paused.add(job);
            else paused.remove(job);
        }
        Pending.saveQueue(jobs,paused);
        start(context);
        update();
    }

    static void move(Pending job,int destination) throws IOException {
        int from=jobs.indexOf(job);
        if(from<0 || destination<0 || destination>=jobs.size() || from==destination) return;
        List<Pending> order=new ArrayList<>(jobs);
        order.remove(from);
        order.add(destination,job);
        Pending.saveQueue(order,pausedJobs());
        jobs.clear();
        jobs.addAll(order);
        update();
    }

    static void retry(Context context,Pending job) throws IOException {
        if(!job.failed() || !jobs.contains(job)) return;
        job.clearFailure();
        job.cancelled=false;
        start(context);
        update();
    }

    static void cancel(Pending job) throws IOException {
        if(!jobs.contains(job)) return;
        if(job==current && job.paused) return;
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
        int value=restorePercent>=0 ? restorePercent : percent;
        return new Notification.Builder(this,CHANNEL)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Tiny Reader · Creating audio")
                .setContentText(restorePercent>=0 ? "Rebuilding saved audio · "+value+"%" :
                        percent==0?"Preparing recording…":percent+"% complete")
                .setProgress(100,value,value==0)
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
            if(current!=null) current.fail(Failure.describe(Failure.Stage.START,e,current.dir.getUsableSpace()));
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
        int rebuilding=job.stage==Failure.Stage.RESTORE && job.savedPhrases>0 ?
                (int)(100L*job.replayed/job.savedPhrases) : -1;
        boolean first=job.savedPhrases==1 && rebuilding<0;
        main.post(()->{
            if(destroyed || job.cancelled || job.paused || current!=job) return;
            // For a long book the first listenable phrase can arrive well before 1%.
            if(first) update();
            int progress=Math.min(99,value);
            if(rebuilding==restorePercent && progress<=percent) {
                if(rebuilding<0 && listener!=null) listener.progress();
                return;
            }
            restorePercent=rebuilding;
            percent=Math.max(percent,progress);
            getSystemService(NotificationManager.class).notify(ID,notification());
            if(wake!=null && !wake.isHeld()) wake.acquire(TimeUnit.HOURS.toMillis(6));
            if(listener!=null) listener.progress();
        });
    }

    long synthesize(Pending job,String text) throws Exception {
        try(Speech engine=new Kitten(getAssets()::open,job.model,mapWeights(job.model),job.mode,job.smart)) {
            return Aac.generate(engine,job,text,()->job.cancelled || job.paused || destroyed,p->progress(job,p));
        }
    }

    private void run(Pending job) {
        try {
            if(job.cancelled || job.paused || destroyed) throw new CancellationException();
            job.stage=Failure.Stage.READ;
            String text=job.text();
            job.stage=Failure.Stage.MODEL;
            long seconds=synthesize(job,text);
            if(job.cancelled || job.paused || destroyed || Thread.currentThread().isInterrupted()) throw new CancellationException();
            job.stage=Failure.Stage.PUBLISH;
            File audio=Library.publishTo(job.target,job.regenerate,job.output,seconds,
                    new Wav.Details(job.model.description(),"Otis",job.source,text,job.mode));
            main.post(()->{
                // Switch an active listener to the finished file before deleting its PCM.
                PlaybackService.transferBookmark(this,job,audio);
                boolean inPlayer=listening!=null && listening.published(job,audio);
                worker.execute(()->{
                    try { job.discard(); } catch(IOException ignored) { }
                });
                if(!destroyed && current==job && !inPlayer) {
                    completed=audio;
                    notifyReady(audio);
                }
                finish(job,audio,null);
            });
        } catch(Exception | OutOfMemoryError e) {
            long free=job.dir.getUsableSpace();
            job.output.delete();
            new File(job.dir,"phrase.tmp").delete();
            if(destroyed) return;
            Throwable cause=e;
            if(job.cancelled) {
                try {
                    job.discard();
                    main.post(()->finish(job,null,null));
                    return;
                } catch(IOException ex) {
                    job.stage=Failure.Stage.CANCEL;
                    cause=ex;
                }
            }
            String failure=job.paused ? null : Failure.describe(job.stage,cause,free);
            main.post(()->finish(job,null,failure));
        }
    }

    private void finish(Pending job,File audio,String failure) {
        if(destroyed || job!=current) return;
        if(audio!=null || (job.cancelled && failure==null)) jobs.remove(job);
        else if(!job.paused && failure!=null) job.fail(failure);
        current=null;
        task=null;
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
            // The OS can recreate this service without killing the process.
            // Reload the same disk checkpoints as a cold start, without failing the job.
            current=null;
            loaded=false;
            update();
        }
        releaseWake();
        super.onDestroy();
    }

    @Override public void onTimeout(int startId,int type) {
        if(current!=null && !current.paused && !current.cancelled)
            current.fail(Failure.describe(Failure.Stage.TIMEOUT,null,current.dir.getUsableSpace()));
        stopSelf();
    }
    @Override public IBinder onBind(Intent intent) { return null; }
}
