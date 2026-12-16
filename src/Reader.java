package app.tinyreader;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.text.*;
import android.text.method.LinkMovementMethod;
import android.text.style.URLSpan;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

public class Reader extends Activity {
    private static final int INK=0xff163e35, PALE=0xffe1ebdf, MUTED=0xff50645e, PAPER=0xfff6f6ef;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private LinearLayout library;
    private EditText editor;
    private String editorSource=Wav.PASTED;
    private TextView status;
    private Button read, link, pdf, clear;
    private RadioButton nano,mini;
    private boolean miniAvailable;
    private SharedPreferences bookmarks;
    private PlaybackService service;
    private boolean bound;
    private final PlaybackService.Listener playbackListener=message->{
        if(message!=null) status.setText(message);
        refresh();
    };
    private final ServiceConnection connection=new ServiceConnection() {
        public void onServiceConnected(ComponentName name,IBinder binder) {
            service=((PlaybackService.LocalBinder)binder).service();
            service.attach(playbackListener);
            refresh();
        }
        public void onServiceDisconnected(ComponentName name) {
            service=null;
            refresh();
        }
    };
    private Button discard;
    private Pending displayed;
    private boolean generating;
    private File regenerating;
    private Button regenerationButton;
    private int progress;
    private final Handler timer=new Handler(Looper.getMainLooper());

