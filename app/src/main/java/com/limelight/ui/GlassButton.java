package com.limelight.ui;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;

import androidx.core.content.res.ResourcesCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.limelight.R;

/**
 * A capsule button of the glass screens: solid moon for Play (the one thing that is never glass), or the control tint.
 * Focus rings it with the same ring as a cover, ink on the moon; the ring and the glow lie outside its bounds.
 */
public class GlassButton extends MaterialButton {
    private boolean moon;
    private boolean danger;
    private final boolean link;
    private final FocusRing focusRing;
    private final Paint glow = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final float glowBlur = 0f;
    private final float focusScale;
    private final float pressScale;
    private final Runnable invalidator = this::invalidate;
    private boolean startsLine;
    /** The room its words have beside others, kept while it starts a line. */
    private int restStart, restEnd;

    /** A button that cannot be pressed keeps its shape and fades its ink/fill, so nothing around it shifts or washes out. */
    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        setAlpha(1f);
        if (focusRing != null) refreshTheme();
    }

    /** Whether this is the quiet kind, whose words alone show while nothing is on it. */
    boolean isLink() {
        return link;
    }

    /**
     * A link that starts a line of its own has less room around its words. With them on the page's margin its box and ring then still end
     * inside the narrowest one, and a finger has as much as before. It is measured as it stands beside others when this is called.
     */
    void setStartsLine(boolean starts) {
        if (starts == startsLine) return;
        startsLine = starts;
        if (!starts) {
            setPaddingRelative(restStart, getPaddingTop(), restEnd, getPaddingBottom());
            return;
        }
        restStart = getPaddingStart();
        restEnd = getPaddingEnd();
        int words = getMeasuredWidth() - restStart - restEnd;
        int room = getResources().getDimensionPixelSize(R.dimen.nj_space_s);
        int touch = getResources().getDimensionPixelSize(R.dimen.touch_target);
        setPaddingRelative(room, getPaddingTop(), Math.max(room, touch - room - words), getPaddingBottom());
    }

    boolean startsLine() {
        return startsLine;
    }

    public GlassButton(Context context, AttributeSet attrs) {
        super(context, attrs);
        TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.GlassButton);
        moon = a.getBoolean(R.styleable.GlassButton_glassMoon, false);
        link = a.getBoolean(R.styleable.GlassButton_glassLink, false);
        a.recycle();
        android.content.res.Resources res = context.getResources();
        boolean reduced = Motion.reduced(context);
        focusScale = reduced ? 1f : ResourcesCompat.getFloat(res, R.dimen.nj_focus_scale_control);
        pressScale = reduced ? 1f : 0.97f;
        focusRing = new FocusRing(this, moon);
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) setDefaultFocusHighlightEnabled(false);
        refreshTheme();
    }

    /** Re-applies active AppThemePalette colors and One UI frosted glass styling to this button. */
    public void refreshTheme() {
        Context context = getContext();
        android.content.res.Resources res = context.getResources();
        AppThemePalette palette = AppThemePalette.getCurrent(context);
        boolean highContrast = AppTheme.isHighContrast(context);
        boolean enabled = isEnabled();
        int disabledInk = androidx.core.graphics.ColorUtils.setAlphaComponent(palette.getPrimaryTextColor(), 0x61);
        float capsuleRadius = res.getDimension(R.dimen.nj_radius_capsule);
        setBackgroundTintList(null);
        if (!enabled) {
            GradientDrawable shape = new GradientDrawable();
            shape.setCornerRadius(capsuleRadius);
            shape.setColor(link ? android.graphics.Color.TRANSPARENT : palette.getFrostedCardTint(0x3A121826));
            float outlineScale = Math.max(0f, com.limelight.preferences.PreferenceConfiguration
                    .readPreferences(context).cardOutlineThicknessPercent / 100f);
            float strokePx = outlineScale <= 0f ? 0f : Math.max(1f, res.getDisplayMetrics().density * outlineScale);
            if (!link && (strokePx > 0f || highContrast)) {
                shape.setStroke(highContrast ? Math.max(1, Math.round(res.getDisplayMetrics().density)) : Math.round(strokePx),
                        highContrast ? palette.getCardRimColor() : AppThemePalette.withAlpha(palette.getCardRimColor(), 0.55f));
            }
            setTextColor(disabledInk);
            setIconTint(android.content.res.ColorStateList.valueOf(disabledInk));
            setBackground(shape);
        } else if (moon) {
            GradientDrawable shape = new GradientDrawable();
            shape.setCornerRadius(capsuleRadius);
            shape.setColor(palette.accent);
            int onAccent = androidx.core.graphics.ColorUtils.calculateLuminance(palette.accent) > 0.45
                    ? 0xFF0B0E14 : 0xFFFFFFFF;
            setTextColor(onAccent);
            setIconTint(android.content.res.ColorStateList.valueOf(onAccent));
            glow.setColor((0x66 << 24) | (palette.accent & 0x00FFFFFF));
            setBackground(shape);
        } else if (link) {
            GradientDrawable shape = new GradientDrawable();
            shape.setCornerRadius(capsuleRadius);
            shape.setColor(android.graphics.Color.TRANSPARENT);
            setTextColor(palette.accent);
            setIconTint(android.content.res.ColorStateList.valueOf(palette.accent));
            setBackground(shape);
        } else {
            int fill = palette.getFrostedCardTint(0x52121826);
            int rim = highContrast ? palette.getPrimaryTextColor() : palette.getCardRimColor();
            float outlineScale = Math.max(0f, com.limelight.preferences.PreferenceConfiguration
                    .readPreferences(context).cardOutlineThicknessPercent / 100f);
            float strokePx = outlineScale <= 0f ? 0f : Math.max(1f, res.getDisplayMetrics().density * outlineScale);
            PortalShaderView psv = !PortalBackgroundHelper.isRobolectric()
                    ? PortalBackgroundHelper.getShaderView(PortalBackgroundHelper.activityOf(context)) : null;
            if (psv != null && AppThemePalette.isLiveBlurEffective(context)) {
                if (getBackground() instanceof FlowingAuroraView.FrostedCardDrawable) {
                    FlowingAuroraView.FrostedCardDrawable existing =
                            (FlowingAuroraView.FrostedCardDrawable) getBackground();
                    existing.updateStyle(FlowingAuroraView.CornerMode.ALL, capsuleRadius, fill, null, psv);
                    existing.setRimColor(rim);
                    existing.setStrokeWidthPx(strokePx);
                } else {
                    FlowingAuroraView.FrostedCardDrawable frosted = new FlowingAuroraView.FrostedCardDrawable(
                            this, null, psv, FlowingAuroraView.CornerMode.ALL, capsuleRadius, fill, strokePx);
                    frosted.setRimColor(rim);
                    setBackground(frosted);
                }
            } else {
                GradientDrawable shape = new GradientDrawable();
                shape.setCornerRadius(capsuleRadius);
                shape.setColor(fill);
                if (strokePx > 0f) {
                    shape.setStroke(Math.round(strokePx), rim);
                }
                setBackground(shape);
            }
            setTextColor(palette.getPrimaryTextColor());
            setIconTint(android.content.res.ColorStateList.valueOf(palette.getPrimaryTextColor()));
        }
        focusRing.refreshTheme(context);
        invalidate();
    }

    /** This control floats over covers with nothing to frost it: the denser fill keeps its words readable on bright art. */
    public void setOverArt() {
        AppThemePalette palette = AppThemePalette.getCurrent(getContext());
        int fill = (0xC8 << 24) | (palette.surface & 0x00FFFFFF);
        if (getBackground() instanceof GradientDrawable) {
            ((GradientDrawable) getBackground()).setColor(fill);
        } else if (getBackground() instanceof FlowingAuroraView.FrostedCardDrawable) {
            float capsuleRadius = getResources().getDimension(R.dimen.nj_radius_capsule);
            ((FlowingAuroraView.FrostedCardDrawable) getBackground()).updateStyle(
                    FlowingAuroraView.CornerMode.ALL, capsuleRadius, fill, null, null);
        }
    }

    /** Visually isolated outlined soft-danger treatment for destructive actions such as Quit game. */
    public void setDanger() {
        danger = true;
        int dangerInk = 0xFFFF6B6B;
        setTextColor(dangerInk);
        setIconTint(android.content.res.ColorStateList.valueOf(dangerInk));
        int strokePx = Math.max(1, Math.round(getResources().getDisplayMetrics().density));
        if (getBackground() instanceof GradientDrawable) {
            GradientDrawable gd = (GradientDrawable) getBackground();
            gd.setColor(0x2EFF4D4D);
            gd.setStroke(strokePx, 0x80FF6B6B);
        } else {
            GradientDrawable gd = new GradientDrawable();
            gd.setCornerRadius(getResources().getDimension(R.dimen.nj_radius_capsule));
            gd.setColor(0x2EFF4D4D);
            gd.setStroke(strokePx, 0x80FF6B6B);
            setBackground(gd);
        }
    }

    @Override
    protected void onFocusChanged(boolean gainFocus, int direction, android.graphics.Rect previously) {
        super.onFocusChanged(gainFocus, direction, previously);
        retarget();
    }

    @Override
    public void setPressed(boolean pressed) {
        boolean changed = pressed != isPressed();
        super.setPressed(pressed);
        if (changed) retarget();
    }

    private void retarget() {
        Springs.scale(this, isPressed() ? pressScale : isFocused() ? focusScale : 1f,
                isPressed() ? Springs.Kind.PRESS : Springs.Kind.FOCUS);
    }

    @Override
    public void draw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        float r = h / 2f;
        if (isFocused()) focusRing.drawHalo(canvas, 0, 0, w, h, r);
        super.draw(canvas);
        if (isFocused()) focusRing.drawRing(canvas, 0, 0, w, h, r);
    }

    public void setMoon(boolean moon) {
        if (this.moon == moon) return;
        this.moon = moon;
        refreshTheme();
    }

    public boolean isDanger() {
        return danger;
    }
}
