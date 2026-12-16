package app.tinyreader;

import java.io.*;

interface Speech extends AutoCloseable {
    String model();
    String voice();
    int sampleRate();
    interface Sink { void write(short[] samples, int percent) throws IOException; }
    void speak(String text, Sink sink) throws Exception;
}

class Wav {
    static void generate(Speech engine, String text, File file, java.util.function.IntConsumer progress) throws Exception {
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
            if (size <= 0) throw new IOException("No English words found");
            // A private RIFF chunk keeps text and audio together through rename, deletion and expiry.
            byte[] details=(engine.model()+"\n"+engine.voice()+"\n"+text).getBytes("UTF-8");
            out.writeBytes("TR01");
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
        final String model,voice,transcript;
        Details(String model,String voice,String transcript) {
            this.model=model;
            this.voice=voice;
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
            if(end==in.length()) return new Details("Kitten TTS 2 Nano · INT8","Otis",null);
            in.seek(end);
            if(in.readInt()!=0x54523031) throw new IOException("Unknown recording metadata");
            int length=Integer.reverseBytes(in.readInt());
            if(length<0 || length>200000) throw new IOException("Invalid recording metadata");
            byte[] data=new byte[length];
            in.readFully(data);
            String[] parts=new String(data,"UTF-8").split("\n",3);
            if(parts.length!=3) throw new IOException("Incomplete recording metadata");
            return new Details(parts[0],parts[1],parts[2]);
        }
    }
}
