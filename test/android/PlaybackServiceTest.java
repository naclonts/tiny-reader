package app.tinyreader;
import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
import android.view.KeyEvent;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager.RemoteUserInfo;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;
import android.media.*;
import java.io.*;
import java.time.Duration;
import org.junit.*;
import static org.junit.Assert.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;
import org.robolectric.shadows.*;
import org.robolectric.shadows.util.DataSource;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={34,35},manifest=Config.NONE)
public class PlaybackServiceTest {
    PlaybackService service;
    ShadowMediaPlayer media;
    File audio;
    int id;

    void open(File f) throws Exception {
        open(f,120000);
    }

    void open(File f,int duration) throws Exception {
        f.createNewFile();
        ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(f.getAbsolutePath()),new ShadowMediaPlayer.MediaInfo(duration,0));
        PlaybackService.open(service,f);
        Intent intent=shadowOf((ContextWrapper)service).getNextStartedService();
        service.onStartCommand(intent,0,++id);
        assertTrue(service.isPlaying());
    }

    @Before public void setup() throws Exception {
        service=Robolectric.buildService(PlaybackService.class).create().get();
        service.attach(message->{if(message!=null) fail(message);});
        ShadowMediaPlayer.setCreateListener((mp,shadow)->media=shadow);
        audio=new File(service.getFilesDir(),"1-sample.m4a");
        open(audio);
    }

    @After public void destroy(){service.onDestroy();}
    void advance(int ms){shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));}
    void command(String name) {
        service.onStartCommand(new Intent(service,PlaybackService.class).setAction(name),0,++id);
    }

    @Test public void detachAndControls(){
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,service.getForegroundServiceType());
        PlaybackService.Listener observer=message->fail("Stale observer");
        service.attach(observer);service.detach(observer);
        service.onUnbind(new Intent());
        advance(6500);
        assertTrue(service.isPlaying());
        assertTrue(service.current().position()>=6400);
        assertTrue(service.getSharedPreferences(PlaybackService.BOOKMARKS,0).getInt(Playback.key(audio),0)>0);
        Notification n=shadowOf(service.getSystemService(NotificationManager.class)).getNotification(shadowOf(service).getLastForegroundNotificationId());
        assertNotNull(n);
        assertEquals(4,n.actions.length);
        assertNotNull(n.extras.getParcelable(Notification.EXTRA_MEDIA_SESSION));
        assertFalse(n.extras.getCharSequence(Notification.EXTRA_TITLE).toString().contains("sample"));
        command("pause");
        assertFalse(service.isPlaying());
        int t=service.current().position();
        command("forward");
        assertEquals(t+15000,service.current().position());
        advance(200);
        command("rewind");
        assertEquals(t,service.current().position());
        command("play");advance(500);
        assertTrue(service.isPlaying());
        service.sendBroadcast(new Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        advance(100);
        assertFalse(service.isPlaying());
        command("stop");
        assertTrue(shadowOf(service).isForegroundStopped());
        assertNull(service.current());
    }

    @Test public void switchAndComplete() throws Exception {
        advance(12000);
        open(new File(service.getFilesDir(),"2-other.wav"));
        assertTrue(service.current().position()<500);
        open(audio);
        assertTrue(service.current().position()>=11900);
        advance(500);
        media.invokeCompletionListener();
        assertNull(service.current());
        assertTrue(shadowOf(service).isStoppedBySelf());
        assertFalse(service.getSharedPreferences(PlaybackService.BOOKMARKS,0).contains(Playback.key(audio)));
    }

    @Test public void releaseIdle(){
        advance(3000); service.setPlaying(false);
        advance(600001);
        assertNull(service.current());
        assertTrue(shadowOf(service).isForegroundStopped());
        assertTrue(service.getSharedPreferences(PlaybackService.BOOKMARKS,0).getInt(Playback.key(audio),0)>0);
    }

    private static Waveform waveform(android.view.View view) {
        if(view instanceof Waveform) return (Waveform)view;
        if(view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group=(android.view.ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++) {
                Waveform wave=waveform(group.getChildAt(i));
                if(wave!=null) return wave;
            }
        }
        return null;
    }

    @Test public void waveformFollowsPlayback() throws Exception {
        open(new File(service.getFilesDir(),"2-voice.wav"));
        Application app=RuntimeEnvironment.getApplication();
        shadowOf(app).setComponentNameAndServiceForBindService(new ComponentName(service,PlaybackService.class),
                service.onBind(new Intent()));
        ActivityController<Reader> activity=Robolectric.buildActivity(Reader.class).setup();
        advance(50);
        android.view.View library=ReflectionHelpers.getField(activity.get(),"library");
        Waveform playing=waveform(library);
        assertNotNull(playing);
        command("pause");
        assertNull(waveform(library));
        assertFalse(playing.isAttachedToWindow());
        command("play");
        assertNotNull(waveform(library));
        command("stop");
        assertNull(waveform(library));
        activity.pause().stop().destroy();
    }

    @Test public void leaveReaderAndLock() throws Exception {
        Application app=RuntimeEnvironment.getApplication();
        shadowOf(app).setComponentNameAndServiceForBindService(new ComponentName(service,PlaybackService.class),
                service.onBind(new Intent()));
        shadowOf(app).setUnbindServiceCallsOnServiceDisconnected(false);
        ActivityController<Reader> first=Robolectric.buildActivity(Reader.class).setup();
        advance(500);
        assertFalse(shadowOf(app).getBoundServiceConnections().isEmpty());
        first.pause().stop().destroy();
        shadowOf(service.getSystemService(PowerManager.class)).setIsInteractive(false);
        int start=service.current().position();
        advance(20000);
        assertTrue(service.isPlaying());
        assertTrue(service.current().position()>=start+19900);
        shadowOf(service.getSystemService(PowerManager.class)).setIsInteractive(true);
        ActivityController<Reader> second=Robolectric.buildActivity(Reader.class).setup();
        advance(500);
        assertTrue(service.isPlaying());
        assertTrue(service.current().position()>=start+20400);
        second.pause().stop().destroy();
    }

    @Test public void notificationControls() throws Exception {
        NotificationManager notifications=service.getSystemService(NotificationManager.class);
        for (String action:new String[]{"pause","play","stop"}) {
            Notification n=shadowOf(notifications).getNotification(shadowOf(service).getLastForegroundNotificationId());
            n.actions[action.equals("stop")?3:1].actionIntent.send();
            Intent i=shadowOf((ContextWrapper)service).getNextStartedService();
            assertEquals(action,i.getAction());
            service.onStartCommand(i,0,++id);
            assertEquals(action.equals("play"),service.isPlaying());
        }
        assertTrue(shadowOf(service).isForegroundStopped());
    }

    private void lockScreen() {
        service.onUnbind(new Intent());
        shadowOf(service.getSystemService(PowerManager.class)).setIsInteractive(false);
    }

    private AudioManager.OnAudioFocusChangeListener focusListener() {
        return shadowOf(service.getSystemService(AudioManager.class)).getLastAudioFocusRequest()
                .audioFocusRequest.getOnAudioFocusChangeListener();
    }

    private Intent button(int action,int key,int repeat) {
        long now=SystemClock.uptimeMillis();
        return new Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(Intent.EXTRA_KEY_EVENT,
                new KeyEvent(now,now,action,key,repeat));
    }

    // Robolectric has no Bluetooth stack. Inject Android's media-button intents at
    // the session boundary so they run through the registered callback and handler.
    private void sendKey(int action,int key,int repeat) {
        MediaSession session=ReflectionHelpers.getField(service,"session");
        assertTrue(session.isActive());
        ReflectionHelpers.callInstanceMethod(session,"dispatchMediaButton",
                ClassParameter.from(RemoteUserInfo.class,new RemoteUserInfo("android",1,1000)),
                ClassParameter.from(Intent.class,button(action,key,repeat)));
        advance(10);
    }

    private void tap(int key) {
        sendKey(KeyEvent.ACTION_DOWN,key,0);
        sendKey(KeyEvent.ACTION_UP,key,0);
    }

    @Test public void longScreenOffPlaybackKeepsAdvancing() throws Exception {
        open(new File(service.getFilesDir(),"long.m4a"),60*60_000);
        lockScreen();
        for(int minutes=5;minutes<=45;minutes+=5) {
            advance(5*60_000);
            assertTrue(service.isPlaying());
            assertTrue(service.current().position()>=minutes*60_000-100);
            assertFalse(shadowOf(service).isForegroundStopped());
            assertTrue(service.getSharedPreferences(PlaybackService.BOOKMARKS,0)
                    .getInt(Playback.key(service.audio()),0)>=minutes*60_000-5100);
        }
    }

    @Test public void headsetTogglesWhileLocked() {
        lockScreen();
        advance(5000);
        tap(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
        assertFalse(service.isPlaying());
        int paused=service.current().position();
        advance(6000);
        assertEquals(paused,service.current().position());
        sendKey(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_HEADSETHOOK,0);
        sendKey(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_HEADSETHOOK,1);
        sendKey(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_HEADSETHOOK,0);
        assertTrue(service.isPlaying());
        advance(1500);
        assertTrue(service.current().position()>paused);
        tap(KeyEvent.KEYCODE_MEDIA_PAUSE);
        assertFalse(service.isPlaying());
        tap(KeyEvent.KEYCODE_MEDIA_PLAY);
        assertTrue(service.isPlaying());
    }

    @Test public void resumesAfterTransientFocusLossOnly() {
        lockScreen();
        AudioManager.OnAudioFocusChangeListener focus=focusListener();
        for(int interruption:new int[]{AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK}) {
            focus.onAudioFocusChange(interruption);
            assertFalse(service.isPlaying());
            int paused=service.current().position();
            advance(3000);
            assertEquals(paused,service.current().position());
            focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN);
            assertTrue(service.isPlaying());
        }
        focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS);
        focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN);
        assertFalse(service.isPlaying());
    }

    @Test public void pauseOrDisconnectCancelsAutomaticResume() {
        lockScreen();
        AudioManager.OnAudioFocusChangeListener focus=focusListener();
        focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT);
        tap(KeyEvent.KEYCODE_MEDIA_PAUSE);
        focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN);
        assertFalse(service.isPlaying());
        command("play");
        focus=focusListener();
        focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT);
        service.sendBroadcast(new Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        advance(100);
        focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN);
        assertFalse(service.isPlaying());
    }

    @Test public void headsetRestoresPositionAfterIdleShutdown() {
        lockScreen();
        advance(14000);
        tap(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
        int paused=service.current().position();
        advance(600001);
        assertNull(service.current());
        HeadsetReceiver receiver=new HeadsetReceiver();
        receiver.onReceive(service,button(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,0));
        receiver.onReceive(service,button(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,1));
        receiver.onReceive(service,button(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_MEDIA_PAUSE,0));
        assertNull(shadowOf((ContextWrapper)service).getNextStartedService());
        receiver.onReceive(service,button(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,0));
        Intent start=shadowOf((ContextWrapper)service).getNextStartedService();
        assertNotNull(start);
        service.onStartCommand(start,0,++id);
        assertTrue(service.isPlaying());
        assertEquals(audio,service.audio());
        assertEquals(paused,service.current().position());
        command("stop");
        receiver.onReceive(service,button(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_MEDIA_PLAY,0));
        assertNull(shadowOf((ContextWrapper)service).getNextStartedService());
    }

    @Test public void headsetCannotReopenReplacedAudio() {
        lockScreen();
        tap(KeyEvent.KEYCODE_MEDIA_PAUSE);
        advance(600001);
        assertTrue(audio.setLastModified(audio.lastModified()-60000));
        new HeadsetReceiver().onReceive(service,button(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_MEDIA_PLAY,0));
        assertNull(shadowOf((ContextWrapper)service).getNextStartedService());
    }

    @Test public void oldFocusCallbackCannotInterruptNewPlayback() {
        lockScreen();
        AudioManager.OnAudioFocusChangeListener earlier=focusListener();
        tap(KeyEvent.KEYCODE_MEDIA_PAUSE);
        tap(KeyEvent.KEYCODE_MEDIA_PLAY);
        earlier.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS);
        assertTrue(service.isPlaying());
        AudioManager.OnAudioFocusChangeListener current=focusListener();
        current.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT);
        current.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS);
        current.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN);
        assertFalse(service.isPlaying());
    }
}
