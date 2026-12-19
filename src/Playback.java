package app.tinyreader;

import java.io.File;
import java.util.Locale;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

/** One player, with its own seek queue and persistent bookmark. */
final class Playback {
    static final int STEP_MS=15_000;
    int duration;
    private final boolean growing;
    private final IntSupplier current;
    private final IntConsumer seekPlayer,store;
    private int inFlight=-1, target=-1;

    Playback(int duration,IntSupplier current,IntConsumer seekPlayer,IntConsumer store) {
        this(duration,current,seekPlayer,store,false);
    }

    Playback(int duration,IntSupplier current,IntConsumer seekPlayer,IntConsumer store,boolean growing) {
        this.growing=growing;
        this.duration=Math.max(0,duration);
        this.current=current;
        this.seekPlayer=seekPlayer;
        this.store=store;
    }

    // Regeneration can replace audio at the same path with different timing.
    static String key(File audio) {
        return audio.getName()+":"+audio.lastModified();
    }

    static String time(int millis) {
        int seconds=Math.max(0,millis)/1000;
        if(seconds<3600) return String.format(Locale.US,"%d:%02d",seconds/60,seconds%60);
        return String.format(Locale.US,"%d:%02d:%02d",seconds/3600,seconds/60%60,seconds%60);
    }

    int position() {
        return target>=0 ? target : Math.max(0,current.getAsInt());
    }

    void save() {
        int ms=position();
        store.accept(growing || ms<duration ? ms : 0);
    }

    void restore(int ms) {
        if(ms>0 && (growing || ms<duration)) seek(ms);
        else if(ms!=0) store.accept(0);
    }

    void skip(int delta) { seek((long)position()+delta); }

    void seek(long ms) {
        target=(int)Math.max(0,Math.min(ms,duration));
        save();
        if(growing) {
            // PCM seeks are immediate. The available end is a valid bookmark.
            seekPlayer.accept(target);
            target=-1;
        } else if(inFlight<0) sendSeek();
    }

    // MediaPlayer seeks asynchronously. Accumulate rapid taps against the
    // requested position and submit only the newest target after each callback.
    private void sendSeek() {
        inFlight=target;
        seekPlayer.accept(target);
    }

    void seekComplete() {
        if(inFlight!=target) sendSeek();
        else inFlight=target=-1;
    }
}
