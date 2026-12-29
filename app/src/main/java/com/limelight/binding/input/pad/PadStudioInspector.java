package com.limelight.binding.input.pad;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Space;

import androidx.appcompat.widget.TooltipCompat;
import androidx.core.graphics.ColorUtils;

import com.google.android.material.button.MaterialButton;
import com.limelight.R;
import com.limelight.ui.AppThemePalette;

/**
 * The Touch Controller Studio's floating pill and expanded toolbar: when collapsed, shows only
 * grip, Tools expand toggle, Cancel, and Done. When expanded, exposes all Studio tools (Add,
 * Preset, Mirror lock, Undo, More, Reset, Cancel, Done) plus the companion mode capsule (Test, Redo).
 */
final class PadStudioInspector {
    /** What the tray under the bar shows while no control is picked: nothing, the Add tiles, the layout's other choices. */
    static final int NONE = 0, ADD = 1, MORE = 2;
    /**
     * In dp, and not in the tokens: the dock's width with tools and actions on one row and on two, and the room it
     * leaves to each edge of the surface.
     */
    static final float ROW_WIDTH_DP = 528, STACKED_WIDTH_DP = 400, MARGIN_DP = 16;

    private final PadEditor editor;
    private final PadEditorPanel panel;
    private final LinearLayout bar;
    private final View lead, tools, actions, grip;
    private final Space actionsSpacer;
    private final MaterialButton expandToggle, add, preset, mirror, undo, redo, test, more, reset, cancel, done;
    private final int rowWidth, toolsWidth, gripWidth;
    private int tray = NONE;

    PadStudioInspector(View dock, View modeCapsule, PadEditor editor, PadEditorPanel panel) {
        this.editor = editor;
        this.panel = panel;
        bar = dock.findViewById(R.id.pad_studio_bar);
        lead = dock.findViewById(R.id.pad_studio_lead);
        tools = dock.findViewById(R.id.pad_studio_tools);
        actions = dock.findViewById(R.id.pad_editor_actions);
        actionsSpacer = dock.findViewById(R.id.pad_editor_actions_spacer);
        expandToggle = dock.findViewById(R.id.pad_editor_expand_toggle);
        add = tool(dock, R.id.pad_studio_add);
        preset = tool(dock, R.id.pad_editor_preset);
        mirror = tool(dock, R.id.pad_studio_mirror);
        undo = tool(dock, R.id.pad_studio_undo);
        reset = tool(dock, R.id.pad_editor_reset);
        cancel = tool(dock, R.id.pad_editor_cancel);
        done = dock.findViewById(R.id.pad_editor_done);
        redo = modeCapsule.findViewById(R.id.pad_studio_redo);
        String redoLabel = cleanRedoLabel(dock.getContext().getString(R.string.stylus_action_key_ctrl_y));
        redo.setContentDescription(redoLabel);
        TooltipCompat.setTooltipText(redo, redoLabel);
        test = modeCapsule.findViewById(R.id.pad_studio_test);
        TooltipCompat.setTooltipText(test, dock.getContext().getString(R.string.controller_live_start));
        more = tool(dock, R.id.pad_studio_more);

        expandToggle.setOnClickListener(v -> panel.setCollapsed(!panel.isCollapsed()));
        add.setOnClickListener(v -> {
            if (editor.isTestMode()) editor.setTestMode(false);
            show(tray == ADD ? NONE : ADD);
        });
        more.setOnClickListener(v -> {
            if (editor.isTestMode()) editor.setTestMode(false);
            show(tray == MORE ? NONE : MORE);
        });
        // A checkable button has turned itself by the time its click is heard.
        mirror.setOnClickListener(v -> {
            if (editor.isTestMode()) editor.setTestMode(false);
            editor.setMirror(mirror.isChecked());
        });
        undo.setOnClickListener(v -> {
            if (editor.isTestMode()) editor.setTestMode(false);
            editor.undo();
        });
        redo.setOnClickListener(v -> {
            if (editor.isTestMode()) editor.setTestMode(false);
            editor.redo();
        });
        test.setOnClickListener(v -> editor.setTestMode(test.isChecked()));
        preset.setOnClickListener(v -> {
            if (editor.isTestMode()) editor.setTestMode(false);
            editor.choosePreset();
        });
        reset.setOnClickListener(v -> {
            if (editor.isTestMode()) editor.setTestMode(false);
            editor.resetDraft();
        });
        cancel.setOnClickListener(v -> editor.finishEditing(false));
        done.setOnClickListener(v -> editor.finishEditing(true));

        // Measure the expanded bar dimensions (even though tools/reset start GONE when collapsed).
        int prevTools = tools.getVisibility();
        int prevReset = reset.getVisibility();
        CharSequence prevText = expandToggle.getText();
        tools.setVisibility(View.VISIBLE);
        reset.setVisibility(View.VISIBLE);
        expandToggle.setText("");
        int free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        lead.measure(free, free);
        actions.measure(free, free);
        float density = dock.getResources().getDisplayMetrics().density;
        grip = dock.findViewById(R.id.pad_editor_grip);
        gripWidth = grip.getMeasuredWidth() > 0 ? grip.getMeasuredWidth() : Math.round(48 * density);
        View content = dock.findViewById(R.id.pad_studio_dock_content);
        int hPad = content != null ? content.getPaddingLeft() + content.getPaddingRight()
                : dock.getPaddingLeft() + dock.getPaddingRight();
        toolsWidth = hPad + lead.getMeasuredWidth();
        rowWidth = Math.max(Math.round(ROW_WIDTH_DP * density), toolsWidth + actions.getMeasuredWidth());
        tools.setVisibility(prevTools);
        reset.setVisibility(prevReset);
        expandToggle.setText(prevText);
    }

