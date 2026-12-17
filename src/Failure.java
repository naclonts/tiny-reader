package app.tinyreader;

import java.io.*;
import java.text.DateFormat;
import java.util.*;

/** Only controlled explanations and exception types are saved. Platform error
 * messages may contain transcript fragments, filenames or a source URL. */
final class Failure {
    enum Stage {
        START("Starting the recording service", "Open Tiny Reader and retry with the app in the foreground."),
        READ("Reading the saved transcript", "Check that device storage is available, then retry."),
        MODEL("Loading the voice model", "Close other apps and retry. If it persists, check the app installation."),
        PREPARE("Starting the AAC encoder", "Close other audio or video apps and retry."),
        RESTORE("Rebuilding audio from saved phrases", "Check free space and retry. Rebuilding the audio file can take a while."),
        SPEECH("Generating speech", "Retry to continue from the last saved phrase. If it fails at the same point, note the model and phrase count."),
        SAVE("Saving a phrase", "Check free space on this device and retry."),
        ENCODE("Encoding audio", "Check free space, close other audio or video apps and retry."),
        FINALIZE("Finishing the AAC file", "Check free space and retry to rebuild the audio file."),
        PUBLISH("Saving to Recordings", "Check free space and retry to save the recording."),
        CANCEL("Removing the recording", "Check device storage before trying to cancel again."),
        TIMEOUT("Running in the background", "Android reached its background processing time limit. Reopen Tiny Reader and retry.");

        final String label,advice;
        Stage(String label,String advice) { this.label=label; this.advice=advice; }
    }

    static final String UNKNOWN="Reason unavailable\n\nNo error details were saved. Older versions only marked the recording for retry.";

    static String describe(Stage stage,Throwable error,long freeBytes) {
        String reason=stage.label+" failed";
        String advice=stage.advice;
        if(stage==Stage.TIMEOUT) reason="Android stopped recording";
        for(Throwable cause=error;cause!=null;cause=cause.getCause()) {
            String message=String.valueOf(cause.getMessage()).toLowerCase(Locale.ROOT);
            if(message.contains("enospc") || message.contains("no space left") || message.contains("edquot")) {
                reason="Not enough storage";
                advice="Free space on your device, then retry. Keep the recording and Tiny Reader’s app data.";
                break;
            } else if(cause instanceof OutOfMemoryError || message.contains("enomem")) {
                reason="Not enough memory";
                advice="Close other apps and retry. Very long documents may exceed the memory available to Tiny Reader.";
                break;
            } else if(cause instanceof SecurityException) {
                reason="Android denied access";
            } else if(cause instanceof IOException && "no speech".equals(message)) {
                reason="No speech generated";
                advice="Check that the text includes readable English words.";
            } else if(message.equals("aac input timeout") || message.equals("aac output timeout")) {
                reason="AAC encoder timed out";
            }
        }
        String diagnostic=error==null ? "" : "\nError · "+error.getClass().getSimpleName();
        return reason+"\n\n"+advice+"\n\nStep · "+stage.label+diagnostic+
                "\nFree space at failure · "+megabytes(freeBytes)+
                "\n"+DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT).format(new Date());
    }

    static String megabytes(long bytes) {
        return String.format("%,.1f MB",bytes/1000000.0);
    }

    static String read(File marker) {
        if(!marker.exists()) return null;
        if(marker.length()==0) return UNKNOWN;
        try(DataInputStream in=new DataInputStream(new FileInputStream(marker))) {
            return in.readUTF();
        } catch(IOException e) { return UNKNOWN; }
    }
}
