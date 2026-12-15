package app.tinyreader;
import java.util.Arrays;
import org.jsoup.Jsoup;

public class Cleanup {
    public static void main(String[] args) {
        if(!Numbers.expand("1,205.03%").equals("one thousand two hundred five point zero three percent")) throw new AssertionError();
        String article=Clean.web(Jsoup.parse("<nav>Subscribe</nav><article><div id=cookies>Accept cookies</div><p>Real text<sup>4</sup> here.[1–3]</p></article>"));
        if(!article.equals("Real text here.")) throw new AssertionError(article);
        String pdf=Clean.pdf(Arrays.asList("Journal\nSome hyphen-\nated words².1\nPage 1 of 2","Journal\nIn 2024 we ran 5 miles.\n2"));
        if(!pdf.equals("Some hyphenated words.\n\nIn 2024 we ran 5 miles.")) throw new AssertionError(pdf);
    }
}
