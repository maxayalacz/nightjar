package com.limelight.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.limelight.R;
import com.limelight.binding.input.keyboard.PcKeyboardController;
import com.limelight.binding.input.keyboard.PcKeyboardEngine;
import com.limelight.binding.input.keyboard.PcKeyboardLayout;

import java.util.Locale;

/**
 * The full PC keyboard over the bottom of the stream: a thin header with the layout name and a close
 * button, then the keys. Touch, controller and remote all drive the same {@link PcKeyboardController}.
 * A controller or remote reaches the close button through that selection (Up from the top row), not
 * through Android's view focus, which stays on the stream so that their keys keep coming here.
 */
public final class PcKeyboardOverlay extends android.widget.FrameLayout {
    private final PcKeyboardController controller;
    private final PcKeyboardView keys;
    private final GlassPanelDrawable background;
    private final TextView layoutName;
    private final ImageButton closeButton;
    private final GradientDrawable closeRing;
    private final int sizePercent;

    public PcKeyboardOverlay(Context context, String layoutPreference, int sizePercent, int opacityPercent,
                             PcKeyboardEngine.Output output, Runnable close) {
        super(context);
        this.sizePercent = sizePercent;
        float density = context.getResources().getDisplayMetrics().density;
        float corner = 18 * density;
        background = GlassPanelDrawable.hud(context, new float[] {corner, corner, corner, corner, 0, 0, 0, 0});
        background.setFillOpacity(Math.max(0f, Math.min(1f, opacityPercent / 100f)));
        setBackground(background);
        if (!PortalBackgroundHelper.isRobolectric()) {
            android.app.Activity hostActivity = PortalBackgroundHelper.activityOf(context);
            if (hostActivity != null) {
                com.limelight.utils.UiHelper.attachPanelBackdropBlur(hostActivity, this, corner);
            }
        }
        // Keys must not take focus from the stream or draw the system focus ring around the panel.
        setFocusable(false);
        setClickable(true);

        LinearLayout contentColumn = new LinearLayout(context);
        contentColumn.setOrientation(LinearLayout.VERTICAL);

        PcKeyboardView[] view = new PcKeyboardView[1];
        controller = new PcKeyboardController(PcKeyboardLayout.resolve(layoutPreference, Locale.getDefault()), output,
                new PcKeyboardController.Host() {
                    @Override public void close() { close.run(); }
                    @Override public void changed() {
                        if (view[0] != null) view[0].changed();
                        showCloseSelection();
                    }
                });
        int keysOpacityPct = com.limelight.preferences.PreferenceConfiguration.readPreferences(context).pcKeyboardKeysOpacity;
        keys = new PcKeyboardView(context, controller, keysOpacityPct);
        view[0] = keys;

        AppThemePalette palette = AppThemePalette.getCurrent(context);
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        int pad = Math.round(8 * density);
        header.setPadding(pad, 0, 0, 0);

        TextView title = new TextView(context);
        title.setText(R.string.pc_keyboard_title);
        title.setTextColor(palette.getPrimaryTextColor());
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(13);
        header.addView(title, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Touch users switch layouts here for this stream; the setting picks the starting one.
        layoutName = new TextView(context);
        layoutName.setTextColor(palette.getSecondaryTextColor());
        layoutName.setTextSize(13);
        layoutName.setPadding(pad * 2, pad, pad * 2, pad);
        layoutName.setGravity(Gravity.CENTER_VERTICAL);
        layoutName.setMinHeight(context.getResources().getDimensionPixelSize(R.dimen.touch_target));
        layoutName.setOnClickListener(v -> cycleLayout());
        layoutName.setContentDescription(context.getString(R.string.pc_keyboard_layout_title));
        header.addView(layoutName, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        showLayoutName();

        View spacer = new View(context);
        header.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        closeButton = new ImageButton(context);
        closeButton.setImageResource(R.drawable.ic_close);
        closeButton.setColorFilter(palette.getPrimaryTextColor());
        closeButton.setBackground(null);
        closeButton.setContentDescription(context.getString(R.string.pc_keyboard_close));
        closeButton.setFocusable(false);
        closeButton.setOnClickListener(v -> close.run());
        int button = context.getResources().getDimensionPixelSize(R.dimen.touch_target);
        header.addView(closeButton, new LinearLayout.LayoutParams(button, button));
        // The keys' focus ring, round around the X while a controller or remote has it selected.
        closeRing = new GradientDrawable();
        closeRing.setShape(GradientDrawable.OVAL);
        closeRing.setStroke(Math.max(2, Math.round(2 * density)), keys.focusRing(false));

        contentColumn.addView(header, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                context.getResources().getDimensionPixelSize(R.dimen.touch_target)));
        contentColumn.addView(keys, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        addView(contentColumn, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    static float panelOpacity(int opacityPercent) {
        float opacity = Math.max(0f, Math.min(1f, opacityPercent / 100f));
        return opacity >= 0.99f ? 1f : opacity * 0.5f;
    }

    /** Updates the tray and key transparency when the cached overlay is re-shown. */
    public void setOpacityPercent(int opacityPercent) {
        setPanelOpacityPercent(opacityPercent);
        keys.setOpacityPercent(com.limelight.preferences.PreferenceConfiguration.readPreferences(getContext()).pcKeyboardKeysOpacity);
    }

    /** Live-updates the keyboard panel background opacity (0-100%). */
    public void setPanelOpacityPercent(int percent) {
        float clamped = Math.max(0f, Math.min(1f, percent / 100f));
        background.setFillOpacity(clamped);
        if (getChildCount() > 1) {
            View first = getChildAt(0);
            if (!(first instanceof LinearLayout)) {
                first.setAlpha(clamped);
            }
        }
        invalidate();
    }

    /** Live-updates the keyboard keycap opacity (10-100%). */
    public void setKeysOpacityPercent(int percent) {
        keys.setKeysOpacityPercent(percent);
    }

    public PcKeyboardController controller() {
        return controller;
    }

    /** Whether keys vibrate as they go down: the stream's Vibrate on press. */
    public void setHaptics(boolean haptics) {
        keys.setHaptics(haptics);
    }

    /** Everything this panel pressed on the host is let go; call when it closes or the stream loses input. */
    public void releaseInputs() {
        controller.release();
        keys.changed();
    }

    private void showCloseSelection() {
        // The controller is built before the button exists.
        if (closeButton == null) return;
        boolean selected = controller.isFocusVisible() && controller.isCloseSelected();
        closeButton.setBackground(selected ? closeRing : null);
    }

    /** Whether the close button shows the controller's or remote's selection. */
    boolean closeShownSelected() {
        return closeButton.getBackground() == closeRing;
    }

    private void cycleLayout() {
        String[] ids = PcKeyboardLayout.IDS;
        int next = 0;
        for (int i = 0; i < ids.length; i++) {
            if (ids[i].equals(controller.layout().id)) next = (i + 1) % ids.length;
        }
        controller.setLayout(PcKeyboardLayout.byId(ids[next]));
        showLayoutName();
        keys.requestLayout();
        keys.changed();
    }

    private void showLayoutName() {
        String id = controller.layout().id;
        layoutName.setText(PcKeyboardLayout.FR.equals(id) ? R.string.pc_keyboard_layout_fr
                : PcKeyboardLayout.DE.equals(id) ? R.string.pc_keyboard_layout_de
                : R.string.pc_keyboard_layout_us);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int available = MeasureSpec.getSize(heightSpec);
        if (available > 0 && MeasureSpec.getMode(heightSpec) != MeasureSpec.UNSPECIFIED) {
            int header = getResources().getDimensionPixelSize(R.dimen.touch_target);
            keys.setHeightLimit(Math.max(1, Math.round(available * sizePercent / 100f) - header
                    - getPaddingTop() - getPaddingBottom()));
        }
        super.onMeasure(widthSpec, heightSpec);
    }
}
