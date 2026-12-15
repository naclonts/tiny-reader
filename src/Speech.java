package app.tinyreader;

import java.io.*;

interface Speech extends AutoCloseable {
    int sampleRate();
    interface Sink { void write(short[] samples, int percent) throws IOException; }
    void speak(String text, Sink sink) throws Exception;
}

class Wav {
    static void generate(Speech engine, String text, File file, java.util.function.IntConsumer progress) throws Exception {
        try (RandomAccessFile out = new RandomAccessFile(file, "rw")) {
            out.setLength(0);
            out.seek(44);
            engine.speak(text, (samples, percent) -> {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                byte[] data = new byte[samples.length*2];
                java.nio.ByteBuffer.wrap(data).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(samples);
                out.write(data);
                progress.accept(percent);
            });
            int size = (int)out.length()-44;
            if (size <= 0) throw new IOException("No English words found");
            out.seek(0);
            out.writeBytes("RIFF");
            out.writeInt(Integer.reverseBytes(size+36));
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
}
