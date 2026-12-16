package app.tinyreader;
import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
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
        f.createNewFile();
        ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(f.getAbsolutePath()),new ShadowMediaPlayer.MediaInfo(120000,0));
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
}
