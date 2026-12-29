/**
 * The part of the Control Center that scrolls ({@link ControlCenterDock}): the selected module's tiles and rows, or a
 * page one level down (the overlay, the PC's session, the shortcuts and their editor). Rows stand
 * straight on the panel, without boxes, icons or lines, and it remembers the tile or row D-pad focus starts on.
 */
package com.limelight.ui;

import android.content.Context;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.widget.NestedScrollView;

import com.google.android.material.button.MaterialButton;
import com.limelight.R;

final class ControlCenterPage {
    private final Context context;
    private final NestedScrollView scroll;
    private final LinearLayout content, holder;
    private final int spacing;
    private final boolean television;
    private boolean capsShown = true;
    private int windowHeightDp;
    private MaterialButton firstAction;

    ControlCenterPage(Context context) {
        this.context = context;
        television = ControlCenterCards.television(context);
        spacing = Math.round(8 * context.getResources().getDisplayMetrics().density);
        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        // Room for the focus ring on every side: the dock lets the page reach this much further than its tiles.
        content.setPadding(spacing, spacing, spacing, spacing);
        content.setClipToPadding(false);
        content.setClipChildren(false);
        scroll = new ActionSheet.StillScroll(context);
        scroll.setClipToPadding(false);
        // The rows go on under the footer: they fade there instead of ending on a cut edge.
        scroll.setVerticalFadingEdgeEnabled(true);
        scroll.setFadingEdgeLength(spacing * 2);
        holder = new LinearLayout(context);
        holder.setOrientation(LinearLayout.VERTICAL);
        holder.setClipToPadding(false);
        holder.setClipChildren(false);
        holder.addView(content, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        scroll.addView(holder);
    }

    /** All that scrolls: the page's own content, and under it the ways out where the sheet is too low to keep them in sight. */
    LinearLayout holder() {
        return holder;
    }

    NestedScrollView scroll() {
        return scroll;
    }

    LinearLayout content() {
        return content;
    }

    /** The night context every view of a page is made in. */
    Context context() {
        return context;
    }

    int spacing() {
        return spacing;
    }

    /** Draws the controller caps on existing and future cards/rows, and says them; their buttons work either way. */
    void setCapsShown(boolean shown) {
        if (capsShown == shown) return;
        capsShown = shown;
        propagateCaps(content, shown);
    }

    private static void propagateCaps(ViewGroup group, boolean shown) {
        for (int i = 0; i < group.getChildCount(); i++) {
            android.view.View child = group.getChildAt(i);
            if (child instanceof TileGrid.Tile) {
                ((TileGrid.Tile) child).setCapShown(shown);
            } else if (child instanceof MenuRow) {
                ((MenuRow) child).setCapShown(shown);
            } else if (child instanceof ViewGroup) {
                propagateCaps((ViewGroup) child, shown);
            }
        }
    }

    int windowHeightDp() {
        return windowHeightDp > 0 ? windowHeightDp : context.getResources().getConfiguration().screenHeightDp;
    }

    void setWindowHeightDp(int windowHeightDp) {
        this.windowHeightDp = windowHeightDp;
        int heightDp = windowHeightDp();
        for (int i = 0; i < content.getChildCount(); i++) {
            android.view.View child = content.getChildAt(i);
            if (child instanceof TileGrid.Tile) ControlCenterCards.fitCard((TileGrid.Tile) child, heightDp);
            if (!(child instanceof TileGrid)) continue;
            TileGrid grid = (TileGrid) child;
            for (int j = 0; j < grid.getChildCount(); j++) {
                android.view.View item = grid.getChildAt(j);
                if (item instanceof TileGrid.Tile && ((TileGrid.Tile) item).isCard()) {
                    ControlCenterCards.fitCard((TileGrid.Tile) item, heightDp);
                }
            }
        }
    }

    /** Removes every card and row so another page can show, scrolled back to its top. */
    void clear() {
        content.removeAllViews();
        firstAction = null;
        scroll.scrollTo(0, 0);
    }

    /** The row D-pad focus starts on; null for a page with nothing to press. */
    MaterialButton firstAction() {
        return firstAction;
    }

    /** Makes another row the one D-pad focus starts on, such as one that does not end the stream. */
    void setFirstAction(MaterialButton button) {
        if (button == null || button == firstAction) return;
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            if (firstAction != null) firstAction.setFocusedByDefault(false);
            button.setFocusedByDefault(true);
        }
        firstAction = button;
    }

    private void claim(MaterialButton button) {
        if (firstAction == null) setFirstAction(button);
    }

    /** A vertical box a page fills and refills by itself. */
    LinearLayout addGroup() {
        return ActionSheetRows.addGroup(content, context, television);
    }

    /** Text under a row, or on its own: quiet, or in the error colour. */
    TextView addNote(ViewGroup parent, CharSequence text, boolean error) {
        TextView note = ActionSheetRows.addNote(context, parent, text, error, spacing);
        note.setPadding(spacing / 2, 0, spacing / 2, spacing);
        return note;
    }