    private int dp(int n) { return Math.round(n*getResources().getDisplayMetrics().density); }
    private void box(View view,int color,int radius) {
        GradientDrawable shape=new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        view.setBackground(shape);
    }
    private LinearLayout group(boolean horizontal) {
        LinearLayout layout=new LinearLayout(this);
        layout.setOrientation(horizontal?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        if(horizontal) layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }
    private TextView label(String value,int size,int color) {
        TextView t=new TextView(this);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setPadding(0,dp(5),0,dp(5));
        return t;
    }
    private Button button(String title,boolean primary,View.OnClickListener onClick) {
        Button b=new Button(this);
        b.setText(title);
        b.setAllCaps(false);
        b.setTextColor(primary?Color.WHITE:INK);
        b.setTextSize(primary?17:14);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(12),0,dp(12),0);
        b.setMinHeight(dp(48));
        b.setStateListAnimator(null);
        box(b,primary?INK:PALE,16);
        b.setOnClickListener(onClick);
        return b;
    }
    private void flex(LinearLayout row,View child) {
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,-2,1);
        params.setMarginEnd(dp(6));
        row.addView(child,params);
    }
    private void gap(LinearLayout parent,int height) { parent.addView(new Space(this),-1,dp(height)); }

    private RadioButton modelOption(String name) {
        RadioButton option=new RadioButton(this);
        option.setId(View.generateViewId());
        option.setText(name);
        option.setTextSize(15);
        option.setTextColor(INK);
        option.setMinHeight(dp(48));
        option.setButtonTintList(android.content.res.ColorStateList.valueOf(INK));
        option.setLayoutParams(new RadioGroup.LayoutParams(0,-2,1));
        return option;
    }

    private RadioGroup modelPicker() {
        RadioGroup options=new RadioGroup(this);
        options.setOrientation(LinearLayout.HORIZONTAL);
        box(options,PALE,16);
        options.setPadding(dp(6),0,dp(6),0);
        nano=modelOption("Nano · 17M");
        try {
            List<String> bundled=Arrays.asList(getAssets().list(""));
            miniAvailable=bundled.contains(Kitten.Model.MINI.weights) && bundled.contains(Kitten.Model.MINI.styles);
        } catch(IOException ignored) { miniAvailable=false; }
        mini=modelOption(miniAvailable?"Mini · 82M":"Mini · Not installed");
        mini.setEnabled(miniAvailable);
        if(!miniAvailable) mini.setAlpha(0.55f);
        options.addView(nano);
        options.addView(mini);
        SharedPreferences prefs=getPreferences(MODE_PRIVATE);
        boolean useMini=miniAvailable && Kitten.Model.MINI.name().equals(prefs.getString("model",""));
        options.check((useMini?mini:nano).getId());
        options.setOnCheckedChangeListener((group,id)->{
            Kitten.Model choice=id==mini.getId() ? Kitten.Model.MINI : Kitten.Model.NANO;
            prefs.edit().putString("model",choice.name()).apply();
        });
        return options;
    }

    public void onCreate(Bundle state) {
        super.onCreate(state);
        bookmarks=getSharedPreferences(PlaybackService.BOOKMARKS,MODE_PRIVATE);
        getWindow().setStatusBarColor(PAPER);
        getWindow().setNavigationBarColor(PAPER);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        ScrollView scroll=new ScrollView(this);
        scroll.setBackgroundColor(PAPER);
        scroll.setFillViewport(true);
        LinearLayout body=group(false);
        body.setPadding(dp(20),dp(24),dp(20),dp(32));
        scroll.addView(body);
        TextView title=label("Tiny Reader",36,INK);
        title.setTypeface(Typeface.SERIF,Typeface.BOLD);
        body.addView(title);
        body.addView(label("Otis    /    English    ·    Kitten TTS 2",14,MUTED));
        gap(body,8);
        body.addView(modelPicker());
        gap(body,18);
        LinearLayout actions=group(true);
        link=button("Fetch link",false,v->askLink());
        pdf=button("Open PDF",false,v->startActivityForResult(
                new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/pdf"),1));
        clear=button("Clear",false,v->editor.setText(""));
        flex(actions,link);
        flex(actions,pdf);
        actions.addView(clear);
        body.addView(actions);
        gap(body,12);
        editor=new EditText(this);
        editor.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int start,int count,int after) {
                // Edits keep the original source. Clearing or replacing everything starts fresh.
                if(start==0 && count==s.length()) editorSource=Wav.PASTED;
            }
            public void onTextChanged(CharSequence s,int start,int before,int count) {}
            public void afterTextChanged(Editable s) {}
        });
        editor.setHint("Paste text here, or import an article or PDF…");
        editor.setTextColor(INK);
        editor.setHintTextColor(MUTED);
        editor.setTextSize(17);
        editor.setGravity(Gravity.TOP);
        editor.setPadding(dp(16),dp(14),dp(16),dp(14));
        editor.setVerticalScrollBarEnabled(true);
        editor.setOnTouchListener((v,e)->{
            if(v.canScrollVertically(1)||v.canScrollVertically(-1))
                v.getParent().requestDisallowInterceptTouchEvent(e.getAction()!=MotionEvent.ACTION_UP);
            return false;
        });
        box(editor,Color.WHITE,18);
        body.addView(editor,-1,dp(182));
        gap(body,12);
        read=button("Read aloud",true,v->generate());
        body.addView(read,-1,dp(54));
        discard=button("Discard saved progress",false,v->GenerationService.cancel());
        discard.setVisibility(View.GONE);
        body.addView(discard);
        status=label("Speech stays on this device.",14,MUTED);
        body.addView(status);
        gap(body,18);
        TextView heading=label("Recordings",24,INK);
        heading.setTypeface(Typeface.SERIF,Typeface.BOLD);
        body.addView(heading);
        library=group(false);
        body.addView(library);
        try {
            String version=getPackageManager().getPackageInfo(getPackageName(),0).versionName;
            if(!TextUtils.isEmpty(version)) {
                body.addView(new Space(this),new LinearLayout.LayoutParams(-1,dp(16),1));
                TextView footer=label("Tiny Reader v"+version,12,MUTED);
                footer.setGravity(Gravity.CENTER);
                body.addView(footer);
            }
        } catch(android.content.pm.PackageManager.NameNotFoundException ignored) {
            // The version is optional if package metadata is unavailable.
        }
        setContentView(scroll);
        Expiry.schedule(this);
    }

    private void askLink() {
        EditText url=new EditText(this);
        url.setSingleLine();
        url.setHint("https://…");
        url.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);
        String pasted=editor.getText().toString().trim();
        if(pasted.startsWith("https://") && !pasted.contains(" ")) url.setText(pasted);
        new AlertDialog.Builder(this).setTitle("Fetch an article")
            .setMessage("Connect to this site and replace the editor with its text.")
            .setView(url).setNegativeButton("Cancel",null)
            .setPositiveButton("Fetch",(d,w)->{
                String address=url.getText().toString().trim();
                importText(()->Imports.link(address));
            }).show();
    }

    protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(request==1 && result==RESULT_OK && data!=null && data.getData()!=null)
            importText(()->Imports.pdf(this,data.getData()));
    }

    private void setBusy(boolean value,String message) {
        if(!value) {
            generating=false;
            regenerating=null;
        }
        for(View v:new View[]{editor,link,pdf,clear,read,nano,mini}) {
            if(v==mini && !miniAvailable) continue;
            v.setEnabled(!value);
            v.setAlpha(value?0.65f:1f);
        }
        read.setText(generating?"Cancel recording":"Read aloud");
        if(generating) { read.setEnabled(true); read.setAlpha(1f); }
        if(generating && GenerationService.paused) read.setText("Resume recording");
        discard.setVisibility(generating && GenerationService.paused ? View.VISIBLE : View.GONE);
        status.setText(message);
        refresh();
    }

    private void importText(Callable<Imports> source) {
        setBusy(true,"Extracting text…");
        worker.execute(()->{
            try {
                Imports imported=source.call();
                runOnUiThread(()->{
                    if(imported.text.isEmpty()) setBusy(false,"No text found. Try a text PDF or paste the article.");
                    else {
                        editor.setText(imported.text);
                        editorSource=imported.source;
                        setBusy(false,"Review the text before reading.");
                    }
                });
            } catch(Exception ex) {
                runOnUiThread(()->setBusy(false,"Couldn’t import. Try a public HTTPS page or an unlocked text PDF."));
            }
        });
    }


    private void generate() {
        if(generating) {
            if(GenerationService.paused) GenerationService.launch(this,displayed);
            else GenerationService.cancel();
            return;
        }
        String text=editor.getText().toString().trim();
        if(text.isEmpty()) { status.setText("Paste text or import a document first."); return; }
        if(text.matches("https?://\\S+")) { askLink(); return; }
        if(text.length()>50000) { status.setText("Read up to 50,000 characters at a time."); return; }
        record(text,editorSource,null,miniAvailable && mini.isChecked()?Kitten.Model.MINI:Kitten.Model.NANO);
    }

    private void regenerate(File entry) {
        if(!editor.isEnabled()) return;
        try {
            Wav.Details details=Library.details(entry);
            if(details.transcript==null) return;
            Kitten.Model model=Kitten.Model.forRecording(details.model);
            if(model==Kitten.Model.MINI && !miniAvailable) {
                new AlertDialog.Builder(this).setTitle("Regenerate with Nano?")
                        .setMessage("This entry used Mini, which isn’t included in this build.")
                        .setNegativeButton("Cancel",null)
                        .setPositiveButton("Use Nano",(d,w)->record(details.transcript,details.source,entry,Kitten.Model.NANO))
                        .show();
                return;
            }
            record(details.transcript,details.source,entry,model);
        } catch(IllegalArgumentException e) {
            Toast.makeText(this,"This recording’s model is unavailable.",Toast.LENGTH_SHORT).show();
        } catch(IOException e) {
            Toast.makeText(this,"Couldn’t load transcript.",Toast.LENGTH_SHORT).show();
        }
    }

    private void record(String text,String source,File previous,Kitten.Model model) {
        if(service!=null && service.current()!=null) service.stop();
        try {
            Pending job=Pending.create(getFilesDir(),previous,text,source,model);
            GenerationService.launch(this,job);
            if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    !=android.content.pm.PackageManager.PERMISSION_GRANTED &&
                    !getPreferences(MODE_PRIVATE).getBoolean("askedNotifications",false)) {
                getPreferences(MODE_PRIVATE).edit().putBoolean("askedNotifications",true).apply();
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},2);
            }
        } catch(IOException e) {
            status.setText("Couldn’t save recording progress. Check available storage.");
        }
    }

    private void syncGeneration() {
        Pending job=GenerationService.current;
        if(job!=null) {
            progress=GenerationService.percent;
            boolean changed=displayed!=job || GenerationService.paused || "Resume recording".contentEquals(read.getText());
            if(changed) {
                displayed=job;
                generating=true;
                regenerating=job.previous;
                if(job.previous==null && editor.length()==0) {
                    editor.setText(job.text);
                    editorSource=job.source;
                    if(job.model==Kitten.Model.MINI && miniAvailable) mini.setChecked(true);
                    else nano.setChecked(true);
                }
                setBusy(true,GenerationService.message);
            } else {
                status.setText(GenerationService.message);
                if(regenerationButton!=null) regenerationButton.setText("Cancel · "+progress+"%");
            }
        } else if(generating || GenerationService.message!=null) {
            File audio=GenerationService.completed;
            GenerationService.completed=null;
            displayed=null;
            setBusy(false,GenerationService.message);
            GenerationService.message=null;
            if(audio!=null && hasWindowFocus() && !isFinishing()) play(audio);
        }
    }

    private Playback playback() { return service==null ? null : service.current(); }

    private void play(File file) {
        if(service!=null && file.equals(service.audio())) {
            service.setPlaying(!service.isPlaying());
            return;
        }
        try {
            PlaybackService.open(this,file);
        } catch(RuntimeException e) {
            status.setText("Couldn’t start playback. Try again.");
        }
    }

    private void showDetails(File file) {
        try {
            Wav.Details details=Library.details(file);
            File audio=Library.audio(file);
            LinearLayout content=group(false);
            content.setPadding(dp(24),dp(8),dp(24),dp(16));
            content.addView(label(details.model,16,INK));
            content.addView(label("Voice · "+details.voice,16,MUTED));
            if(audio.exists()) {
                String format=Library.legacy(file) ? "WAV" : "AAC · M4A";
                content.addView(label("File size · "+android.text.format.Formatter.formatFileSize(this,audio.length())+
                        " · "+format,16,MUTED));
            } else content.addView(label("Audio removed",16,MUTED));
            gap(content,12);
            TextView origin=label("Source",19,INK);
            origin.setTypeface(Typeface.SERIF,Typeface.BOLD);
            content.addView(origin);
            TextView source=label(details.source,16,INK);
            if(details.source.startsWith("https://")) {
                SpannableString url=new SpannableString(details.source);
                url.setSpan(new URLSpan(details.source),0,url.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                source.setText(url);
                source.setLinkTextColor(INK);
                source.setMovementMethod(LinkMovementMethod.getInstance());
            } else source.setTextIsSelectable(true);
            content.addView(source);
            gap(content,12);
            TextView heading=label("Transcript",19,INK);
            heading.setTypeface(Typeface.SERIF,Typeface.BOLD);
            content.addView(heading);
            String text=details.transcript;
            if(text==null) text="This recording was made before Tiny Reader saved transcripts.";
            TextView transcript=label(text,16,INK);
            transcript.setTextIsSelectable(true);
            transcript.setLineSpacing(dp(3),1f);
            content.addView(transcript);
            ScrollView scroll=new ScrollView(this);
            scroll.setBackgroundColor(PAPER);
            scroll.addView(content);
            AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle("Recording details").setView(scroll)
                    .setPositiveButton("Close",null);
            if(!audio.exists() && details.transcript!=null && editor.isEnabled())
                dialog.setNeutralButton("Regenerate",(d,w)->regenerate(file));
            dialog.show();
        } catch(IOException e) {
            Toast.makeText(this,"Couldn’t load recording details.",Toast.LENGTH_SHORT).show();
        }
    }

    private void addTransport(LinearLayout card) {
        Playback active=playback();
        SeekBar bar=new SeekBar(this);
        bar.setMax(active.duration);
        bar.setContentDescription("Recording position");
        bar.setMinimumHeight(dp(48));
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(INK));
        bar.setThumbTintList(android.content.res.ColorStateList.valueOf(INK));
        card.addView(bar);
        LinearLayout row=group(true);
        TextView elapsed=label("",14,INK);
        elapsed.setGravity(Gravity.CENTER);
        String total=Playback.time(bar.getMax());
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            private boolean dragging;
            public void onStartTrackingTouch(SeekBar view) { dragging=true; }
            public void onProgressChanged(SeekBar view,int ms,boolean user) {
                elapsed.setText(Playback.time(ms)+" / "+total);
                if(user && !dragging && playback()==active) active.seek(ms);
            }
            public void onStopTrackingTouch(SeekBar view) {
                dragging=false;
                if(playback()==active) active.seek(view.getProgress());
            }
        });
        Button back=button("−15 s",false,v->{
            if(playback()==active) { active.skip(-Playback.STEP_MS); bar.setProgress(active.position()); }
        });
        back.setContentDescription("Rewind 15 seconds");
        Button ahead=button("+15 s",false,v->{
            if(playback()==active) { active.skip(Playback.STEP_MS); bar.setProgress(active.position()); }
        });
        ahead.setContentDescription("Skip forward 15 seconds");
        row.addView(back);
        flex(row,elapsed);
        row.addView(ahead);
        card.addView(row);
        gap(card,8);
        int position=active.position();
        bar.setProgress(position);
        elapsed.setText(Playback.time(position)+" / "+total);
        bar.postDelayed(new Runnable() {
            public void run() {
                if(!bar.isAttachedToWindow() || active!=playback()) return;
                if(!bar.isPressed()) bar.setProgress(active.position());
                bar.postDelayed(this,500);
            }
        },500);
    }

    private void refresh() {
        library.removeAllViews();
        regenerationButton=null;
        File[] files=Library.scan(getFilesDir());
        File playing=service==null ? null : service.audio();
        if(playing!=null && (!playing.exists() || Library.expired(playing))) {
            service.stop(); // The listener rebuilds the library after release.
            return;
        }
        Set<String> stale=new HashSet<>(bookmarks.getAll().keySet());
        Arrays.sort(files,(a,b)->Long.compare(b.lastModified(),a.lastModified()));
        for(File entry:files) {
            File f=Library.audio(entry);
            boolean available=f.exists() && !Library.expired(f);
            String key=Playback.key(f);
            if(available) stale.remove(key);
            gap(library,10);
            LinearLayout card=group(false);
            box(card,Color.WHITE,16);
            card.setPadding(dp(14),dp(8),dp(14),dp(12));
            String name=entry.getName();
            card.addView(label(name.substring(name.indexOf('-')+1,name.lastIndexOf('.')),17,INK));
            card.setOnClickListener(v->showDetails(entry));
            long seconds=Library.seconds(entry);
            LinearLayout info=group(true);
            flex(info,label(String.format(Locale.US,"%tb %<te   ·   %d:%02d",new Date(entry.lastModified()),seconds/60,seconds%60),13,MUTED));
            info.addView(label("Details  ›",14,INK));
            card.addView(info);
            if(f.equals(playing)) addTransport(card);
            LinearLayout controls=group(true);
            boolean pending=entry.equals(regenerating);
            if(available) {
                int saved=bookmarks.getInt(key,0);
                String title=f.equals(playing) ? (service.isPlaying()?"Pause":"Play")
                        : saved>0 ? "Resume · "+Playback.time(saved) : "Play";
                flex(controls,button(title,false,v->play(f)));
            } else if(pending) {
                regenerationButton=button(GenerationService.paused?"Resume":"Cancel · "+progress+"%",false,v->generate());
                flex(controls,regenerationButton);
            } else {
                if(Library.canRestore(entry)) {
                    Button restore=button("Regenerate",false,v->regenerate(entry));
                    restore.setEnabled(editor.isEnabled());
                    restore.setAlpha(restore.isEnabled()?1f:0.5f);
                    flex(controls,restore);
                } else flex(controls,label("No saved transcript",14,MUTED));
            }
            if(!pending) controls.addView(button("Delete",false,v->new AlertDialog.Builder(this)
                    .setTitle("Delete entry and audio?").setNegativeButton("Cancel",null)
                    .setPositiveButton("Delete",(d,w)->{
                        if(service!=null && f.equals(service.audio())) service.stop();
                        if(!Library.delete(entry)) status.setText("Couldn’t delete this entry.");
                        refresh();
                    }).show()));
            card.addView(controls);
            library.addView(card);
        }
        if(!stale.isEmpty()) {
            SharedPreferences.Editor edit=bookmarks.edit();
            for(String key:stale) edit.remove(key);
            edit.apply();
        }
        if(library.getChildCount()==0) library.addView(label("Your first recording will appear here.",15,MUTED));
    }

    private final Runnable check=new Runnable() {
        public void run() {
            refresh();
            timer.postDelayed(this,60000);
        }
    };
    @Override protected void onStart() {
        super.onStart();
        bound=bindService(new Intent(this,PlaybackService.class),connection,BIND_AUTO_CREATE);
    }

    @Override protected void onStop() {
        if(service!=null) service.detach(playbackListener);
        service=null;
        if(bound) unbindService(connection);
        bound=false;
        super.onStop();
    }

    protected void onResume() {
        super.onResume();
        GenerationService.listener=this::syncGeneration;
        try {
            if(GenerationService.current==null) {
                Pending job=Pending.load(getFilesDir());
                if(job!=null) GenerationService.launch(this,job);
            }
            syncGeneration();
        } catch(IOException | IllegalArgumentException e) {
            status.setText("Couldn’t read saved progress.");
        }
        check.run();
    }

    protected void onPause() {
        if(service!=null) service.savePosition();
        GenerationService.listener=null;
        timer.removeCallbacks(check);
        super.onPause();
    }
    protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }
}
