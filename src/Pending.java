package app.tinyreader;

import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/** One queue entry. Only the active recording needs its transcript in memory. */
final class Pending {
    final File dir,target,output;
    final boolean regenerate;
    final String source;
    final Kitten.Model model;
    boolean failed;
    volatile boolean cancelled;

    private Pending(File dir,File target,boolean regenerate,String source,Kitten.Model model) {
        this.dir=dir;
        this.target=target;
        this.regenerate=regenerate;
        this.source=source;
        this.model=model;
        output=new File(dir,"output.part");
        failed=new File(dir,"failed").exists();
    }

    private static File[] folders(File files) throws IOException {
        File[] dirs=files.listFiles(f->f.isDirectory() && f.getName().matches("job-[0-9]+"));
        if(dirs==null) throw new IOException("Cannot read queue");
        Arrays.sort(dirs,Comparator.comparingLong(f->Long.parseLong(f.getName().substring(4))));
        return dirs;
    }

    static synchronized Pending create(File files,File previous,String text,String source,Kitten.Model model)
            throws IOException {
        long id=System.currentTimeMillis();
        for(File dir:folders(files)) {
            id=Math.max(id,Long.parseLong(dir.getName().substring(4))+1);
            if(previous!=null && new File(dir,"request").exists() && read(dir).target.equals(previous))
                throw new IOException("Already queued");
        }
        File target=previous==null ? Library.newEntry(files,text,id) : previous;
        if(previous!=null && (!previous.isFile() || Library.audio(previous).exists()))
            throw new IOException("Cannot regenerate");
        File dir=new File(files,"job-"+id);
        if(!dir.mkdir()) throw new IOException("Cannot create recording folder");
        // Publish the request last. A crash before the rename leaves no runnable job.
        Properties props=new Properties();
        props.setProperty("target",target.getName());
        props.setProperty("regenerate",Boolean.toString(previous!=null));
        props.setProperty("model",model.name());
        props.setProperty("source",source);
        File tmp=new File(dir,"request.tmp");
        try {
            try(FileOutputStream out=new FileOutputStream(new File(dir,"text"))) {
                out.write(text.getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            try(FileOutputStream out=new FileOutputStream(tmp)) {
                props.store(out,null);
                out.getFD().sync();
            }
            if(!tmp.renameTo(new File(dir,"request"))) throw new IOException("Cannot persist request");
            return new Pending(dir,target,previous!=null,source,model);
        } catch(IOException e) {
            clear(dir);
            throw e;
        }
    }

    String text() throws IOException {
        return new String(Files.readAllBytes(new File(dir,"text").toPath()),StandardCharsets.UTF_8);
    }

    private static Pending read(File dir) throws IOException {
        Properties props=new Properties();
        try(InputStream in=new BufferedInputStream(new FileInputStream(new File(dir,"request")))) {
            props.load(in);
        }
        File target=new File(dir.getParentFile(),props.getProperty("target"));
        return new Pending(dir,target,Boolean.parseBoolean(props.getProperty("regenerate")),
                props.getProperty("source"),Kitten.Model.valueOf(props.getProperty("model")));
    }

    static synchronized List<Pending> load(File files) throws IOException {
        List<Pending> jobs=new ArrayList<>();
        for(File dir:folders(files)) {
            if(!new File(dir,"request").exists()) { clear(dir); continue; }
            Pending job=read(dir);
            // A crash after publication must never duplicate a recording.
            if(Library.audio(job.target).exists()) clear(dir);
            else jobs.add(job);
        }
        return jobs;
    }

    void setFailed(boolean value) throws IOException {
        File marker=new File(dir,"failed");
        if(value) marker.createNewFile();
        else if(!marker.delete() && marker.exists()) throw new IOException("Cannot resume");
        failed=value;
    }

    private static void clear(File dir) {
        File[] files=dir.listFiles();
        if(files!=null) for(File f:files) f.delete();
        dir.delete();
    }

    void discard() throws IOException {
        File request=new File(dir,"request");
        if(!request.delete() && request.exists()) throw new IOException("Cannot finish recording");
        clear(dir);
    }

    private static final String PCM_PREFIX="v2-";
    private File phrase(int i) { return new File(dir,PCM_PREFIX+i+".pcm"); }

    int savedPercent() {
        String[] parts=dir.list((folder,name)->name.startsWith(PCM_PREFIX) && name.endsWith(".pcm"));
        if(parts==null || parts.length==0) return 0;
        try(FileInputStream in=new FileInputStream(phrase(parts.length-1))) {
            return Math.max(0,Math.min(99,in.read()));
        } catch(IOException ignored) { return 0; }
    }

    private static void check(BooleanSupplier cancelled) {
        if(cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new CancellationException();
    }

    // AAC encoders cannot reopen a half-written M4A. Replay completed PCM into a new
    // encoder without repeating any neural inference, then synthesize the remaining text.
    void render(Speech engine,String text,Speech.Sink sink,BooleanSupplier cancelled) throws Exception {
        int completed=0;
        while(phrase(completed).exists()) {
            check(cancelled);
            File file=phrase(completed++);
            try(DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
                int percent=in.readUnsignedByte();
                byte[] bytes=new byte[(int)file.length()-1];
                in.readFully(bytes);
                short[] pcm=new short[bytes.length/2];
                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm);
                sink.write(pcm,percent);
            }
        }
        check(cancelled);
        int[] next={completed};
        engine.speakFrom(Numbers.expand(text),completed,(pcm,percent)->{
            check(cancelled);
            File tmp=new File(dir,"phrase.tmp");
            byte[] bytes=new byte[pcm.length*2];
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm);
            try(FileOutputStream out=new FileOutputStream(tmp)) {
                out.write(percent);
                out.write(bytes);
                out.getFD().sync();
            }
            if(!tmp.renameTo(phrase(next[0]++))) throw new IOException("Cannot save progress");
            sink.write(pcm,percent);
        });
    }
}