    /** A page's tiles, two to a row. */
    TileGrid addCardGrid() {
        TileGrid grid = ControlCenterCards.grid(context);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        if (content.getChildCount() > 0) params.topMargin = grid.gap();
        content.addView(grid, params);
        return grid;
    }

    /** A tile in {@code grid}: an action, or a switch while {@code on} says how it stands. */
    TileGrid.Tile addCard(TileGrid grid, int icon, CharSequence label, CharSequence state, Boolean on, String hotkey) {
        TileGrid.Tile card = ControlCenterCards.card(context, icon, label, state, on, hotkey, capsShown, windowHeightDp());
        grid.addView(card);
        claim(card);
        return card;
    }

    /** The same tile for what removes or ends something: its name in the danger ink. */
    TileGrid.Tile addEndingCard(TileGrid grid, int icon, CharSequence label) {
        TileGrid.Tile card = addCard(grid, icon, label, null, null, null);
        card.setTextColor(com.google.android.material.color.MaterialColors.getColor(StreamGlass.themed(context), R.attr.nightjarDangerText, 0));
        return card;
    }

    TextView addSection(int title) {
        TextView heading = ActionSheetRows.sectionHeading(context, context.getText(title), spacing, !television);
        heading.setPadding(spacing / 2, content.getChildCount() == 0 ? 0 : spacing * 2, spacing / 2, spacing / 2);
        content.addView(heading);
        return heading;
    }

    /** A row that leads on: a name, a chevron, a second quieter line where there is something to say. */
    MenuRow addAction(CharSequence label) {
        return addStatusRow(content, label, null, null);
    }

    MenuRow addAction(CharSequence label, CharSequence note) {
        MenuRow row = addStatusRow(content, label, null, null);
        if (note != null) row.setDetail(label, note);
        return row;
    }

    /** A fact with its label at the start and its value at the end. */
    void addInfo(CharSequence label, CharSequence value) {
        ActionSheetRows.addInfo(context, content, label, value, spacing).setPadding(spacing / 2, spacing / 2, spacing / 2, spacing / 2);
    }

    /** Rows standing together, straight on the panel. */
    LinearLayout addRowGroup() {
        LinearLayout group = addGroup();
        ((LinearLayout.LayoutParams) group.getLayoutParams()).topMargin = spacing / 2;
        return group;
    }

    /** A row: its name, a value at its end, the controller button that opens it, a chevron. */
    MenuRow addStatusRow(LinearLayout group, CharSequence label, CharSequence value, String hotkey) {
        MenuRow row = new MenuRow(context, label, value);
        row.setHotkey(hotkey, capsShown);
        row.setInsets(spacing / 2, spacing / 2);
        // A finger's reach, whatever the row's own text needs.
        row.setMinimumHeight(Math.max(row.getMinimumHeight(),
                context.getResources().getDimensionPixelSize(R.dimen.nj_size_touch_min)));
        group.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        claim(row);
        return row;
    }

    /** The wide card of a slider, its track inside; answers the line showing the value. */
    TextView addSliderCard(CharSequence label, CharSequence value, StepSlider slider) {
        return ControlCenterCards.sliderCard(context, content, label, value, slider, windowHeightDp());
    }

    /** A slider with a separately focusable value. Only the track passes its focus ring to the whole tile. */
    LinearLayout addSliderTile() {
        return ControlCenterCards.sliderTile(context, content, windowHeightDp());
    }

    /** A quiet line with nothing to press: a notice of the stream's, or something the PC reports. */
    TextView addNotice(int icon, CharSequence text) {
        return ControlCenterCards.notice(context, content, icon, text);
    }

    /** What is wrong with the stream now, over the tiles: the warning's triangle before full ink, with nothing to press. */
    TextView addProblem(CharSequence text) {
        return ControlCenterCards.problem(context, content, text);
    }

    /** A switch row inside a themed card tile, matching Control Center typography and focus styling. */
    com.google.android.material.materialswitch.MaterialSwitch addSwitchCard(
            CharSequence label, boolean checked, java.util.function.Consumer<Boolean> onChanged) {
        LinearLayout card = ControlCenterCards.sliderTile(context, content, 0);
        int gap = context.getResources().getDimensionPixelSize(R.dimen.control_center_gap);
        card.setPadding(gap, 0, gap, 0);
        card.setMinimumHeight(context.getResources().getDimensionPixelSize(R.dimen.stream_menu_row_height));
        com.google.android.material.materialswitch.MaterialSwitch row =
                ActionSheetRows.addSwitchRow(context, card, label, checked);
        row.setBackground(null);
        row.setOnCheckedChangeListener((button, isChecked) -> {
            Haptics.feedback(button, Haptics.Event.TOGGLE);
            if (onChanged != null) onChanged.accept(isChecked);
        });
        return row;
    }

