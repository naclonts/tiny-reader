package app.tinyreader;

import java.util.*;
import java.util.regex.*;

/** Bounded lookahead in model tokens, independent of line widths or book length. */
final class Phrases {
    // Both Otis style tables contain 510 rows. Leave space for boundary tokens
    // and keep the worst-case inference and checkpoint size modest on a phone.
    static final int LIMIT=384;
    private static final Pattern PARAGRAPH=Pattern.compile("\\n[ \\t]*+\\n");
    private static final Set<String> CLAUSE=words("and but or nor yet for so because though although while when where "+
            "who which that if unless until before after since therefore whereas whilst lest");
    private static final Set<String> LATIN_CLAUSE=words("et sed aut vel nec neque cum ut quia quoniam si qui quae quod ergo");
    private static final Set<String> KEEP=words("a an the to of by at from into in on for with as and but or nor "+
            "is are was were be been have has had do does did will would should can could may must "+
            "my your his her its our their this that these those i you he she it we they");
    private static final Set<String> LATIN_KEEP=words("et sed aut vel nec neque ad de in per ex cum ab pro");

    private static Set<String> words(String list) {
        return new HashSet<>(Arrays.asList(list.split(" ")));
    }

    interface Output {
        void write(long[] tokens,boolean first,int tailMillis,int percent) throws Exception;
    }

    private static final class Word {
        final byte[] phones;
        final String text;
        int mark,end;
        Word(String text,byte[] phones,int end) {
            this.text=text.toLowerCase(Locale.ROOT);
            this.phones=phones;
            this.end=end;
        }
        // Count a leading space even for the first word, removed on output.
        int size() { return 1+phones.length+(mark==0 ? 0 : 1); }
    }

    private final Pronunciation english;
    private final Output output;
    private final int completed;
    private final List<Word> pending=new ArrayList<>();
    private int length,phrase,size;

    Phrases(Pronunciation english,int completed,Output output) {
        this.english=english;
        this.completed=completed;
        this.output=output;
    }

    void split(String normalized) throws Exception {
        String text=normalized.replace("\r\n","\n").replace('\r','\n').trim();
        length=text.length();
        Matcher breaks=PARAGRAPH.matcher(text);
        int from=0;
        while(breaks.find()) {
            paragraph(text.substring(from,breaks.start()),from,false);
            from=breaks.end();
        }
        paragraph(text.substring(from),from,true);
    }

    private void paragraph(String text,int offset,boolean last) throws Exception {
        Matcher tokens=english==null ? Latin.tokens(text) : Pronunciation.tokens(text);
        Pronunciation.Context context=english==null ? null : english.context(text);
        Word word=null;
        while(tokens.find()) {
            String token=tokens.group();
            Pronunciation.Result result=context==null ? null : context.lookup(tokens);
            int mark=";:,.!?".indexOf(token)+1;
            if(mark!=0) {
                if(word!=null) {
                    // Keep punctuation clusters with their word, including an author's ellipsis.
                    if(mark==4 && word.mark==4) word.mark=10;
                    else if(word.mark<4 || mark>4) word.mark=mark;
                    word.end=offset+tokens.end();
                }
                continue;
            }
            byte[] phones=context==null ? Latin.lookup(token) : result.phones;
            if(phones.length==0) continue;
            if(word!=null) {
                append(word);
                // Get playback started early without interrupting the first sentence.
                if(phrase==0 && word.mark>=4 && size>=50) emit(pending.size(),false,false);
            }
            word=new Word(token,phones,offset+tokens.end());
        }
        if(word!=null) {
            append(word);
            emit(pending.size(),true,last);
        }
    }

    private void append(Word word) throws Exception {
        pending.add(word);
        size+=word.size();
        while(size>LIMIT) emit(boundary(),false,false);
    }

    private int boundary() {
        Set<String> clauses=english==null ? LATIN_CLAUSE : CLAUSE;
        Set<String> keep=english==null ? LATIN_KEEP : KEEP;
        int best=1,score=Integer.MIN_VALUE,used=-1;
        for(int i=0;i<pending.size()-1;i++) {
            Word word=pending.get(i);
            used+=word.size();
            // Prefer complete sentences, then semicolons/colons, commas, and
            // the start of a new clause. Avoid stranding articles and auxiliaries.
            int rank=word.mark>=4 ? 5 : word.mark==3 ? 3 : word.mark>0 ? 4 :
                    keep.contains(word.text) ? 0 : clauses.contains(pending.get(i+1).text) ? 2 : 1;
            // For equivalent breaks aim near 80% to leave a usable tail.
            int value=rank*LIMIT-Math.abs(used-LIMIT*4/5);
            if(used<LIMIT/4 && rank<5) value-=3*LIMIT;
            if(value>score) { score=value; best=i+1; }
        }
        return best;
    }

    private void emit(int count,boolean paragraph,boolean last) throws Exception {
        List<Word> words=pending.subList(0,count);
        int used=0;
        for(Word word:words) used+=word.size();
        if(phrase>=completed) {
            Word end=words.get(count-1);
            // Include Kitten's two zero sentinels. A comma on an unavoidable
            // continuation protects the final consonant without a full stop.
            long[] ids=new long[used+1+(end.mark==0 ? 1 : 0)];
            int at=1;
            for(Word word:words) {
                if(at>1) ids[at++]=16;
                for(byte p:word.phones) ids[at++]=p&255;
                if(word.mark!=0) ids[at++]=word.mark;
            }
            if(end.mark==0) ids[at]=paragraph ? 4 : 3;
            // The next chunk also retains a short guard before its first sound.
            int tail=last ? 100 : paragraph ? 420 : end.mark>=4 ? 260 :
                    end.mark==3 ? 100 : end.mark>0 ? 160 : 30;
            output.write(ids,phrase==0,tail,last ? 100 : (int)(end.end*100L/length));
        }
        phrase++;
        size-=used;
        words.clear();
    }
}
