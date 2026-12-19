package app.tinyreader;

import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.IntConsumer;
import org.json.JSONObject;

/** One foreground-triggered update at a time. State survives Activity recreation. */
final class Updates {
    static final String ROOT="https://github.com/naclonts/tiny-reader/releases/";
    static final String LATEST=ROOT+"latest/download/update.json";
    static final long DAY=86400000L;
    private static final ExecutorService worker=Executors.newSingleThreadExecutor();
    private static final Handler main=new Handler(Looper.getMainLooper());

    static final class Release {
        final String version,sha256;
        final int code,size;

        Release(String text) throws Exception {
            JSONObject data=new JSONObject(text);
            version=data.getString("version");
            sha256=data.getString("sha256");
            code=data.getInt("code");
            size=data.getInt("size");
            if(!version.matches("[0-9]{1,6}\\.[0-9]{1,6}(\\.[0-9]{1,6})?") ||
                    !sha256.matches("[a-f0-9]{64}") || code<=0 || size<1 || size>512*1024*1024)
                throw new IOException("Invalid release");
        }

        String url() { return ROOT+"download/v"+version+"/TinyReader.apk"; }

        void copy(InputStream input,OutputStream output,IntConsumer progress) throws Exception {
            MessageDigest hash=MessageDigest.getInstance("SHA-256");
            byte[] buffer=new byte[65536];
            int n,bytes=0,last=-1;
            while((n=input.read(buffer))!=-1) {
                bytes+=n;
                if(bytes>size) throw new IOException("Unexpected size");
                output.write(buffer,0,n);
                hash.update(buffer,0,n);
                int percent=(int)(100L*bytes/size);
                if(percent!=last) progress.accept(last=percent);
            }
            StringBuilder hex=new StringBuilder();
            for(byte b:hash.digest()) hex.append(String.format(Locale.ROOT,"%02x",b&255));
            if(bytes!=size || !sha256.equals(hex.toString())) throw new IOException("Incomplete or corrupt APK");
        }

        boolean matches(PackageInfo installed,PackageInfo update) {
            return update!=null && "app.tinyreader".equals(update.packageName) &&
                    update.packageName.equals(installed.packageName) && version.equals(update.versionName) &&
                    code==update.versionCode && code>installed.versionCode &&
                    installed.signatures!=null && installed.signatures.length==1 && installed.signatures[0]!=null &&
                    Arrays.equals(installed.signatures,update.signatures);
        }
    }

    private static HttpURLConnection open(String location) throws Exception {
        URL url=new URL(location);
        for(int redirects=0;redirects<=5;redirects++) {
            String host=url.getHost();
            if(!"https".equals(url.getProtocol()) || url.getUserInfo()!=null ||
                    !(host.equals("github.com") || host.equals("release-assets.githubusercontent.com") ||
                      host.equals("objects.githubusercontent.com") || host.equals("github-releases.githubusercontent.com")))
                throw new IOException("Unexpected download host");
            HttpURLConnection conn=(HttpURLConnection)url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(30000);
            conn.setUseCaches(false);
            conn.setRequestProperty("User-Agent","TinyReader-Android");
            try {
                int status=conn.getResponseCode();
                if(status==200) return conn;
                if(status<300 || status>=400 || conn.getHeaderField("Location")==null)
                    throw new IOException("GitHub unavailable");
                url=new URL(url,conn.getHeaderField("Location"));
            } catch(Exception e) { conn.disconnect(); throw e; }
            conn.disconnect();
        }
        throw new IOException("Too many redirects");
    }

    private static Release latest() throws Exception {
        HttpURLConnection conn=open(LATEST);
        try(InputStream in=conn.getInputStream()) {
            ByteArrayOutputStream data=new ByteArrayOutputStream();
            byte[] block=new byte[1024];
            int n;
            while((n=in.read(block))!=-1) {
                if(data.size()+n>8192) throw new IOException("Oversized release metadata");
                data.write(block,0,n);
            }
            return new Release(data.toString(StandardCharsets.UTF_8.name()));
        } finally { conn.disconnect(); }
    }

