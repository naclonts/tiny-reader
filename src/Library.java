package app.tinyreader;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Each library entry outlives its replaceable audio. Old WAVs are self-contained until expiry. */
final class Library {
    static final long LIFETIME=TimeUnit.DAYS.toMillis(30);

    static boolean expired(File audio) {
        return System.currentTimeMillis()-audio.lastModified()>=LIFETIME;
    }

    static boolean legacy(File entry) { return entry.getName().endsWith(".wav"); }

    private static File sibling(File entry,String suffix) {
        String name=entry.getName();
        return new File(entry.getParentFile(),name.substring(0,name.lastIndexOf('.'))+suffix);
    }

    static File audio(File entry) {
        return legacy(entry) ? entry : sibling(entry,".m4a");
    }

    private static void writeField(DataOutputStream out,String value) throws IOException {
        byte[] data=value.getBytes(StandardCharsets.UTF_8);
        out.writeInt(data.length);
        out.write(data);
    }

    private static String readField(RandomAccessFile in) throws IOException {
        int n=in.readInt();
        if(n<0 || n>in.length()-in.getFilePointer()) throw new IOException("Invalid entry field");
        byte[] data=new byte[n];
        in.readFully(data);
        return new String(data,StandardCharsets.UTF_8);
    }

    static Wav.Details details(File entry) throws IOException {
        if(legacy(entry)) return Wav.details(entry);
        try(RandomAccessFile in=new RandomAccessFile(entry,"r")) {
            in.readLong(); // duration in seconds
            boolean hasTranscript=in.readBoolean();
            String model=readField(in), voice=readField(in), source=readField(in);
            String text=hasTranscript ? readField(in) : null;
            // Older entries end after the transcript. Regenerate those with current English rules.
            boolean latin=in.getFilePointer()<in.length() && in.readBoolean();
            return new Wav.Details(model,voice,source,text,latin ? Speech.Mode.LATIN : Speech.Mode.ENGLISH);
        }
    }

    // Listing expired entries must not load every saved transcript into memory.
    static boolean canRestore(File entry) {
        if(legacy(entry)) return false;
        try(RandomAccessFile in=new RandomAccessFile(entry,"r")) {
            in.seek(8);
            return in.readBoolean();
        } catch(IOException e) { return false; }
    }

    static long seconds(File entry) {
        if(legacy(entry)) return Wav.seconds(entry);
        try(DataInputStream in=new DataInputStream(new FileInputStream(entry))) {
            return in.readLong();
        } catch(IOException e) { return 0; }
    }

    private static void save(File entry,long created,long seconds,Wav.Details details) throws IOException {
        File tmp=File.createTempFile("entry",".part",entry.getParentFile());
        try {
            try(DataOutputStream out=new DataOutputStream(new FileOutputStream(tmp))) {
                out.writeLong(seconds);
                out.writeBoolean(details.transcript!=null);
                writeField(out,details.model);
                writeField(out,details.voice);
                writeField(out,details.source);
                if(details.transcript!=null) writeField(out,details.transcript);
                out.writeBoolean(details.mode==Speech.Mode.LATIN);
            }
            if(!tmp.setLastModified(created) || !tmp.renameTo(entry)) throw new IOException("Cannot save entry");
        } finally { tmp.delete(); }
    }

    static synchronized File publish(File dir,File previous,File encoded,long seconds,Wav.Details details)
            throws IOException {
        File entry=previous==null ? newEntry(dir,details.transcript,System.currentTimeMillis()) : previous;
        return publishTo(entry,previous!=null,encoded,seconds,details);
    }

    static String title(File entry) {
        String name=entry.getName();
        return name.substring(name.indexOf('-')+1,name.lastIndexOf('.'));
    }

    static File newEntry(File dir,String text,long id) throws IOException {
        // Build a short filename without making sanitized copies of an entire book.
        StringBuilder title=new StringBuilder();
        for(int i=0;i<text.length() && title.length()<46;) {
            int c=text.codePointAt(i);
            i+=Character.charCount(c);
            if(Character.isLetterOrDigit(c)) title.appendCodePoint(c);
            else if(title.length()>0 && title.charAt(title.length()-1)!=' ') title.append(' ');
        }
        File entry=new File(dir,id+"-"+(title.length()==0?"Recording":title.toString().trim())+".entry");
        if(entry.exists() || audio(entry).exists()) throw new IOException("Entry already exists");
        return entry;
    }

    static synchronized File publishTo(File entry,boolean regenerate,File encoded,long seconds,Wav.Details details)
            throws IOException {
        if(regenerate && (!entry.exists() || legacy(entry))) throw new IOException("Missing saved entry");
        File target=audio(entry);
        if(target.exists() || encoded.length()==0) throw new IOException("Invalid audio");
        // Publish metadata first. Even an interrupted rename leaves a regenerable entry.
        save(entry,regenerate?entry.lastModified():System.currentTimeMillis(),seconds,details);
        if(!encoded.renameTo(target)) throw new IOException("Cannot move encoded audio");
        return target;
    }

    static synchronized File[] scan(File dir) {
        File[] files=dir.listFiles((d,n)->n.endsWith(".wav") || n.endsWith(".entry"));
        if(files==null) return new File[0];
        Set<File> entries=new LinkedHashSet<>();
        for(File item:files) {
            File entry=item;
            if(legacy(item) && expired(item)) {
                // Persist the embedded transcript before removing the original WAV.
                File migrated=sibling(item,".entry");
                try {
                    if(!migrated.exists()) save(migrated,item.lastModified(),Wav.seconds(item),Wav.details(item));
                    details(migrated);
                    entry=migrated;
                    item.delete();
                } catch(IOException ignored) {
                    // Keep the WAV if the transcript couldn't be saved. Retry on the next scan.
                }
            }
            File audio=audio(entry);
            if(!legacy(entry) && audio.exists() && expired(audio)) audio.delete();
            entries.add(entry);
        }
        return entries.toArray(new File[0]);
    }

    static synchronized boolean delete(File entry) {
        File audio=audio(entry);
        if(audio.exists() && !audio.delete()) return false;
        return legacy(entry) || entry.delete();
    }
}
