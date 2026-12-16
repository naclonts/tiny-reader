package app.tinyreader;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.media.*;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.*;
import java.io.*;

/** Started for playback, bound only while the library is visible. All calls run on the main thread. */
public final class PlaybackService extends Service {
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
    private AudioFocusRequest focus;
    private MediaSession session;
    private MediaPlayer player;
    private File playing;
    private Playback playback;
    private SharedPreferences bookmarks;
    private final Runnable pausedTimeout=this::stop;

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
    boolean isPlaying() { return player!=null && player.isPlaying(); }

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
                String name=intent.getStringExtra("audio");
                if(name==null || name.contains("/") || !(name.endsWith(".wav") || name.endsWith(".m4a")))
                    throw new IOException("Invalid recording");
                File audio=new File(getFilesDir(),name);
                if(!audio.isFile() || Library.expired(audio)) throw new IOException("Missing recording");
                if(!audio.equals(playing)) {
                    savePosition();
                    releasePlayer();
                    // Promote before preparing audio or requesting audio focus.
                    foreground();
                    prepare(audio);
                }
                setPlaying(true);
            } catch(IOException | RuntimeException e) {
                finish("Couldn’t play this recording.");
            }
        } else if(player==null) {
            stopSelf(startId); // A stale media notification cannot restart playback.
        } else if(PLAY.equals(action)) setPlaying(true);
        else if(PAUSE.equals(action)) setPlaying(false);
        else if(STOP.equals(action)) stop();
        else if(BACK.equals(action)) playback.skip(-Playback.STEP_MS);
        else if(AHEAD.equals(action)) playback.skip(Playback.STEP_MS);
        return START_NOT_STICKY;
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
        startSession();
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
        return builder.setContentText(active?"Playing recording":"Paused")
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
        // Keep the passage and filename off lock screens and paired displays.
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE,"Tiny Reader")
                .putLong(MediaMetadata.METADATA_KEY_DURATION,player.getDuration()).build());
        session.setCallback(new MediaSession.Callback() {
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

    private void publishState() {
        boolean active=isPlaying();
        PlaybackState.Builder state=new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_PLAY |
                        PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_STOP | PlaybackState.ACTION_SEEK_TO |
                        PlaybackState.ACTION_REWIND | PlaybackState.ACTION_FAST_FORWARD)
                .setState(active ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        playback.position(),active ? 1f : 0f);
        // Android 13+ derives its media buttons from PlaybackState.
        if(Build.VERSION.SDK_INT>=33) {
            state.addCustomAction(BACK,"Back 15 seconds",android.R.drawable.ic_media_rew);
            state.addCustomAction(AHEAD,"Forward 15 seconds",android.R.drawable.ic_media_ff);
        }
        session.setPlaybackState(state.build());
    }

    void setPlaying(boolean shouldPlay) {
        if(player==null) return;
        try {
            if(Library.expired(playing)) { stop(); return; }
            if(shouldPlay==isPlaying()) return;
            timer.removeCallbacks(pausedTimeout);
            if(shouldPlay) {
                if(!requestFocus()) { finish("Audio is busy. Try playing again."); return; }
                player.start();
                timer.postDelayed(checkpoint,5000);
            } else {
                player.pause();
                timer.removeCallbacks(checkpoint);
                savePosition();
                abandonFocus();
                // Allow headset resume without keeping an idle service indefinitely.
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

    private boolean requestFocus() {
        MediaPlayer current=player;
        AudioFocusRequest request=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(speechAudio).setWillPauseWhenDucked(true)
                .setOnAudioFocusChangeListener(change->{
                    if(current==player && change<0) setPlaying(false);
                },timer).build();
        if(getSystemService(AudioManager.class).requestAudioFocus(request)
                !=AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false;
        focus=request;
        registerReceiver(disconnected,new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        return true;
    }

    private void abandonFocus() {
        if(focus==null) return;
        getSystemService(AudioManager.class).abandonAudioFocusRequest(focus);
        focus=null;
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
            if(!playing.exists() || Library.expired(playing)) { stop(); return; }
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
