package app.tinyreader;

import java.io.*;

interface Speech extends AutoCloseable {
    // Saved with the queue request because pronunciation changes can shift
    // phrase boundaries. Pending jobs must resume with their original rules.
    enum Mode {
        ENGLISH("English"), LATIN("Classical Latin"), LEGACY_ENGLISH("English");
        final String label;
        Mode(String label) { this.label=label; }
    }

    String model();
    String voice();
    int sampleRate();
    interface Sink { void write(short[] samples, int percent) throws IOException; }
    void speak(String text, Sink sink) throws Exception;
    default void speakFrom(String text,int completed,Sink sink) throws Exception {
        if(completed!=0) throw new IOException("Model cannot resume");
        speak(text,sink);
    }
}

class Wav {
    static final String PASTED="Pasted text";
    static final String UNKNOWN="Source unavailable";
    private static final int TR01=0x54523031, TR02=0x54523032;

    static void generate(Speech engine, String text, String source, File file, java.util.function.IntConsumer progress) throws Exception {
        try (RandomAccessFile out = new RandomAccessFile(file, "rw")) {
            out.setLength(0);
            out.seek(44);
            engine.speak(Numbers.expand(text), (samples, percent) -> {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                byte[] data = new byte[samples.length*2];
                java.nio.ByteBuffer.wrap(data).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(samples);
                out.write(data);
                progress.accept(percent);
            });
            int size = (int)out.length()-44;
            if (size <= 0) throw new IOException("No words found");
            // A private RIFF chunk keeps text and audio together through rename, deletion and expiry.
            // The first three fields are single lines. The transcript can span many lines.
            String origin=source.replace('\n',' ').replace('\r',' ');
            byte[] details=(engine.model()+"\n"+engine.voice()+"\n"+origin+"\n"+text).getBytes("UTF-8");
            out.writeInt(TR02);
            out.writeInt(Integer.reverseBytes(details.length));
            out.write(details);
            if((details.length & 1)!=0) out.write(0);
            out.seek(0);
            out.writeBytes("RIFF");
            out.writeInt(Integer.reverseBytes((int)out.length()-8));
            out.writeBytes("WAVEfmt ");
            out.writeInt(Integer.reverseBytes(16));
            out.writeInt(Integer.reverseBytes(65537));
            out.writeInt(Integer.reverseBytes(engine.sampleRate()));
            out.writeInt(Integer.reverseBytes(engine.sampleRate()*2));
            out.writeInt(Integer.reverseBytes(0x100002));
            out.writeBytes("data");
            out.writeInt(Integer.reverseBytes(size));
        }
    }

    static final class Details {
        final String model,voice,source,transcript;
        final Speech.Mode mode;
        Details(String model,String voice,String source,String transcript) {
            this(model,voice,source,transcript,Speech.Mode.ENGLISH);
        }
        Details(String model,String voice,String source,String transcript,Speech.Mode mode) {
            this.mode=mode;
            this.model=model;
            this.voice=voice;
            this.source=source;
            this.transcript=transcript;
        }
    }

    // Tiny Reader writes a fixed 44-byte PCM header in every version.
    static long seconds(File file) {
        try(RandomAccessFile in=new RandomAccessFile(file,"r")) {
            in.seek(28);
            int bytesPerSecond=Integer.reverseBytes(in.readInt());
            in.seek(40);
            int bytes=Integer.reverseBytes(in.readInt());
            return bytesPerSecond>0 ? bytes/bytesPerSecond : 0;
        } catch(IOException e) { return 0; }
    }

    static Details details(File file) throws IOException {
        try(RandomAccessFile in=new RandomAccessFile(file,"r")) {
            in.seek(40);
            long end=44L+Integer.toUnsignedLong(Integer.reverseBytes(in.readInt()));
            // Both prior builds shipped only this model and voice.
            if(end==in.length()) return new Details("Kitten TTS 2 Nano · INT8","Otis",UNKNOWN,null);
            in.seek(end);
            int version=in.readInt();
            if(version!=TR01 && version!=TR02) throw new IOException("Unknown recording metadata");
            int length=Integer.reverseBytes(in.readInt());
            if(length<0 || length>in.length()-in.getFilePointer()) throw new IOException("Invalid recording metadata");
            byte[] data=new byte[length];
            in.readFully(data);
            int fields=version==TR02 ? 4 : 3;
            String[] parts=new String(data,"UTF-8").split("\n",fields);
            if(parts.length!=fields) throw new IOException("Incomplete recording metadata");
            return new Details(parts[0],parts[1],version==TR02 ? parts[2] : UNKNOWN,parts[fields-1]);
        }
    }
}