    /** Applies AppThemePalette colors across all Studio toolbar and capsule buttons (zero static amber/ruby). */
    void applyTheme(AppThemePalette palette, Context context) {
        int primaryText = palette.getPrimaryTextColor();
        int disabledText = ColorUtils.setAlphaComponent(primaryText, 0x61);
        int checkedBg = ColorUtils.setAlphaComponent(palette.accent, 0x33);

        ColorStateList iconTint = new ColorStateList(
                new int[][] {
                        new int[] {-android.R.attr.state_enabled},
                        new int[] {android.R.attr.state_checked},
                        new int[] {}
                },
                new int[] {disabledText, palette.accent, primaryText});
        ColorStateList fillTint = new ColorStateList(
                new int[][] {
                        new int[] {android.R.attr.state_checked},
                        new int[] {}
                },
                new int[] {checkedBg, Color.TRANSPARENT});

        for (MaterialButton btn : new MaterialButton[] {expandToggle, add, preset, mirror, undo, more, reset, cancel, redo}) {
            btn.setIconTint(iconTint);
            btn.setTextColor(iconTint);
        }
        for (MaterialButton btn : new MaterialButton[] {add, mirror, more, test}) {
            btn.setBackgroundTintList(fillTint);
        }
        test.setIconTint(iconTint);
        test.setTextColor(iconTint);
        expandToggle.setBackgroundTintList(ColorStateList.valueOf(
                panel.isCollapsed() ? ColorUtils.setAlphaComponent(palette.accent, 0x26) : Color.TRANSPARENT));

        int onAccent = ColorUtils.calculateLuminance(palette.accent) > 0.5 ? 0xFF0B1020 : 0xFFFFFFFF;
        done.setBackgroundTintList(ColorStateList.valueOf(palette.accent));
        done.setTextColor(onAccent);
        done.setIconTint(ColorStateList.valueOf(onAccent));
        done.setStrokeWidth(0);
    }

    /** Strips keyboard-shortcut suffix like {@code " (Ctrl+Y)"} from the localized Redo label. */
    static String cleanRedoLabel(String raw) {
        if (raw == null) return "";
        int paren = raw.indexOf(" (");
        if (paren <= 0) paren = raw.indexOf('(');
        String trimmed = paren > 0 ? raw.substring(0, paren).trim() : raw.trim();
        return trimmed.isEmpty() ? raw : trimmed;
    }

    /** An icon tool: its description is its tooltip too, for a long press and a pointer that hovers. */
    private static MaterialButton tool(View dock, int id) {
        MaterialButton button = dock.findViewById(id);
        TooltipCompat.setTooltipText(button, button.getContentDescription());
        return button;
    }

    /** The tray that shows while no control is picked. */
    int tray() {
        return tray;
    }

    /** Opens the {@code which} tray, or closes them with {@link #NONE}. The trays are the layout's: a picked control is let go. */
    void show(int which) {
        tray = which;
        if (which != NONE && editor.hasSelection()) {
            // Letting go changes the dock, smoothly, by itself.
            editor.select(null);
        } else {
            panel.transition();
            panel.update();
        }
    }

