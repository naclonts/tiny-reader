package app.tinyreader;

import android.app.*;
import android.content.*;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.*;
import static org.junit.Assert.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowMediaPlayer;
import org.robolectric.shadows.util.DataSource;
import org.robolectric.util.ReflectionHelpers;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={34,35},manifest=Config.NONE)
public class ListeningTest {
    // Keep the real UI, both services and media session. Advance the speaker by hand.
    public static class Speaker extends PlaybackService {
        int position;
        boolean active,released;
        @Override LiveTransport createTransport(LiveAudio source,Runnable error) {
            return new LiveTransport() {
                public int position() { return position; }
                public void seek(int ms) { position=ms; }
                public void pause() { active=false; }
                public void play() { active=true; }
                public void release() { released=true; active=false; }
            };
        }
    }

    private Speaker player;
    private GenerationServiceTest.FakeService writer;
    private ActivityController<Reader> activity;
    private Pending job;
    private Application app;
    private File audio;

    private void advance() { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600)); }

    private void await(BooleanSupplier condition) throws Exception {
        long start=System.nanoTime();
        while(!condition.getAsBoolean()) {
            if(System.nanoTime()-start>TimeUnit.SECONDS.toNanos(6)) fail("Timed out waiting for generation");
            Thread.sleep(10);
            shadowOf(Looper.getMainLooper()).idle();
        }
    }

    private void append() throws Exception {
        int samples=Kitten.SAMPLE_RATE*4;
        int i=job.savedPhrases;
        try(RandomAccessFile f=new RandomAccessFile(job.live.phrase(i),"rw")) {
            f.writeByte(0); // a book's first few phrases can all show zero percent
            f.setLength(1+samples*2);
        }
        job.live.append(i,samples);
        job.savedPhrases++;
    }

    private void tap(String text) {
        LinearLayout queue=ReflectionHelpers.getField(activity.get(),"queue");
        ArrayList<View> matches=new ArrayList<>();
        queue.findViewsWithText(matches,text,View.FIND_VIEWS_WITH_TEXT);
        assertEquals(text,1,matches.size());
        matches.get(0).performClick();
    }

    @Before public void setup() throws Exception {
        app=RuntimeEnvironment.getApplication();
        writer=Robolectric.buildService(GenerationServiceTest.FakeService.class).create().get();
        player=Robolectric.buildService(Speaker.class).create().get();
        shadowOf(app).setComponentNameAndServiceForBindService(new ComponentName(app,PlaybackService.class),
                player.onBind(new Intent()));
        activity=Robolectric.buildActivity(Reader.class).setup();
        advance();
        job=Pending.create(app.getFilesDir(),null,"Book",Wav.PASTED,Kitten.Model.NANO);
        GenerationService.enqueue(writer,job);
        writer.onStartCommand(new Intent(),0,1);
        await(()->writer.attempts.size()==1);
        append();
        ReflectionHelpers.callInstanceMethod(GenerationService.class,writer,"progress",
                ReflectionHelpers.ClassParameter.from(Pending.class,job),
                ReflectionHelpers.ClassParameter.from(int.class,0));
        advance();
        while(shadowOf(app).getNextStartedService()!=null) {}
        tap("Listen now · 0:04 ready");
        player.onStartCommand(shadowOf(app).getNextStartedService(),0,1);
        assertSame(job,player.liveJob());
        assertTrue(player.active);
        audio=Library.audio(job.target);
        ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(audio.getAbsolutePath()),
                new ShadowMediaPlayer.MediaInfo(8000,0));
    }

    @After public void destroy() {
        writer.permits.release();
        activity.pause().stop().destroy();
        player.onDestroy();
        writer.onDestroy();
    }

    private void publish() throws Exception {
        writer.permits.release();
        await(()->GenerationService.queue().isEmpty());
        assertTrue(audio.isFile());
        assertTrue(player.released);
        assertNull(player.liveJob());
        assertFalse(app.getSharedPreferences(PlaybackService.BOOKMARKS,0).contains(job.bookmark()));
    }

    @Test public void growthAndHandoff() throws Exception {
        player.current().skip(Playback.STEP_MS);
        advance();
        assertEquals(4000,player.position);
        assertTrue(player.waiting());
        assertTrue(player.isPlaying());
        append();
        advance();
        assertFalse(player.waiting());
        assertEquals(8000,player.current().duration);
        tap("Pause audio");
        assertFalse(player.active);
        assertFalse(job.paused);
        tap("Resume audio");
        player.position=5632;
        publish();
        assertEquals(audio,player.audio());
        assertTrue(player.isPlaying());
        assertEquals(5632,player.current().position());
    }

    @Test public void pausingTheRecordingAllowsPlaybackUntilTheLastSavedFrame() throws Exception {
        tap("Pause recording");
        assertTrue(job.paused);
        assertTrue(player.isPlaying());
        player.position=4000;
        advance();
        assertFalse(player.isPlaying());
        assertFalse(player.waiting());
        player.current().skip(-Playback.STEP_MS);
        tap("Resume audio");
        assertEquals(0,player.position);
        assertTrue(player.isPlaying());
        writer.permits.release();
        await(()->GenerationService.current==null);
        GenerationService.cancel(job);
        assertNull(player.current());
    }

    @Test public void handoffWhileTheScreenIsLocked() throws Exception {
        activity.pause().stop();
        shadowOf(app.getSystemService(android.os.PowerManager.class)).setIsInteractive(false);
        player.position=2400;
        append();
        publish();
        assertTrue(player.isPlaying());
        assertEquals(2400,player.current().position());
        shadowOf(app.getSystemService(android.os.PowerManager.class)).setIsInteractive(true);
        activity.restart().start().resume();
    }

    @Test public void manualPauseSurvivesCompletion() throws Exception {
        player.position=2765;
        tap("Pause audio");
        append();
        publish();
        assertEquals(audio,player.audio());
        assertFalse(player.isPlaying());
        assertEquals(2765,player.current().position());
    }

    @Test public void stoppedPlayerLeavesAResumePointOnTheFinishedFile() throws Exception {
        player.position=4000;
        player.stop();
        append();
        publish();
        assertNull(player.current());
        assertEquals(4000,app.getSharedPreferences(PlaybackService.BOOKMARKS,0).getInt(Playback.key(audio),0));
    }

    @Test public void tapDuringFinalPublicationOpensTheFinishedFile() throws Exception {
        player.position=1321;
        player.stop();
        PlaybackService.listen(app,job);
        Intent request=shadowOf(app).getNextStartedService();
        append();
        publish();
        player.onStartCommand(request,0,2);
        assertEquals(audio,player.audio());
        assertEquals(1321,player.current().position());
        assertTrue(player.isPlaying());
    }

    @Test public void cancelReleasesPlaybackAndForgetsBookmark() throws Exception {
        player.current().seek(1000);
        GenerationService.cancel(job);
        assertTrue(player.released);
        assertNull(player.current());
        assertFalse(app.getSharedPreferences(PlaybackService.BOOKMARKS,0).contains(job.bookmark()));
        writer.permits.release();
        await(()->GenerationService.queue().isEmpty());
    }
}
