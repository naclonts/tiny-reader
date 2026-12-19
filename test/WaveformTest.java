package app.tinyreader;

import java.io.*;
import java.nio.*;
import java.nio.file.Files;

public class WaveformTest {
    private static void check(boolean condition) {
        if(!condition) throw new AssertionError();
    }

    public static void main(String[] args) throws Exception {
        WaveformPeaks peaks=new WaveformPeaks(0);
        check(peaks.covers(0,10000) && !peaks.covers(6500,10000));
        check(peaks.covers(6500,7000));
        // An AAC frame can straddle several buckets. Include the negative full-scale sample.
        peaks.add(24958,ShortBuffer.wrap(new short[]{8192,-32768,1}));
        check(peaks.level(0)==0.5f && peaks.level(25)==1 && peaks.level(50)==0);
        check(peaks.level(-1)==0 && peaks.level(peaks.end)==0);

        WaveformPeaks afterSeek=new WaveformPeaks(120_000_007);
        check(afterSeek.covers(120_000_007,150_000_000) && !afterSeek.covers(0,150_000_000));
        afterSeek.add(afterSeek.start*1000-42,ShortBuffer.wrap(new short[]{32767,-8192}));
        check(afterSeek.level(afterSeek.start)==0.5f);

        File wav=Files.createTempFile("peaks",".wav").toFile();
        try {
            try(RandomAccessFile out=new RandomAccessFile(wav,"rw")) {
                out.seek(40);
                out.writeInt(Integer.reverseBytes(2*Kitten.SAMPLE_RATE*5));
                out.seek(44+2*Kitten.SAMPLE_RATE*4);
                out.writeShort(Short.reverseBytes((short)-8192));
                out.seek(44+2*Kitten.SAMPLE_RATE*5);
                out.writeBytes("TR02");
            }
            WaveformPeaks legacy=new WaveformPeaks(4000);
            legacy.readWav(wav);
            check(legacy.level(4000)==0.5f && legacy.level(5000)==0);
        } finally { wav.delete(); }
    }
}
