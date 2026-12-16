package app.tinyreader;
import java.io.*;
public class Smoke {
    public static void main(String[] args) throws Exception {
        try (Speech engine = new Kitten(name -> new FileInputStream("build/assets/"+name))) {
            Wav.generate(engine,"Hello there. I'm Otis. Welcome to Tiny Reader. Paste an article or choose a document, and I'll read it aloud.",Wav.PASTED,new File("build/otis.wav"),System.out::println);
        }
    }
}
