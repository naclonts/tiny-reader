package app.tinyreader;

import android.app.*;
import android.content.*;
import android.os.Looper;
import android.widget.*;
import android.view.*;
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
            if(text.equals("Retry me") && Collections.frequency(attempts,text)==1) {
                job.stage=Failure.Stage.SAVE;
                throw new IOException("ENOSPC private transcript");
            }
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
        Pending failed=Pending.load(files).get(0);
        assertTrue(failed.failed());
        assertTrue(failed.failure.contains("Not enough storage"));
        assertTrue(failed.failure.contains("Saving a phrase"));
        assertFalse(failed.failure.contains("private transcript"));
        GenerationService.retry(service,retry);
        service.permits.release();
        service.onStartCommand(new Intent(),0,2);
        await(()->GenerationService.queue().isEmpty());
        assertTrue(Pending.load(files).isEmpty());
        assertTrue(Library.audio(retry.target).exists());
    }

    @Test public void olderFailureShowsProgressAndRetriesInPlace() throws Exception {
        Pending job=Pending.create(files,null,"Long recording",Wav.PASTED,Kitten.Model.NANO);
        File checkpoint=new File(job.dir,"v2-0.pcm");
        byte[] pcm=new byte[1+2*Kitten.SAMPLE_RATE*3];
        pcm[0]=48;
        Files.write(checkpoint.toPath(),pcm);
        assertTrue(new File(job.dir,"failed").createNewFile());
        PlaybackService player=Robolectric.buildService(PlaybackService.class).create().get();
        shadowOf(RuntimeEnvironment.getApplication()).setComponentNameAndServiceForBindService(
                new ComponentName(service,PlaybackService.class),player.onBind(new Intent()));
        ActivityController<Reader> activity=Robolectric.buildActivity(Reader.class).setup();
        Reader reader=activity.get();
        assertNull(GenerationService.current);
        LinearLayout queue=ReflectionHelpers.getField(reader,"queue");
        ArrayList<View> found=new ArrayList<>();
        queue.findViewsWithText(found,"Why it stopped",View.FIND_VIEWS_WITH_TEXT);
        found.get(0).performClick();
        AlertDialog dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
        TextView details=dialog.findViewById(android.R.id.message);
        await(()->details.getText().toString().contains("Saved audio"));
        String message=details.getText().toString();
        assertTrue(message.contains("0h 00m 03s"));
        await(()->GenerationService.queue().get(0).live.duration()==3000);
        assertTrue(message.contains("Reason unavailable"));
        assertTrue(message.contains("1 saved phrase") && message.contains("48%"));
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(checkpoint.exists());
        assertFalse(GenerationService.current.failed());
        assertEquals(0,GenerationService.restorePercent);
        service.permits.release();
        service.onStartCommand(null,0,1);
        await(()->GenerationService.queue().isEmpty());
        assertTrue(Library.audio(job.target).exists());
        activity.pause().stop().destroy();
        player.onDestroy();
    }

    @Test public void pauseYieldsToNextAndResumeDoesNotInterruptIt() throws Exception {
        GenerationService.resume(service);
        Pending longJob=add("Long");
        Pending middle=add("Middle");
        Pending shortJob=add("Short");
        service.onStartCommand(null,0,1);
        await(()->service.attempts.size()==1);
        GenerationService.move(shortJob,0);
        assertSame(longJob,GenerationService.current);
        GenerationService.setPaused(service,longJob,true);
        service.permits.release();
        await(()->service.attempts.size()==2);
        assertSame(shortJob,GenerationService.current);
        assertTrue(longJob.paused);
        assertFalse(longJob.failed());
        assertFalse(longJob.output.exists());
        assertFalse(Library.audio(longJob.target).exists());
        assertNull(shadowOf(notifications).getNotification(Library.audio(longJob.target).getName(),21));
        GenerationService.setPaused(service,longJob,false);
        assertSame(shortJob,GenerationService.current);
        service.permits.release(3);
        await(()->GenerationService.queue().isEmpty());
        assertEquals(Arrays.asList("Long","Short","Long","Middle"),service.attempts);
        assertTrue(Library.audio(longJob.target).exists());
        assertTrue(Library.audio(middle.target).exists());
    }

    @Test public void pauseAllAndSortSurviveRestart() throws Exception {
        GenerationService.resume(service);
        Pending first=add("First");
        Pending second=add("Second");
        Pending third=add("Third");
        service.onStartCommand(null,0,1);
        await(()->service.attempts.size()==1);
        GenerationService.setPaused(service,null,true);
        service.permits.release();
        await(()->GenerationService.current==null);
        assertTrue(shadowOf(service).isStoppedBySelf());
        GenerationService.move(third,0);
        ReflectionHelpers.setStaticField(GenerationService.class,"loaded",false);
        GenerationService.resume(service);
        assertNull(GenerationService.current);
        List<Pending> queue=GenerationService.queue();
        assertEquals(3,queue.size());
        assertEquals(third.target,queue.get(0).target);
        assertEquals(first.target,queue.get(1).target);
        assertEquals(second.target,queue.get(2).target);
        for(Pending item:queue) assertTrue(item.paused && !item.failed());
        GenerationService.setPaused(service,null,false);
        service.permits.release(3);
        service.onStartCommand(null,0,2);
        await(()->queue.isEmpty());
        assertEquals(Arrays.asList("First","Third","First","Second"),service.attempts);
    }

    @Test public void unexpectedServiceStopKeepsManualPauses() throws Exception {
        GenerationService.resume(service);
        Pending first=add("First");
        Pending held=add("Held");
        add("Last");
        GenerationService.setPaused(service,held,true);
        service.onStartCommand(null,0,1);
        await(()->service.attempts.size()==1);
        service.onDestroy();
        service=Robolectric.buildService(FakeService.class).create().get();
        service.permits.release(2);
        service.onStartCommand(null,0,2);
        await(()->GenerationService.current==null);
        assertEquals(Arrays.asList("First","Last"),service.attempts);
        assertTrue(Library.audio(first.target).exists());
        assertEquals(1,GenerationService.queue().size());
        Pending paused=GenerationService.queue().get(0);
        assertTrue(paused.paused);
        assertEquals(held.target,paused.target);
        GenerationService.cancel(paused);
        assertTrue(Pending.load(files).isEmpty());
    }

    private static void touch(View handle,int action,float y) {
        MotionEvent event=MotionEvent.obtain(0,0,action,10,y,0);
        assertTrue(handle.dispatchTouchEvent(event));
        event.recycle();
    }

    @Test public void dragAWaitingCardAndPauseFromTheEditor() throws Exception {
        Application app=RuntimeEnvironment.getApplication();
        PlaybackService player=Robolectric.buildService(PlaybackService.class).create().get();
        shadowOf(app).setComponentNameAndServiceForBindService(new ComponentName(app,PlaybackService.class),
                player.onBind(new Intent()));
        ActivityController<Reader> activity=Robolectric.buildActivity(Reader.class).setup();
        Reader reader=activity.get();
        Pending first=add("First");
        Pending second=add("Second");
        Pending third=add("Third");
        LinearLayout queue=ReflectionHelpers.getField(reader,"queue");
        shadowOf(Looper.getMainLooper()).idle();
        ArrayList<View> found=new ArrayList<>();
        queue.findViewsWithText(found,"Reorder Third",View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        View handle=found.get(0);
        touch(handle,MotionEvent.ACTION_DOWN,10);
        touch(handle,MotionEvent.ACTION_MOVE,-1000);
        touch(handle,MotionEvent.ACTION_CANCEL,-1000);
        assertEquals(Arrays.asList(first,second,third),GenerationService.queue());
        touch(handle,MotionEvent.ACTION_DOWN,10);
        touch(handle,MotionEvent.ACTION_MOVE,-1000);
        touch(handle,MotionEvent.ACTION_UP,-1000);
        assertEquals(Arrays.asList(third,first,second),GenerationService.queue());
        assertSame(first,GenerationService.current);
        found.clear();
        queue.findViewsWithText(found,"Pause Third",View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        found.get(0).performClick();
        assertTrue(third.paused);
        service.permits.release(2);
        service.onStartCommand(null,0,1);
        await(()->GenerationService.current==null);
        assertEquals(Arrays.asList("First","Second"),service.attempts);
        GenerationService.cancel(third);
        activity.pause().stop().destroy();
        player.onDestroy();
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
        assertEquals(Speech.Mode.ENGLISH,first.mode);
        assertEquals(0,editor.length());
        assertTrue(add.isEnabled() && mini.isEnabled());
        Intent start=shadowOf(app).getNextStartedService();
        assertEquals(GenerationService.class.getName(),start.getComponent().getClassName());
        service.onStartCommand(start,0,1);
        mini.performClick();
        RadioButton latin=ReflectionHelpers.getField(reader,"latin");
        latin.performClick();
        editor.setText("Second");
        add.performClick();
        await(()->GenerationService.queue().size()==2);
        Pending second=GenerationService.queue().get(1);
        assertEquals(Kitten.Model.MINI,second.model);
        assertEquals(Speech.Mode.LATIN,second.mode);
        RadioButton english=ReflectionHelpers.getField(reader,"english");
        english.performClick();
        editor.setText("Draft");
        service.permits.release(2);
        await(()->GenerationService.queue().isEmpty());
        assertEquals("Draft",editor.getText().toString());
        assertEquals(Arrays.asList(text.trim(),"Second"),service.attempts);
        assertEquals(Kitten.Model.MINI.description(),Library.details(second.target).model);
        assertEquals(Speech.Mode.LATIN,Library.details(second.target).mode);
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

    @Test public void retainLargeDraftAndLanguageOnAppearanceChange() throws Exception {
        Application app=RuntimeEnvironment.getApplication();
        PlaybackService player=Robolectric.buildService(PlaybackService.class).create().get();
        shadowOf(app).setComponentNameAndServiceForBindService(new ComponentName(app,PlaybackService.class),
                player.onBind(new Intent()));
        ActivityController<Reader> activity=Robolectric.buildActivity(Reader.class).setup();
        Reader reader=activity.get();
        assertFalse(reader.latinSelected());
        RadioButton latin=ReflectionHelpers.getField(reader,"latin");
        latin.performClick();
        EditText editor=ReflectionHelpers.getField(reader,"editor");
        String text=String.join("",Collections.nCopies(10000,"Liber "));
        editor.setText(text);
        editor.setSelection(20,50);
        ReflectionHelpers.setField(reader,"editorSource","https://example.org");
        reader.getPreferences(Context.MODE_PRIVATE).edit().putInt("appearance",2).apply();
        activity.recreate();
        Reader night=activity.get();
        assertTrue(night.latinSelected());
        assertTrue((boolean)ReflectionHelpers.getField(night,"dark"));
        EditText restored=ReflectionHelpers.getField(night,"editor");
        assertEquals(text,restored.getText().toString());
        assertEquals(20,restored.getSelectionStart());
        assertEquals(50,restored.getSelectionEnd());
        assertEquals("https://example.org",ReflectionHelpers.getField(night,"editorSource"));
        activity.pause().stop().destroy();
        player.onDestroy();
    }
}
