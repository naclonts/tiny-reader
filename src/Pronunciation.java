package app.tinyreader;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.*;

final class Pronunciation {
    enum Source { DICTIONARY, INFLECTION, PREDICTION, LETTERS }
    static final class Result {
        final Source source;
        final byte[] phones;
        Result(Source source,byte[] phones) { this.source=source; this.phones=phones; }
    }

    private static final Pattern TOKEN=Pattern.compile("(?:[A-Z]\\.){2,}+|[a-zA-Z]++(?:'[a-zA-Z]++)*+|[;:,.!?]");
    private static final Pattern INITIALS=Pattern.compile(
            "US|UN|EU|UK|AI|ITV|ID|TV|PR|CEO|CTO|CFO|CIA|FBI|USA|PDF|URL|DNA|RNA|ISBN|ISSN"
            +"|(?i:https?|www|html)|[BCDFGHJKLMNPQRSTVWXZ]{2,6}");
    private final Map<String,byte[]> words=new HashMap<>(340000);
    private final ByteBuffer trees;

    Pronunciation(InputStream dictionary,byte[] rules) throws IOException {
        trees=ByteBuffer.wrap(rules);
        try(DataInputStream in=new DataInputStream(new BufferedInputStream(dictionary))) {
            int n;
            while((n=in.read())!=-1) {
                byte[] key=new byte[n], value=new byte[in.readUnsignedByte()];
                in.readFully(key);
                in.readFully(value);
                words.put(new String(key,StandardCharsets.UTF_8),value);
            }
        }
    }

    static String normalize(String text) {
        return Normalizer.normalize(text,Normalizer.Form.NFKD)
                .replaceAll("\\p{M}","").replace("\u00ad","").replace("\u200b","")
                .replace('’','\'').replace('‘','\'').replace('ʼ','\'')
                .replace("ø","o").replace("Ø","O").replace("ł","l").replace("Ł","L")
                .replace("ß","ss").replace("æ","ae").replace("Æ","AE")
                .replace("œ","oe").replace("Œ","OE").replace("đ","d").replace("Đ","D")
                .replaceAll("\\b(?i:cf)\\.","compare")
                .replaceAll("\\b(?i:e\\.g)\\.","for example")
                .replaceAll("\\b(?i:i\\.e)\\.","that is")
                .replaceAll("\\bMs\\.(?=\\s+[A-Z])","Miz")
                .replaceAll("\\b(Mr|Mrs|Dr)\\.(?=\\s+[A-Z])","$1")
                .replaceAll("\\bSt\\.(?=\\s+[A-Z])","Saint")
                .replaceAll("\\bvol\\.(?=\\s+\\w)","volume")
                .replaceAll("\\bpp\\.(?=\\s+\\w)","pages");
    }

    static Matcher tokens(String normalized) { return TOKEN.matcher(normalized); }

    private static Set<String> cues(String list) {
        return new HashSet<>(Arrays.asList(list.split(" ")));
    }
    private static final Set<String> VERB_CUES=cues("i you he she it we they who thou ye to will would shall should "+
            "can could may might must do does did don't doesn't didn't can't won't i'll we'll they'll let's");
    private static final Set<String> NOUN_CUES=cues("a an the this that these those my your his her its our their whose "+
            "thy every each another some any no one");
    private static final Set<String> LIVE_NOUNS=cues("music concert show shows event events feed stream broadcast "+
            "performance performances audience television radio video coverage recording wire animals ammunition");
    private static final Set<String> LIVE_VERB_FOLLOWERS=cues("in on at by for with among under as here there together well "+
            "forever and near without through to according");

    Context context(String normalized) { return new Context(normalized); }

    // One context per transcript. Feed it every match, including punctuation,
    // even when skipping saved phrases. Lookahead never moves the caller's cursor.
    final class Context {
        private final Matcher ahead;
        private String previous="", prior="";

        private Context(String text) { ahead=tokens(text); }

        Result lookup(Matcher match) {
            String token=match.group();
            if(";:,.!?".contains(token)) {
                previous=prior="";
                return null;
            }
            String word=token.toLowerCase(Locale.US);
            String form=reading(word,match.end());
            prior=previous;
            previous=word;
            byte[] variant=form==null ? null : words.get("@"+form+":"+word);
            return variant==null ? Pronunciation.this.lookup(token) : new Result(Source.DICTIONARY,variant);
        }

