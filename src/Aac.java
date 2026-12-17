package app.tinyreader;

import android.media.*;
import java.io.*;
import java.nio.*;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/** Feed mono PCM directly to Android's AAC-LC encoder without a temporary WAV. */
final class Aac {
    private final MediaCodec codec;
    private final MediaMuxer muxer;
    private final MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
    private final int rate;
    private final BooleanSupplier cancelled;
    private int track=-1;
    private long samples;
    private boolean ended;
    private long packets,firstTimestamp;

    private Aac(MediaCodec codec,MediaMuxer muxer,int rate,BooleanSupplier cancelled) {
        this.codec=codec;
        this.muxer=muxer;
        this.rate=rate;
        this.cancelled=cancelled;
    }

    static long generate(Speech engine,Pending job,String text,BooleanSupplier cancelled,IntConsumer progress)
            throws Exception {
        job.stage=Failure.Stage.PREPARE;
        int rate=engine.sampleRate();
        MediaFormat format=MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC,rate,1);
        format.setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        format.setInteger(MediaFormat.KEY_BIT_RATE,48000);
        MediaCodec codec=MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        try {
            codec.configure(format,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            MediaMuxer muxer=new MediaMuxer(job.output.getAbsolutePath(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            try {
                Aac writer=new Aac(codec,muxer,rate,cancelled);
                job.render(engine,text,(pcm,percent)->{
                    writer.send(pcm);
                    progress.accept(percent);
                },cancelled);
                job.stage=Failure.Stage.FINALIZE;
                if(writer.samples==0) throw new IOException("No speech");
                writer.send(null);
                if(writer.packets==0) throw new IOException("No encoded audio");
                muxer.stop();
                return writer.samples/rate;
            } finally { muxer.release(); }
        } finally { codec.release(); }
    }

    private void check() {
        if(cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new CancellationException();
    }

    private void send(short[] pcm) throws IOException {
        int offset=0, stalls=0;
        while(pcm==null || offset<pcm.length) {
            check();
            int index=codec.dequeueInputBuffer(10000);
            if(index>=0) {
                long pts=samples*1000000L/rate;
                if(pcm==null) {
                    codec.queueInputBuffer(index,0,0,pts,MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    break;
                }
                ByteBuffer input=codec.getInputBuffer(index);
                input.clear();
                ShortBuffer buffer=input.order(ByteOrder.nativeOrder()).asShortBuffer();
                int n=Math.min(buffer.remaining(),pcm.length-offset);
                if(n==0) throw new IOException("Empty codec input buffer");
                buffer.put(pcm,offset,n);
                codec.queueInputBuffer(index,0,n*2,pts,0);
                offset+=n;
                samples+=n;
                stalls=0;
            } else if(++stalls>500) throw new IOException("AAC input timeout");
            while(drain(0)) check();
        }
        if(pcm==null) {
            stalls=0;
            while(!ended) {
                check();
                if(drain(10000)) stalls=0;
                else if(++stalls>500) throw new IOException("AAC output timeout");
            }
        }
    }

    private boolean drain(long timeout) throws IOException {
        int index=codec.dequeueOutputBuffer(info,timeout);
        if(index==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            track=muxer.addTrack(codec.getOutputFormat());
            muxer.start();
        } else if(index>=0) {
            try {
                if(info.size>0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0) {
                    if(track<0) throw new IOException("Missing AAC format");
                    ByteBuffer data=codec.getOutputBuffer(index);
                    data.position(info.offset);
                    data.limit(info.offset+info.size);
                    if(packets==0) firstTimestamp=info.presentationTimeUs;
                    info.presentationTimeUs-=firstTimestamp;
                    muxer.writeSampleData(track,data,info);
                    packets++;
                }
                ended=(info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;
            } finally { codec.releaseOutputBuffer(index,false); }
        }
        return index!=MediaCodec.INFO_TRY_AGAIN_LATER;
    }
}
