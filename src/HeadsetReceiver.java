package app.tinyreader;

import android.app.PendingIntent;
import android.content.*;
import android.media.session.MediaSession;
import android.os.Build;
import android.view.KeyEvent;
import java.io.File;

/** Android can route a play press here after the paused session has shut down. */
public final class HeadsetReceiver extends BroadcastReceiver {
    private static final String STORE="headset";

    static void register(Context context,MediaSession session) {
        ComponentName receiver=new ComponentName(context,HeadsetReceiver.class);
        if(Build.VERSION.SDK_INT>=31) {
            session.setMediaButtonBroadcastReceiver(receiver);
        } else {
            // Android 8–11 fills in the KeyEvent when delivering this explicit intent.
            Intent button=new Intent(Intent.ACTION_MEDIA_BUTTON).setComponent(receiver);
            session.setMediaButtonReceiver(PendingIntent.getBroadcast(context,0,button,0));
        }
    }

    static void remember(Context context,File audio) {
        SharedPreferences.Editor edit=context.getSharedPreferences(STORE,Context.MODE_PRIVATE).edit();
        if(audio==null) edit.clear();
        else edit.putString("name",audio.getName()).putLong("modified",audio.lastModified());
        edit.apply();
    }

    static boolean toggle(int key) {
        return key==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || key==KeyEvent.KEYCODE_HEADSETHOOK;
    }

    @Override public void onReceive(Context context,Intent intent) {
        if(!Intent.ACTION_MEDIA_BUTTON.equals(intent.getAction())) return;
        KeyEvent event=intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
        if(event==null || event.getAction()!=KeyEvent.ACTION_DOWN || event.getRepeatCount()!=0) return;
        if(!toggle(event.getKeyCode()) && event.getKeyCode()!=KeyEvent.KEYCODE_MEDIA_PLAY) return;
        SharedPreferences prefs=context.getSharedPreferences(STORE,Context.MODE_PRIVATE);
        String name=prefs.getString("name",null);
        if(name==null) return;
        File audio=new File(context.getFilesDir(),name);
        if(!audio.isFile() || audio.lastModified()!=prefs.getLong("modified",-1) || Library.expired(audio)) {
            remember(context,null);
            return;
        }
        try {
            PlaybackService.open(context,audio);
        } catch(IllegalStateException denied) {
            // Android can restrict background launches. Keep the saved position.
        }
    }
}
