package app.tinyreader;

import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/** One queue entry. Only the active recording needs its transcript in memory. */
final class Pending {
    final File dir,target,output;
    final boolean regenerate,smart;
    final LiveAudio live;
    final String source;
    final Kitten.Model model;
    final Speech.Mode mode;
    String failure;
    Failure.Stage stage=Failure.Stage.START;
    volatile int savedPhrases;
    int replayed;
    volatile boolean cancelled,paused;
    volatile int progress;

    private Pending(File dir,File target,boolean regenerate,String source,Kitten.Model model,Speech.Mode mode,boolean smart) {
        this.dir=dir;
        this.smart=smart;
        live=new LiveAudio(dir);
        this.target=target;
        this.regenerate=regenerate;
        this.source=source;
        this.model=model;
        this.mode=mode;
        output=new File(dir,"output.part");
        failure=Failure.read(new File(dir,"failed"));
    }

    // The data is synced before rename. Also flush the renamed directory entry
    // on filesystems that support opening a directory as a channel.
    private static void syncDirectory(File folder) {
        try(FileChannel channel=FileChannel.open(folder.toPath())) {
            channel.force(true);
        } catch(IOException | UnsupportedOperationException ignored) { }
    }

    private static File[] folders(File files) throws IOException {
        File[] dirs=files.listFiles(f->f.isDirectory() && f.getName().matches("job-[0-9]+"));
        if(dirs==null) throw new IOException("Cannot read queue");
        Arrays.sort(dirs,Comparator.comparingLong(f->Long.parseLong(f.getName().substring(4))));
        return dirs;
    }

    static Pending create(File files,File previous,String text,String source,Kitten.Model model) throws IOException {
        return create(files,previous,text,source,model,Speech.Mode.ENGLISH);
    }

