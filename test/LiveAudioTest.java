package app.tinyreader;

import java.io.*;
import java.nio.file.Files;

public class LiveAudioTest {
    private static void check(boolean value) {
        if(!value) throw new AssertionError();
    }

    public static void main(String[] args) throws Exception {
        File dir=Files.createTempDirectory("live").toFile();
        LiveAudio audio=new LiveAudio(dir);
        short[] samples=new short[8000];
        check(audio.read(0,samples)==0);
        for(int i=0;i<40;i++) {
            try(RandomAccessFile out=new RandomAccessFile(audio.phrase(i),"rw")) {
                out.writeByte(i);
                out.writeShort(Short.reverseBytes((short)(8192+i)));
                out.setLength(1+2*Kitten.SAMPLE_RATE);
            }
            check(audio.read(i*24000L,samples)==0);
            audio.append(i,Kitten.SAMPLE_RATE);
            check(audio.read(i*24000L,samples)==8000 && samples[0]==8192+i);
        }
        check(audio.read(23999,samples)==1 && samples[0]==0);
        check(audio.read(24000,samples)==8000 && samples[0]==8193);
        LiveAudio restored=new LiveAudio(dir);
        restored.restore(40);
        restored.append(0,24000);
        check(restored.duration()==40_000 && restored.frames()==audio.frames());
        WaveformPeaks window=new WaveformPeaks(38000);
        window.readLive(restored,restored.frames());
        check(window.level(38000)>.5f && window.level(38025)==0);
        check(restored.read(40*24000L,samples)==0);
        for(int i=0;i<40;i++) check(audio.phrase(i).delete());
        check(dir.delete());

        // Check long offsets and bookmarks at the growing edge without writing gigabytes.
        LiveAudio book=new LiveAudio(dir);
        for(int i=0;i<7200;i++) book.append(i,Kitten.SAMPLE_RATE*15);
        check(book.frames()>Integer.MAX_VALUE && book.duration()==30*3600_000);
        int[] pos={0},saved={0};
        Playback player=new Playback(book.duration(),()->pos[0],ms->pos[0]=ms,ms->saved[0]=ms,true);
        player.restore(book.duration());
        check(saved[0]==book.duration() && pos[0]==saved[0]);
        player.skip(-Playback.STEP_MS);
        check(player.position()==book.duration()-Playback.STEP_MS);
        player.skip(2*Playback.STEP_MS);
        player.duration+=5000;
        player.skip(Playback.STEP_MS);
        check(player.position()==book.duration()+5000);
    }
}
