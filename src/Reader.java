package app.tinyreader;

import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.*;
import android.text.*;
import android.text.method.LinkMovementMethod;
import android.text.style.URLSpan;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public class Reader extends Activity {
    private int INK,PALE,MUTED,PAPER,CARD,ACCENT,GOLD;
    private boolean dark;
    private ImageButton appearance;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private LinearLayout library;
    private final Set<File> saving=new HashSet<>();
    private EditText editor;
    private String editorSource=Wav.PASTED;
    private TextView status;
    private Button read, link, pdf, clear;
    private RadioButton nano,mini,english,latin;
    private SharedPreferences bookmarks;
    private PlaybackService service;
    private File revealPlayer;
    private boolean bound;
    private final PlaybackService.Listener playbackListener=message->{
        if(message!=null) status.setText(message);
        syncGeneration();
    };
    private final ServiceConnection connection=new ServiceConnection() {
        public void onServiceConnected(ComponentName name,IBinder binder) {
            service=((PlaybackService.LocalBinder)binder).service();
            service.attach(playbackListener);
            syncGeneration();
        }
        public void onServiceDisconnected(ComponentName name) {
            service=null;
            syncGeneration();
        }
    };
    private LinearLayout queue,ready;
    private TextView progress;
    private Button listenNow;
    private LinearLayout updateCard;
    private TextView updateMessage;
    private Button updateAction,checkUpdates;
    private final Runnable updateListener=this::showUpdate;
    private ProgressBar progressBar;
    private ScrollView scroll;
    private final GenerationService.Listener generationListener=new GenerationService.Listener() {
        public void changed() { syncGeneration(); }
        public void progress() { updateProgress(); }
    };
    private final Handler timer=new Handler(Looper.getMainLooper());

    private boolean wantsDark() {
        int mode=getPreferences(MODE_PRIVATE).getInt("appearance",0);
        int night=getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mode==2 || (mode==0 && night==Configuration.UI_MODE_NIGHT_YES);
    }

    private void applyAppearance() {
        dark=wantsDark();
        // This project builds without a generated R class.
        int theme=getResources().getIdentifier(dark?"Night":"Parchment","style",getPackageName());
        if(theme!=0) setTheme(theme);
        else setTheme(dark?android.R.style.Theme_Material_NoActionBar:android.R.style.Theme_Material_Light_NoActionBar);
        PAPER=dark?0xff1d1918:0xfff7ecd4;
        CARD=dark?0xff2b2421:0xfffff9ea;
        PALE=dark?0xff463932:0xffeddbb9;
        INK=dark?0xffffefd3:0xff39261f;
        MUTED=dark?0xffd2bfa7:0xff695241;
        ACCENT=dark?0xfff29c89:0xff872e37;
        GOLD=dark?0xff96754d:0xffc49b5b;
    }

    private void chooseAppearance() {
        SharedPreferences prefs=getPreferences(MODE_PRIVATE);
        new AlertDialog.Builder(this).setTitle("Appearance")
                .setSingleChoiceItems(new String[]{"Use device setting","Parchment","Night"},
                        prefs.getInt("appearance",0),(dialog,choice)->{
                    dialog.dismiss();
                    prefs.edit().putInt("appearance",choice).apply();
                    if(wantsDark()!=dark) recreate();
                }).setNegativeButton("Cancel",null).show();
    }

    // Keep long transcripts out of the saved-state Bundle and its Binder size limit.
    private static final class Draft {
        final String text,source;
        final int start,end;
        Draft(EditText editor,String source) {
            this.text=editor.getText().toString();
            this.source=source;
            start=editor.getSelectionStart();
            end=editor.getSelectionEnd();
        }
    }
    @Override public Object onRetainNonConfigurationInstance() {
        return new Draft(editor,editorSource);
    }
    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        // Defer recreation during an import or save until setBusy(false).
        if(editor.isEnabled() && wantsDark()!=dark) recreate();
    }

    private int dp(int n) { return Math.round(n*getResources().getDisplayMetrics().density); }
    private GradientDrawable box(int color) {
        GradientDrawable shape=new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(9));
        if(color==CARD) shape.setStroke(Math.max(1,dp(1)),GOLD);
        return shape;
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
        b.setTextColor(primary?PAPER:INK);
        b.setTextSize(primary?17:14);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(10),0,dp(10),0);
        b.setMinHeight(dp(48));
        b.setStateListAnimator(null);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(primary?0x33ffffff:0x33872e37),
                box(primary?ACCENT:PALE),null));
        b.setOnClickListener(onClick);
        return b;
    }
    private void flex(LinearLayout row,View child) {
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,-2,1);
        params.setMarginEnd(dp(6));
        row.addView(child,params);
    }
    private void gap(LinearLayout parent,int height) { parent.addView(new Space(this),-1,dp(height)); }

    private RadioButton option(String name) {
        RadioButton option=new RadioButton(this);
        option.setId(View.generateViewId());
        option.setText(name);
        option.setTextSize(15);
        option.setTextColor(INK);
        option.setMinHeight(dp(48));
        option.setButtonTintList(ColorStateList.valueOf(ACCENT));
        option.setLayoutParams(new RadioGroup.LayoutParams(0,-2,1));
        return option;
    }

    private RadioGroup modelPicker() {
        RadioGroup options=new RadioGroup(this);
        options.setOrientation(LinearLayout.HORIZONTAL);
        options.setPadding(dp(6),0,dp(6),0);
        nano=option("Nano · 17M");
        mini=option("Mini · 82M");
        options.addView(nano);
        options.addView(mini);
        SharedPreferences prefs=getPreferences(MODE_PRIVATE);
        boolean useMini=Kitten.Model.MINI.name().equals(prefs.getString("model",""));
        options.check((useMini?mini:nano).getId());
        options.setOnCheckedChangeListener((group,id)->{
            Kitten.Model choice=id==mini.getId() ? Kitten.Model.MINI : Kitten.Model.NANO;
            prefs.edit().putString("model",choice.name()).apply();
        });
        return options;
    }

    private RadioGroup languagePicker() {
        RadioGroup options=new RadioGroup(this);
        options.setOrientation(LinearLayout.HORIZONTAL);
        options.setPadding(dp(6),0,dp(6),0);
        english=option("English");
        latin=option("Classical Latin");
        options.addView(english);
        options.addView(latin);
        SharedPreferences prefs=getPreferences(MODE_PRIVATE);
        options.check((prefs.getBoolean("latin",false)?latin:english).getId());
        options.setOnCheckedChangeListener((group,id)->prefs.edit().putBoolean("latin",id==latin.getId()).apply());
        return options;
    }

    boolean latinSelected() { return latin.isChecked(); }

    private void masthead(LinearLayout body) {
        LinearLayout row=group(true);
        ImageView seal=new ImageView(this);
        seal.setImageResource(getApplicationInfo().icon);
        row.addView(seal,dp(52),dp(52));
        LinearLayout names=group(false);
        names.setPadding(dp(10),0,0,0);
        TextView title=label("Tiny Reader",getResources().getConfiguration().screenWidthDp<360?25:30,ACCENT);
        title.setPadding(0,0,0,0);
        title.setTypeface(Typeface.SERIF,Typeface.BOLD);
        names.addView(title);
        TextView voice=label("Otis    ·    Kitten TTS 2",13,MUTED);
        voice.setPadding(0,0,0,0);
        names.addView(voice);
        flex(row,names);
        appearance=new ImageButton(this);
        appearance.setImageResource(getResources().getIdentifier("appearance","drawable",getPackageName()));
        appearance.setColorFilter(ACCENT);
        appearance.setBackground(new RippleDrawable(ColorStateList.valueOf(PALE),null,box(INK)));
        appearance.setContentDescription("Appearance");
        appearance.setTooltipText("Appearance");
        appearance.setOnClickListener(v->chooseAppearance());
        row.addView(appearance,dp(48),dp(48));
        body.addView(row);
        LinearLayout rule=group(true);
        for(int i=0;i<3;i++) {
            View piece=new View(this);
            piece.setBackgroundColor(i==1?ACCENT:GOLD);
            if(i==1) {
                piece.setRotation(45);
                LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(dp(6),dp(6));
                params.setMargins(dp(10),0,dp(10),0);
                rule.addView(piece,params);
            } else rule.addView(piece,new LinearLayout.LayoutParams(0,dp(1),1));
        }
        body.addView(rule,-1,dp(28));
    }

    public void onCreate(Bundle state) {
        applyAppearance();
        super.onCreate(state);
        bookmarks=getSharedPreferences(PlaybackService.BOOKMARKS,MODE_PRIVATE);
        getWindow().setStatusBarColor(PAPER);
        getWindow().setNavigationBarColor(PAPER);
        getWindow().getDecorView().setSystemUiVisibility(dark?0:View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        scroll=new ScrollView(this);
        scroll.setBackgroundColor(PAPER);
        scroll.setFillViewport(true);
        LinearLayout body=group(false);
        body.setPadding(dp(16),dp(18),dp(16),dp(32));
        scroll.addView(body);
        masthead(body);
        updateCard=group(false);
        updateCard.setPadding(dp(12),dp(8),dp(12),dp(12));
        updateCard.setBackground(box(CARD));
        updateMessage=label("",15,INK);
        updateAction=button("",true,v->{
            if(Updates.ready()) Updates.install(this);
            else Updates.download(this);
        });
        updateCard.addView(updateMessage);
        updateCard.addView(updateAction,-1,-2);
        updateCard.setVisibility(View.GONE);
        body.addView(updateCard);
        LinearLayout options=group(false);
        options.setBackground(box(CARD));
        options.addView(modelPicker());
        View divider=new View(this);
        divider.setBackgroundColor(PALE);
        options.addView(divider,-1,dp(1));
        options.addView(languagePicker());
        body.addView(options);
        gap(body,12);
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
        Draft draft=(Draft)getLastNonConfigurationInstance();
        if(draft!=null) {
            editor.setText(draft.text);
            editorSource=draft.source;
            if(draft.start>=0 && draft.end>=0) editor.setSelection(draft.start,draft.end);
        }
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
        editor.setTypeface(Typeface.SERIF);
        editor.setLineSpacing(dp(3),1f);
        editor.setGravity(Gravity.TOP);
        editor.setPadding(dp(16),dp(14),dp(16),dp(14));
        editor.setVerticalScrollBarEnabled(true);
        editor.setOnTouchListener((v,e)->{
            if(v.canScrollVertically(1)||v.canScrollVertically(-1))
                v.getParent().requestDisallowInterceptTouchEvent(e.getAction()!=MotionEvent.ACTION_UP);
            return false;
        });
        editor.setBackground(box(CARD));
        body.addView(editor,-1,dp(168));
        gap(body,12);
        read=button("Add to queue",true,v->generate());
        read.setMinHeight(dp(54));
        body.addView(read,-1,-2);
        status=label("Speech stays on this device.",14,MUTED);
        status.setGravity(Gravity.CENTER);
        body.addView(status);
        ready=group(false);
        ready.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(ready);
        queue=group(false);
        body.addView(queue);
        gap(body,18);
        TextView heading=label("Recordings",24,ACCENT);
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
        checkUpdates=button("Check for updates",false,v->{
            Updates.check(this,true);
            scroll.post(()->scroll.smoothScrollTo(0,0));
        });
        body.addView(checkUpdates,-1,-2);
        CheckBox auto=new CheckBox(this);
        auto.setText("Check GitHub daily when I open the app");
        auto.setTextColor(MUTED);
        auto.setTextSize(14);
        auto.setMinHeight(dp(48));
        auto.setChecked(Updates.prefs(this).getBoolean("automatic",true));
        auto.setOnCheckedChangeListener((button,enabled)->Updates.prefs(this).edit().putBoolean("automatic",enabled).apply());
        body.addView(auto);
        setContentView(scroll);
        Expiry.schedule(this);
        if(draft==null) openNotification(getIntent());
    }

    private void showUpdate() {
        Updates.Release release=Updates.available();
        checkUpdates.setEnabled(!Updates.busy());
        updateMessage.setText(Updates.message());
        updateCard.setVisibility(Updates.message().isEmpty()?View.GONE:View.VISIBLE);
        updateAction.setVisibility(release!=null && !Updates.busy() ? View.VISIBLE : View.GONE);
        if(release!=null) updateAction.setText(Updates.ready() ? "Install v"+release.version :
                "Download v"+release.version+" · "+Math.round(release.size/1000000f)+" MB");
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
        for(View v:new View[]{editor,link,pdf,clear,read,nano,mini,english,latin,appearance}) {
            v.setEnabled(!value);
            v.setAlpha(value?0.65f:1f);
        }
        status.setText(message);
        if(!value && !isDestroyed() && wantsDark()!=dark) recreate();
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
                        setBusy(false,String.format("%,d characters imported. Review before queuing.",imported.text.length()));
                    }
                });
            } catch(Exception ex) {
                runOnUiThread(()->setBusy(false,"Couldn’t import. Try a public HTTPS page or an unlocked text PDF."));
            }
        });
    }

    private void generate() {
        String text=editor.getText().toString().trim();
        if(text.isEmpty()) { status.setText("Paste text or import a document first."); return; }
        if(text.matches("https?://\\S+")) { askLink(); return; }
        String source=editorSource;
        Kitten.Model model=mini.isChecked()?Kitten.Model.MINI:Kitten.Model.NANO;
        Speech.Mode mode=latinSelected() ? Speech.Mode.LATIN : Speech.Mode.ENGLISH;
        enqueue(null,()->Pending.create(getFilesDir(),null,text,source,model,mode));
    }

    private boolean inQueue(File entry) {
        return saving.contains(entry) || GenerationService.queued(entry);
    }

    private void regenerate(File entry) {
        if(inQueue(entry)) return;
        saving.add(entry);
        refresh();
        enqueue(entry,()->{
            Wav.Details details=Library.details(entry);
            if(details.transcript==null) throw new IOException("No transcript");
            return Pending.create(getFilesDir(),entry,details.transcript,details.source,
                    Kitten.Model.forRecording(details.model),details.mode);
        });
    }

    private void enqueue(File previous,Callable<Pending> save) {
        if(previous==null) setBusy(true,"Saving to queue…");
        worker.execute(()->{
            try {
                Pending job=save.call();
                runOnUiThread(()->{
                    saving.remove(previous);
                    GenerationService.enqueue(getApplicationContext(),job);
                    if(isDestroyed() || previous!=null) return;
                    editor.setText("");
                    setBusy(false,"Speech stays on this device.");
                });
            } catch(Exception e) {
                runOnUiThread(()->{
                    if(isDestroyed()) return;
                    if(previous==null) setBusy(false,"Couldn’t save recording. Check available storage.");
                    else {
                        saving.remove(previous);
                        status.setText("Couldn’t queue this recording. Check the transcript and available storage.");
                        refresh();
                    }
                });
            }
        });
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                !=android.content.pm.PackageManager.PERMISSION_GRANTED &&
                !getPreferences(MODE_PRIVATE).getBoolean("askedNotifications",false)) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("askedNotifications",true).apply();
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},2);
        }
    }

    private void updateProgress() {
        Pending job=GenerationService.current;
        if(job==null || progress==null) return;
        int restore=GenerationService.restorePercent;
        String state=job.cancelled?"Cancelling…":job.paused?"Pausing…":
                restore>=0?"Rebuilding saved audio · "+restore+"%":
                GenerationService.percent>0?"Recording · "+GenerationService.percent+"%":
                job.savedPhrases==0?"Preparing…":"Recording · <1%";
        if(listenNow!=null) listenNow.setText(listenLabel(job));
        progress.setText(job.model.label+" · "+job.mode.label+" · "+state);
        progressBar.setProgress(restore>=0 ? restore : GenerationService.percent);
    }

    private void pauseRecording(Pending job,boolean pause) {
        try { GenerationService.setPaused(this,job,pause); }
        catch(IOException e) { Toast.makeText(this,"Couldn’t save queue. Check storage.",Toast.LENGTH_SHORT).show(); }
    }

    private void move(Pending job,int index) {
        try { GenerationService.move(job,index); }
        catch(IOException e) { Toast.makeText(this,"Couldn’t save order. Check storage.",Toast.LENGTH_SHORT).show(); }
    }

    private Button grip(LinearLayout list,View card,Pending job,int index,int count) {
        Button handle=button("≡",false,v->{
            // Also offer tap and keyboard controls when dragging isn't convenient.
            PopupMenu menu=new PopupMenu(this,v);
            if(index>1) menu.getMenu().add("Move to top").setOnMenuItemClickListener(i->{move(job,0);return true;});
            if(index>0) menu.getMenu().add("Move up").setOnMenuItemClickListener(i->{move(job,index-1);return true;});
            if(index<count-1) menu.getMenu().add("Move down").setOnMenuItemClickListener(i->{move(job,index+1);return true;});
            if(index<count-2) menu.getMenu().add("Move to bottom").setOnMenuItemClickListener(i->{move(job,count-1);return true;});
            menu.show();
        });
        handle.setContentDescription("Reorder "+Library.title(job.target)+", "+(index+1)+" of "+count);
        handle.setTextSize(28);
        handle.setPadding(0,0,0,0);
        handle.setBackground(null);
        handle.setTextColor(MUTED);
        handle.setOnTouchListener(new QueueDrag(scroll,list,card,destination->move(job,destination)));
        return handle;
    }

    private void syncGeneration() {
        queue.removeAllViews();
        progress=null;
        progressBar=null;
        listenNow=null;
        List<Pending> jobs=GenerationService.queue();
        if(!jobs.isEmpty()) {
            gap(queue,10);
            LinearLayout header=group(true);
            TextView heading=label("Queue · "+jobs.size(),22,ACCENT);
            heading.setTypeface(Typeface.SERIF,Typeface.BOLD);
            flex(header,heading);
            boolean anyRunning=false;
            int count=0;
            for(Pending job:jobs) if(!job.failed() && !job.cancelled) {
                count++;
                if(!job.paused) anyRunning=true;
            }
            if(count>1) {
                boolean pause=anyRunning;
                Button all=button(pause?"Pause all":"Resume all",false,v->pauseRecording(null,pause));
                all.setEnabled(pause || GenerationService.current==null);
                header.addView(all);
            }
            queue.addView(header);
            LinearLayout list=group(false);
            queue.addView(list);
            for(int i=0;i<jobs.size();i++) addJob(list,jobs.get(i),i,jobs.size());
        }
        refresh();
    }

    private void retry(Pending job) {
        try { GenerationService.retry(this,job); }
        catch(IOException e) { status.setText("Couldn’t resume recording. Check storage."); }
    }

    private void showFailure(Pending job) {
        String saved=job.savedPhrases==0 ? "No saved phrases found. Retry starts from the beginning." :
                String.format("%,d saved %s · %d%% of text\nRetry rebuilds the audio from saved phrases and continues where it stopped.",
                        job.savedPhrases,job.savedPhrases==1?"phrase":"phrases",job.progress);
        String info=job.failure+"\nFree space now · "+Failure.megabytes(job.dir.getUsableSpace())+
                "\nModel · "+job.model.label+"\n\n"+saved;
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Why it stopped").setMessage(info)
                .setPositiveButton("Retry",(d,w)->retry(job)).setNegativeButton("Close",null).show();
        if(job.savedPhrases>0) worker.execute(()->{
            long bytes=job.savedAudioBytes();
            long seconds=bytes/(2L*Kitten.SAMPLE_RATE);
            String audio=String.format("\nSaved audio · %dh %02dm %02ds · %s",
                    seconds/3600,seconds/60%60,seconds%60,Failure.megabytes(bytes));
            runOnUiThread(()->{
                if(dialog.isShowing() && !isDestroyed()) dialog.setMessage(info+audio);
            });
        });
    }

    private void cancelRecording(Pending job) {
        try { GenerationService.cancel(job); }
        catch(IOException e) { status.setText("Couldn’t cancel recording."); }
    }

    private String listenLabel(Pending job) {
        int saved=bookmarks.getInt(job.bookmark(),0);
        return saved>0 ? "Resume audio · "+Playback.time(saved) :
                "Listen now · "+Playback.time(job.live.duration())+" ready";
    }

    private void addJob(LinearLayout list,Pending job,int index,int count) {
        boolean active=job==GenerationService.current;
        boolean stopping=active && (job.cancelled || job.paused);
        LinearLayout slot=group(false);
        slot.setPadding(0,dp(8),0,0);
        list.addView(slot);
        LinearLayout card=group(false);
        slot.addView(card);
        card.setBackground(box(CARD));
        card.setPadding(dp(14),dp(8),dp(14),dp(12));
        String title=Library.title(job.target);
        LinearLayout row=group(true);
        LinearLayout info=group(false);
        TextView name=label(title,17,INK);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(name);
        String state=job.failed()?"Needs retry":job.paused?"Paused":"Waiting";
        if(job.progress>0) state+=" · "+job.progress+"%";
        TextView detail=label(job.model.label+" · "+job.mode.label+" · "+state,14,MUTED);
        info.addView(detail);
        flex(row,info);
        if(count>1) row.addView(grip(list,slot,job,index,count),dp(48),dp(48));
        card.addView(row);
        if(active) {
            progress=detail;
            progressBar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
            progressBar.setProgressTintList(ColorStateList.valueOf(ACCENT));
            progressBar.setProgressBackgroundTintList(ColorStateList.valueOf(PALE));
            card.addView(progressBar,-1,dp(8));
            updateProgress();
        }
        gap(card,6);
        LinearLayout controls=group(true);
        if(job.failed()) {
            Button details=button("Why it stopped  ›",false,v->showFailure(job));
            details.setContentDescription("Why it stopped: "+title);
            card.addView(details,-1,-2);
            gap(card,6);
        }
        boolean listenable=job.live.duration()>0 && !job.cancelled;
        if(listenable) {
            boolean selected=service!=null && service.liveJob()==job;
            boolean playing=selected && service.isPlaying();
            if(selected) {
                if(service.waiting()) card.addView(label("Caught up · Waiting for more audio…",14,MUTED));
                else if(!playing && (job.paused || job.failed()) && playback().position()>=job.live.duration())
                    card.addView(label("Caught up · "+(job.failed()?"Retry":"Resume recording")+" to hear more.",14,MUTED));
                addTransport(card);
                if(playing && job.dir.equals(revealPlayer)) reveal(card);
            }
            String listen=playing ? "Pause audio" : selected ? "Resume audio" : listenLabel(job);
            Button audio=button(listen,true,v->{
                revealPlayer=playing ? null : job.dir;
                if(service!=null && service.liveJob()==job) service.setPlaying(!service.isPlaying());
                else try { PlaybackService.listen(this,job); }
                catch(RuntimeException ex) {
                    revealPlayer=null;
                    status.setText("Couldn’t start playback. Try again.");
                }
            });
            if(active && !selected) listenNow=audio;
            card.addView(audio,-1,-2);
            gap(card,6);
        }
        String action=job.failed()?"Retry":job.paused?"Resume":"Pause";
        if(listenable && !job.failed()) action+=" recording";
        Button toggle=button(action,false,v->{
            if(job.failed()) retry(job);
            else pauseRecording(job,!job.paused);
        });
        toggle.setContentDescription(action+" "+title);
        toggle.setEnabled(!stopping);
        flex(controls,toggle);
        Button cancel=button("Cancel",false,v->{
            if(job.savedPhrases==0 && !job.failed()) cancelRecording(job);
            else new AlertDialog.Builder(this).setTitle("Discard saved progress?")
                    .setMessage("Cancelling removes this item and its saved audio from the queue.")
                    .setNegativeButton("Keep",null)
                    .setPositiveButton("Discard",(d,w)->cancelRecording(job)).show();
        });
        cancel.setEnabled(!stopping);
        cancel.setContentDescription("Cancel "+title);
        flex(controls,cancel);
        card.addView(controls);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        openNotification(intent);
    }

    private void openNotification(Intent intent) {
        File audio=GenerationService.readyAudio(this,intent);
        if(audio==null) return;
        GenerationService.completed=audio;
        showReady();
        ready.post(()->scroll.smoothScrollTo(0,ready.getTop()));
    }

    private void showReady() {
        File audio=GenerationService.completed;
        if(audio!=null && (!audio.isFile() || Library.expired(audio))) {
            GenerationService.dismiss(this,audio);
            audio=null;
        }
        if(Objects.equals(ready.getTag(),audio)) return;
        ready.setTag(audio);
        ready.removeAllViews();
        if(audio==null) return;
        File file=audio;
        gap(ready,8);
        LinearLayout row=group(true);
        row.setBackground(box(PALE));
        row.setPadding(dp(14),dp(8),dp(10),dp(8));
        flex(row,label("Ready · "+Library.title(file),16,INK));
        row.addView(button("Play",true,v->play(file)));
        ready.addView(row);
    }

    private Playback playback() { return service==null ? null : service.current(); }

    private void play(File file) {
        revealPlayer=file;
        if(service!=null && file.equals(service.audio())) {
            if(service.isPlaying()) revealPlayer=null;
            service.setPlaying(!service.isPlaying());
            return;
        }
        try {
            PlaybackService.open(this,file);
        } catch(RuntimeException e) {
            revealPlayer=null;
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
            content.addView(label("Voice · "+details.voice+" · "+details.mode.label,16,MUTED));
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
                source.setLinkTextColor(ACCENT);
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
            transcript.setTypeface(Typeface.SERIF);
            transcript.setTextIsSelectable(true);
            transcript.setLineSpacing(dp(3),1f);
            content.addView(transcript);
            ScrollView scroll=new ScrollView(this);
            scroll.setBackgroundColor(PAPER);
            scroll.addView(content);
            AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle("Recording details").setView(scroll)
                    .setPositiveButton("Close",null);
            if(!audio.exists() && details.transcript!=null && !inQueue(file))
                dialog.setNeutralButton("Regenerate",(d,w)->regenerate(file));
            dialog.show();
        } catch(IOException e) {
            Toast.makeText(this,"Couldn’t load recording details.",Toast.LENGTH_SHORT).show();
        }
    }

    private void addTransport(LinearLayout card) {
        Playback active=playback();
        Pending job=service.liveJob();
        if(service.isPlaying() && !service.waiting())
            card.addView(new Waveform(this,service.audio(),job==null ? null : job.live,active,ACCENT,MUTED),-1,dp(48));
        SeekBar bar=new SeekBar(this);
        bar.setMax(active.duration);
        bar.setContentDescription("Recording position");
        bar.setMinimumHeight(dp(48));
        bar.setProgressTintList(ColorStateList.valueOf(ACCENT));
        bar.setThumbTintList(ColorStateList.valueOf(ACCENT));
        card.addView(bar);
        LinearLayout row=group(true);
        TextView elapsed=label("",14,INK);
        elapsed.setGravity(Gravity.CENTER);

        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            private boolean dragging;
            public void onStartTrackingTouch(SeekBar view) { dragging=true; }
            public void onProgressChanged(SeekBar view,int ms,boolean user) {
                elapsed.setText(Playback.time(ms)+" / "+Playback.time(view.getMax()));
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
        elapsed.setText(Playback.time(position)+" / "+Playback.time(bar.getMax()));
        bar.postDelayed(new Runnable() {
            public void run() {
                if(!bar.isAttachedToWindow() || active!=playback()) return;
                if(!bar.isPressed()) {
                    if(bar.getMax()!=active.duration) {
                        bar.setMax(active.duration);
                        elapsed.setText(Playback.time(active.position())+" / "+Playback.time(active.duration));
                    }
                    bar.setProgress(active.position());
                }
                bar.postDelayed(this,500);
            }
        },500);
    }

    // Adding a waveform and transport can push controls below the viewport.
    private void reveal(View card) {
        revealPlayer=null;
        card.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            public void onLayoutChange(View v,int l,int t,int r,int b,int ol,int ot,int or,int ob) {
                v.removeOnLayoutChangeListener(this);
                v.requestRectangleOnScreen(new Rect(0,0,r-l,b-t));
            }
        });
    }

    private void refresh() {
        library.removeAllViews();
        showReady();
        File[] files=Library.scan(getFilesDir());
        File playing=service==null ? null : service.audio();
        if(playing!=null && (!playing.exists() || Library.expired(playing))) {
            service.stop(); // The listener rebuilds the library after release.
            return;
        }
        Set<String> stale=new HashSet<>(bookmarks.getAll().keySet());
        for(Pending job:GenerationService.queue()) stale.remove(job.bookmark());
        Arrays.sort(files,(a,b)->Long.compare(b.lastModified(),a.lastModified()));
        for(File entry:files) {
            File f=Library.audio(entry);
            boolean available=f.exists() && !Library.expired(f);
            String key=Playback.key(f);
            if(available) stale.remove(key);
            gap(library,10);
            LinearLayout card=group(false);
            card.setBackground(box(CARD));
            card.setPadding(dp(14),dp(8),dp(14),dp(12));
            card.addView(label(Library.title(entry),17,INK));
            card.setOnClickListener(v->showDetails(entry));
            long seconds=Library.seconds(entry);
            LinearLayout info=group(true);
            flex(info,label(String.format(Locale.US,"%tb %<te   ·   %d:%02d",new Date(entry.lastModified()),seconds/60,seconds%60),13,MUTED));
            info.addView(label("Details  ›",14,ACCENT));
            card.addView(info);
            if(f.equals(playing)) addTransport(card);
            LinearLayout controls=group(true);
            boolean pending=inQueue(entry);
            if(available) {
                int saved=bookmarks.getInt(key,0);
                String title=f.equals(playing) ? (service.isPlaying()?"Pause":"Play")
                        : saved>0 ? "Resume · "+Playback.time(saved) : "Play";
                flex(controls,button(title,false,v->play(f)));
            } else if(pending) {
                flex(controls,label("In queue",14,MUTED));
            } else {
                if(Library.canRestore(entry)) {
                    Button restore=button("Regenerate",false,v->regenerate(entry));
                    flex(controls,restore);
                } else flex(controls,label("No saved transcript",14,MUTED));
            }
            if(!pending) controls.addView(button("Delete",false,v->new AlertDialog.Builder(this)
                    .setTitle("Delete entry and audio?").setNegativeButton("Cancel",null)
                    .setPositiveButton("Delete",(d,w)->{
                        if(service!=null && f.equals(service.audio())) service.stop();
                        GenerationService.dismiss(this,f);
                        if(!Library.delete(entry)) status.setText("Couldn’t delete this entry.");
                        refresh();
                    }).show()));
            card.addView(controls);
            library.addView(card);
            if(f.equals(revealPlayer) && f.equals(playing) && service.isPlaying()) reveal(card);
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
        Updates.attach(updateListener);
        showUpdate();
        Updates.check(this,false);
        bound=bindService(new Intent(this,PlaybackService.class),connection,BIND_AUTO_CREATE);
    }

    @Override protected void onStop() {
        if(service!=null) service.detach(playbackListener);
        service=null;
        if(bound) unbindService(connection);
        bound=false;
        Updates.detach(updateListener);
        super.onStop();
    }

    protected void onResume() {
        super.onResume();
        try {
            GenerationService.resume(this);
        } catch(IOException | IllegalArgumentException e) {
            status.setText("Couldn’t read saved progress.");
        }
        GenerationService.listener=generationListener;
        syncGeneration();
        timer.postDelayed(check,60000);
    }

    protected void onPause() {
        if(service!=null) service.savePosition();
        if(GenerationService.listener==generationListener) GenerationService.listener=null;
        timer.removeCallbacks(check);
        super.onPause();
    }
    protected void onDestroy() {
        worker.shutdown();
        super.onDestroy();
    }
}
