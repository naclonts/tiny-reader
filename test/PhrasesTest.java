package app.tinyreader;

import java.nio.FloatBuffer;
import java.nio.file.*;
import java.util.*;

public class PhrasesTest {
    private static Pronunciation english;

    private static void check(boolean ok,String message) {
        if(!ok) throw new AssertionError(message);
    }

    private static class Part {
        final long[] tokens;
        final int tail,percent;
        Part(long[] tokens,int tail,int percent) {
            this.tokens=tokens;
            this.tail=tail;
            this.percent=percent;
        }
        long mark() { return tokens[tokens.length-2]; }
    }

    private static List<Part> split(String text,boolean latin,int skip) throws Exception {
        List<Part> parts=new ArrayList<>();
        new Phrases(latin ? null : english,skip,(tokens,first,tail,percent)->{
            check(first==(skip==0 && parts.isEmpty()),"Initial phrase");
            check(tokens.length<=Phrases.LIMIT+2,"Token budget");
            check(tokens[0]==0 && tokens[tokens.length-1]==0,"Sentinels");
            check(tokens[1]>10 && tokens[1]!=16,"Leading word");
            if(!parts.isEmpty()) check(percent>=parts.get(parts.size()-1).percent,"Progress order");
            parts.add(new Part(tokens,tail,percent));
        }).split(latin ? Latin.normalize(text) : Pronunciation.normalize(text));
        if(!parts.isEmpty()) check(parts.get(parts.size()-1).percent==100,"Final progress");
        return parts;
    }

    private static List<Part> split(String text) throws Exception { return split(text,false,0); }

    private static String repeat(String word,int n) {
        return String.join(" ",Collections.nCopies(n,word));
    }

    private static void same(Part a,Part b) {
        check(Arrays.equals(a.tokens,b.tokens) && a.tail==b.tail && a.percent==b.percent,"Different phrase");
    }

    public static void main(String[] args) throws Exception {
        Path assets=Paths.get("build/assets");
        english=new Pronunciation(Files.newInputStream(assets.resolve("words.bin")),Files.readAllBytes(assets.resolve("lts.bin")));
        String longSentence="The king therefore commanded that all those who had sworn allegiance to his father "+
                "should remain faithful to the crown until the end of their days and they asked him why "+
                "their brothers who had served the armies so faithfully could not return to their lands once again.";
        List<Part> whole=split(longSentence);
        check(whole.size()==1 && whole.get(0).tokens.length>180 && whole.get(0).mark()==4,"Long sentence");
        same(whole.get(0),split(longSentence.replace("sworn allegiance","sworn\nallegiance")).get(0));
        check(split("...;\n\n!").isEmpty(),"No speech");
        check(split("Thou shalt wait...").get(0).mark()==10,"Explicit ellipsis");
        List<Part> paragraphs=split("The abbey\r\n \r\nThey live here.");
        check(paragraphs.size()==2 && paragraphs.get(0).tail>=400,"Paragraph pause");
        String start=repeat("book",36);
        String finish=repeat("book",52);
        // A higher priority break wins even when a comma is closer to the cap.
        List<Part> sentence=split(start+". "+start+", "+finish);
        List<Part> clause=split(start+"; "+start+", "+finish);
        List<Part> comma=split(start+", "+start+" and "+finish);
        List<Part> and=split(start+" and "+finish);
        check(sentence.get(0).mark()==4 && sentence.get(0).tail>clause.get(0).tail,"Sentence break");
        check(clause.get(0).mark()==1 && clause.get(0).tail>comma.get(0).tail,"Clause break");
        check(comma.get(0).mark()==3 && comma.get(0).tail>and.get(0).tail,"Comma break");
        check(and.get(0).tokens.length==comma.get(0).tokens.length && and.get(0).tail<60,"Conjunction break");
        List<Part> latin=split(repeat("verbum",25)+" et "+repeat("dominus",40),true,0);
        check(latin.size()>1 && latin.get(0).tokens.length==split(repeat("verbum",25),true,0).get(0).tokens.length,
                "Latin clause");
        String many=repeat("to live",500);
        List<Part> full=split(many);
        List<Part> resumed=split(many,false,2);
        check(full.size()==resumed.size()+2,"Resume count");
        int words=0;
        for(int i=0;i<full.size();i++) {
            Part part=full.get(i);
            if(i>=2) same(part,resumed.get(i-2));
            int count=1;
            for(long token:part.tokens) if(token==16) count++;
            check(count%2==0,"Stranded to");
            words+=count;
        }
        check(words==1000,"Lost or repeated words");
        check(split(repeat("zy",5000).replace(" ","")+" "+longSentence).size()>1,"Oversized PDF word");

        // The first audible sample occurs well before the model's estimated
        // leading padding. Preserve it and cap quiet margins for a continuation.
        float[] wave=new float[30000];
        Arrays.fill(wave,8000,13000,.5f);
        short[] joined=Kitten.join(FloatBuffer.wrap(wave),false,30);
        check(joined.length==5000+70*24 && joined[40*24]>16000,"Quiet margins");
        short[] clipped=Kitten.join(FloatBuffer.wrap(new float[]{1,1,1,1}),false,420);
        check(clipped.length==4+420*24 && clipped[0]==0 && clipped[3]==0,"Fade and pad");
    }
}
