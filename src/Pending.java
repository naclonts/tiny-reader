package app.tinyreader;

import java.io.*;
import java.nio.*;
import java.util.Properties;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/** One durable generation request, including its stable destination and completed phrases. */
final class Pending {
    final File dir,target,previous;
    final String text,source;
    final Kitten.Model model;
    final File output;

    private Pending(File dir,File target,boolean regenerate,String text,String source,Kitten.Model model) {
        this.dir=dir;
        this.target=target;
        previous=regenerate ? target : null;
        this.text=text;
        this.source=source;
        this.model=model;
        output=new File(dir,"output.part");
    }

    static Pending create(File files,File previous,String text,String source,Kitten.Model model) throws IOException {
        File dir=new File(files,"pending");
        if(!dir.isDirectory() && !dir.mkdir()) throw new IOException("Cannot create recording folder");
        if(new File(dir,"request").exists()) throw new IOException("Recording already pending");
        clear(dir);
        File target=previous==null ? Library.newEntry(files,text) : previous;
        Properties props=new Properties();
        props.setProperty("target",target.getName());
        props.setProperty("regenerate",Boolean.toString(previous!=null));
        props.setProperty("model",model.name());
        props.setProperty("source",source);
        props.setProperty("text",text);
        File tmp=new File(dir,"request.tmp");
        try(FileOutputStream out=new FileOutputStream(tmp)) {
            props.store(out,null);
            out.getFD().sync();
        }
        if(!tmp.renameTo(new File(dir,"request"))) throw new IOException("Cannot persist request");
        return new Pending(dir,target,previous!=null,text,source,model);
    }

    static Pending load(File files) throws IOException {
        File dir=new File(files,"pending");
        File request=new File(dir,"request");
        if(!request.exists()) return null;
        Properties props=new Properties();
        try(InputStream in=new BufferedInputStream(new FileInputStream(request))) { props.load(in); }
        File target=new File(files,props.getProperty("target"));
        // A process death between publishing and cleanup must not create a second recording.
        if(Library.audio(target).exists()) { clear(dir); return null; }
        return new Pending(dir,target,Boolean.parseBoolean(props.getProperty("regenerate")),
                props.getProperty("text"),props.getProperty("source"),Kitten.Model.valueOf(props.getProperty("model")));
    }

    private static void clear(File dir) throws IOException {
        File[] files=dir.listFiles();
        if(files==null) throw new IOException("Cannot read recording folder");
        for(File f:files) if(!f.delete() && f.exists()) throw new IOException("Cannot clear recording folder");
    }

    void discard() throws IOException {
        File request=new File(dir,"request");
        if(!request.delete() && request.exists()) throw new IOException("Cannot finish recording");
        clear(dir);
    }

    // Phrase boundaries depend on the tokenizer and pronunciation lengths.
    // Re-render older pending requests instead of replaying mismatched audio.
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
    void render(Speech engine,Speech.Sink sink,BooleanSupplier cancelled) throws Exception {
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
