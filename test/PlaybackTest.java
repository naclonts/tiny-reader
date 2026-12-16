package app.tinyreader;

import java.io.File;
import java.nio.file.Files;
import java.util.*;

public class PlaybackTest {
    private static void check(boolean ok) {
        if(!ok) throw new AssertionError();
    }

    private static class Player {
        final List<Integer> seeks=new ArrayList<>();
        final Playback playback;
        int current;

        Player(Map<String,Integer> saved,File audio) {
            String key=Playback.key(audio);
            playback=new Playback(90_000,()->current,seeks::add,ms->{
                if(ms==0) saved.remove(key);
                else saved.put(key,ms);
            });
            playback.restore(saved.getOrDefault(key,0));
        }

        void completeSeek() {
            current=seeks.get(seeks.size()-1);
            playback.seekComplete();
        }
    }

    public static void main(String[] args) throws Exception {
        Map<String,Integer> saved=new HashMap<>();
        File dir=Files.createTempDirectory("playback").toFile();
        File a=new File(dir,"1-Test.m4a"), b=new File(dir,"2-Test.wav");
        check(a.createNewFile() && b.createNewFile());
        Player first=new Player(saved,a);
        check(first.seeks.isEmpty());
        first.current=23_456;
        first.playback.save();
        Player other=new Player(saved,b);
        check(other.seeks.isEmpty());
        other.playback.seek(71_234);
        other.playback.save(); // Switch while the seek is still in flight.

        Player resumed=new Player(saved,a);
        check(resumed.seeks.equals(Arrays.asList(23_456)));
        resumed.playback.skip(Playback.STEP_MS);
        resumed.playback.skip(Playback.STEP_MS);
        check(resumed.playback.position()==53_456 && resumed.seeks.size()==1);
        resumed.completeSeek();
        check(resumed.seeks.equals(Arrays.asList(23_456,53_456)));
        resumed.completeSeek();
        resumed.playback.skip(-Playback.STEP_MS);
        resumed.completeSeek();
        check(resumed.current==38_456);
        resumed.playback.seek(600);
        resumed.completeSeek();
        resumed.playback.skip(-Playback.STEP_MS);
        check(resumed.playback.position()==0 && !saved.containsKey(Playback.key(a)));

        Player second=new Player(saved,b);
        check(second.playback.position()==71_234);
        second.completeSeek();
        second.playback.skip(Playback.STEP_MS);
        second.playback.skip(Playback.STEP_MS);
        check(second.playback.position()==90_000);
        second.completeSeek();
        second.completeSeek();
        check(second.current==90_000 && saved.isEmpty());
        second.playback.seek(Long.MAX_VALUE);
        check(second.playback.position()==90_000);

        saved.put(Playback.key(a),99_000);
        check(new Player(saved,a).seeks.isEmpty() && saved.isEmpty());
        saved.put(Playback.key(a),5000);
        check(a.setLastModified(a.lastModified()+60_000));
        check(new Player(saved,a).seeks.isEmpty());
        check(Playback.time(0).equals("0:00"));
        check(Playback.time(71_234).equals("1:11"));
        check(Playback.time(3_723_456).equals("1:02:03"));
        check(a.delete() && b.delete() && dir.delete());
    }
}
