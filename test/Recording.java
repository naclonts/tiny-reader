package app.tinyreader;

import java.io.*;
import java.util.Collections;

public class Recording {
    public static void main(String[] args) throws Exception {
        Speech fake=new Speech() {
            public String model() { return "Another model"; }
            public String voice() { return "Different voice"; }
            public int sampleRate() { return 16000; }
            public void speak(String text,Sink sink) throws IOException {
                if(!text.contains("twelve")) throw new AssertionError("Numbers not expanded");
                sink.write(new short[32000],100);
            }
            public void close() {}
        };
        File file=File.createTempFile("recording",".wav");
        try {
            String text="12 birds\n\n"+String.join("",Collections.nCopies(16000,"水é–"));
            Wav.generate(fake,text,file,p->{});
            Wav.Details info=Wav.details(file);
            if(!info.model.equals(fake.model()) || !info.voice.equals(fake.voice()) ||
                    !info.transcript.equals(text) || Wav.seconds(file)!=2) throw new AssertionError();
            try(RandomAccessFile out=new RandomAccessFile(file,"rw")) {
                if((out.length()&1)!=0) throw new AssertionError();
                out.setLength(64044);
                out.seek(4);
                out.writeInt(Integer.reverseBytes(64036));
            }
            Wav.Details legacy=Wav.details(file);
            if(legacy.transcript!=null || !legacy.voice.equals("Otis") || Wav.seconds(file)!=2)
                throw new AssertionError("Legacy recording");
        } finally { file.delete(); }
    }
}
