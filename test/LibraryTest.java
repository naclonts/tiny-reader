package app.tinyreader;

import java.io.*;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;

public class LibraryTest {
    static void check(boolean condition) {
        if(!condition) throw new AssertionError();
    }

    static File encoded(File dir) throws IOException {
        File tmp=File.createTempFile("test",".part",dir);
        Files.write(tmp.toPath(),new byte[]{1,2,3});
        return tmp;
    }

    static File only(File dir) {
        File[] entries=Library.scan(dir);
        check(entries.length==1);
        return entries[0];
    }

    public static void main(String[] args) throws Exception {
        File dir=Files.createTempDirectory("reader-test").toFile();
        long old=System.currentTimeMillis()-TimeUnit.DAYS.toMillis(30)-1000;
        String text=String.join("",java.util.Collections.nCopies(65000,"旅\n🌸"));
        Wav.Details details=new Wav.Details("Model","Voice","PDF · résumé.pdf",text);
        File audio=Library.publish(dir,null,encoded(dir),55,details);
        File entry=only(dir);
        long date=entry.lastModified();
        // Before v0.18 the file ended immediately after the transcript.
        try(RandomAccessFile out=new RandomAccessFile(entry,"rw")) {
            out.setLength(out.length()-1);
        }
        check(entry.setLastModified(date));
        check(audio.equals(Library.audio(entry)) && entry.exists() && audio.exists());
        check(audio.setLastModified(old+600000));
        check(only(dir).equals(entry) && audio.exists());
        check(audio.setLastModified(old));
        check(only(dir).equals(entry) && !audio.exists() && Library.canRestore(entry));
        Wav.Details saved=Library.details(entry);
        check(saved.transcript.equals(text) && saved.source.equals(details.source));
        check(saved.model.equals("Model") && saved.voice.equals("Voice"));
        check(saved.mode==Speech.Mode.ENGLISH);
        Wav.Details latin=new Wav.Details("Model","Voice","PDF · Latin","Vēnī, vīdī, vīcī.",Speech.Mode.LATIN);
        check(Library.publish(dir,entry,encoded(dir),57,latin).equals(audio));
        check(Library.details(entry).mode==Speech.Mode.LATIN);
        check(only(dir).equals(entry) && audio.exists() && !Library.expired(audio));
        check(Library.seconds(entry)==57 && entry.lastModified()==date);
        check(Library.delete(entry) && !audio.exists() && !entry.exists());

        File wav=new File(dir,"1-Test.wav");
        Files.copy(new File("build/otis.wav").toPath(),wav.toPath());
        check(only(dir).equals(wav));
        Wav.Details before=Wav.details(wav);
        check(wav.setLastModified(old));
        entry=only(dir);
        check(!wav.exists() && entry.exists() && entry.lastModified()==old);
        check(Library.details(entry).transcript.equals(before.transcript));
        check(Library.details(entry).source.equals(before.source));
        check(Library.delete(entry));
        check(dir.delete());
    }
}
