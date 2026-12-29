package com.limelight.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import com.google.android.material.color.MaterialColors;
import com.limelight.R;

/**
 * The one focus look of the app's glass: a dark gap, a ring around it and a soft halo, drawn outside the view's bounds
 * so nothing moves when focus arrives. It shows on the next frame and is what a person sees from across a room.
 */
final class FocusRing {
    private final View view;
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gap = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint halo = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final float ringWidth;
    private final float gapWidth;
    private final float haloBlur = 0f;
    private final RectF rect = new RectF();
    private final Runnable invalidator;

    private final boolean onMoon;

    FocusRing(Context context) {
        this.view = null;
        this.onMoon = false;
        boolean highContrast = AppTheme.isHighContrast(context);
        ringWidth = context.getResources().getDimension(highContrast ? R.dimen.nj_hc_focus_ring_width : R.dimen.glass_ring_width);
        gapWidth = context.getResources().getDimension(R.dimen.glass_ring_gap);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(ringWidth);
        gap.setStyle(Paint.Style.STROKE);
        gap.setStrokeWidth(gapWidth);
        invalidator = null;
        refreshTheme(context);
    }

    FocusRing(View view, boolean onMoon) {
        this.view = view;
        this.onMoon = onMoon;
        Context context = view.getContext();
        boolean highContrast = AppTheme.isHighContrast(context);
        boolean dayOnMoon = onMoon && AppTheme.look(context) == AppTheme.Look.DAY;
        ringWidth = context.getResources().getDimension(highContrast ? R.dimen.nj_hc_focus_ring_width : R.dimen.glass_ring_width);
        gapWidth = context.getResources().getDimension(R.dimen.glass_ring_gap) * (dayOnMoon ? 0.5f : 1f);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(ringWidth);
        gap.setStyle(Paint.Style.STROKE);
        gap.setStrokeWidth(gapWidth);
        invalidator = view::invalidate;
        refreshTheme(context);
    }

    void refreshTheme(Context context) {
        AppThemePalette palette = AppThemePalette.getCurrent(context);
        ring.setColor(onMoon ? palette.getPrimaryTextColor() : palette.highlight);
        gap.setColor((0xB0 << 24) | (palette.background & 0x00FFFFFF));
    }

    /** How far the ring's outer side lies outside the shape it is drawn around. */
    float outset() {
        return gapWidth + ringWidth;
    }

    float ringWidth() {
        return ringWidth;
    }

    /** Under the view's content. */
    void drawHalo(Canvas canvas, float left, float top, float right, float bottom, float radius) { }

    /** Over the view's content, around the shape. */
    void drawRing(Canvas canvas, float left, float top, float right, float bottom, float radius) {
        float g = gapWidth / 2f;
        rect.set(left - g, top - g, right + g, bottom + g);
        canvas.drawRoundRect(rect, radius + g, radius + g, gap);
        float r = gapWidth + ringWidth / 2f;
        rect.set(left - r, top - r, right + r, bottom + r);
        canvas.drawRoundRect(rect, radius + r, radius + r, ring);
    }

    static void letOut(View view, View top) {
        ViewParent parent = view.getParent();
        while (parent instanceof ViewGroup && parent != top) {
            ((ViewGroup) parent).setClipChildren(false);
            ((ViewGroup) parent).setClipToPadding(false);
            parent = parent.getParent();
        }
    }
}
