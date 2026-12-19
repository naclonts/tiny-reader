package app.tinyreader;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.*;

/** Classical Latin approximated with the sounds trained in Otis's English voice. */
final class Latin {
    private static final String SHORT="aeiouy", LONG="āēīōūȳ", ACUTE="áéíóúý", HIATUS="äëïöüÿ";
    private static final String VOWELS=SHORT+LONG+ACUTE+HIATUS;
    private static final Pattern TOKEN=Pattern.compile("[a-z"+LONG+ACUTE+HIATUS+"]++|[;:,.!?]");

    // Vowel lengths often go unmarked in editions. They affect both the vowel
    // sound and the stress on the penult. Keep explicit marks in the input.
    private static final Map<String,String> QUANTITIES=new HashMap<>();
    static {
        String entries="ā ē dē prō sī nōn sē mē tē tū nōs vōs quī quō quā cūr quās quōs " +
                "vērō ergō ipsī ipsō omnēs omnī ūnus ūna ūnum nūllus nātus nāta " +
                "fuērunt erāmus habēre habēmus vidēre vidētis audīre venīre vēnī vīdī vīcī " +
                "dīcō dīcit dīxit dīcere scrībere scrīptum legēbat amō amāre amātus amīcus amīcī " +
                "cicerō iūlius rōma rōmānus rōmānī rōmānum rōmānōrum mīles mīlitēs mūrus cīvis " +
                "dīvīsa partēs trēs canō trōiae prīmus ōrīs fātō lāvīnia lītora poēta " +
                "rēx rēgis rēgnum rēgnī rēgnō rēgna rēgīna imperātor imperātōris pāx pācis pācem " +
                "bellō vīta vītae vītam vēritās vēritātis vēritātem virtūs virtūtis nātūra nātūrae " +
                "ratiō ratiōnis mōtus librī librō librōrum lēx lēgis lēgēs " +
                "māter mātris frāter frātrēs patrēs omnipotēns aetātis animī animō homō hominēs " +
                "deī deō dominī dominō fīlius fīliī fīliō fīlium fīlia fīliae vōx vōcis vōcem " +
                "spīritus spīritū spīrituī sānctus sāncta sānctī sānctō sānctum sānctae sānctīs " +
                "nōmen nōmine nōminis prīncipiō prīncipium lūx lūcis lūcem mundī mundō lūmen " +
                "caelī caelō caelīs saeculōrum saeculī glōria glōriam grātia grātiae stēlla " +
                "grātiārum grātiās plēna tēcum avē marīa marīae iēsūs iēsū chrīstus chrīstī chrīstō " +
                "chrīstum āmēn allelūia vōbīscum nōbīs vōbīs dā pānem tuī cotīdiānum hodiē " +
                "voluntās voluntātem fīat tentātiōnem līberā malō benedīcimus benedīctiō " +
                "miserēre peccātum peccāta peccātōribus ōrā ōrēmus ōrātiō ecclēsia " +
                "ecclēsiae ecclēsiam apostolī fidēs fidēī fidēlēs fidēlibus spēs " +
                "cāritās cāritātis aeternitās salūs salūtis salūtāris dīvīnus dīvīna " +
                "animārum monastērium augustīnus aquīnās benedictī annō diēs diē diēī hōra";
        for(String entry:entries.split(" ")) QUANTITIES.put(plain(entry),entry);
    }

    // Some common inflections carry stress even when the stem is unfamiliar.
    private static final Map<String,String> ENDINGS=new LinkedHashMap<>();
    static {
        String endings="ārum ōrum tātis tātem ātor ātōris ātōrem ātiō ātiōnis ātiōnem ēbant ērunt ābant āvit";
        for(String ending:endings.split(" ")) ENDINGS.put(plain(ending),ending);
    }

    private static String quantities(String key,String token) {
        // A marked text can distinguish, for example, venī (come!) from vēnī (I came).
        for(int i=0;i<token.length();i++) if(LONG.indexOf(token.charAt(i))>=0) return token;
        String marked=QUANTITIES.get(key.replace('j','i'));
        if(marked!=null) return marked;
        for(String ending:ENDINGS.keySet()) {
            int start=key.length()-ending.length();
            if(start>1 && key.endsWith(ending)) return key.substring(0,start)+ENDINGS.get(ending);
        }
        return key;
    }

    private static String plain(String marked) {
        StringBuilder result=new StringBuilder(marked.length());
        for(int i=0;i<marked.length();i++) {
            char c=marked.charAt(i);
            int vowel=VOWELS.indexOf(c);
            result.append(vowel<0 ? c : SHORT.charAt(vowel%6));
        }
        return result.toString();
    }

    private static final String[] DIGITS="nihil ūnus duo trēs quattuor quīnque sex septem octō novem".split(" ");
    private static final String[] TEENS="decem ūndecim duodecim tredecim quattuordecim quīndecim sēdecim septendecim duodēvīgintī ūndēvīgintī".split(" ");
    private static final String[] TENS="x x vīgintī trīgintā quadrāgintā quīnquāgintā sexāgintā septuāgintā octōgintā nōnāgintā".split(" ");
    private static final String[] HUNDREDS="x centum ducentī trecentī quadringentī quīngentī sescentī septingentī octingentī nōngentī".split(" ");
    private static final Pattern NUMBER=Pattern.compile("[0-9]++|\\b[IVXLCDM]{1,15}\\b");
    private static final int[] ROMAN_VALUES={1,5,10,50,100,500,1000};
    private static final Pattern ROMAN=Pattern.compile("M{0,3}(CM|CD|D?C{0,3})(XC|XL|L?X{0,3})(IX|IV|V?I{0,3})");

