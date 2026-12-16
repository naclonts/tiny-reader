package app.tinyreader;

import ai.onnxruntime.*;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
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
    interface Assets { InputStream open(String name) throws IOException; }
    private final Map<String,byte[]> words = new HashMap<>(340000);
    private final FloatBuffer styles;
    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final OrtSession session;

    Kitten(Assets assets,Model model,ByteBuffer weights) throws Exception {
        this.model=model;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(assets.open("words.bin")))) {
            int n;
            while ((n=in.read()) != -1) {
                byte[] key = new byte[n], value = new byte[in.readUnsignedByte()];
                in.readFully(key);
                in.readFully(value);
                words.put(new String(key,StandardCharsets.UTF_8),value);
            }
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
    public int sampleRate() { return 24000; }
    public void close() throws OrtException { session.close(); }

    public void speak(String text, Sink sink) throws Exception {
        speakFrom(text,0,sink);
    }

    public void speakFrom(String text,int completed,Sink sink) throws Exception {
        String normalized = java.text.Normalizer.normalize(text,java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}","").replace('’','\'').toLowerCase(Locale.US);
        normalized = normalized.replace("ø","o").replace("ł","l").replace("ß","ss")
                .replace("æ","ae").replace("œ","oe").replace("đ","d");
        Matcher match = Pattern.compile("[a-z]+(?:'[a-z]+)*|[;:,.!?]").matcher(normalized);
        List<Long> ids = new ArrayList<>();
        int phrase=0;
        while (match.find()) {
            String word = match.group();
            int punctuation = ";:,.!?".indexOf(word);
            if (punctuation >= 0) {
                if (ids.isEmpty()) continue;
                ids.add((long)punctuation+1);
            } else {
                byte[] phones = words.get(word);
                if (phones == null) {
                    // Spell unknown names and abbreviations using letter pronunciations.
                    ByteArrayOutputStream letters = new ByteArrayOutputStream();
                    for (char c : word.toCharArray()) {
                        byte[] letter = words.get("@"+c);
                        if (letter != null) letters.write(letter);
                        if (letters.size()>200) break;
                    }
                    phones = letters.toByteArray();
                }
                if (!ids.isEmpty()) ids.add(16L);
                for (byte p : phones) ids.add((long)(p & 255));
            }
            if (ids.size()>=180 || (punctuation>=3 && ids.size()>40)) {
                if(phrase>=completed) sink.write(render(ids,phrase==0),match.end()*100/normalized.length());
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
                LongBuffer durations = ((OnnxTensor)result.get(1)).getLongBuffer();
                int total=0;
                for(int i=0;i<durations.limit();i++) total+=durations.get(i);
                int frame = Math.max(1,Math.round((float)wave.limit()/Math.max(1,total)));
                int start = first ? 0 : frame*Math.max(0,(int)durations.get(0)-1);
                int end = wave.limit()-frame*Math.max(0,(int)durations.get(durations.limit()-1)-1);
                if (end<=start+frame) { start=0; end=wave.limit(); }
                short[] pcm = new short[end-start];
                for(int i=0;i<pcm.length;i++) {
                    float fade=Math.min(120,Math.min(i,pcm.length-i-1))/120f;
                    pcm[i]=(short)(32767*fade*Math.max(-1,Math.min(1,wave.get(start+i))));
                }
                return pcm;
            }
        }
    }
}
