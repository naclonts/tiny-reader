package app.tinyreader;

import org.jsoup.nodes.*;
import java.util.*;

final class Clean {
    static String web(Document doc) {
        doc.select("header nav, nav, footer, aside, script, style, form, iframe, noscript, svg, button, " +
                "[hidden], [aria-hidden=true], [role=dialog], [role=navigation], [role=banner], " +
                "[class~=(?i)cookie|consent|newsletter|paywall|footnote|advertisement|share-buttons], " +
                "[id~=(?i)cookie|consent|footnote], sup:matches(^\\s*\\[?\\d+\\]?\\s*$), a[href^=#cite_note]").remove();
        Element main = doc.selectFirst("article");
        if (main==null) main=doc.selectFirst("main, [role=main]");
        if (main==null) main=doc.body();
        StringBuilder text = new StringBuilder();
        for (Element e : main.select("h1,h2,h3,h4,p,li,blockquote")) {
            if (e.select("p,li").size() > (e.is("p,li") ? 1 : 0)) continue;
            String s=e.text();
            if (!s.matches("(?i).*(we use cookies|accept all cookies|manage cookie preferences).*"))
                text.append(s).append("\n\n");
        }
        return citations(text.length()==0 ? main.text() : text.toString());
    }

    static String citations(String text) {
        return text.replaceAll("\\s*\\[\\d+(?:\\s*[,–-]\\s*\\d+)*\\]","")
                .replaceAll("(?<=[\\p{L}.,!?])[\u2070¹²³⁴⁵⁶⁷⁸⁹]+","")
                .replaceAll("(?<=[a-z][.!?])\\d{1,3}(?=\\s|$)","")
                .replaceAll("[ \\t]+"," ").trim();
    }

    static String pdf(List<String> pages) {
        Map<String,Integer> counts=new HashMap<>();
        List<String[]> lines=new ArrayList<>();
        for(String page:pages) {
            String[] rows=page.trim().split("[ \\t]*[\\r\\n]+[ \\t]*");
            lines.add(rows);
            Set<String> edges=new HashSet<>();
            edges.add(rows[0]);
            edges.add(rows[rows.length-1]);
            for(String edge:edges) counts.merge(edge,1,Integer::sum);
        }
        StringBuilder text=new StringBuilder();
        for(String[] rows:lines) {
            for(int i=0;i<rows.length;i++) {
                String row=rows[i];
                if ((i==0 || i==rows.length-1) && counts.get(row)>=Math.max(2,pages.size()/2)) continue;
                if(row.matches("(?i)[–—-]?\\s*(?:page\\s*)?\\d{1,5}(?:\\s*(?:of|/)\\s*\\d+)?\\s*[–—-]?")) continue;
                text.append(row).append('\n');
            }
            text.append('\n');
        }
        return citations(text.toString().replaceAll("(?<=[a-z])-\\n(?=[a-z])","")
                .replaceAll("(?<!\\n)\\n(?!\\n)"," "));
    }
}
