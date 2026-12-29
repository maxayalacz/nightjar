package com.limelight.console;

import android.content.Context;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.view.View;

import com.limelight.R;

import androidx.recyclerview.widget.RecyclerView;

/**
 * A list whose rows fade out only at its top, under a heading. The platform fades the bottom too, and ends that fade at
 * the bottom padding's edge: with clipToPadding off, rows below it stood bright under a hard line.
 */
public class TopFadeRecyclerView extends RecyclerView {
    public TopFadeRecyclerView(Context context) {
        super(context);
    }

    public TopFadeRecyclerView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public TopFadeRecyclerView(Context context, AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
    }

    @Override
    protected boolean isPaddingOffsetRequired() {
        return true;
    }

    @Override
    protected int getTopPaddingOffset() {
        return -getPaddingTop();
    }

    /** No fade while the control the keys are on stands in it: its ring lost its top edge there. */
    @Override
    public void requestChildFocus(View child, View focused) {
        super.requestChildFocus(child, focused);
        invalidate();
    }

    @Override
    protected float getTopFadingEdgeStrength() {
        return 0f;
    }

    @Override
    protected float getBottomFadingEdgeStrength() {
        return 0f;
    }
}
