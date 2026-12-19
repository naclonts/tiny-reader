package app.tinyreader;

import java.io.*;
import java.nio.*;
import java.util.Arrays;

/** Index the committed PCM files by sample offset. Even a long book only
 * needs one long per phrase. The encoder and player never share a cursor. */
final class LiveAudio {
    static final String PREFIX="v2-";
    private final File dir;
    private long[] ends=new long[32];
    private int count;
    private volatile long frames;

    LiveAudio(File dir) { this.dir=dir; }
    File phrase(int index) { return new File(dir,PREFIX+index+".pcm"); }
    long frames() { return frames; }
    int duration() { return (int)Math.min(Integer.MAX_VALUE,frames*1000/Kitten.SAMPLE_RATE); }

    // Replaying the same checkpoints on Retry must not extend the timeline.
    synchronized void append(int index,int samples) {
        long end=(index==0 ? 0 : ends[index-1])+samples;
        if(index<count && ends[index]==end) return;
        if(index==ends.length) ends=Arrays.copyOf(ends,ends.length*2);
        ends[index]=end;
        count=index+1;
        frames=end;
    }

    // Run on the recording worker before encoding a restored queue.
    void restore(int saved) {
        // Publish all offsets together so a saved position is never clamped to
        // a partially indexed book while the app is reopening.
        long[] offsets=new long[Math.max(saved,32)];
        int valid=0;
        long total=0;
        while(valid<saved) {
            long size=phrase(valid).length()-1;
            if(size<=0 || (size&1)!=0 || size>Integer.MAX_VALUE) break;
            total+=size/2;
            offsets[valid++]=total;
        }
        synchronized(this) {
            ends=offsets;
            count=valid;
            frames=total;
        }
    }

    // One read never crosses a phrase boundary. Zero means waiting for the writer.
    int read(long frame,short[] buffer) throws IOException {
        int index,n;
        long start;
        synchronized(this) {
            if(frame>=frames) return 0;
            index=Arrays.binarySearch(ends,0,count,frame);
            index=index<0 ? -index-1 : index+1;
            start=index==0 ? 0 : ends[index-1];
            n=(int)Math.min(buffer.length,ends[index]-frame);
        }
        try(RandomAccessFile input=new RandomAccessFile(phrase(index),"r")) {
            input.seek(1+(frame-start)*2); // Skip the progress byte.
            byte[] data=new byte[2*n];
            input.readFully(data);
            ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(buffer,0,n);
            return n;
        }
    }
}
