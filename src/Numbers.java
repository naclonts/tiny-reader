package app.tinyreader;
import java.util.regex.*;

final class Numbers {
    private static final String[] SMALL=("zero one two three four five six seven eight nine ten eleven twelve "+
        "thirteen fourteen fifteen sixteen seventeen eighteen nineteen").split(" ");
    private static final String[] TENS="zero ten twenty thirty forty fifty sixty seventy eighty ninety".split(" ");

    private static String whole(long n) {
        if(n<20) return SMALL[(int)n];
        if(n<100) return TENS[(int)n/10]+remainder(n%10);
        if(n<1000) return whole(n/100)+" hundred"+remainder(n%100);
        if(n<1000000) return whole(n/1000)+" thousand"+remainder(n%1000);
        if(n<1000000000) return whole(n/1000000)+" million"+remainder(n%1000000);
        return whole(n/1000000000)+" billion"+remainder(n%1000000000);
    }
    private static String remainder(long n) { return n==0?"":" "+whole(n); }

    private static String ordinal(String cardinal) {
        int start=cardinal.lastIndexOf(' ')+1;
        String last=cardinal.substring(start);
        switch(last) {
            case "one": last="first"; break;
            case "two": last="second"; break;
            case "three": last="third"; break;
            case "five": last="fifth"; break;
            case "eight": last="eighth"; break;
            case "nine": last="ninth"; break;
            case "twelve": last="twelfth"; break;
            default: last=last.replaceFirst("y$","ie")+"th";
        }
        return cardinal.substring(0,start)+last;
    }

    private static String romanNumber(String roman) {
        if(!roman.matches("X{0,3}(?:IV|IX|V?I{0,3})")) return roman;
        int value=0,previous=0;
        for(int i=roman.length()-1;i>=0;i--) {
            int digit=roman.charAt(i)=='X'?10:roman.charAt(i)=='V'?5:1;
            value+=digit<previous ? -digit : digit;
            previous=digit;
        }
        return whole(value);
    }

    // Restrict Roman numerals to titles, numbered references and pairs.
    // In ordinary prose IV and VI can also be initials or medical terms.
    private static String romanReferences(String text) {
        Matcher m=Pattern.compile("\\b(Part |Book |Volume |Chapter |Act |Section )?([IVX]+)(?:[-–]([IVX]+))?\\b").matcher(text);
        Matcher citation=Pattern.compile(",\\s+(?:\\d|no\\.)").matcher(text);
        StringBuffer out=new StringBuffer();
        while(m.find()) {
            String label=m.group(1), first=m.group(2), second=m.group(3);
            if(label==null && second==null && (first.length()<2 || !citation.region(m.end(),text.length()).lookingAt()))
                continue;
            String spoken=(label==null?"":label)+romanNumber(first);
            if(second!=null) spoken+=" "+romanNumber(second);
            m.appendReplacement(out,spoken);
        }
        return m.appendTail(out).toString();
    }

    static String expand(String text) {
        text=romanReferences(text);
        Matcher m=Pattern.compile("([0-9]+(?:\\.[0-9]+)?)(st\\b|nd\\b|rd\\b|th\\b)?").matcher(text.replaceAll("(?<=\\d),(?=\\d{3}\\b)","")
                .replace("%"," percent ").replace("&"," and "));
        StringBuffer out=new StringBuffer();
        while(m.find()) {
            String[] parts=m.group(1).split("\\.");
            StringBuilder spoken=new StringBuilder();
            if(parts[0].length()>12 || parts[0].startsWith("0")) digits(spoken,parts[0]);
            else spoken.append(whole(Long.parseLong(parts[0])));
            if(parts.length>1) digits(spoken.append(" point"),parts[1]);
            if(m.group(2)!=null) {
                if(parts.length==1 && parts[0].length()<=12 && !parts[0].startsWith("0"))
                    spoken=new StringBuilder(ordinal(spoken.toString()));
                else spoken.append(" ").append(m.group(2));
            }
            m.appendReplacement(out," "+spoken+" ");
        }
        return m.appendTail(out).toString().trim().replaceAll(" +"," ");
    }
    private static void digits(StringBuilder out,String s) {
        for(char c:s.toCharArray()) out.append(' ').append(SMALL[c-'0']);
    }
}
