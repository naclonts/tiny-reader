package app.tinyreader;

import java.io.*;
import java.nio.*;

/** A small window of Tiny Reader's mono, 24 kHz speech, indexed by playback time. */
final class WaveformPeaks {
    static final int STEP=25, RADIUS=1000;
    private static final int RATE=Kitten.SAMPLE_RATE, SAMPLES=STEP*RATE/1000;
    private final int[] peaks=new int[8000/STEP];
    final long start,end;

    WaveformPeaks(int position) {
        start=Math.max(0,position/STEP*STEP-RADIUS-200);
        end=start+peaks.length*STEP;
    }

    // Fetch the next window while the current one still covers the entire view.
    boolean covers(int position,int duration) {
        return start<=Math.max(0,position-RADIUS) && end>=Math.min(duration,(long)position+RADIUS+750);
    }

    void add(long timestampUs,ShortBuffer pcm) {
        int offset=(int)Math.round((timestampUs-start*1000)*RATE/1_000_000.0);
        if(offset<0) {
            if(-offset>=pcm.remaining()) return;
            pcm.position(pcm.position()-offset);
            offset=0;
        }
        while(pcm.hasRemaining() && offset<peaks.length*SAMPLES) {
            int bin=offset/SAMPLES;
            int n=Math.min(pcm.remaining(),SAMPLES-offset%SAMPLES);
            offset+=n;
            int peak=peaks[bin];
            while(n-->0) peak=Math.max(peak,Math.abs((int)pcm.get()));
            peaks[bin]=peak;
        }
    }

    float level(long ms) {
        if(ms<start || ms>=end) return 0;
        // Preserve quiet syllables alongside loud vowels.
        return (float)Math.sqrt(peaks[(int)((ms-start)/STEP)]/32768f);
    }

    void readLive(LiveAudio live,long frames) throws IOException {
        long frame=start*RATE/1000,limit=Math.min(frames,end*RATE/1000);
        short[] samples=new short[RATE];
        while(frame<limit) {
            int n=live.read(frame,samples);
            if(n==0) break;
            add(frame*1_000_000/RATE,ShortBuffer.wrap(samples,0,n));
            frame+=n;
        }
    }

    void readWav(File file) throws IOException {
        // Legacy recordings have a fixed header and may have a transcript after the PCM.
        try(RandomAccessFile in=new RandomAccessFile(file,"r")) {
            in.seek(40);
            long size=Integer.toUnsignedLong(Integer.reverseBytes(in.readInt()));
            long offset=start*RATE*2/1000;
            if(offset>=size) return;
            byte[] bytes=new byte[(int)Math.min(size-offset,peaks.length*SAMPLES*2)];
            in.seek(44+offset);
            in.readFully(bytes);
            add(start*1000,ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer());
        }
    }
}
