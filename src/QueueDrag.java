package app.tinyreader;

import android.view.*;
import android.widget.*;
import java.util.function.IntConsumer;

/** A grip moves one card. Its siblings preview the drop position until release. */
final class QueueDrag implements View.OnTouchListener {
    private final ScrollView scroll;
    private final LinearLayout list;
    private final View card;
    private final IntConsumer drop;
    private final int slop,edge;
    private final int[] location=new int[2];
    private float downY,y;
    private int startScroll,from,to;
    private boolean dragging;

    QueueDrag(ScrollView scroll,LinearLayout list,View card,IntConsumer drop) {
        this.scroll=scroll;
        this.list=list;
        this.card=card;
        this.drop=drop;
        slop=ViewConfiguration.get(list.getContext()).getScaledTouchSlop();
        edge=Math.round(48*list.getResources().getDisplayMetrics().density);
    }

    @Override public boolean onTouch(View handle,MotionEvent event) {
        y=event.getRawY();
        switch(event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                from=to=list.indexOfChild(card);
                downY=y;
                startScroll=scroll.getScrollY();
                handle.getParent().requestDisallowInterceptTouchEvent(true);
                break;
            case MotionEvent.ACTION_MOVE:
                if(!dragging && Math.abs(y-downY)>slop) {
                    dragging=true;
                    card.setTranslationZ(edge/6f);
                    handle.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                }
                if(dragging) position();
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                boolean moved=dragging;
                dragging=false;
                list.removeCallbacks(autoScroll);
                handle.getParent().requestDisallowInterceptTouchEvent(false);
                card.setTranslationZ(0);
                for(int i=0;i<list.getChildCount();i++) list.getChildAt(i).setTranslationY(0);
                if(event.getActionMasked()==MotionEvent.ACTION_UP) {
                    if(!moved) handle.performClick();
                    else if(to!=from) drop.accept(to);
                }
                break;
        }
        return true;
    }

    private void position() {
        list.removeCallbacks(autoScroll);
        float dy=y-downY+scroll.getScrollY()-startScroll;
        // Use the finger's full travel for ranking. A tall card must be able
        // to pass a shorter first or last card while staying inside the list.
        float center=(card.getTop()+card.getBottom())/2f+dy;
        card.setTranslationY(Math.max(-card.getTop(),Math.min(list.getHeight()-card.getBottom(),dy)));
        to=0;
        for(int i=0;i<list.getChildCount();i++) {
            View other=list.getChildAt(i);
            if(other==card) continue;
            boolean before=(other.getTop()+other.getBottom())/2f<center;
            if(before) to++;
            other.setTranslationY(i<from && !before ? card.getHeight() :
                    i>from && before ? -card.getHeight() : 0);
        }
        scroll.getLocationOnScreen(location);
        float local=y-location[1];
        if(local<edge || local>scroll.getHeight()-edge) list.postOnAnimation(autoScroll);
    }

    private final Runnable autoScroll=new Runnable() {
        public void run() {
            if(!dragging || !card.isAttachedToWindow()) return;
            int previous=scroll.getScrollY();
            scroll.scrollBy(0,y-location[1]<edge ? -edge/6 : edge/6);
            if(previous!=scroll.getScrollY()) position();
        }
    };
}
