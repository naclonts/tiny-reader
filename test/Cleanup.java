package app.tinyreader;
import java.util.Arrays;
import org.jsoup.Jsoup;

public class Cleanup {
    public static void main(String[] args) {
        if(!Numbers.expand("1,205.03%").equals("one thousand two hundred five point zero three percent")) throw new AssertionError();
        String ordinals=Numbers.expand("1st 2nd 3rd 5th 8th 9th 12th 16th 20th 21st 100th");
        if(!ordinals.equals("first second third fifth eighth ninth twelfth sixteenth twentieth twenty first one hundredth"))
            throw new AssertionError(ordinals);
        String references=Numbers.expand("Part IV. Chapter XIX. Volume II. IV drip. I, too. ST II-II.");
        if(!references.equals("Part four. Chapter nineteen. Volume two. IV drip. I, too. ST two two."))
            throw new AssertionError(references);
        String article=Clean.web(Jsoup.parse("<nav>Subscribe</nav><article><div id=cookies>Accept cookies</div><p>Real text<sup>4</sup> here.[1–3]</p></article>"));
        if(!article.equals("Real text here.")) throw new AssertionError(article);
        String pdf=Clean.pdf(Arrays.asList("Journal\nSome hyphen-\nated words².1\nPage 1 of 2","Journal\nIn 2024 we ran 5 miles.\n2"));
        if(!pdf.equals("Some hyphenated words.\n\nIn 2024 we ran 5 miles.")) throw new AssertionError(pdf);
        String pages=Clean.pdf(Arrays.asList("Author Name 1\nTra\u00ad\ndition,21 and",
                "Author Name 2\nsub\u00adsisted or consump‐\ntion","Author Name 3\nChapter 3"));
        if(!pages.equals("Tradition, and\n\nsubsisted or consumption\n\nChapter 3")) throw new AssertionError(pages);
    }
}