    static synchronized Pending create(File files,File previous,String text,String source,Kitten.Model model,Speech.Mode mode)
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
        props.setProperty("mode",mode.name());
        // Save the planner with the request. Older queues resume at their original boundaries.
        props.setProperty("smart","true");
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
            syncDirectory(dir);
            syncDirectory(files);
            return new Pending(dir,target,previous!=null,source,model,mode,true);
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
                props.getProperty("source"),Kitten.Model.valueOf(props.getProperty("model")),
                Speech.Mode.valueOf(props.getProperty("mode",Speech.Mode.LEGACY_ENGLISH.name())),
                Boolean.parseBoolean(props.getProperty("smart")));
    }

    static synchronized List<Pending> load(File files) throws IOException {
        Map<String,Pending> remaining=new LinkedHashMap<>();
        for(File dir:folders(files)) {
            if(!new File(dir,"request").exists()) { clear(dir); continue; }
            Pending job=read(dir);
            // A crash after publication must never duplicate a recording.
            if(Library.audio(job.target).exists()) clear(dir);
            else {
                // Only renamed phrase files are checkpoints. The muxer must start afresh.
                job.output.delete();
                new File(dir,"phrase.tmp").delete();
                job.progress=job.savedPercent();
                remaining.put(dir.getName(),job);
            }
        }
        List<Pending> jobs=new ArrayList<>();
        File order=new File(files,"queue");
        if(remaining.isEmpty()) order.delete();
        else if(order.exists()) {
            for(String line:Files.readAllLines(order.toPath(),StandardCharsets.UTF_8)) {
                boolean paused=line.startsWith("-");
                Pending job=remaining.remove(paused?line.substring(1):line);
                if(job==null) continue; // Completed or cancelled since the last edit.
                job.paused=paused;
                jobs.add(job);
            }
        }
        // New requests are durable independently of the last queue edit.
        jobs.addAll(remaining.values());
        return jobs;
    }

    // A single atomic snapshot keeps Pause all and reorders intact across restarts.
    // Each line names a request directory. A leading minus means manually paused.
    static void saveQueue(List<Pending> jobs,Set<Pending> paused) throws IOException {
        if(jobs.isEmpty()) return;
        File files=jobs.get(0).dir.getParentFile();
        File tmp=new File(files,"queue.tmp");
        try(FileOutputStream out=new FileOutputStream(tmp)) {
            for(Pending job:jobs) {
                if(paused.contains(job)) out.write('-');
                out.write(job.dir.getName().getBytes(StandardCharsets.UTF_8));
                out.write('\n');
            }
            out.getFD().sync();
        }
        Files.move(tmp.toPath(),new File(files,"queue").toPath(),
                StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        syncDirectory(files);
        for(Pending job:jobs) job.paused=paused.contains(job);
    }

    boolean failed() { return failure!=null; }

    void fail(String details) {
        failure=details;
        File marker=new File(dir,"failed");
        File tmp=new File(dir,"failed.tmp");
        try {
            // Reserve the retry marker even if storage runs out writing the details.
            marker.createNewFile();
            try(FileOutputStream out=new FileOutputStream(tmp)) {
                new DataOutputStream(out).writeUTF(details);
                out.getFD().sync();
            }
            Files.move(tmp.toPath(),marker.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            syncDirectory(dir);
        } catch(IOException e) {
            tmp.delete();
            failure+="\n\nCouldn’t save these details to storage.";
        }
    }

    void clearFailure() throws IOException {
        File marker=new File(dir,"failed");
        if(!marker.delete() && marker.exists()) throw new IOException("Cannot resume");
        failure=null;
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

    String bookmark() { return dir.getName(); }

    // Each checkpoint has a one-byte progress header and mono 16-bit samples.
    // Only scan sizes on demand, off the UI thread.
    long savedAudioBytes() {
        long bytes=0;
        int count=savedPhrases;
        for(int i=0;i<count;i++) {
            long size=live.phrase(i).length()-1;
            if(size<=0 || (size&1)!=0) break;
            bytes+=size;
        }
        return bytes;
    }

    int savedPercent() {
        String[] parts=dir.list((folder,name)->name.startsWith(LiveAudio.PREFIX) && name.endsWith(".pcm"));
        savedPhrases=0;
        if(parts==null || parts.length==0) return 0;
        // Only a contiguous prefix can be reused if a file was lost.
        Set<String> names=new HashSet<>(Arrays.asList(parts));
        while(names.contains(LiveAudio.PREFIX+savedPhrases+".pcm")) savedPhrases++;
        if(savedPhrases==0) return 0;
        try(FileInputStream in=new FileInputStream(live.phrase(savedPhrases-1))) {
            return Math.max(0,Math.min(99,in.read()));
        } catch(IOException ignored) { return 0; }
    }

    private static void check(BooleanSupplier cancelled) {
        if(cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new CancellationException();
    }

    // AAC encoders cannot reopen a half-written M4A. Replay completed PCM into a new
    // encoder without repeating any neural inference, then synthesize the remaining text.
    void render(Speech engine,String text,Speech.Sink sink,BooleanSupplier cancelled) throws Exception {
        stage=Failure.Stage.RESTORE;
        replayed=0;
        int completed=0;
        while(live.phrase(completed).exists()) {
            check(cancelled);
            File file=live.phrase(completed++);
            try(DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
                int percent=in.read();
                long size=file.length()-1;
                if(percent<0 || percent>100 || size<=0 || (size&1)!=0 || size>Integer.MAX_VALUE) {
                    // Rebuild from the first damaged checkpoint, keeping the valid prefix.
                    completed--;
                    break;
                }
                byte[] bytes=new byte[(int)size];
                in.readFully(bytes);
                short[] pcm=new short[bytes.length/2];
                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm);
                live.append(completed-1,pcm.length);
                replayed=completed;
                sink.write(pcm,percent);
            }
        }
        savedPhrases=completed;
        stage=Failure.Stage.SPEECH;
        check(cancelled);
        int[] next={completed};
        engine.speakFrom(mode==Speech.Mode.LATIN ? text : Numbers.expand(text),completed,(pcm,percent)->{
            check(cancelled);
            stage=Failure.Stage.SAVE;
            File tmp=new File(dir,"phrase.tmp");
            byte[] bytes=new byte[pcm.length*2];
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm);
            try(FileOutputStream out=new FileOutputStream(tmp)) {
                out.write(percent);
                out.write(bytes);
                out.getFD().sync();
            }
            if(!tmp.renameTo(live.phrase(next[0]))) throw new IOException("Cannot save progress");
            syncDirectory(dir);
            live.append(next[0]++,pcm.length);
            savedPhrases=next[0];
            progress=Math.min(99,percent);
            stage=Failure.Stage.ENCODE;
            sink.write(pcm,percent);
            stage=Failure.Stage.SPEECH;
        });
    }
}
