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
            String text="12 birds\n\n"+String.join("",Collections.nCopies(65000,"水é–"));
            for(String source:new String[]{Wav.PASTED,"https://example.com/news?item=3&lang=en#page",
                    "PDF · Réunion 会议.pdf","PDF · Filename unavailable"}) {
                Wav.generate(fake,text,source,file,p->{});
                Wav.Details info=Wav.details(file);
                if(!info.model.equals(fake.model()) || !info.voice.equals(fake.voice()) ||
                        !info.source.equals(source) || !info.transcript.equals(text) || Wav.seconds(file)!=2)
                    throw new AssertionError(source);
            }
            // Recreate the v0.3 metadata with a multiline transcript, including a URL.
            String transcript="https://example.com/\nThis line is still transcript text.";
            byte[] old=("Model\nVoice\n"+transcript).getBytes("UTF-8");
            try(RandomAccessFile out=new RandomAccessFile(file,"rw")) {
                out.setLength(64044);
                out.seek(64044);
                out.writeBytes("TR01");
                out.writeInt(Integer.reverseBytes(old.length));
                out.write(old);
                if((old.length&1)!=0) out.write(0);
                out.seek(4);
                out.writeInt(Integer.reverseBytes((int)out.length()-8));
            }
            Wav.Details prior=Wav.details(file);
            if(!prior.source.equals(Wav.UNKNOWN) || !prior.transcript.equals(transcript))
                throw new AssertionError("v0.3 transcript");
            try(RandomAccessFile out=new RandomAccessFile(file,"rw")) {
                if((out.length()&1)!=0) throw new AssertionError();
                out.setLength(64044);
                out.seek(4);
                out.writeInt(Integer.reverseBytes(64036));
            }
            Wav.Details legacy=Wav.details(file);
            if(!legacy.source.equals(Wav.UNKNOWN) || legacy.transcript!=null || !legacy.voice.equals("Otis") || Wav.seconds(file)!=2)
                throw new AssertionError("Legacy recording");
        } finally { file.delete(); }
    }
}
