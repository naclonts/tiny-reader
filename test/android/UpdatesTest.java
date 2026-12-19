package app.tinyreader;

import android.content.*;
import android.content.pm.*;
import android.os.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.*;
import static org.junit.Assert.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={34,35},manifest=Config.NONE)
public class UpdatesTest {
    private static final String JSON="{\"version\":\"0.21\",\"code\":21,\"size\":3,\"sha256\":\""+
        "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad\"}";
    private Updates.Release release;
    @Before public void setup() throws Exception { release=new Updates.Release(JSON); }

    @Test public void pinnedLocation() throws Exception {
        assertEquals("https://github.com/naclonts/tiny-reader/releases/download/v0.21/TinyReader.apk",release.url());
        for(String bad:new String[]{JSON.replace("0.21","../../file"), JSON.replace(":21",":0"),
                JSON.replace(":3",":-1"), JSON.replace("ba78","zzzz"),"{}"}) {
            assertThrows(Exception.class,()->new Updates.Release(bad));
        }
    }

    @Test public void verifyBytesAndLength() throws Exception {
        for(String body:new String[]{"ab","abd","abcd",""}) {
            assertThrows(IOException.class,()->release.copy(new ByteArrayInputStream(body.getBytes()),
                    new ByteArrayOutputStream(),ignored->{}));
        }
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        List<Integer> progress=new ArrayList<>();
        release.copy(new ByteArrayInputStream("abc".getBytes()),out,progress::add);
        assertEquals("abc",new String(out.toByteArray(),StandardCharsets.US_ASCII));
        assertEquals(Integer.valueOf(100),progress.get(progress.size()-1));
    }

    static PackageInfo apk(int code,String key) {
        PackageInfo p=new PackageInfo();
        p.packageName="app.tinyreader";
        p.versionCode=code;
        p.versionName="0."+code;
        p.signatures=new Signature[]{new Signature(key)};
        return p;
    }

    @Test public void sameAppAndKeyOnly() {
        PackageInfo current=apk(20,"aabb"),next=apk(21,"aabb");
        assertTrue(release.matches(current,next));
        assertFalse(release.matches(current,apk(21,"bbcc")));
        assertFalse(release.matches(current,null));
        assertFalse(release.matches(current,apk(20,"aabb")));
        assertFalse(release.matches(current,apk(22,"aabb")));
        assertFalse(release.matches(next,next));
        assertFalse(release.matches(apk(22,"aabb"),next));
        next.packageName="another.app";
        assertFalse(release.matches(current,next));
        next.packageName=current.packageName;
        next.signatures=null;
        assertFalse(release.matches(current,next));
    }

    @Test public void dailyChecks() {
        assertTrue(Updates.due(Updates.DAY+500,500));
        assertFalse(Updates.due(Updates.DAY+499,500));
        assertTrue(Updates.due(100,200));
    }

    @Test public void installerOnlyReadsTheUpdate() throws Exception {
        UpdateProvider provider=Robolectric.setupContentProvider(UpdateProvider.class,"app.tinyreader.updates");
        Intent install=Updates.installIntent();
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION,install.getFlags());
        assertEquals(UpdateProvider.MIME,provider.getType(install.getData()));
        assertEquals(Intent.ACTION_VIEW,install.getAction());
        try(FileOutputStream out=new FileOutputStream(UpdateProvider.file(provider.getContext()))) { out.write(7); }
        try(InputStream stream=new ParcelFileDescriptor.AutoCloseInputStream(provider.openFile(install.getData(),"r"))) {
            assertEquals(7,stream.read());
        }
        assertThrows(FileNotFoundException.class,()->provider.openFile(install.getData(),"w"));
        assertThrows(FileNotFoundException.class,()->provider.openFile(
                install.getData().buildUpon().appendPath("other").build(),"r"));
    }
}