    /** A control is picked: it shows in the trays' place, and letting it go leaves the bar alone. */
    void picked() {
        tray = NONE;
    }

    /** The tools' states: which is on and which has nothing to do. {@code addable} says the layout leaves a control out. */
    void update(boolean addable) {
        boolean testing = editor.isTestMode();
        if (testing || (!addable && tray == ADD)) tray = NONE;
        add.setEnabled(addable);
        add.setChecked(tray == ADD);
        more.setChecked(tray == MORE);
        mirror.setChecked(editor.mirror());
        undo.setEnabled(editor.canUndo());
        redo.setEnabled(editor.canRedo());
        test.setChecked(testing);
        test.setIconResource(testing ? R.drawable.ic_edit : R.drawable.ic_glass_play);
        CharSequence testDesc = test.getContext().getString(
                testing ? R.string.controller_live_end : R.string.controller_live_start);
        test.setText(testDesc);
        test.setContentDescription(testDesc);
        TooltipCompat.setTooltipText(test, testDesc);
    }

    /** Whether tools and actions share one row on a surface {@code surfaceWidth} pixels wide. */
    boolean oneRow(int surfaceWidth, float density) {
        return surfaceWidth - 2 * MARGIN_DP * density >= rowWidth;
    }

    /** The dock's width on that surface, in pixels: never wider than the surface leaves room for. */
    int width(int surfaceWidth, float density) {
        if (oneRow(surfaceWidth, density)) return rowWidth;
        // On a very narrow phone give up the outer margin before shrinking the grip.
        float most = surfaceWidth - 2 * MARGIN_DP * density;
        return Math.min(surfaceWidth, Math.max(toolsWidth, Math.round(Math.min(STACKED_WIDTH_DP * density, most))));
    }

    /** Arranges the bar for either the compact collapsed pill or the full expanded Studio bar. */
    void arrange(boolean row, int width, boolean collapsed) {
        Context ctx = bar.getContext();
        float d = ctx.getResources().getDisplayMetrics().density;
        if (collapsed) {
            tools.setVisibility(View.GONE);
            reset.setVisibility(View.GONE);
            actionsSpacer.setVisibility(View.GONE);
            expandToggle.setText(R.string.pad_edit_tools);
            expandToggle.setIconResource(R.drawable.ic_expand_more);
            expandToggle.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_END);
            expandToggle.setIconPadding(Math.round(4 * d));
            expandToggle.setPadding(Math.round(10 * d), 0, Math.round(10 * d), 0);
            CharSequence desc = ctx.getString(R.string.pad_edit_tools);
            expandToggle.setContentDescription(desc);
            TooltipCompat.setTooltipText(expandToggle, desc);
            grip.getLayoutParams().width = gripWidth;
            bar.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams above = (LinearLayout.LayoutParams) lead.getLayoutParams();
            above.width = ViewGroup.LayoutParams.WRAP_CONTENT;
            lead.setLayoutParams(above);
            LinearLayout.LayoutParams below = (LinearLayout.LayoutParams) actions.getLayoutParams();
            below.width = ViewGroup.LayoutParams.WRAP_CONTENT;
            below.weight = 0;
            actions.setLayoutParams(below);
            return;
        }
        tools.setVisibility(View.VISIBLE);
        reset.setVisibility(View.VISIBLE);
        actionsSpacer.setVisibility(View.VISIBLE);
        expandToggle.setText("");
        expandToggle.setIconResource(R.drawable.ic_expand_less);
        expandToggle.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
        expandToggle.setIconPadding(0);
        expandToggle.setPadding(0, 0, 0, 0);
        CharSequence desc = ctx.getString(R.string.pad_edit_collapse);
        expandToggle.setContentDescription(desc);
        TooltipCompat.setTooltipText(expandToggle, desc);
        grip.getLayoutParams().width = Math.min(gripWidth, Math.max(0, width - toolsWidth + gripWidth));
        bar.setOrientation(row ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        LinearLayout.LayoutParams above = (LinearLayout.LayoutParams) lead.getLayoutParams();
        above.width = row ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT;
        lead.setLayoutParams(above);
        LinearLayout.LayoutParams below = (LinearLayout.LayoutParams) actions.getLayoutParams();
        below.width = row ? 0 : ViewGroup.LayoutParams.MATCH_PARENT;
        below.weight = row ? 1 : 0;
        actions.setLayoutParams(below);
    }
}
