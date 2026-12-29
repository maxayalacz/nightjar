package com.limelight.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.util.AttributeSet;
import android.view.View;

import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.google.android.material.slider.Slider;
import com.limelight.R;

/** A slider in the theme's look (Widget.Nightjar.Slider), with the app's focus ring around its knob. */
public class GlassSlider extends Slider {
    private final FocusRing ring;
    private boolean ringOnRow;

    public GlassSlider(Context context) {
        this(context, null);
    }

    public GlassSlider(Context context, AttributeSet attrs) {
        super(context, attrs);
        ring = new FocusRing(StreamGlass.themed(context));
        refreshTheme();
    }

    /** Updates thumb fill, thumb rim stroke, active/inactive tracks, and focus halo to match active theme. */
    public void refreshTheme() {
        Context context = getContext();
        boolean contrast = AppTheme.isHighContrast(context);
        AppThemePalette palette = AppThemePalette.getCurrent(context);
        int thumbColor = contrast
                ? ContextCompat.getColor(context, R.color.nj_hc_color_moon)
                : palette.highlight;
        int activeColor = contrast
                ? ContextCompat.getColor(context, R.color.nj_hc_color_moon)
                : palette.accent;
        int inactiveColor = contrast
                ? ContextCompat.getColor(context, R.color.nj_hc_color_rim)
                : ColorUtils.setAlphaComponent(palette.getSecondaryTextColor(), 0x48);
        setThumbTintList(ColorStateList.valueOf(thumbColor));
        setThumbStrokeColor(ColorStateList.valueOf(activeColor));
        setTrackActiveTintList(ColorStateList.valueOf(activeColor));
        setTrackInactiveTintList(ColorStateList.valueOf(inactiveColor));
        setHaloTintList(ColorStateList.valueOf(ColorUtils.setAlphaComponent(activeColor, 0x55)));
    }

    /** The row around the slider shows the focus: the knob then has no ring of its own. */
    void setRingOnRow() {
        ringOnRow = true;
    }

    @Override
    public void draw(Canvas canvas) {
        super.draw(canvas);
        if (!isFocused() || ringOnRow) return;
        float part = (getValue() - getValueFrom()) / (getValueTo() - getValueFrom());
        if (getLayoutDirection() == View.LAYOUT_DIRECTION_RTL) part = 1f - part;
        float x = getTrackSidePadding() + part * getTrackWidth(), y = getHeight() / 2f, r = getThumbWidth() / 2f;
        ring.drawRing(canvas, x - r, y - r, x + r, y + r, r);
    }
}
