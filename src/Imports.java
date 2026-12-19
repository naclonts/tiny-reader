package app.tinyreader;

import android.content.Context;
import android.net.Uri;
import android.database.Cursor;
import android.provider.OpenableColumns;
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.io.MemoryUsageSetting;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.text.PDFTextStripper;
import java.net.*;
import java.io.*;
import java.util.*;

final class Imports {
    final String text,source;

    Imports(String text,String source) {
        this.text=text;
        this.source=source;
    }

    static Imports link(String url) throws Exception {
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
                String text=Clean.web(data.toByteArray(),url);
                // Preserve the original address even when the server redirects.
                return new Imports(text,target.toExternalForm());
            }
        } finally { request.disconnect(); }
    }

    static String pdfSource(Context c,Uri uri) {
        String column=OpenableColumns.DISPLAY_NAME;
        try(Cursor cursor=c.getContentResolver().query(uri,new String[]{column},null,null,null)) {
            if(cursor!=null && cursor.moveToFirst()) {
                int index=cursor.getColumnIndex(column);
                String name=index<0 ? null : cursor.getString(index);
                if(name!=null && !name.trim().isEmpty()) return "PDF · "+name;
            }
        } catch(RuntimeException ignored) {
            // Some document providers allow reading but don't expose a name.
        }
        return "PDF · Filename unavailable";
    }

    static Imports pdf(Context c,Uri uri) throws Exception {
        PDFBoxResourceLoader.init(c);
        MemoryUsageSetting memory=MemoryUsageSetting.setupMixed(16000000,150000000).setTempDir(c.getCacheDir());
        try(InputStream in=c.getContentResolver().openInputStream(uri);
            PDDocument doc=PDDocument.load(in,memory)) {
            PDFTextStripper stripper=new PDFTextStripper();
            stripper.setSortByPosition(true);
            // PDFBox already writes one newline at line wraps. Add a second
            // for paragraphs, with room for widely spaced lines of prose.
            stripper.setDropThreshold(4f);
            stripper.setParagraphEnd("\n");
            stripper.setPageEnd("\f");
            return new Imports(Clean.pdf(Arrays.asList(stripper.getText(doc).split("\f"))),pdfSource(c,uri));
        }
    }
}
