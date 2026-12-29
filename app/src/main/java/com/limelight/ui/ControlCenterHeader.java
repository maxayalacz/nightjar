/**
 * The head of the Control Center ({@link ControlCenterDock}): the game's name over one quiet line of facts, the way back on a page a
 * level down, and the two triggers that step through the modules while a controller is there.
 */
package com.limelight.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;

import com.google.android.material.button.MaterialButton;
import com.limelight.R;
import com.limelight.utils.UiHelper;

final class ControlCenterHeader {
    final LinearLayout view;
    final TextView heading, subtitle;
    final MaterialButton back;
    final TextView swapSide;
    private final TextView hintBack, hintForward;

    ControlCenterHeader(Context context, CharSequence title, Runnable onBack, Runnable onSwapSide) {
        Resources res = context.getResources();
        float density = res.getDisplayMetrics().density;
        int touch = res.getDimensionPixelSize(R.dimen.nj_size_touch_min);
        boolean contrast = AppTheme.isHighContrast(context);
        AppThemePalette palette = AppThemePalette.getCurrent(context);
        int primaryInk = contrast
                ? ContextCompat.getColor(context, R.color.nj_hc_color_label)
                : palette.getPrimaryTextColor();
        int secondaryInk = contrast
                ? ContextCompat.getColor(context, R.color.nj_hc_color_label_secondary)
                : palette.getSecondaryTextColor();

        view = new LinearLayout(context);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setClipChildren(false);
        view.setClipToPadding(false);
        int side = Math.round(4 * density);
        view.setPaddingRelative(side, 0, side, 0);

        back = (MaterialButton) android.view.LayoutInflater.from(context).inflate(R.layout.control_center_back, view, false);
        back.setIconTint(ColorStateList.valueOf(primaryInk));
        back.setOnClickListener(pressed -> onBack.run());
        back.setVisibility(View.GONE);
        LinearLayout.LayoutParams backParams = new LinearLayout.LayoutParams(touch, touch);
        backParams.setMarginStart(-side);
        backParams.setMarginEnd(Math.round(12 * density));
        view.addView(back, backParams);

        heading = new TextView(context);
        heading.setTextAppearance(context, R.style.TextAppearance_Nightjar_ScreenTitle);
        heading.setText(title);
        heading.setTextColor(primaryInk);
        heading.setMaxLines(1);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        ViewCompat.setAccessibilityHeading(heading, true);
        subtitle = new TextView(context);
        subtitle.setTextAppearance(context, R.style.TextAppearance_Nightjar_Supporting);
        subtitle.setTextColor(secondaryInk);
        subtitle.setFontFeatureSettings("tnum");
        subtitle.setMaxLines(1);
        subtitle.setEllipsize(TextUtils.TruncateAt.END);
        subtitle.setVisibility(View.GONE);
        // The trigger hints and dock swap button share the title row. Leave the line of facts the full width beside Back.
        LinearLayout titleRow = new LinearLayout(context);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(heading, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout words = new LinearLayout(context);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(titleRow);
        words.addView(subtitle);
        view.addView(words, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        String[] caps = ControlCenterCards.triggerCaps(0);
        hintBack = KeyCap.view(context, caps[0]);
        hintForward = KeyCap.view(context, caps[1]);
        for (TextView hint : new TextView[] {hintBack, hintForward}) {
            ControlCenterSides.styleKeyCapView(context, hint);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            params.setMarginStart(Math.round(8 * density));
            hint.setVisibility(View.GONE);
            titleRow.addView(hint, params);
        }

        swapSide = new TextView(context);
        swapSide.setText("\u21C4");
        swapSide.setTextColor(primaryInk);
        swapSide.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        swapSide.setGravity(Gravity.CENTER);
        swapSide.setFocusable(true);
        swapSide.setClickable(true);
        String swapDesc = context.getString(R.string.control_center_swap_side);
        swapSide.setContentDescription(swapDesc);
        ViewCompat.setTooltipText(swapSide, swapDesc);
        swapSide.setBackground(swapButtonBackground(context));
        swapSide.setOnClickListener(pressed -> {
            Haptics.feedback(pressed, Haptics.Event.FOCUS_TICK);
            if (onSwapSide != null) onSwapSide.run();
        });
        int swapSize = Math.round(34 * density);
        LinearLayout.LayoutParams swapParams = new LinearLayout.LayoutParams(swapSize, swapSize);
        swapParams.setMarginStart(Math.round(8 * density));
        titleRow.addView(swapSide, swapParams);
    }

    private static GradientDrawable swapButtonBackground(Context context) {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        if (AppTheme.isHighContrast(context)) {
            bg.setColor(ContextCompat.getColor(context, R.color.nj_hc_color_night));
            bg.setStroke(Math.round(2 * context.getResources().getDisplayMetrics().density),
                    ContextCompat.getColor(context, R.color.nj_hc_color_rim));
        } else {
            AppThemePalette palette = AppThemePalette.getCurrent(context);
            bg.setColor(palette.getFrostedCardTint(0x52121826));
            int stroke = Math.round(UiHelper.getCardOutlineWidthPx(context, 1.0f));
            if (stroke > 0) bg.setStroke(stroke, palette.getCardRimColor());
        }
        return bg;
    }

    /** Re-themes header accents and outlines after a live theme or outline change. */
    void refreshTheme(Context context) {
        boolean contrast = AppTheme.isHighContrast(context);
        AppThemePalette palette = AppThemePalette.getCurrent(context);
        int primaryInk = contrast
                ? ContextCompat.getColor(context, R.color.nj_hc_color_label)
                : palette.getPrimaryTextColor();
        int secondaryInk = contrast
                ? ContextCompat.getColor(context, R.color.nj_hc_color_label_secondary)
                : palette.getSecondaryTextColor();
        heading.setTextColor(primaryInk);
        subtitle.setTextColor(secondaryInk);
        back.setIconTint(ColorStateList.valueOf(primaryInk));
        swapSide.setTextColor(primaryInk);
        swapSide.setBackground(swapButtonBackground(context));
        ControlCenterSides.styleKeyCapView(context, hintBack);
        ControlCenterSides.styleKeyCapView(context, hintForward);
    }

    /** Shows the Left/Right dock swap button only in wide/landscape dock mode. */
    void setSwapVisible(boolean visible) {
        swapSide.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    /** A page a level down has the way back in front of its name. */
    void setOnPage(boolean onPage) {
        back.setVisibility(onPage ? View.VISIBLE : View.GONE);
    }

    /** The triggers' names while they step through more than one module; the one at an end of the way is faint. */
    void showTriggers(boolean shown, boolean canGoBack, boolean canGoForward) {
        hintBack.setVisibility(shown ? View.VISIBLE : View.GONE);
        hintForward.setVisibility(shown ? View.VISIBLE : View.GONE);
        hintBack.setAlpha(canGoBack ? 1f : .45f);
        hintForward.setAlpha(canGoForward ? 1f : .45f);
    }

    void setPadVendor(int vendor) {
        String[] caps = ControlCenterCards.triggerCaps(vendor);
        hintBack.setText(caps[0]);
        hintForward.setText(caps[1]);
    }

    /** The key of a trigger: the forward one or the one back. */
    TextView hint(boolean forward) {
        return forward ? hintForward : hintBack;
    }
}
