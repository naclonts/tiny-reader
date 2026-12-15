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

    static String expand(String text) {
        Matcher m=Pattern.compile("[0-9]+(?:\\.[0-9]+)?").matcher(text.replaceAll("(?<=\\d),(?=\\d{3}\\b)","")
                .replace("%"," percent ").replace("&"," and "));
        StringBuffer out=new StringBuffer();
        while(m.find()) {
            String[] parts=m.group().split("\\.");
            StringBuilder spoken=new StringBuilder();
            if(parts[0].length()>12 || parts[0].startsWith("0")) digits(spoken,parts[0]);
            else spoken.append(whole(Long.parseLong(parts[0])));
            if(parts.length>1) digits(spoken.append(" point"),parts[1]);
            m.appendReplacement(out," "+spoken+" ");
        }
        return m.appendTail(out).toString().trim().replaceAll(" +"," ");
    }
    private static void digits(StringBuilder out,String s) {
        for(char c:s.toCharArray()) out.append(' ').append(SMALL[c-'0']);
    }
}
