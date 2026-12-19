package app.tinyreader;

import org.jsoup.Jsoup;
import org.jsoup.nodes.*;
import org.jsoup.select.NodeVisitor;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import java.util.*;

final class Clean {
    static String web(byte[] html,String url) throws IOException {
        Document doc=Jsoup.parse(new ByteArrayInputStream(html),null,url);
        // HTML treats Latin-1 as Windows-1252, including curly quotes and dashes.
        if(StandardCharsets.ISO_8859_1.equals(doc.charset()))
            doc=Jsoup.parse(new ByteArrayInputStream(html),"windows-1252",url);
        return web(doc);
    }

    private static final Pattern COOKIE_NOTICE=Pattern.compile(
            "we use cookies|accept all cookies|manage cookie preferences",Pattern.CASE_INSENSITIVE);

    static String web(Document doc) {
        doc.select("nav, footer, aside, script, style, form, iframe, noscript, template, svg, button, " +
                "[hidden], [aria-hidden=true], [role=dialog], [role=navigation], [role=banner], " +
                "[class~=(?i)cookie|consent|newsletter|paywall|footnote|advertisement|share-buttons], " +
                "[id~=(?i)cookie|consent|footnote], sup:matches(^\\s*\\[?\\d+\\]?\\s*$), a[href^=#cite_note]").remove();
        Element main = doc.selectFirst("article");
        if (main==null) main=doc.selectFirst("main, [role=main]");
        if (main==null) main=doc.body();
        // Visit each text node once. Older books mix headings with bare prose
        // separated by <br>, while modern articles often nest several blocks.
        StringBuilder text=new StringBuilder();
        main.traverse(new NodeVisitor() {
            final StringBuilder line=new StringBuilder();

            private void flush() {
                if(line.length()==0) return;
                String value=line.toString().trim();
                line.setLength(0);
                if(!value.isEmpty() && !COOKIE_NOTICE.matcher(value).find())
                    text.append(value).append("\n\n");
            }

            public void head(Node node,int depth) {
                if(node instanceof TextNode) line.append(((TextNode)node).text());
                else if(node instanceof Element && (((Element)node).isBlock() || node.normalName().equals("br")))
                    flush();
            }

            public void tail(Node node,int depth) {
                if(depth==0 || (node instanceof Element && ((Element)node).isBlock())) flush();
            }
        });
        return citations(text.toString());
    }

    static String citations(String text) {
        return text.replaceAll("\\s*\\[\\d+(?:\\s*[,–-]\\s*\\d+)*\\]","")
                .replaceAll("(?<=[\\p{L}.,!?])[\u2070¹²³⁴⁵⁶⁷⁸⁹]+","")
                .replaceAll("(?<=[a-z][.,!?])\\d{1,3}(?=\\s|$)","")
                .replaceAll("[ \\t]+"," ").trim();
    }

    // Running titles can alternate between the author and the article name.
    private static String edgeKey(String row) {
        if(row.indexOf(' ')==row.lastIndexOf(' ')) return row;
        return row.replaceFirst("^\\d{1,4}\\s+","# ").replaceFirst("\\s+\\d{1,4}$"," #");
    }

    private static final Pattern PAGE_NUMBER=Pattern.compile(
            "(?i)[–—-]?\\s*(?:page\\s*)?\\d{1,5}(?:\\s*(?:of|/)\\s*\\d+)?\\s*[–—-]?");
    private static final Pattern HEADING=Pattern.compile(
            "(?i)(?:chapter|book|part|volume|liber|caput|pars)\\s+(?:[ivxlcdm]+|\\d+)[.:]?");

    static String pdf(List<String> pages) {
        Map<String,Integer> counts=new HashMap<>();
        List<String[]> lines=new ArrayList<>();
        for(String page:pages) {
            // Ignore folios before identifying running titles. A page number
            // can be above the header or below the footer on its own line.
            String[] rows=page.trim().split("\\r\\n?|\\n");
            int first=rows.length,last=-1;
            for(int i=0;i<rows.length;i++) {
                String row=rows[i].trim();
                if(PAGE_NUMBER.matcher(row).matches()) row="";
                rows[i]=row;
                if(!row.isEmpty()) {
                    first=Math.min(first,i);
                    last=i;
                }
            }
            if(last<0) continue;
            // Don't mistake a repeated line of prose next to a folio for
            // a running title unless there's a gap between it and the body.
            if(first>0 && first<last && !rows[first+1].isEmpty()) first=0;
            if(last<rows.length-1 && last>first && !rows[last-1].isEmpty()) last=rows.length-1;
            rows=Arrays.copyOfRange(rows,first,last+1);
            lines.add(rows);
            Set<String> edges=new HashSet<>();
            edges.add(edgeKey(rows[0]));
            edges.add(edgeKey(rows[rows.length-1]));
            for(String edge:edges) counts.merge(edge,1,Integer::sum);
        }
        StringBuilder text=new StringBuilder();
        boolean afterHeading=false;
        for(String[] rows:lines) {
            // A turn of the page is just another line wrap. Only preserve
            // blank lines between body rows on the same page.
            boolean body=false,paragraph=false;
            for(int i=0;i<rows.length;i++) {
                String row=rows[i];
                if(row.isEmpty()) { paragraph=body; continue; }
                if(i==0 || i==rows.length-1) {
                    String key=edgeKey(row);
                    int threshold=key.equals(row) ? Math.max(2,pages.size()/2) : Math.max(3,pages.size()/3);
                    if(counts.get(key)>=threshold) continue;
                }
                boolean heading=HEADING.matcher(row).matches();
                if(text.length()>0) text.append(paragraph || heading || afterHeading ? "\n\n" : "\n");
                text.append(row);
                body=true;
                paragraph=false;
                afterHeading=heading;
            }
        }
        return citations(text.toString()
                .replaceAll("(?<=\\p{L})[-\\u00ad\\u2010]\\n{1,2}(?=\\p{Ll})","")
                .replace("\u00ad","")
                .replaceAll("(?<!\\n)\\n(?!\\n)"," "));
    }
}