        private String next(int end) {
            return ahead.find(end) && !";:,.!?".contains(ahead.group()) ? ahead.group() : "";
        }

        private String reading(String word,int end) {
            boolean verb=VERB_CUES.contains(previous), noun=NOUN_CUES.contains(previous);
            switch(word) {
                case "to": {
                    String following=next(end);
                    if(following.isEmpty()) return "end";
                    // Check actual phones, e.g. an hour starts with a vowel,
                    // but a university starts with the consonant /j/.
                    for(byte phone:Pronunciation.this.lookup(following).phones) {
                        if((phone&255)==156 || (phone&255)==157) continue; // stress
                        for(byte vowel:words.get("@vowels")) if(phone==vowel) return "vowel";
                        break;
                    }
                    return "weak";
                }
                case "live": {
                    String following=next(end).toLowerCase(Locale.US);
                    if(LIVE_NOUNS.contains(following) ||
                            (previous.equals("it") && prior.matches("watch|watched|saw|see|hear|heard|stream|streamed")))
                        return "noun";
                    if(verb || previous.equals("let") || previous.equals("long")) return "verb";
                    if(noun || previous.matches("is|are|was|were|go|goes|going|went|broadcast|watch|watched|perform|performed|we're|it's"))
                        return "noun";
                    return LIVE_VERB_FOLLOWERS.contains(following) ? "verb" : "noun";
                }
                case "lives":
                    if(noun || previous.matches("save|saved|lost|many|more|human|of")) return "noun";
                    return verb || LIVE_VERB_FOLLOWERS.contains(next(end).toLowerCase(Locale.US)) ? "verb" : "noun";
                case "read": case "reread": {
                    if(previous.matches("had|have|has|was|were|been|already|just|yesterday|he|she|it|i've|we've|they've") ||
                            prior.equals("yesterday")) return "past";
                    for(int i=0;i<3;i++) {
                        String following=next(end);
                        if(following.isEmpty()) break;
                        if(following.equalsIgnoreCase("yesterday")) return "past";
                        end=ahead.end();
                    }
                    return verb || previous.isEmpty() || previous.matches("always|often|usually") ? "base" : null;
                }
                case "lead":
                    if(!verb && (previous.matches("of|molten|heavy|pure") ||
                            next(end).toLowerCase(Locale.US).matches("paint|pipe|pipes|poisoning|pencil|bullets?|ore|metal")))
                        return null;
                    return "verb";
                case "wind": case "tear": case "tears": case "close": {
                    String following=next(end).toLowerCase(Locale.US);
                    if(word.equals("close") && following.equals("to")) return null;
                    return verb || (!noun && (NOUN_CUES.contains(following) || following.equals("up"))) ? "verb" : "noun";
                }
                case "wound":
                    return !noun && next(end).toLowerCase(Locale.US).matches("up|around|through|down|the|his|her|a") ? "past" : "base";
                case "used":
                    return next(end).equalsIgnoreCase("to") ? "past" : "base";
                case "learned":
                    return noun || next(end).toLowerCase(Locale.US).matches("man|men|woman|women|scholars?|doctors?") ? "adj" : null;
                case "bass":
                    return next(end).toLowerCase(Locale.US).matches("guitar|drum|note|voice|player|line|singer") ? "adj" : null;
                case "minute":
                    return next(end).toLowerCase(Locale.US).matches("details?|particles?|differences?|quantities") ? "adj" : null;
                default:
                    return verb ? "verb" : noun ? "noun" : null;
            }
        }
    }

