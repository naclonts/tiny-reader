package app.tinyreader;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Matcher;
import static app.tinyreader.Pronunciation.Source.*;

public class PronunciationTest {
    static void check(boolean ok,String label) {
        if(!ok) throw new AssertionError(label);
    }

    static Pronunciation.Result expect(Pronunciation reader,String word,Pronunciation.Source source,int... ending) {
        Pronunciation.Result result=reader.lookup(Pronunciation.normalize(word));
        check(result.source==source,word+" got "+result.source);
        byte[] ids=result.phones;
        check(ids.length>0 && ids.length<=210,word);
        for(int i=0;i<ending.length;i++)
            check((ids[ids.length-ending.length+i]&255)==ending[i],word+" "+Arrays.toString(ids));
        return result;
    }

    public static void main(String[] args) throws Exception {
        Path assets=Paths.get("build/assets");
        Pronunciation reader=new Pronunciation(Files.newInputStream(assets.resolve("words.bin")),
                Files.readAllBytes(assets.resolve("lts.bin")));
        check(Arrays.equals(expect(reader,"meat’s",INFLECTION,61).phones,
                expect(reader,"meats",DICTIONARY).phones),"meat's should sound like meats");
        expect(reader,"Chemnitz’s",INFLECTION,177,68);
        expect(reader,"Luther's",INFLECTION,68);
        expect(reader,"subsisted",INFLECTION,62,177,46);
        expect(reader,"subsided",DICTIONARY);
        expect(reader,"heresies",INFLECTION,68);
        expect(reader,"emphasises",INFLECTION,177,68);
        expect(reader,"Zwingli",PREDICTION);
        expect(reader,"Zwingli’s",PREDICTION,68);
        expect(reader,"Manichean",PREDICTION);
        expect(reader,"Wolfenbüttel",PREDICTION);
        expect(reader,"FBI",LETTERS);
        expect(reader,"PDF",LETTERS);
        expect(reader,"NASA",DICTIONARY);
        expect(reader,"us",DICTIONARY);
        expect(reader,"US",LETTERS);
        check(Arrays.equals(reader.lookup("U.S.").phones,reader.lookup("US").phones),"dotted initials");
        for(String word:new String[]{"cat","speak","phone","now","boy","meat"})
            check(Arrays.equals(reader.predict(word),reader.lookup(word).phones),"tree mapping for "+word);
        check(Pronunciation.normalize("Dr. Smith’s ofﬁce").equals("Dr Smith's office"),"normalization");
        String longWord=String.join("",Collections.nCopies(5000,"zy"));
        expect(reader,longWord,PREDICTION);
        Matcher tokens=Pronunciation.tokens("U.S. meat's.");
        for(String word:new String[]{"U.S.","meat's","."}) check(tokens.find() && tokens.group().equals(word),word);

        if(args.length>0) report(reader,new String(Files.readAllBytes(Paths.get(args[0])),"UTF-8"));
    }

    // Optional local coverage report. Input is UTF-8, with form feeds between PDF pages.
    private static void report(Pronunciation reader,String text) {
        if(text.contains("\f")) text=Clean.pdf(Arrays.asList(text.split("\f")));
        Matcher tokens=Pronunciation.tokens(Pronunciation.normalize(Numbers.expand(text)));
        Map<Pronunciation.Source,Integer> totals=new EnumMap<>(Pronunciation.Source.class);
        Map<String,Integer> predictions=new TreeMap<>(),letters=new TreeMap<>();
        while(tokens.find()) {
            String word=tokens.group();
            if(";:,.!?".contains(word)) continue;
            Pronunciation.Source source=reader.lookup(word).source;
            totals.merge(source,1,Integer::sum);
            if(source==PREDICTION) predictions.merge(word,1,Integer::sum);
            if(source==LETTERS) letters.merge(word,1,Integer::sum);
        }
        System.out.println(totals);
        System.out.println("Predicted "+predictions);
        System.out.println("Spelled "+letters);
    }
}