    private static String cardinal(int n) {
        if(n<10) return DIGITS[n];
        if(n<20) return TEENS[n-10];
        int unit=n<100 ? 10 : n<1000 ? 100 : 1000;
        String head=unit==10 ? TENS[n/10] : unit==100 ? HUNDREDS[n/100] :
                n<2000 ? "mīlle" : DIGITS[n/1000]+" mīlia";
        return n%unit==0 ? head : head+" "+cardinal(n%unit);
    }

    private static String number(String value) {
        if(Character.isDigit(value.charAt(0))) {
            if(value.length()<=4 && !value.startsWith("0")) return cardinal(Integer.parseInt(value));
            StringBuilder digits=new StringBuilder();
            for(int i=0;i<value.length();i++) digits.append(DIGITS[value.charAt(i)-'0']).append(' ');
            return digits.toString();
        }
        if(!ROMAN.matcher(value).matches()) return value;
        int total=0,last=0;
        for(int i=value.length()-1;i>=0;i--) {
            int digit=ROMAN_VALUES["IVXLCDM".indexOf(value.charAt(i))];
            total+=digit<last ? -digit : digit;
            last=digit;
        }
        return cardinal(total);
    }

    static String normalize(String text) {
        String s=Normalizer.normalize(text,Normalizer.Form.NFKD)
                .replaceAll("[\\p{M}&&[^\u0301\u0304\u0308]]","").replace("\u00ad","").replace("\u200b","");
        s=Normalizer.normalize(s,Normalizer.Form.NFC).replaceAll("\\p{M}","");
        Matcher m=NUMBER.matcher(s);
        StringBuffer out=new StringBuffer();
        while(m.find()) m.appendReplacement(out," "+number(m.group())+" ");
        // In inscriptions capital V also serves as the vowel u (IVLIVS).
        String vowels=VOWELS+VOWELS.toUpperCase(Locale.ROOT)+"æÆœŒ";
        return m.appendTail(out).toString().replaceAll("V(?!["+vowels+"])","u")
                .toLowerCase(Locale.ROOT).replace("æ","ae").replace("œ","oe")
                .replace("qv","qu").replace("&"," et ");
    }

    static Matcher tokens(String normalized) { return TOKEN.matcher(normalized); }

    // IDs shared by the two pinned Kitten vocabularies. The voice hasn't
    // learned a trilled r, pure long e/o or a vowel length marker.
    private static final String SOUNDS="ɑɛɪɔʊiAOuIWYbdfhɡjklmnŋpɹstwzˈ";
    private static final int[] IDS={69,86,102,76,135,51,24,31,63,25,39,41,44,46,48,50,92,52,53,54,55,56,112,58,123,61,62,65,68,156};

    static byte[] lookup(String token) {
        String phones=transcribe(token);
        byte[] ids=new byte[phones.length()];
        for(int i=0;i<ids.length;i++) ids[i]=(byte)IDS[SOUNDS.indexOf(phones.charAt(i))];
        return ids;
    }

    private static String transcribe(String token) {
        // Even a malformed PDF token of entirely x's (ks) fits Kitten's phrase budget.
        if(token.length()>99) token=token.substring(0,99);
        String key=plain(token),marked=quantities(key,token);
        StringBuilder phones=new StringBuilder();
        int last=-1,penult=-1,antepenult=-1,accent=-1,cluster=0;
        boolean longVowel=false,heavy=false;
        for(int i=0;i<key.length();i++) {
            char c=key.charAt(i),next=i+1<key.length() ? key.charAt(i+1) : ' ';
            char previous=i==0 ? ' ' : key.charAt(i-1);
            char original=token.charAt(i);
            if(SHORT.indexOf(next)>=0 && original==c) {
                if(c=='i' && (i==0 || SHORT.indexOf(previous)>=0)) c='j';
                if(c=='u' && (i==0 || (previous=='g' && i>=2 && key.charAt(i-2)=='n'))) c='v';
            }
            if(SHORT.indexOf(c)>=0) {
                antepenult=penult;
                penult=last;
                last=phones.length();
                heavy=longVowel || cluster>=2;
                cluster=0;
                if(ACUTE.indexOf(original)>=0) accent=last;
                longVowel=LONG.indexOf(marked.charAt(i))>=0;
                if(!longVowel && ((c=='a' && (next=='e'||next=='u')) || (c=='o' && next=='e'))
                        && token.charAt(i+1)==next && marked.charAt(i+1)==next) {
                    phones.append(c=='o' ? 'Y' : next=='e' ? 'I' : 'W');
                    longVowel=true;
                    i++;
                } else phones.append((longVowel ? "ɑAiOui" : "ɑɛɪɔʊɪ").charAt(SHORT.indexOf(c)));
                continue;
            }
            // A stop followed by l or r can start the next syllable together.
            if(!("bcdfgpt".indexOf(previous)>=0 && (c=='l'||c=='r'))) cluster++;
            if(c=='x'||c=='z') cluster++;
            switch(c) {
                case 'c': case 'k': case 'q': phones.append('k'); break;
                case 'g': phones.append(next=='n' ? 'ŋ' : 'ɡ'); break;
                case 'n': phones.append("cgkq".indexOf(next)>=0 ? 'ŋ' : 'n'); break;
                case 'r': phones.append('ɹ'); break;
                case 'v': phones.append('w'); break;
                case 'x': phones.append("ks"); break;
                case 'b': phones.append(next=='s'||next=='t' ? 'p' : 'b'); break;
                default: phones.append(c);
            }
            if(c=='q' && next=='u') { phones.append('w'); i++; }
            if(next=='h' && "cpt".indexOf(c)>=0) i++;
        }
        if(accent>=0) phones.insert(accent,'ˈ');
        else if(penult>=0) phones.insert(antepenult<0 || heavy ? penult : antepenult,'ˈ');
        return phones.toString();
    }
}
