package app.tinyreader;

import android.media.*;
import android.os.Handler;
import java.io.IOException;
import java.util.function.Supplier;

interface LiveTransport {
    int position();
    void seek(int ms);
    void play();
    void pause();
    void release();
}

/** One continuous track for all committed phrases, including those still to come. */
final class LivePlayer implements LiveTransport {
    private static final int RATE=Kitten.SAMPLE_RATE;
    private boolean playing;
    private volatile boolean released;
    private long seekFrame=-1;
    private int position;

    LivePlayer(AudioAttributes attrs,LiveAudio source,Handler main,Runnable onError) {
        this(source,main,onError,()->new Speaker(attrs));
    }

    LivePlayer(LiveAudio source,Handler main,Runnable onError,Supplier<Output> device) {
        new Thread(()->{
            try(Output output=device.get()) {
                stream(output,source);
            } catch(InterruptedException stopped) {
                Thread.currentThread().interrupt();
            } catch(IOException | RuntimeException error) {
                main.post(()->{ if(!released) onError.run(); });
            }
        },"Live playback").start();
    }

    public synchronized int position() { return position; }

    public synchronized void seek(int ms) {
        position=Math.max(0,ms);
        seekFrame=(long)position*RATE/1000;
        notifyAll();
    }

    public synchronized void play() { playing=true; notifyAll(); }
    public synchronized void pause() { playing=false; notifyAll(); }
    public synchronized void release() { released=true; notifyAll(); }

    // All disk and AudioTrack calls stay on the worker, outside the control lock.
    private void stream(Output out,LiveAudio source) throws IOException,InterruptedException {
        short[] samples=new short[RATE/4];
        int offset=0,count=0,head=0;
        long sent=0,heard=0;
        boolean started=false;
        while(true) {
            boolean requested;
            long seek;
            synchronized(this) {
                while(!released && !started && !playing && seekFrame<0) wait();
                if(released) return;
                requested=playing;
                seek=seekFrame;
                seekFrame=-1;
            }
            if(started && (!requested || seek>=0)) {
                out.pause();
                started=false;
            }
            if(seek>=0) {
                out.flush();
                head=out.head();
                sent=heard=seek;
                offset=count=0;
            }
            if(requested && !started) {
                out.play();
                started=true;
            }
            // The hardware head is an unsigned 32-bit counter and wraps on long
            // books. Bookmarks must exclude frames still queued in the speaker.
            int next=out.head();
            heard=Math.min(sent,heard+Integer.toUnsignedLong(next-head));
            head=next;
            synchronized(this) {
                if(seekFrame<0) position=(int)Math.min(Integer.MAX_VALUE,heard*1000/RATE);
                if(!requested || !playing || released || seekFrame>=0) continue;
            }
            if(offset==count) {
                offset=0;
                count=source.read(sent,samples);
                synchronized(this) {
                    if(!playing || released || seekFrame>=0) continue;
                    if(count==0) {
                        // The committed prefix can grow. Keep polling at the same
                        // frame, less often once the device buffer has drained.
                        wait(heard==sent ? 150 : 20);
                        continue;
                    }
                }
            }
            int written=out.write(samples,offset,count-offset);
            if(written<0) throw new IOException("AudioTrack write failed: "+written);
            sent+=written;
            offset+=written;
            if(offset<count) synchronized(this) {
                if(playing && !released && seekFrame<0) wait(20);
            }
        }
    }

    interface Output extends AutoCloseable {
        int head();
        int write(short[] samples,int offset,int count);
        void play();
        void pause();
        void flush();
        void close();
    }

    private static final class Speaker implements Output {
        private final AudioTrack track;

        Speaker(AudioAttributes attrs) {
            int channel=AudioFormat.CHANNEL_OUT_MONO, encoding=AudioFormat.ENCODING_PCM_16BIT;
            int minimum=AudioTrack.getMinBufferSize(RATE,channel,encoding);
            if(minimum<=0) throw new IllegalStateException("Unsupported speech format");
            track=new AudioTrack.Builder().setAudioAttributes(attrs)
                    .setAudioFormat(new AudioFormat.Builder().setEncoding(encoding)
                            .setChannelMask(channel).setSampleRate(RATE).build())
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(Math.max(minimum,2*RATE/5)).build();
        }

        public int head() { return track.getPlaybackHeadPosition(); }
        public int write(short[] data,int offset,int length) {
            return track.write(data,offset,length,AudioTrack.WRITE_NON_BLOCKING);
        }
        public void play() { track.play(); }
        public void pause() { track.pause(); }
        public void flush() { track.flush(); }
        public void close() {
            // Discard queued speech on handoff to the finished recording.
            // A normal stop on a streaming track can drain that audio first.
            try {
                track.pause();
                track.flush();
            } finally { track.release(); }
        }
    }
}
