package app.tinyreader;

import android.content.Context;
import android.net.Uri;
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.io.MemoryUsageSetting;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.text.PDFTextStripper;
import org.jsoup.Jsoup;
import java.net.*;
import java.io.*;
import java.util.*;

final class Imports {
    static String link(String url) throws Exception {
        if(!url.contains("://")) url="https://"+url;
        URL target=new URL(url);
        if(!target.getProtocol().equals("https") || target.getHost().isEmpty())
            throw new IOException("Enter an HTTPS link.");
        HttpURLConnection request=(HttpURLConnection)target.openConnection();
        request.setConnectTimeout(10000);
        request.setReadTimeout(15000);
        request.setRequestProperty("Accept","text/html,application/xhtml+xml");
        try {
            String type=request.getContentType();
            if(type==null || !type.contains("html")) throw new IOException("Choose an HTML article or import a PDF file.");
            try(InputStream in=request.getInputStream()) {
                ByteArrayOutputStream data=new ByteArrayOutputStream();
                byte[] block=new byte[8192];
                int n;
                while((n=in.read(block))!=-1) {
                    if(data.size()+n>5000000) throw new IOException("Page exceeds 5 MB.");
                    data.write(block,0,n);
                }
                return Clean.web(Jsoup.parse(new ByteArrayInputStream(data.toByteArray()),null,url));
            }
        } finally { request.disconnect(); }
    }

    static String pdf(Context c,Uri uri) throws Exception {
        PDFBoxResourceLoader.init(c);
        MemoryUsageSetting memory=MemoryUsageSetting.setupMixed(16000000,150000000).setTempDir(c.getCacheDir());
        try(InputStream in=c.getContentResolver().openInputStream(uri);
            PDDocument doc=PDDocument.load(in,memory)) {
            PDFTextStripper stripper=new PDFTextStripper();
            stripper.setSortByPosition(true);
            stripper.setPageEnd("\f");
            return Clean.pdf(Arrays.asList(stripper.getText(doc).split("\f")));
        }
    }
}
