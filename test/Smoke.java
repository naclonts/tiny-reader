package app.tinyreader;

import java.io.*;
import java.nio.channels.FileChannel;

public class Smoke {
    public static void main(String[] args) throws Exception {
        String text="Hello there. I'm Otis. Welcome to Tiny Reader. Paste an article or choose a document, and I'll read it aloud. "
                +"I live near a theater that plays live music. Chemnitz’s account mentions meat’s effects. People subsisted on bread. Zwingli read the PDF.";
        for(Kitten.Model model:Kitten.Model.values()) {
            File out=new File(model==Kitten.Model.NANO?"build/otis.wav":"build/mini.wav");
            try(FileInputStream file=new FileInputStream("build/assets/"+model.weights);
                Speech engine=new Kitten(name -> new FileInputStream("build/assets/"+name),model,
                        file.getChannel().map(FileChannel.MapMode.READ_ONLY,0,file.getChannel().size()))) {
                Wav.generate(engine,text,Wav.PASTED,out,System.out::println);
            }
            try(FileInputStream file=new FileInputStream("build/assets/"+model.weights);
                Speech latin=new Kitten(name -> new FileInputStream("build/assets/"+name),model,
                        file.getChannel().map(FileChannel.MapMode.READ_ONLY,0,file.getChannel().size()),Speech.Mode.LATIN)) {
                long[] energy={0};
                latin.speak("In principio erat Verbum, et Verbum erat apud Deum.",(pcm,percent)->{
                    for(short sample:pcm) energy[0]+=Math.abs((int)sample);
                });
                if(energy[0]==0) throw new AssertionError("Silent Latin on "+model);
            }
            Wav.Details details=Wav.details(out);
            if(Kitten.Model.forRecording(details.model)!=model || !details.voice.equals("Otis") ||
                    Wav.seconds(out)<2) throw new AssertionError(model);
        }
    }
}
