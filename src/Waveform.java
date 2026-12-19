package app.tinyreader;

import android.content.Context;
import android.graphics.*;
import android.media.*;
import android.view.*;
import java.io.*;
import java.nio.*;

/** Scroll the recording's actual peaks beneath a fixed playhead. No microphone access. */
final class Waveform extends View {
    private final File audio;
    private final LiveAudio live;
    private final Playback playback;
    private final int played,ahead;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect clip=new Rect();
    private Decoder decoder;

    Waveform(Context context,File audio,LiveAudio live,Playback playback,int played,int ahead) {
        super(context);
        this.audio=audio;
        this.live=live;
        this.playback=playback;
        this.played=played;
        this.ahead=ahead;
        paint.setStrokeCap(Paint.Cap.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    // A card can leave the scroll viewport while the activity stays visible.
    private final ViewTreeObserver.OnScrollChangedListener scroll=()->{
        if(getLocalVisibleRect(clip)) invalidate();
        else stop();
    };

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnScrollChangedListener(scroll);
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if(visible) invalidate();
        else stop();
    }

    @Override protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnScrollChangedListener(scroll);
        stop();
        super.onDetachedFromWindow();
    }

    private void stop() {
        if(decoder!=null) decoder.interrupt();
        decoder=null;
    }

    @Override protected void onDraw(Canvas canvas) {
        if(getWindowVisibility()!=VISIBLE || !getLocalVisibleRect(clip)) {
            stop();
            return;
        }
        int ms;
        try { ms=playback.position(); }
        catch(IllegalStateException released) { stop(); return; }
        if(decoder==null) {
            decoder=new Decoder(audio,live,playback.duration,ms);
            decoder.start();
        } else if(decoder.failed) {
            post(()->setVisibility(GONE));
            return;
        }
        WaveformPeaks peaks=decoder.request(ms);
        float center=getWidth()/2f, y=getHeight()/2f;
        float step=center*WaveformPeaks.STEP/WaveformPeaks.RADIUS;
        paint.setStrokeWidth(step*.62f);
        if(peaks!=null) {
            for(long t=ms/WaveformPeaks.STEP*WaveformPeaks.STEP-WaveformPeaks.RADIUS;
                    t<=ms+(long)WaveformPeaks.RADIUS;t+=WaveformPeaks.STEP) {
                float relative=(float)(t-ms)/WaveformPeaks.RADIUS;
                if(Math.abs(relative)>=1) continue;
                float x=center*(1+relative);
                float h=.5f+y*.85f*peaks.level(t);
                paint.setColor(t<=ms?played:ahead);
                paint.setAlpha((int)((t<=ms?255:155)*Math.min(1f,6f*(1-Math.abs(relative)))));
                canvas.drawLine(x,y-h,x,y+h,paint);
            }
        }
        paint.setColor(played);
        paint.setStrokeWidth(step*.45f);
        canvas.drawLine(center,y*.1f,center,y*1.9f,paint);
        postInvalidateDelayed(40);
    }

    // Only one worker per visible player. Keep the extractor open for long books,
    // sleep between windows, and publish each completed buffer in one assignment.
    private static final class Decoder extends Thread {
        private final File audio;
        private final LiveAudio live;
        private final int duration;
        private long indexed;
        private int position;
        private volatile WaveformPeaks peaks;
        private volatile boolean failed;

        Decoder(File audio,LiveAudio live,int duration,int position) {
            super("Waveform");
            this.audio=audio;
            this.live=live;
            this.duration=duration;
            this.position=position;
        }

        synchronized WaveformPeaks request(int ms) {
            position=ms;
            WaveformPeaks current=peaks;
            if(!covered()) notifyAll();
            return current;
        }

        private boolean covered() {
            if(peaks==null) return false;
            if(live==null) return peaks.covers(position,duration);
            return peaks.covers(position,live.duration()) &&
                    (indexed>=live.frames() || indexed*1000/Kitten.SAMPLE_RATE>=(long)position+WaveformPeaks.RADIUS);
        }

        private synchronized WaveformPeaks next() throws InterruptedException {
            while(covered()) wait();
            return new WaveformPeaks(position);
        }

        @Override public void run() {
            try {
                if(live!=null) {
                    while(!isInterrupted()) {
                        WaveformPeaks window=next();
                        long frames=live.frames();
                        window.readLive(live,frames);
                        synchronized(this) {
                            indexed=frames;
                            peaks=window;
                        }
                    }
                } else if(Library.legacy(audio)) {
                    while(!isInterrupted()) {
                        WaveformPeaks window=next();
                        window.readWav(audio);
                        peaks=window;
                    }
                } else {
                    MediaExtractor in=new MediaExtractor();
                    try {
                        in.setDataSource(audio.getAbsolutePath());
                        in.selectTrack(0);
                        MediaCodec codec=MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
                        try {
                            codec.configure(in.getTrackFormat(0),null,null,0);
                            codec.start();
                            while(!isInterrupted()) {
                                WaveformPeaks window=next();
                                if(peaks!=null) codec.flush();
                                decode(in,codec,window);
                                peaks=window;
                            }
                        } finally { codec.release(); }
                    } finally { in.release(); }
                }
            } catch(InterruptedException dismissed) {
                // Offscreen, paused or replaced.
            } catch(IOException | RuntimeException unavailable) {
                failed=true; // Hide the decoration. Playback is independent.
            }
        }

        private void decode(MediaExtractor in,MediaCodec codec,WaveformPeaks window)
                throws IOException,InterruptedException {
            in.seekTo(window.start*1000,MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
            boolean sentEnd=false;
            int stalls=0;
            while(!isInterrupted()) {
                int input=sentEnd ? -1 : codec.dequeueInputBuffer(0);
                if(input>=0) {
                    long time=in.getSampleTime();
                    int size=time<0 || time>=window.end*1000 ? -1 :
                            in.readSampleData(codec.getInputBuffer(input),0);
                    if(size<0) {
                        codec.queueInputBuffer(input,0,0,window.end*1000,MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        sentEnd=true;
                    } else {
                        codec.queueInputBuffer(input,0,size,time,0);
                        in.advance();
                    }
                }
                int output=codec.dequeueOutputBuffer(info,input<0?5000:0);
                if(output>=0) {
                    try {
                        if(info.size>0 && (info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0) {
                            ByteBuffer data=codec.getOutputBuffer(output);
                            data.position(info.offset);
                            data.limit(info.offset+info.size);
                            window.add(info.presentationTimeUs,data.order(ByteOrder.nativeOrder()).asShortBuffer());
                        }
                    } finally { codec.releaseOutputBuffer(output,false); }
                    if((info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0) return;
                }
                if(input>=0 || output>=0) stalls=0;
                else if(++stalls>200) throw new IOException("Waveform decode timeout");
            }
            throw new InterruptedException();
        }
    }
}
