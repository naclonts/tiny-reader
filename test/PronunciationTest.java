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

    // Check every occurrence, including repeated words with different readings.
    static void context(Pronunciation reader,String text,String word,int[]... expected) {
        String normalized=Pronunciation.normalize(text);
        Matcher tokens=Pronunciation.tokens(normalized);
        Pronunciation.Context context=reader.context(normalized);
        int n=0;
        while(tokens.find()) {
            Pronunciation.Result result=context.lookup(tokens);
            if(";:,.!?".contains(tokens.group())) check(result==null,"punctuation");
            if(!tokens.group().equalsIgnoreCase(word)) continue;
            byte[] phones=result.phones;
            int[] actual=new int[phones.length];
            for(int i=0;i<actual.length;i++) actual[i]=phones[i]&255;
            check(n<expected.length && Arrays.equals(expected[n],actual),text+" #"+n+" "+Arrays.toString(actual));
            n++;
        }
        check(n==expected.length,"Missing "+word+" in "+text);
    }

    static void contextualReadings(Pronunciation reader) {
        int[] and={72,56,46}; // ænd, without a stress marker
        context(reader,"And then? Bread and butter, tea and eggs. AND!","and",and,and,and,and);
        int[] verb={54,156,102,64}, adjective={54,156,25,64};
        context(reader,"I live near a live music venue. We watch it live.","live",verb,adjective,adjective);
        context(reader,"Long live the king! Live music for those who live here.","live",verb,adjective,verb);
        context(reader,"People live in Rome. They watched him live. I listen to live music. They live.","live",
                verb,adjective,adjective,verb);
        context(reader,"She lives among those whose lives she saved.","lives",
                new int[]{54,156,102,64,68},new int[]{54,156,25,64,68});
        context(reader,"To live, go to school, to university, to an abbey, to hours of study if you want to.","to",
                new int[]{62,83},new int[]{62,83},new int[]{62,83},new int[]{62,135},new int[]{62,135},new int[]{62,63});
        context(reader,"To, to! To","to",new int[]{62,63},new int[]{62,63},new int[]{62,63});
        context(reader,"I will read what I read yesterday and have read before.","read",
                new int[]{123,156,51,46},new int[]{123,156,86,46},new int[]{123,156,86,46});
        context(reader,"We lead the way past the lead pipes.","lead",new int[]{54,156,51,46},new int[]{54,156,86,46});
        context(reader,"Wind the clock as the wind blows.","wind",new int[]{65,156,25,56,46},new int[]{65,156,102,56,46});
        context(reader,"Close the door to keep the children close.","close",
                new int[]{53,54,156,31,68},new int[]{53,54,156,31,61});
        context(reader,"They record the record.","record",new int[]{123,83,53,156,76,123,46},new int[]{123,156,86,53,83,123,46});
        context(reader,"I use it for personal use.","use",new int[]{52,156,63,68},new int[]{52,156,63,61});
        // Check that pre-upgrade requests can still resume with the exact old IDs.
        expect(reader,"to",DICTIONARY,62,156,63);
        expect(reader,"live",DICTIONARY,54,156,25,64);
    }

    public static void main(String[] args) throws Exception {
        Path assets=Paths.get("build/assets");
        Pronunciation reader=new Pronunciation(Files.newInputStream(assets.resolve("words.bin")),
                Files.readAllBytes(assets.resolve("lts.bin")));
        contextualReadings(reader);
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
        String normalized=Pronunciation.normalize(Numbers.expand(text));
        Matcher tokens=Pronunciation.tokens(normalized);
        Pronunciation.Context context=reader.context(normalized);
        Map<Pronunciation.Source,Integer> totals=new EnumMap<>(Pronunciation.Source.class);
        Map<String,Integer> predictions=new TreeMap<>(),letters=new TreeMap<>();
        while(tokens.find()) {
            String word=tokens.group();
            Pronunciation.Result result=context.lookup(tokens);
            if(result==null) continue;
            Pronunciation.Source source=result.source;
            totals.merge(source,1,Integer::sum);
            if(source==PREDICTION) predictions.merge(word,1,Integer::sum);
            if(source==LETTERS) letters.merge(word,1,Integer::sum);
        }
        System.out.println(totals);
        System.out.println("Predicted "+predictions);
        System.out.println("Spelled "+letters);
    }
}
