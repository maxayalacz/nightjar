/**
 * One choice of the controller settings' card: a part of the controller with its value under the name, or a vibration strength.
 */
package com.limelight.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;

import androidx.appcompat.content.res.AppCompatResources;
import androidx.appcompat.widget.AppCompatCheckedTextView;
import androidx.core.widget.TextViewCompat;

import com.limelight.R;

final class PartTile extends AppCompatCheckedTextView {
    private final FocusRing ring;
    private final float radius;
    private static final float DISABLED_ALPHA = 0.38f;
    /** The chosen tile's edge: the two fills alone are too close to tell apart. */
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF shape = new RectF();
    private ForegroundColorSpan soft;
    private String name = "", value = "";

    PartTile(Context context) {
        super(context);
        ring = new FocusRing(this, false);
        radius = getResources().getDimension(R.dimen.nj_radius_control);
        TextViewCompat.setTextAppearance(this, R.style.TextAppearance_Nightjar_Label);
        edge.setStyle(Paint.Style.STROKE);
        setGravity(Gravity.CENTER);
        int touch = getResources().getDimensionPixelSize(R.dimen.nj_size_touch_min);
        setMinimumHeight(touch);
        setMinHeight(touch);
        int side = getResources().getDimensionPixelSize(R.dimen.space_xs);
        setPadding(side, side, side, side);
        setClickable(true);
        setFocusable(true);
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) setDefaultFocusHighlightEnabled(false);
        refreshTheme();
    }

    /** Re-applies active AppThemePalette colors and rim styling (with high-contrast fallback). */
    public void refreshTheme() {
        Context context = getContext();
        StudioInk colors = new StudioInk(this);
        AppThemePalette palette = AppThemePalette.getCurrent(context);
        soft = colors.highContrast ? null : new ForegroundColorSpan(colors.muted);
        edge.setStrokeWidth(getResources().getDimension(colors.highContrast ? R.dimen.nj_hc_focus_ring_width : R.dimen.glass_ring_width));
        edge.setColor(colors.accent);
        int[][] states = {new int[]{android.R.attr.state_checked}, new int[]{}};
        int checkedText = colors.highContrast ? colors.onMoon : palette.highlight;
        int restText = colors.highContrast ? colors.ink : palette.getPrimaryTextColor();
        setTextColor(new android.content.res.ColorStateList(states, new int[]{checkedText, restText}));
        int checkedFill = colors.highContrast ? colors.moon : AppThemePalette.withAlphaInt(palette.accent, 0x48);
        int restFill = colors.highContrast ? 0xFF000000 : palette.getFrostedCardTint(0x42121826);
        int strokePx = Math.max(1, Math.round(com.limelight.utils.UiHelper.getCardOutlineWidthPx(context, 1f)));
        android.graphics.drawable.GradientDrawable checkedBg = new android.graphics.drawable.GradientDrawable();
        checkedBg.setCornerRadius(radius);
        checkedBg.setColor(checkedFill);
        android.graphics.drawable.GradientDrawable restBg = new android.graphics.drawable.GradientDrawable();
        restBg.setCornerRadius(radius);
        restBg.setColor(restFill);
        if (strokePx > 0 || colors.highContrast) {
            restBg.setStroke(colors.highContrast ? Math.max(1, Math.round(edge.getStrokeWidth())) : strokePx,
                    colors.highContrast ? colors.rim : palette.getCardRimColor());
        }
        android.graphics.drawable.StateListDrawable bg = new android.graphics.drawable.StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_checked}, checkedBg);
        bg.addState(new int[]{}, restBg);
        setBackground(bg);
        ring.refreshTheme(context);
        write();
        invalidate();
    }

    /** The name, and its value on a line of its own unless that is empty. */
    void show(String name, String value) {
        if (name.equals(this.name) && value.equals(this.value)) return;
        this.name = name;
        this.value = value;
        write();
    }

    String value() {
        return value;
    }

    private void write() {
        if (value.isEmpty()) {
            setText(name);
            setContentDescription(null);
            return;
        }
        SpannableString text = new SpannableString(name + "\n" + value);
        // The chosen tile is filled: its value keeps that fill's own ink.
        if (!isChecked() && soft != null) text.setSpan(soft, name.length() + 1, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        setText(text);
        setContentDescription(name + ", " + value);
    }

    @Override public void setChecked(boolean checked) {
        boolean changed = checked != isChecked();
        super.setChecked(checked);
        if (changed && value != null) write();
    }

    /** A choice that does nothing now is dimmed, and no remote stops on it. */
    void setAvailable(boolean available) {
        setEnabled(available);
        setFocusable(available);
        setAlpha(available ? 1 : DISABLED_ALPHA);
    }

    int edgeColor() {
        return edge.getColor();
    }

    @Override protected void onFocusChanged(boolean gained, int direction, Rect previously) {
        super.onFocusChanged(gained, direction, previously);
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (isChecked()) {
            float half = edge.getStrokeWidth() / 2;
            shape.set(getScrollX() + half, getScrollY() + half, getScrollX() + getWidth() - half, getScrollY() + getHeight() - half);
            canvas.drawRoundRect(shape, radius - half, radius - half, edge);
        }
        if (isFocused()) ring.drawRing(canvas, getScrollX(), getScrollY(), getScrollX() + getWidth(), getScrollY() + getHeight(), radius);
    }

    @Override public CharSequence getAccessibilityClassName() {
        return android.widget.RadioButton.class.getName();
    }
}
