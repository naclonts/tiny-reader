package app.tinyreader;

import android.os.*;
import java.io.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={34,35},manifest=Config.NONE)
public class LivePlayerTest {
    // Accept at most 10 ms per write. Tests advance the device head separately.
    private static class Speaker implements LivePlayer.Output {
        volatile int head;
        volatile boolean active,closed;
        final BlockingQueue<Integer> chunks=new LinkedBlockingQueue<>();
        public void play() { active=true; }
        public void pause() { active=false; }
        public void flush() { head=-120; } // simulate a wrapping 32-bit counter
        public int head() { return head; }
        public void close() { closed=true; }
        public int write(short[] data,int offset,int length) {
            int n=Math.min(240,length);
            chunks.add((int)data[offset]);
            return n;
        }
        void expect(int value) throws InterruptedException {
            assertEquals(Integer.valueOf(value),chunks.poll(3,TimeUnit.SECONDS));
        }
    }

    private final File dir=RuntimeEnvironment.getApplication().getFilesDir();
    private final LiveAudio source=new LiveAudio(dir);
    private final Handler main=new Handler(Looper.getMainLooper());

    private void append(int index) throws IOException {
        try(DataOutputStream out=new DataOutputStream(new FileOutputStream(new File(dir,"v2-"+index+".pcm")))) {
            out.writeByte(10);
            for(int i=0;i<480;i++) out.writeShort(Short.reverseBytes((short)(480*index+i)));
        }
        source.append(index,480);
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
        while(!condition.getAsBoolean()) {
            if(System.nanoTime()>end) fail("Timed out waiting for playback");
            Thread.sleep(5);
        }
    }

    @Test public void waitsForPhrasesAndSeeksWithinTheCommittedPrefix() throws Exception {
        append(0);
        Speaker out=new Speaker();
        LivePlayer player=new LivePlayer(source,main,()->fail("Playback error"),()->out);
        try {
            player.play();
            out.expect(0);
            out.expect(240);
            assertEquals(0,player.position());
            out.head=480;
            await(()->player.position()==20);
            append(1);
            out.expect(480);
            out.expect(720);
            player.pause();
            await(()->!out.active);
            append(2);
            player.seek(30);
            assertEquals(30,player.position());
            assertTrue(out.chunks.isEmpty());
            player.play();
            out.expect(720);
            out.expect(960);
            out.expect(1200);
            out.head+=240;
            await(()->player.position()==40);
        } finally {
            player.release();
            await(()->out.closed);
        }
    }

    @Test public void deviceFailureClosesTrackAndReportsOnMainThread() throws Exception {
        append(0);
        Speaker broken=new Speaker() {
            public int write(short[] data,int offset,int length) { return -1; }
        };
        boolean[] failed={false};
        LivePlayer player=new LivePlayer(source,main,()->failed[0]=true,()->broken);
        try {
            player.play();
            await(()->broken.closed);
            await(()->{
                Shadows.shadowOf(Looper.getMainLooper()).idle();
                return failed[0];
            });
        } finally { player.release(); }
    }
}
