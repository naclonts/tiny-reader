package app.tinyreader;

import ai.onnxruntime.*;
import java.io.*;
import java.nio.*;
import java.util.*;
import java.util.regex.*;

final class Kitten implements Speech {
    enum Model {
        NANO("Nano","nano.onnx","otis.bin"),
        MINI("Mini","mini.onnx","mini_otis.bin");

        final String label,weights,styles;
        Model(String label,String weights,String styles) {
            this.label=label;
            this.weights=weights;
            this.styles=styles;
        }
        String description() { return "Kitten TTS 2 "+label+" · INT8"; }
        static Model forRecording(String description) {
            for(Model model:values()) if(model.description().equals(description)) return model;
            throw new IllegalArgumentException("Unsupported recording model");
        }
    }

    private final Model model;
    private final Mode mode;
    private final boolean smart;
    interface Assets { InputStream open(String name) throws IOException; }
    private final Pronunciation pronunciation;
    private final FloatBuffer styles;
    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final OrtSession session;

    Kitten(Assets assets,Model model,ByteBuffer weights) throws Exception {
        this(assets,model,weights,Mode.ENGLISH);
    }

    Kitten(Assets assets,Model model,ByteBuffer weights,Mode mode) throws Exception {
        this(assets,model,weights,mode,true);
    }

    Kitten(Assets assets,Model model,ByteBuffer weights,Mode mode,boolean smart) throws Exception {
        this.smart=smart;
        this.model=model;
        this.mode=mode;
        if(mode==Mode.LATIN) pronunciation=null;
        else {
            byte[] rules=read(assets,"lts.bin");
            pronunciation=new Pronunciation(assets.open("words.bin"),rules);
        }
        styles = ByteBuffer.wrap(read(assets,model.styles)).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(2);
            options.setMemoryPatternOptimization(false);
            options.setCPUArenaAllocator(false);
            session = env.createSession(weights,options);
        }
    }

    private static byte[] read(Assets assets,String file) throws IOException {
        try (InputStream in = assets.open(file)) {
            byte[] result = new byte[in.available()]; // AssetInputStream reports remaining size
            new DataInputStream(in).readFully(result);
            return result;
        }
    }

    public String model() { return model.description(); }
    public String voice() { return "Otis"; }
    static final int SAMPLE_RATE=24000;
    public int sampleRate() { return SAMPLE_RATE; }
    public void close() throws OrtException { session.close(); }

    public void speak(String text, Sink sink) throws Exception {
        speakFrom(text,0,sink);
    }

    public void speakFrom(String text,int completed,Sink sink) throws Exception {
        boolean latin=mode==Mode.LATIN;
        String normalized=latin ? Latin.normalize(text) : Pronunciation.normalize(text);
        if(smart) {
            new Phrases(pronunciation,completed,(tokens,first,tail,percent)->
                    sink.write(render(tokens,first,tail),percent)).split(normalized);
            return;
        }
        // Previously queued requests must preserve their original checkpoint boundaries.
        Matcher match=latin ? Latin.tokens(normalized) : Pronunciation.tokens(normalized);
        Pronunciation.Context context=mode==Mode.ENGLISH ? pronunciation.context(normalized) : null;
        List<Long> ids = new ArrayList<>();
        int phrase=0;
        while (match.find()) {
            String word = match.group();
            Pronunciation.Result result=context==null ? null : context.lookup(match);
            int punctuation = ";:,.!?".indexOf(word);
            if (punctuation >= 0) {
                if (ids.isEmpty()) continue;
                ids.add((long)punctuation+1);
            } else {
                byte[] phones=latin ? Latin.lookup(word)
                        : (context==null ? pronunciation.lookup(word) : result).phones;
                if(phones.length==0) continue;
                if (!ids.isEmpty()) ids.add(16L);
                for (byte p : phones) ids.add((long)(p & 255));
            }
            if (ids.size()>=180 || (punctuation>=3 && ids.size()>40)) {
                if(phrase>=completed) sink.write(render(ids,phrase==0),(int)(match.end()*100L/normalized.length()));
                phrase++;
                ids.clear();
            }
        }
        if (!ids.isEmpty() && phrase>=completed) sink.write(render(ids,phrase==0),100);
    }

    private short[] render(List<Long> ids, boolean first) throws Exception {
        long[] tokens = new long[ids.size()+3];
        for(int i=0;i<ids.size();i++) tokens[i+1]=ids.get(i);
        tokens[tokens.length-2]=10;
        return render(tokens,first,0);
    }

    private short[] render(long[] tokens,boolean first,int tailMillis) throws Exception {
        float[] style = new float[256];
        styles.position((tokens.length-1)*256);
        styles.get(style);
        try (OnnxTensor input = OnnxTensor.createTensor(env,new long[][]{tokens});
             OnnxTensor voice = OnnxTensor.createTensor(env,new float[][]{style});
             OnnxTensor speed = OnnxTensor.createTensor(env,new float[]{1f})) {
            Map<String,OnnxTensor> params = new HashMap<>();
            params.put("input_ids",input);
            params.put("style",voice);
            params.put("speed",speed);
            try (OrtSession.Result result = session.run(params)) {
                FloatBuffer wave = ((OnnxTensor)result.get(0)).getFloatBuffer();
                if(smart) return join(wave,first,tailMillis);
                LongBuffer durations = ((OnnxTensor)result.get(1)).getLongBuffer();
                int total=0;
                for(int i=0;i<durations.limit();i++) total+=durations.get(i);
                int frame = Math.max(1,Math.round((float)wave.limit()/Math.max(1,total)));
                int start = first ? 0 : frame*Math.max(0,(int)durations.get(0)-1);
                int end = wave.limit()-frame*Math.max(0,(int)durations.get(durations.limit()-1)-1);
                if (end<=start+frame) { start=0; end=wave.limit(); }
                return pcm(wave,start,end,0);
            }
        }
    }

    // Predicted sentinel durations sometimes overlap voiced samples. Trim only
    // measured quiet edges, preserving a guard for soft consonants on both sides.
    static short[] join(FloatBuffer wave,boolean first,int tailMillis) {
        int start=0,end=wave.limit();
        while(start<end && Math.abs(wave.get(start))<0.003f) start++;
        if(start==end) return pcm(wave,0,end,0);
        while(Math.abs(wave.get(end-1))<0.003f) end--;
        start=Math.max(0,start-(first ? 90 : 40)*SAMPLE_RATE/1000);
        int target=end+tailMillis*SAMPLE_RATE/1000;
        end=Math.min(target,wave.limit());
        return pcm(wave,start,end,target-end);
    }

    private static short[] pcm(FloatBuffer wave,int start,int end,int padding) {
        short[] pcm=new short[end-start+padding];
        for(int i=0;i<end-start;i++) {
            float fade=Math.min(120,Math.min(i,end-start-i-1))/120f;
            pcm[i]=(short)(32767*fade*Math.max(-1,Math.min(1,wave.get(start+i))));
        }
        return pcm;
    }
}
