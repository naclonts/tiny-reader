package app.tinyreader;

import java.io.*;
import java.nio.channels.FileChannel;

public class Smoke {
    public static void main(String[] args) throws Exception {
        String text="Hello there. I'm Otis. Welcome to Tiny Reader. Paste an article or choose a document, and I'll read it aloud. "
                +"Chemnitz’s account mentions meat’s effects. People subsisted on bread. Zwingli read the PDF.";
        for(Kitten.Model model:Kitten.Model.values()) {
            if(model==Kitten.Model.MINI && !new File("build/assets/"+model.weights).exists()) continue;
            File out=new File(model==Kitten.Model.NANO?"build/otis.wav":"build/mini.wav");
            try(FileInputStream file=new FileInputStream("build/assets/"+model.weights);
                Speech engine=new Kitten(name -> new FileInputStream("build/assets/"+name),model,
                        file.getChannel().map(FileChannel.MapMode.READ_ONLY,0,file.getChannel().size()))) {
                Wav.generate(engine,text,Wav.PASTED,out,System.out::println);
            }
            Wav.Details details=Wav.details(out);
            if(Kitten.Model.forRecording(details.model)!=model || !details.voice.equals("Otis") ||
                    Wav.seconds(out)<2) throw new AssertionError(model);
        }
    }
}
