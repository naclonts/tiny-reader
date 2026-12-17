package app.tinyreader;

import android.app.*;
import android.content.*;
import android.os.Looper;
import android.widget.*;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import org.junit.*;
import static org.junit.Assert.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;
import org.robolectric.util.ReflectionHelpers;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={34,35},manifest=Config.NONE)
public class GenerationServiceTest {
    // Keep real service lifecycle, disk queue, publication and notifications.
    // Native inference and Android's AAC codec are replaced by a controllable writer.
    public static class FakeService extends GenerationService {
        final List<String> attempts=new CopyOnWriteArrayList<>();
        final Semaphore permits=new Semaphore(0);
        @Override long synthesize(Pending job,String text) throws Exception {
            attempts.add(text);
            if(!permits.tryAcquire(10,TimeUnit.SECONDS)) throw new IOException("Test timeout");
            if(text.equals("Retry me") && Collections.frequency(attempts,text)==1) throw new IOException();
            Files.write(job.output.toPath(),new byte[]{1,2,3});
            return 8;
        }
    }

    private FakeService service;
    private File files;
    private NotificationManager notifications;

    @Before public void setup() throws Exception {
        service=Robolectric.buildService(FakeService.class).create().get();
        files=service.getFilesDir();
        notifications=service.getSystemService(NotificationManager.class);
        ReflectionHelpers.setStaticField(GenerationService.class,"loaded",false);
    }

    @After public void destroy() { service.onDestroy(); }

    private Pending add(String text) throws Exception {
        Pending job=Pending.create(files,null,text,Wav.PASTED,Kitten.Model.NANO);
        GenerationService.enqueue(service,job);
        return job;
    }

    private void await(BooleanSupplier condition) throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
        while(!condition.getAsBoolean()) {
            if(System.nanoTime()>deadline) fail("Timed out after attempts "+service.attempts.size());
            Thread.sleep(10);
            shadowOf(Looper.getMainLooper()).idle();
        }
    }

    @Test public void cancelAndRetryWithoutBlockingLaterJobs() throws Exception {
        GenerationService.resume(service);
        Pending first=add("Cancel me");
        service.onStartCommand(new Intent(),0,1);
        await(()->service.attempts.size()==1);
        Pending waiting=add("Skip me");
        Pending retry=add("Retry me");
        Pending last=add("Last");
        GenerationService.cancel(waiting);
        GenerationService.cancel(first);
        service.permits.release(3);
        await(()->GenerationService.current==null);
        assertEquals(Arrays.asList("Cancel me","Retry me","Last"),service.attempts);
        assertFalse(waiting.dir.exists());
        assertFalse(first.dir.exists());
        assertFalse(Library.audio(first.target).exists());
        assertTrue(Library.audio(last.target).exists());
        assertEquals(Collections.singletonList(retry),GenerationService.queue());
        assertTrue(Pending.load(files).get(0).failed);
        GenerationService.retry(service,retry);
        service.permits.release();
        service.onStartCommand(new Intent(),0,2);
        await(()->GenerationService.queue().isEmpty());
        assertTrue(Pending.load(files).isEmpty());
        assertTrue(Library.audio(retry.target).exists());
    }

    @Test public void stickyRestartRestoresQueueWithoutNotifications() throws Exception {
        shadowOf(notifications).setNotificationsEnabled(false);
        Pending first=Pending.create(files,null,"First",Wav.PASTED,Kitten.Model.NANO);
        Pending second=Pending.create(files,null,"Next",Wav.PASTED,Kitten.Model.MINI);
        service.permits.release(2);
        service.onStartCommand(null,0,1);
        await(()->GenerationService.queue().isEmpty());
        assertEquals(Arrays.asList("First","Next"),service.attempts);
        assertTrue(Library.audio(first.target).exists());
        assertEquals(Library.audio(second.target),GenerationService.completed);
        assertNull(shadowOf(notifications).getNotification(Library.audio(first.target).getName(),21));
    }

    @Test public void queueFromEditorAndPlayOnlyOnRequest() throws Exception {
        Application app=RuntimeEnvironment.getApplication();
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS);
        PlaybackService player=Robolectric.buildService(PlaybackService.class).create().get();
        shadowOf(app).setComponentNameAndServiceForBindService(new ComponentName(app,PlaybackService.class),
                player.onBind(new Intent()));
        ActivityController<Reader> activity=Robolectric.buildActivity(Reader.class).setup();
        Reader reader=activity.get();
        // Robolectric records the playback binding in its started-service queue.
        assertNull(shadowOf(app).getNextStartedService().getAction());
        EditText editor=ReflectionHelpers.getField(reader,"editor");
        Button add=ReflectionHelpers.getField(reader,"read");
        RadioButton mini=ReflectionHelpers.getField(reader,"mini");
        String text=String.join("",Collections.nCopies(13000,"Book "));
        editor.setText(text);
        add.performClick();
        await(()->GenerationService.current!=null);
        Pending first=GenerationService.current;
        assertEquals(text.trim(),first.text());
        assertEquals(Kitten.Model.NANO,first.model);
        assertEquals(0,editor.length());
        assertTrue(add.isEnabled() && mini.isEnabled());
        Intent start=shadowOf(app).getNextStartedService();
        assertEquals(GenerationService.class.getName(),start.getComponent().getClassName());
        service.onStartCommand(start,0,1);
        mini.performClick();
        editor.setText("Second");
        add.performClick();
        await(()->GenerationService.queue().size()==2);
        Pending second=GenerationService.queue().get(1);
        assertEquals(Kitten.Model.MINI,second.model);
        editor.setText("Draft");
        service.permits.release(2);
        await(()->GenerationService.queue().isEmpty());
        assertEquals("Draft",editor.getText().toString());
        assertEquals(Arrays.asList(text.trim(),"Second"),service.attempts);
        assertEquals(Kitten.Model.MINI.description(),Library.details(second.target).model);
        assertNull(shadowOf(app).getNextStartedService());
        File audio=Library.audio(first.target);
        Notification ready=shadowOf(notifications).getNotification(audio.getName(),21);
        assertNotNull(ready);
        assertNotNull(shadowOf(notifications).getNotification(Library.audio(second.target).getName(),21));
        assertEquals("Recording ready",ready.extras.getCharSequence(Notification.EXTRA_TITLE));
        ready.contentIntent.send();
        Intent open=shadowOf(app).getNextStartedActivity();
        assertEquals(audio,GenerationService.readyAudio(reader,open));
        activity.newIntent(open);
        assertNull(shadowOf(app).getNextStartedService());
        LinearLayout banner=ReflectionHelpers.getField(reader,"ready");
        assertEquals(audio,banner.getTag());
        LinearLayout row=(LinearLayout)banner.getChildAt(1);
        row.getChildAt(1).performClick();
        Intent play=shadowOf(app).getNextStartedService();
        assertEquals(PlaybackService.class.getName(),play.getComponent().getClassName());
        assertEquals(audio.getName(),play.getStringExtra("audio"));
        activity.pause().stop().destroy();
        player.onDestroy();
    }
}
