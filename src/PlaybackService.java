package app.tinyreader;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.media.*;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.*;
import android.view.KeyEvent;
import java.io.*;

/** Started for playback, bound only while the library is visible. All calls run on the main thread. */
public class PlaybackService extends Service implements GenerationService.Monitor {
    static final String BOOKMARKS="playback";
    private static final String CHANNEL="listening";
    private static final int ID=20;
    private static final String OPEN="open", PLAY="play", PAUSE="pause", STOP="stop",
            BACK="rewind", AHEAD="forward";
    private final Handler timer=new Handler(Looper.getMainLooper());
    private final AudioAttributes speechAudio=new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
    private final BroadcastReceiver disconnected=new BroadcastReceiver() {
        public void onReceive(Context context,Intent intent) {
            if(AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) setPlaying(false);
        }
    };
    private Focus focus;
    private boolean resumeOnGain;
    private MediaSession session;
    private MediaPlayer player;
    private Pending liveJob;
    private LiveTransport live;
    private boolean listening,waiting;
    private PowerManager.WakeLock liveWake;
    private File playing;
    private Playback playback;
    private SharedPreferences bookmarks;
    private final Runnable pausedTimeout=()->{
        savePosition();
        HeadsetReceiver.remember(this,playing);
        finish(null);
    };

    interface Listener { void changed(String message); }
    private Listener listener;
    final class LocalBinder extends Binder {
        PlaybackService service() { return PlaybackService.this; }
    }
    private final LocalBinder binder=new LocalBinder();
    @Override public IBinder onBind(Intent intent) { return binder; }
    void attach(Listener observer) { listener=observer; }
    void detach(Listener observer) { if(listener==observer) listener=null; }
    private void update(String message) { if(listener!=null) listener.changed(message); }
    File audio() { return playing; }
    Playback current() { return playback; }
    boolean isPlaying() { return live!=null ? listening : player!=null && player.isPlaying(); }
    boolean waiting() { return waiting; }
    Pending liveJob() { return liveJob; }

    static void listen(Context context,Pending job) {
        context.startForegroundService(new Intent(context,PlaybackService.class)
                .setAction(OPEN).putExtra("job",job.dir.getName())
                .putExtra("audio",Library.audio(job.target).getName()));
    }

    static void transferBookmark(Context context,Pending job,File audio) {
        SharedPreferences store=context.getSharedPreferences(BOOKMARKS,MODE_PRIVATE);
        int ms=store.getInt(job.bookmark(),0);
        if(ms>0) {
            SharedPreferences.Editor edit=store.edit().remove(job.bookmark());
            if(ms<job.live.duration()) edit.putInt(Playback.key(audio),ms);
            edit.apply();
        }
    }

    static void open(Context context,File audio) {
        context.startForegroundService(new Intent(context,PlaybackService.class)
                .setAction(OPEN).putExtra("audio",audio.getName()));
    }