    private static Runnable listener;
    private static boolean busy,ready;
    private static Release available;
    private static String message="";
    static boolean busy() { return busy; }
    static boolean ready() { return ready; }
    static Release available() { return available; }
    static String message() { return message; }
    static void attach(Runnable callback) { listener=callback; }
    static void detach(Runnable callback) { if(listener==callback) listener=null; }
    private static void display(String text) {
        message=text;
        if(listener!=null) listener.run();
    }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("updates",Context.MODE_PRIVATE); }
    static boolean due(long now,long last) { return last>now || now-last>=DAY; }

    static void check(Context context,boolean manual) {
        if(busy) return;
        Context app=context.getApplicationContext();
        SharedPreferences prefs=prefs(app);
        long now=System.currentTimeMillis();
        if(!manual && (!prefs.getBoolean("automatic",true) || !due(now,prefs.getLong("last",0)))) return;
        try {
            PackageInfo current=app.getPackageManager().getPackageInfo(app.getPackageName(),0);
            if(!"app.tinyreader".equals(current.packageName) || current.versionCode<20) return;
            busy=true;
            prefs.edit().putLong("last",now).apply();
            if(manual) display("Checking GitHub…");
            worker.execute(()->{
                try {
                    Release release=latest();
                    main.post(()->{
                        busy=false;
                        if(release.code>current.versionCode) {
                            ready=ready && available!=null && release.sha256.equals(available.sha256)
                                    && UpdateProvider.file(app).isFile();
                            available=release;
                            display("Tiny Reader v"+release.version+" is available.");
                        } else {
                            available=null;
                            ready=false;
                            UpdateProvider.file(app).delete();
                            display(manual ? "Tiny Reader is up to date." : "");
                        }
                    });
                } catch(Exception error) {
                    main.post(()->{
                        busy=false;
                        display(manual ? "Couldn’t check GitHub. Please try again." : message);
                    });
                }
            });
        } catch(PackageManager.NameNotFoundException ignored) { }
    }

    static void download(Context context) {
        if(busy || available==null) return;
        Context app=context.getApplicationContext();
        Release release=available;
        busy=true;
        ready=false;
        display("Downloading update…");
        worker.execute(()->{
            File part=new File(app.getCacheDir(),"update-part.apk");
            try {
                HttpURLConnection conn=open(release.url());
                try(InputStream in=conn.getInputStream(); OutputStream out=new FileOutputStream(part)) {
                    release.copy(in,out,p->main.post(()->display(p==100 ? "Verifying update…" : "Downloading · "+p+"%")));
                } finally { conn.disconnect(); }
                PackageManager pm=app.getPackageManager();
                PackageInfo current=pm.getPackageInfo(app.getPackageName(),PackageManager.GET_SIGNATURES);
                PackageInfo apk=pm.getPackageArchiveInfo(part.getAbsolutePath(),PackageManager.GET_SIGNATURES);
                if(!release.matches(current,apk)) throw new SecurityException();
                if(!part.renameTo(UpdateProvider.file(app))) throw new IOException();
                main.post(()->{
                    busy=false;
                    ready=true;
                    display("Verified v"+release.version+". Save drafts and pause recordings before installing.");
                });
            } catch(Exception error) {
                part.delete();
                main.post(()->{
                    busy=false;
                    display(error instanceof SecurityException ? "Incompatible update. Keep this installation." :
                            "Couldn’t download or verify the update. Check storage and connection, then retry.");
                });
            }
        });
    }

    static Intent installIntent() {
        return new Intent(Intent.ACTION_VIEW).setDataAndType(UpdateProvider.URI,UpdateProvider.MIME)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    static void install(Context context) {
        if(busy || !ready) return;
        if(!UpdateProvider.file(context).isFile()) {
            ready=false;
            display("The cached update expired. Download it again.");
            return;
        }
        try {
            if(!context.getPackageManager().canRequestPackageInstalls()) {
                display("Allow installs from Tiny Reader, return here and tap Install again.");
                context.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:"+context.getPackageName())));
            } else context.startActivity(installIntent());
        } catch(RuntimeException e) { display("Can’t open Android’s installer. Try the GitHub release page."); }
    }
}
