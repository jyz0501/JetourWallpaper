package com.qianxian.JetourWallpaper;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.widget.FrameLayout;

/** 画廊根布局：拦截横向拖动以切换主题，不拦截子控件的单击。 */
public class SwipeGalleryLayout extends FrameLayout {

    private static final int TOUCH_SLOP = 28;
    private static final int SWIPE_DISTANCE = 48;

    private float downX, downY;
    private boolean swiping;
    private Runnable onSwipeLeft, onSwipeRight;

    public SwipeGalleryLayout(Context c) { super(c); }
    public SwipeGalleryLayout(Context c, AttributeSet a) { super(c, a); }

    public void setSwipeCallbacks(Runnable left, Runnable right) {
        onSwipeLeft = left;
        onSwipeRight = right;
    }

    private void recordDown(MotionEvent ev) {
        downX = ev.getX();
        downY = ev.getY();
        swiping = false;
    }

    private void checkSwipe(MotionEvent ev) {
        float dx = ev.getX() - downX;
        float dy = ev.getY() - downY;
        if (!swiping && Math.abs(dx) > TOUCH_SLOP && Math.abs(dx) > Math.abs(dy) * 1.2f) {
            swiping = true;
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            recordDown(ev);
        } else if (action == MotionEvent.ACTION_MOVE) {
            checkSwipe(ev);
        }
        return swiping;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            recordDown(ev);
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            checkSwipe(ev);
            return true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (swiping) {
                float dx = ev.getX() - downX;
                if (action == MotionEvent.ACTION_UP && Math.abs(dx) > SWIPE_DISTANCE) {
                    if (dx < 0 && onSwipeLeft != null) onSwipeLeft.run();
                    else if (dx > 0 && onSwipeRight != null) onSwipeRight.run();
                }
                swiping = false;
                return true;
            }
        }
        return super.onTouchEvent(ev);
    }
}
