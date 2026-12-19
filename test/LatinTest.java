package app.tinyreader;

import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

public class LatinTest {
    private static final char[] sounds=new char[256];

    private static void expect(String input,String expected) {
        StringJoiner actual=new StringJoiner(" ");
        Matcher m=Latin.tokens(Latin.normalize(input));
        while(m.find()) {
            String token=m.group();
            if(";:,.!?".contains(token)) actual.add(token);
            else {
                byte[] ids=Latin.lookup(token);
                if(ids.length==0 || ids.length>200) throw new AssertionError("Invalid word length");
                StringBuilder phones=new StringBuilder();
                for(byte id:ids) phones.append(sounds[id&255]);
                actual.add(phones);
            }
        }
        if(!actual.toString().equals(expected)) throw new AssertionError(input+" gave "+actual+", expected "+expected);
    }

    public static void main(String[] args) throws Exception {
        // Decode the actual IDs against the pinned vocabulary shared by both models.
        String vocab=new String(Files.readAllBytes(Paths.get("build/cache/vocab.json")),"UTF-8");
        Matcher entry=Pattern.compile("\"(.)\"\\s*:\\s*(\\d+)").matcher(vocab);
        while(entry.find()) sounds[Integer.parseInt(entry.group(2))]=entry.group(1).charAt(0);
        expect("Veni, vidi, vici!","wˈAni , wˈidi , wˈiki !");
        expect("IVLIVS Cæsar","jˈulɪʊs kˈIsɑɹ");
        expect("VĒNĪ VÆ VŒ","wˈAni wI wY");
        expect("venī ve\u0304ni\u0304","wˈɛni wˈAni");
        expect("gratia lingua sanctus","ɡɹˈɑtɪɑ lˈɪŋɡwɑ sˈɑŋktʊs");
        expect("dominus Aquinas spiritus","dˈɔmɪnʊs ɑkwˈinɑs spˈiɹɪtʊs");
        expect("austrum poëta pax","ˈWstɹʊm pɔˈAtɑ pɑks");
        expect("arma virumque","ˈɑɹmɑ wɪɹˈʊmkwɛ");
        expect("aequitas monachorum","ˈIkwɪtɑs mɔnɑkˈOɹʊm");
        expect("anima aníma","ˈɑnɪmɑ ɑnˈɪmɑ");
        expect("Liber IV & 4","lˈɪbɛɹ kwˈɑttʊɔɹ ɛt kwˈɑttʊɔɹ");
        expect("MCMLIV","mˈillɛ nOŋɡˈɛnti kwiŋkwɑɡˈɪntɑ kwˈɑttʊɔɹ");
        String longWord=String.join("",Collections.nCopies(5000,"x"));
        if(Latin.lookup(longWord).length>200) throw new AssertionError("Unbounded Latin word");
    }
}