    Result lookup(String token) {
        String word=token.toLowerCase(Locale.US);
        if(token.indexOf('.')>=0 || INITIALS.matcher(token).matches())
            return spell(word);
        byte[] exact=words.get(word);
        if(exact!=null) return new Result(Source.DICTIONARY,exact);
        if(word.endsWith("'s") && word.indexOf('\'')==word.length()-2) {
            Result base=lookup(token.substring(0,token.length()-2));
            return new Result(base.source==Source.DICTIONARY ? Source.INFLECTION : base.source,
                    plural(base.phones));
        }
        // Common British spellings with a US dictionary equivalent.
        if(word.endsWith("isation")) {
            byte[] american=words.get(word.substring(0,word.length()-7)+"ization");
            if(american!=null) return new Result(Source.DICTIONARY,american);
        }
        byte[] derived=inflect(word);
        if(derived!=null) return new Result(Source.INFLECTION,derived);
        if(token.length()<=4 && token.equals(token.toUpperCase(Locale.US))) return spell(word);
        byte[] phones=predict(word.replace("'",""));
        return phones.length==0 ? spell(word) : new Result(Source.PREDICTION,phones);
    }

    private Result spell(String word) {
        ByteArrayOutputStream letters=new ByteArrayOutputStream();
        for(int i=0;i<word.length() && letters.size()<200;i++) {
            byte[] letter=words.get("@"+word.charAt(i));
            if(letter!=null) letters.write(letter,0,letter.length);
        }
        return new Result(Source.LETTERS,letters.toByteArray());
    }

    // Final sounds, not the spelling, determine the suffix. IDs are from the
    // pinned Kitten vocab.json shared by Nano and Mini.
    private static final int P=58,T=62,K=53,F=48,TH=119,S=61,SH=131,CH=133,
            Z=68,ZH=147,J=82,D=46,REDUCED=177,IH=102,NG=112;

    private static byte[] append(byte[] stem,int... suffix) {
        byte[] result=Arrays.copyOf(stem,stem.length+suffix.length);
        for(int i=0;i<suffix.length;i++) result[stem.length+i]=(byte)suffix[i];
        return result;
    }

    private static byte[] plural(byte[] stem) {
        switch(stem[stem.length-1]&255) {
            case S: case SH: case CH: case Z: case ZH: case J: return append(stem,REDUCED,Z);
            case P: case T: case K: case F: case TH: return append(stem,S);
            default: return append(stem,Z);
        }
    }

    private byte[] inflect(String word) {
        int n=word.length();
        if(n<4) return null;
        if(word.endsWith("s") && !word.endsWith("ss")) {
            byte[] stem=null;
            if(word.endsWith("ies")) stem=words.get(word.substring(0,n-3)+"y");
            if(stem==null) stem=words.get(word.substring(0,n-1));
            if(stem==null && word.endsWith("es")) stem=words.get(word.substring(0,n-2));
            if(stem!=null) return plural(stem);
        }
        boolean past=word.endsWith("ed");
        if(!past && !word.endsWith("ing")) return null;
        String root=word.substring(0,n-(past?2:3));
        if(root.length()<2) return null;
        byte[] stem=null;
        if(past && root.endsWith("i")) stem=words.get(root.substring(0,root.length()-1)+"y");
        if(stem==null) stem=words.get(root);
        if(stem==null) stem=words.get(root+"e");
        int last=root.length()-1;
        if(stem==null && root.charAt(last)==root.charAt(last-1)) stem=words.get(root.substring(0,last));
        if(stem==null) return null;
        if(!past) return append(stem,IH,NG);
        switch(stem[stem.length-1]&255) {
            case T: case D: return append(stem,REDUCED,D);
            case P: case K: case F: case TH: case S: case SH: case CH: return append(stem,T);
            default: return append(stem,D);
        }
    }

    // See compile_lts in prepare.py. Each letter starts at its own tree root.
    // A signed displacement selects a neighboring letter, # marks the boundary.
    byte[] predict(String word) {
        String context="00#"+word+"#00";
        ByteArrayOutputStream phones=new ByteArrayOutputStream();
        for(int i=0;i<word.length() && phones.size()<200;i++) {
            int state=trees.getChar(2*(word.charAt(i)-'a'));
            int node=52+6*state;
            while(trees.get(node)!=0) {
                char neighbor=context.charAt(i+3+trees.get(node));
                state=trees.getChar(node+(neighbor==trees.get(node+1)?2:4));
                node=52+6*state;
            }
            phones.write(trees.array(),node+2,trees.get(node+1));
        }
        return phones.toByteArray();
    }
}