    /** A themed segmented-choice card (e.g. Off/Auto/On or 30/60/90/120/Max). */
    LinearLayout addSegmentedCard(
            CharSequence label, String[] values, String[] labels, String initialValue,
            java.util.function.Consumer<String> onSelected) {
        android.content.res.Resources res = context.getResources();
        int gap = res.getDimensionPixelSize(R.dimen.control_center_gap);
        float density = res.getDisplayMetrics().density;
        boolean contrast = AppTheme.isHighContrast(context);
        AppThemePalette palette = AppThemePalette.getCurrent(context);

        LinearLayout card = ControlCenterCards.sliderTile(context, content, 0);
        card.setAddStatesFromChildren(false);
        card.setPadding(gap * 3 / 2, gap, gap * 3 / 2, gap);

        TextView title = new TextView(context);
        title.setText(label);
        title.setTextAppearance(context, R.style.TextAppearance_Nightjar_RowName);
        title.setTextColor(ActionSheetRows.primaryInk(context));
        title.setMaxLines(1);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        card.addView(title, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout capsule = new LinearLayout(context);
        capsule.setOrientation(LinearLayout.HORIZONTAL);
        int pad = Math.round(3 * density);
        capsule.setPadding(pad, pad, pad, pad);
        android.graphics.drawable.GradientDrawable capsuleBg = new android.graphics.drawable.GradientDrawable();
        capsuleBg.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        capsuleBg.setCornerRadius(res.getDimension(R.dimen.nj_radius_control));
        capsuleBg.setColor(contrast
                ? androidx.core.content.ContextCompat.getColor(context, R.color.nj_hc_color_night)
                : AppThemePalette.withAlpha(palette.surface, palette.isLight ? 0.55f : 0.42f));
        capsuleBg.setStroke(Math.max(1, Math.round(density)), contrast
                ? androidx.core.content.ContextCompat.getColor(context, R.color.nj_hc_color_rim)
                : palette.getDividerColor());
        capsule.setBackground(capsuleBg);

        final MaterialButton[] tabs = new MaterialButton[values.length];
        final String[] selected = { initialValue != null ? initialValue : values[0] };
        int selectedInk = contrast
                ? androidx.core.content.ContextCompat.getColor(context, R.color.nj_hc_color_label)
                : palette.getPrimaryTextColor();
        int restInk = contrast
                ? androidx.core.content.ContextCompat.getColor(context, R.color.nj_hc_color_label_secondary)
                : palette.getSecondaryTextColor();
        android.content.res.ColorStateList ink = new android.content.res.ColorStateList(
                new int[][] { new int[] { android.R.attr.state_selected }, new int[] {} },
                new int[] { selectedInk, restInk });

        Runnable refreshTabs = () -> {
            for (int i = 0; i < values.length; i++) {
                tabs[i].setSelected(values[i].equalsIgnoreCase(selected[0]));
            }
        };

        int touch = Math.round(34 * density);
        for (int i = 0; i < values.length; i++) {
            final String val = values[i];
            MaterialButton tab = new MaterialButton(context, null, androidx.appcompat.R.attr.borderlessButtonStyle);
            tab.setText(labels[i]);
            tab.setAllCaps(false);
            tab.setTextAppearance(context, R.style.TextAppearance_Nightjar_Caption);
            tab.setTextColor(ink);
            tab.setRippleColor(android.content.res.ColorStateList.valueOf(
                    AppThemePalette.withAlphaInt(palette.accent, 0x38)));
            tab.setMaxLines(1);
            tab.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tab.setGravity(android.view.Gravity.CENTER);
            tab.setMinHeight(touch);
            tab.setMinimumHeight(touch);
            tab.setMinWidth(0);
            tab.setMinimumWidth(0);
            tab.setInsetTop(0);
            tab.setInsetBottom(0);
            tab.setPadding(Math.round(4 * density), 0, Math.round(4 * density), 0);
            tab.setStateListAnimator(null);
            tab.setBackground(new ControlCenterCards.Tint(context, ControlCenterCards.Tint.Kind.MODULE,
                    res.getDimension(R.dimen.nj_radius_tab_inset)));
            tab.setOnClickListener(pressed -> {
                Haptics.feedback(pressed, Haptics.Event.FOCUS_TICK);
                selected[0] = val;
                refreshTabs.run();
                if (onSelected != null) onSelected.accept(val);
            });
            tabs[i] = tab;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.setMarginStart(Math.round(2 * density));
            capsule.addView(tab, lp);
        }
        refreshTabs.run();

        LinearLayout.LayoutParams capLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        capLp.topMargin = Math.round(6 * density);
        card.addView(capsule, capLp);
        return card;
    }

    /** A tile over the page that shows only at times, so never the one D-pad focus starts on. */
    TileGrid.Tile addPassingTile(CharSequence label, CharSequence detail) {
        return ControlCenterCards.updateTile(context, content, label, detail, windowHeightDp());
    }

    /** The PC's update, one press away. */
    TileGrid.Tile addUpdateTile(CharSequence label, CharSequence detail) {
        TileGrid.Tile tile = addPassingTile(label, detail);
        claim(tile);
        return tile;
    }
}
