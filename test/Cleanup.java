package app.tinyreader;
import java.util.Arrays;
import org.jsoup.Jsoup;

public class Cleanup {
    public static void main(String[] args) throws Exception {
        if(!Numbers.expand("1,205.03%").equals("one thousand two hundred five point zero three percent")) throw new AssertionError();
        String ordinals=Numbers.expand("1st 2nd 3rd 5th 8th 9th 12th 16th 20th 21st 100th");
        if(!ordinals.equals("first second third fifth eighth ninth twelfth sixteenth twentieth twenty first one hundredth"))
            throw new AssertionError(ordinals);
        String references=Numbers.expand("Part IV. Chapter XIX. Volume II. IV drip. I, too. ST II-II.");
        if(!references.equals("Part four. Chapter nineteen. Volume two. IV drip. I, too. ST two two."))
            throw new AssertionError(references);
        String article=Clean.web(Jsoup.parse("<nav>Subscribe</nav><article><div id=cookies>Accept cookies</div><p>Real text<sup>4</sup> here.[1–3]</p></article>"));
        if(!article.equals("Real text here.")) throw new AssertionError(article);
        // Legacy book layout from clerus.org: headings, named anchors and
        // line breaks, with no paragraph tags around the actual chapters.
        String book="<meta charset=iso-8859-1><body><a name=a><center><h1><a href='toc.htm'>Title</a></h1></center>"
                +"Translated edition.<br><br><a name=b><h2>Chapter one</h2>"
                +"First <b>passage</b>.<BR>Here’s the rest&nbsp;— with <i>emphasis</i>.<br><br>"
                +"<h2>Chapter two</h2>Last sentence.<script>ignore()</script>";
        String pagesFromWeb=Clean.web(book.getBytes("windows-1252"),"https://example.org/book.htm?hl=en-US");
        if(!pagesFromWeb.equals("Title\n\nTranslated edition.\n\nChapter one\n\nFirst passage.\n\n"
                +"Here’s the rest — with emphasis.\n\nChapter two\n\nLast sentence."))
            throw new AssertionError(pagesFromWeb);
        String mixed=Clean.web(Jsoup.parse("<main>Outside<article>Before<div>Read <b>this</b> now.</div>"
                +"<blockquote>Start<p>Quoted <a href='/'>text</a>.</p>End</blockquote>"
                +"<ul><li>First<ul><li>Nested</li></ul>After</li></ul>"
                +"<aside>Related</aside><div hidden>Hidden</div><template>Template</template>"
                +"<p>We use cookies</p>Final words</article>Outside</main>"));
        if(!mixed.equals("Before\n\nRead this now.\n\nStart\n\nQuoted text.\n\nEnd\n\nFirst\n\nNested\n\nAfter\n\nFinal words"))
            throw new AssertionError(mixed);
        String pdf=Clean.pdf(Arrays.asList("Journal\nSome hyphen-\nated words².1\nPage 1 of 2","Journal\nIn 2024 we ran 5 miles.\n2"));
        if(!pdf.equals("Some hyphenated words. In 2024 we ran 5 miles.")) throw new AssertionError(pdf);
        String pages=Clean.pdf(Arrays.asList("Author Name 1\nTra\u00ad\ndition,21 and",
                "Author Name 2\nsub\u00adsisted or consump‐\ntion","Author Name 3\nChapter 3"));
        if(!pages.equals("Tradition, and subsisted or consumption\n\nChapter 3")) throw new AssertionError(pages);

        // A page turn, even after an abbreviation or across an empty page,
        // must give the phrase planner the same text as continuous prose.
        String continuous=Clean.pdf(Arrays.asList("The king ordered St.", "John to pro-", "3", "claim the edict."));
        if(!continuous.equals("The king ordered St. John to proclaim the edict.")) throw new AssertionError(continuous);
        // PDFBox's paragraph markers around running titles and page numbers
        // should disappear with them, but gaps within the prose should remain.
        String prose=Clean.pdf(Arrays.asList(
                "1\r\nA medieval reader\r\n\r\nLet those who have\r\nsworn allegiance\r\n   \r\nto the Crown\r\n\r\nPage 1 of 2",
                "2\nA medieval reader\n\nkeep their oath.\n\n\nThen came the king.\n\nPage 2 of 2"));
        if(!prose.equals("Let those who have sworn allegiance\n\nto the Crown keep their oath.\n\nThen came the king."))
            throw new AssertionError(prose);
        String chapters=Clean.pdf(Arrays.asList("Finis.", "LIBER IV\nIn princi\u00ad", "pio erat Verbum."));
        if(!chapters.equals("Finis.\n\nLIBER IV\n\nIn principio erat Verbum.")) throw new AssertionError(chapters);
        String refrain=Clean.pdf(Arrays.asList("One\nand all.\n\nPage 1", "Two\nand all.\n\nPage 2"));
        if(!refrain.equals("One and all. Two and all.")) throw new AssertionError(refrain);
    }
}
