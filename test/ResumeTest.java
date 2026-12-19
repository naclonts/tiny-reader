package app.tinyreader;

import java.io.*;
import java.nio.file.Files;
import java.util.*;

public class ResumeTest {
    static void check(boolean condition) {
        if(!condition) throw new AssertionError();
    }

    public static void main(String[] args) throws Exception {
        File files=Files.createTempDirectory("resume").toFile();
        List<Integer> rendered=new ArrayList<>(),received=new ArrayList<>();
        Speech engine=new Speech() {
            public String model(){ return Kitten.Model.NANO.description(); }
            public String voice(){ return "Otis"; }
            public int sampleRate(){ return 24000; }
            public void close() {}
            public void speak(String text,Sink sink) throws Exception { speakFrom(text,0,sink); }
            public void speakFrom(String text,int count,Sink sink) throws Exception {
                for(int i=count;i<5;i++) {
                    rendered.add(i);
                    sink.write(new short[]{(short)i,-301,308},(i+1)*20);
                }
            }
        };
        String text=String.join("",Collections.nCopies(100000,"青\nA"));
        Pending request=Pending.create(files,null,text,"PDF · file.pdf",Kitten.Model.NANO);
        Pending second=Pending.create(files,null,text,"Article",Kitten.Model.MINI,Speech.Mode.LATIN);
        check(!request.target.equals(second.target));
        // An older build may have left audio with different phrase boundaries.
        Files.write(new File(request.dir,"0.pcm").toPath(),new byte[]{80,0,0});
        check(request.savedPercent()==0);
        try {
            request.render(engine,request.text(),(pcm,p)->{ if(p==60) throw new InterruptedIOException(); },()->false);
            throw new AssertionError("Expected interruption");
        } catch(InterruptedIOException expected) {}
        check(rendered.equals(Arrays.asList(0,1,2)));
        // Losing the encoder after a successful checkpoint must retain that phrase.
        check(request.savedPhrases==3 && request.stage==Failure.Stage.ENCODE);
        check(request.live.frames()==9);
        request.fail(Failure.describe(request.stage,
                new IOException("private text",new IOException("ENOSPC: /private/file")),1234));
        check(request.failure.contains("Not enough storage") && !request.failure.contains("private"));
        check(request.failure.contains("Encoding audio"));
        Files.write(new File(request.dir,"phrase.tmp").toPath(),new byte[]{1,2});
        Files.write(request.output.toPath(),new byte[]{1});
        Pending.saveQueue(Arrays.asList(second,request),Collections.singleton(request));
        // Simulate a lost process during the next order change.
        File staging=new File(files,"queue.tmp");
        Files.write(staging.toPath(),new byte[]{1,2});
        Pending later=Pending.create(files,null,"New article","Pasted text",Kitten.Model.NANO);
        // Requests from before v0.18 have no mode, and may already contain
        // phrases generated with a different token count.
        File oldRequest=new File(later.dir,"request");
        Properties props=new Properties();
        try(InputStream in=new FileInputStream(oldRequest)) { props.load(in); }
        props.remove("mode");
        props.remove("smart");
        try(OutputStream out=new FileOutputStream(oldRequest)) { props.store(out,null); }
        List<Pending> restoredQueue=Pending.load(files);
        check(restoredQueue.get(2).mode==Speech.Mode.LEGACY_ENGLISH && !restoredQueue.get(2).smart);
        check(restoredQueue.get(0).smart && restoredQueue.get(1).smart);
        check(restoredQueue.get(1).mode==Speech.Mode.ENGLISH);
        check(restoredQueue.get(0).mode==Speech.Mode.LATIN);
        check(restoredQueue.size()==3 && restoredQueue.get(0).target.equals(second.target));
        check(restoredQueue.get(1).paused && restoredQueue.get(1).progress==60);
        check(!request.output.exists() && !new File(request.dir,"phrase.tmp").exists());
        check(restoredQueue.get(2).target.equals(later.target) && !restoredQueue.get(2).paused);
        later.discard();
        Pending.saveQueue(Arrays.asList(request,second),Collections.emptySet());
        List<Pending> queue=Pending.load(files);
        check(queue.size()==2);
        Pending resumed=queue.get(0),waiting=queue.get(1);
        check(waiting.target.equals(second.target) && waiting.model==Kitten.Model.MINI);
        check(waiting.savedPercent()==0 && waiting.text().equals(text));
        check(resumed.savedPercent()==60 && !resumed.paused);
        check(resumed.failed() && resumed.failure.equals(request.failure));
        resumed.clearFailure();
        check(!resumed.failed() && resumed.savedPhrases==3);
        // Failure during replay must not reset or double count saved phrases.
        try {
            resumed.render(engine,resumed.text(),(pcm,p)->{ throw new IOException("Encoder error"); },()->false);
            throw new AssertionError("Expected replay failure");
        } catch(IOException expected) {}
        check(resumed.stage==Failure.Stage.RESTORE && resumed.savedPhrases==3);
        check(rendered.size()==3);
        check(Failure.describe(Failure.Stage.MODEL,new OutOfMemoryError(),1).contains("Not enough memory"));
        // A damaged tail must not cost us any of the first three phrases.
        Files.write(new File(resumed.dir,"v2-3.pcm").toPath(),new byte[]{80,1});
        check(resumed.text().equals(text) && resumed.source.equals(request.source));
        check(resumed.model==request.model && resumed.target.equals(request.target));
        resumed.render(engine,resumed.text(),(pcm,p)->{
            check(pcm[1]==-301 && pcm[2]==308);
            received.add((int)pcm[0]);
        },()->false);
        check(rendered.equals(Arrays.asList(0,1,2,3,4)) && received.equals(rendered));
        check(resumed.live.frames()==15);
        Files.write(resumed.output.toPath(),new byte[]{1,2});
        File audio=Library.publishTo(resumed.target,false,resumed.output,100,
                new Wav.Details(engine.model(),engine.voice(),resumed.source,text));
        queue=Pending.load(files);
        check(queue.size()==1 && queue.get(0).target.equals(second.target));
        check(audio.exists() && Library.scan(files).length==1);
        check(Library.details(resumed.target).transcript.equals(text));
        queue.get(0).discard();
        check(audio.delete());
        Pending regen=Pending.create(files,resumed.target,text,resumed.source,request.model);
        try {
            Pending.create(files,resumed.target,text,resumed.source,request.model);
            throw new AssertionError("Duplicate regeneration");
        } catch(IOException expected) {}
        Pending restored=Pending.load(files).get(0);
        check(restored.regenerate && restored.target.equals(resumed.target));
        regen.discard();
        check(Pending.load(files).isEmpty() && !regen.dir.exists() && regen.target.exists());
        check(Library.delete(regen.target) && files.delete());
    }
}