    @Override public void onCreate() {
        super.onCreate();
        bookmarks=getSharedPreferences(BOOKMARKS,MODE_PRIVATE);
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL,"Playback",NotificationManager.IMPORTANCE_LOW));
    }

    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        String action=intent==null ? null : intent.getAction();
        if(OPEN.equals(action)) {
            try {
                String id=intent.getStringExtra("job");
                Pending selected=null;
                if(id!=null) for(Pending job:GenerationService.queue()) {
                    if(job.dir.getName().equals(id) && job.live.duration()>0 && !job.cancelled) {
                        selected=job;
                        break;
                    }
                }
                // A tap on Listen now can arrive just after the final file was published.
                String name=intent.getStringExtra("audio");
                if(name==null || name.contains("/") || !(name.endsWith(".wav") || name.endsWith(".m4a")))
                    throw new IOException("Invalid recording");
                File audio=new File(getFilesDir(),name);
                if(selected==null) {
                    if(!audio.isFile() || Library.expired(audio)) throw new IOException("Missing recording");
                    GenerationService.dismiss(this,audio);
                }
                HeadsetReceiver.remember(this,null);
                if(selected!=null ? selected!=liveJob : !audio.equals(playing)) {
                    savePosition();
                    releasePlayer();
                    // Promote before preparing audio or requesting audio focus.
                    foreground();
                    if(selected==null) prepare(audio);
                    else {
                        prepareLive(selected);
                        startSession();
                    }
                }
                setPlaying(true);
            } catch(IOException | RuntimeException e) {
                finish("Couldn’t play this recording.");
            }
        } else if(playback==null) {
            stopSelf(startId); // A stale media notification cannot restart playback.
        } else if(PLAY.equals(action)) setPlaying(true);
        else if(PAUSE.equals(action)) setPlaying(false);
        else if(STOP.equals(action)) stop();
        else if(BACK.equals(action)) playback.skip(-Playback.STEP_MS);
        else if(AHEAD.equals(action)) playback.skip(Playback.STEP_MS);
        return START_NOT_STICKY;
    }

    LiveTransport createTransport(LiveAudio source,Runnable error) {
        return new LivePlayer(speechAudio,source,timer,error);
    }

    private void prepareLive(Pending job) {
        liveJob=job;
        live=createTransport(job.live,()->{
            if(liveJob!=job) return;
            savePosition();
            finish("Couldn’t play saved audio. Recording can continue.");
        });
        playback=new Playback(job.live.duration(),live::position,ms->{
            live.seek(ms);
            if(session!=null) publishState();
        },ms->bookmark(job.bookmark(),ms),true);
        playback.restore(bookmarks.getInt(job.bookmark(),0));
        GenerationService.listening=this;
        timer.post(monitor);
    }

    @Override public void changed() {
        if(liveJob==null) return;
        for(Pending job:GenerationService.queue()) {
            if(!job.dir.equals(liveJob.dir) || job.cancelled) continue;
            // A restarted generation service may have reloaded the same job from disk.
            if(job!=liveJob && job.live.duration()>0) {
                savePosition();
                boolean resume=listening;
                releaseLive();
                prepareLive(job);
                if(resume) playLive();
                updateDuration();
                update(null);
            }
            return;
        }
        bookmarks.edit().remove(liveJob.bookmark()).apply();
        finish(null);
    }

    // Keep the session, audio focus, user pause and headset controls across publication.
    @Override public boolean published(Pending job,File audio) {
        if(liveJob==null || !job.dir.equals(liveJob.dir)) return false;
        boolean resume=listening;
        int ms=playback.position();
        if(ms>=job.live.duration()) {
            bookmark(Playback.key(audio),0);
            finish(null);
            return true;
        }
        bookmark(Playback.key(audio),ms);
        releaseLive();
        try {
            prepare(audio);
            if(resume) player.start();
            updateDuration();
            publishState();
            getSystemService(NotificationManager.class).notify(ID,notification());
            update(null);
            return true;
        } catch(IOException | RuntimeException e) {
            finish("Recording finished. Resume it from Recordings.");
            return false;
        }
    }

    // New phrases can become available without a change in the integer completion percentage.
    private final Runnable monitor=new Runnable() {
        public void run() {
            if(live==null) return;
            int duration=liveJob.live.duration();
            if(playback.duration!=duration) {
                playback.duration=duration;
                updateDuration();
                publishState();
            }
            boolean caughtUp=listening && playback.position()>=duration;
            if(caughtUp && (liveJob.failed() || liveJob.paused || liveJob!=GenerationService.current)) setPlaying(false);
            else if(caughtUp!=waiting) {
                waiting=caughtUp;
                publishState();
                getSystemService(NotificationManager.class).notify(ID,notification());
                update(null);
            }
            if(live!=null) timer.postDelayed(this,500);
        }
    };

    private void playLive() {
        if(liveWake==null) liveWake=getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"TinyReader:Playback");
        if(!liveWake.isHeld()) liveWake.acquire();
        listening=true;
        live.play();
    }

    private void releaseLive() {
        timer.removeCallbacks(monitor);
        if(GenerationService.listening==this) GenerationService.listening=null;
        if(live!=null) live.release();
        live=null;
        liveJob=null;
        playing=null;
        waiting=listening=false;
        if(liveWake!=null && liveWake.isHeld()) liveWake.release();
    }

    private void prepare(File audio) throws IOException {
        player=new MediaPlayer();
        player.setAudioAttributes(speechAudio);
        // MediaPlayer holds this partial wake lock only while actually playing.
        player.setWakeMode(this,PowerManager.PARTIAL_WAKE_LOCK);
        player.setDataSource(audio.getAbsolutePath());
        player.prepare();
        playing=audio;
        String key=Playback.key(audio);
        MediaPlayer current=player;
        playback=new Playback(current.getDuration(),current::getCurrentPosition,
                ms->current.seekTo(ms,MediaPlayer.SEEK_CLOSEST),ms->bookmark(key,ms));
        player.setOnCompletionListener(mp->{
            if(mp!=player) return;
            bookmark(key,0);
            finish(null);
        });
        player.setOnErrorListener((mp,what,extra)->{
            if(mp==player) finish("Couldn’t play this recording.");
            return true;
        });
        player.setOnSeekCompleteListener(mp->{
            if(mp!=player) return;
            playback.seekComplete();
            publishState();
        });
        if(session==null) startSession();
        playback.restore(bookmarks.getInt(key,0));
    }

    private PendingIntent openReader() {
        return PendingIntent.getActivity(this,ID,new Intent(this,Reader.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private PendingIntent command(String action) {
        return PendingIntent.getService(this,ID,new Intent(this,PlaybackService.class).setAction(action),
                PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification notification() {
        Notification.Builder builder=new Notification.Builder(this,CHANNEL)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("Tiny Reader").setContentIntent(openReader())
                .setCategory(Notification.CATEGORY_TRANSPORT).setOnlyAlertOnce(true).setShowWhen(false);
        if(session==null) return builder.setContentText("Preparing playback…").build();
        boolean active=isPlaying();
        return builder.setContentText(waiting?"Waiting for more audio…":active?"Playing recording":"Paused")
                .setOngoing(active).setDeleteIntent(command(STOP))
                .addAction(android.R.drawable.ic_media_rew,"Back 15 seconds",command(BACK))
                .addAction(active?android.R.drawable.ic_media_pause:android.R.drawable.ic_media_play,
                        active?"Pause":"Play",command(active?PAUSE:PLAY))
                .addAction(android.R.drawable.ic_media_ff,"Forward 15 seconds",command(AHEAD))
                .addAction(android.R.drawable.ic_menu_close_clear_cancel,"Stop",command(STOP))
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0,1,2)).build();
    }

    private void foreground() {
        if(Build.VERSION.SDK_INT>=29)
            startForeground(ID,notification(),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        else startForeground(ID,notification());
    }

    private void startSession() {
        session=new MediaSession(this,"Tiny Reader");
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        session.setPlaybackToLocal(speechAudio);
        session.setSessionActivity(openReader());
        HeadsetReceiver.register(this,session);
        updateDuration();
        session.setCallback(new MediaSession.Callback() {
            @Override public boolean onMediaButtonEvent(Intent intent) {
                KeyEvent event=intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                if(event==null) return false;
                int key=event.getKeyCode();
                if(!HeadsetReceiver.toggle(key) && key!=KeyEvent.KEYCODE_MEDIA_PLAY &&
                        key!=KeyEvent.KEYCODE_MEDIA_PAUSE) return super.onMediaButtonEvent(intent);
                // A single press sends down and up, and a held button may repeat.
                if(event.getAction()==KeyEvent.ACTION_DOWN && event.getRepeatCount()==0) {
                    if(HeadsetReceiver.toggle(key)) setPlaying(!isPlaying() && !resumeOnGain);
                    else setPlaying(key==KeyEvent.KEYCODE_MEDIA_PLAY);
                }
                return true;
            }
            public void onPlay() { setPlaying(true); }
            public void onPause() { setPlaying(false); }
            public void onStop() { stop(); }
            public void onSeekTo(long position) { if(playback!=null) playback.seek(position); }
            public void onRewind() { if(playback!=null) playback.skip(-Playback.STEP_MS); }
            public void onFastForward() { if(playback!=null) playback.skip(Playback.STEP_MS); }
            public void onCustomAction(String action,Bundle extras) {
                if(BACK.equals(action)) onRewind();
                if(AHEAD.equals(action)) onFastForward();
            }
        },timer);
    }

    private void updateDuration() {
        // Keep the passage and filename off lock screens and paired displays.
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE,"Tiny Reader")
                .putLong(MediaMetadata.METADATA_KEY_DURATION,playback.duration).build());
    }

    private void publishState() {
        boolean active=isPlaying();
        PlaybackState.Builder state=new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_PLAY |
                        PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_STOP | PlaybackState.ACTION_SEEK_TO |
                        PlaybackState.ACTION_REWIND | PlaybackState.ACTION_FAST_FORWARD)
                .setState(waiting ? PlaybackState.STATE_BUFFERING : active ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        playback.position(),active && !waiting ? 1f : 0f);
        // Android 13+ derives its media buttons from PlaybackState.
        if(Build.VERSION.SDK_INT>=33) {
            state.addCustomAction(BACK,"Back 15 seconds",android.R.drawable.ic_media_rew);
            state.addCustomAction(AHEAD,"Forward 15 seconds",android.R.drawable.ic_media_ff);
        }
        session.setPlaybackState(state.build());
    }

    void setPlaying(boolean shouldPlay) {
        // A manual pause or headphone disconnect must also cancel an interruption
        // while the player is already paused. Never resume onto the phone speaker.
        if(resumeOnGain) abandonFocus();
        changePlayback(shouldPlay,false);
    }

    private void changePlayback(boolean shouldPlay,boolean interrupted) {
        if(playback==null) return;
        try {
            if(playing!=null && Library.expired(playing)) { stop(); return; }
            if(shouldPlay==isPlaying()) return;
            timer.removeCallbacks(pausedTimeout);
            if(shouldPlay) {
                if(focus==null && !requestFocus()) { finish("Audio is busy. Try playing again."); return; }
                resumeOnGain=false;
                if(live!=null) playLive();
                else player.start();
                timer.postDelayed(checkpoint,5000);
            } else {
                if(live!=null) {
                    waiting=listening=false;
                    live.pause();
                    if(liveWake!=null && liveWake.isHeld()) liveWake.release();
                } else player.pause();
                timer.removeCallbacks(checkpoint);
                savePosition();
                resumeOnGain=interrupted;
                if(!interrupted) abandonFocus();
                timer.postDelayed(pausedTimeout,10*60*1000);
            }
            publishState();
            session.setActive(true);
            getSystemService(NotificationManager.class).notify(ID,notification());
            update(null);
        } catch(RuntimeException e) {
            savePosition();
            finish("Couldn’t play this recording.");
        }
    }

    // Retain the focus request and disconnect receiver during brief interruptions.
    // Ignore callbacks queued for an earlier request, even on the same track.
    private final class Focus implements AudioManager.OnAudioFocusChangeListener {
        final AudioFocusRequest request=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(speechAudio).setWillPauseWhenDucked(true)
                .setOnAudioFocusChangeListener(this,timer).build();

        @Override public void onAudioFocusChange(int change) {
            if(this!=focus) return;
            switch(change) {
                case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                    changePlayback(false,true);
                    break;
                case AudioManager.AUDIOFOCUS_GAIN:
                    if(resumeOnGain) changePlayback(true,false);
                    break;
                case AudioManager.AUDIOFOCUS_LOSS:
                    setPlaying(false);
                    break;
            }
        }
    }

    private boolean requestFocus() {
        Focus candidate=new Focus();
        if(getSystemService(AudioManager.class).requestAudioFocus(candidate.request)
                !=AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false;
        focus=candidate;
        registerReceiver(disconnected,new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        return true;
    }

    private void abandonFocus() {
        resumeOnGain=false;
        if(focus==null) return;
        AudioFocusRequest request=focus.request;
        focus=null;
        getSystemService(AudioManager.class).abandonAudioFocusRequest(request);
        unregisterReceiver(disconnected);
    }

    private void bookmark(String key,int ms) {
        if(ms>0) bookmarks.edit().putInt(key,ms).apply();
        else bookmarks.edit().remove(key).apply();
    }

    void savePosition() {
        if(playback==null) return;
        try { playback.save(); }
        catch(IllegalStateException ignored) { /* Keep the last checkpoint on media errors. */ }
    }

    private final Runnable checkpoint=new Runnable() {
        public void run() {
            if(playing!=null && (!playing.exists() || Library.expired(playing))) { stop(); return; }
            savePosition();
            timer.postDelayed(this,5000);
        }
    };

    void stop() {
        savePosition();
        finish(null);
    }

    private void finish(String message) {
        releasePlayer();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        update(message);
    }

    private void releasePlayer() {
        timer.removeCallbacks(checkpoint);
        timer.removeCallbacks(pausedTimeout);
        releaseLive();
        playback=null;
        if(session!=null) {
            session.setCallback(null);
            session.setActive(false);
            session.release();
            session=null;
        }
        if(player!=null) player.release();
        player=null;
        playing=null;
        abandonFocus();
    }

    @Override public void onDestroy() {
        listener=null;
        savePosition();
        releasePlayer();
        super.onDestroy();
    }
}
