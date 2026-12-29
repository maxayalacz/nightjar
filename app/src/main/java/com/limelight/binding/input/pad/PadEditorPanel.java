package com.limelight.binding.input.pad;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.transition.ChangeBounds;
import android.transition.Fade;
import android.transition.Transition;
import android.transition.TransitionManager;
import android.transition.TransitionSet;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;
import androidx.core.widget.TextViewCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.Slider;
import com.limelight.R;
import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.ui.AppThemePalette;
import com.limelight.ui.FlowingAuroraView;
import com.limelight.ui.Motion;
import com.limelight.ui.OneUiThemeApplier;
import com.limelight.ui.PortalBackgroundHelper;
import com.limelight.ui.PortalShaderView;
import com.limelight.utils.UiHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Manages {@link PadEditor}'s floating frosted pill and expanded Studio dock: starts collapsed as
 * a compact frosted pill with drag grip, Tools expand toggle, Cancel, and Done; expands on explicit
 * tap to expose all Studio tools, mode capsule, selected-control precision nudge/scale rows, Add
 * tiles, and More options; applies live stream blur via {@link UiHelper#attachPanelBackdropBlur}
 * inside {@code Game} and {@link OneUiThemeApplier#applyFrostedCard} in menu previews.
 */
final class PadEditorPanel {
    /** A surface lower than this (a phone held sideways) gets the tray without the hint and its options in one row. */
    static final float SHORT_SURFACE_DP = 480;
    /** How long the panel takes to come in and to change between the picked control and the layout. */
    private static final long PANEL_MS = 200;
    private static final float PANEL_RADIUS_DP = 20f;
    private static final Interpolator EASE = new PathInterpolator(.2f, 0, 0, 1);
    /** How much of the dock shows while a finger moves or sizes a control: that control and its guides show through. */
    static final float STEPPED_BACK = .3f;

    private final Context context;
    private final PadEditor editor;
    private final View surface;
    private final float density;
    private final PadStudioInspector inspector;
    private PadCustomInspector customInspector;
    private final View panel, modeCapsule, tray, sizeRow, nudgeRow, opacityRow, controlSection, pointerMode, mouseCard, cameraCard;
    private final MaterialSwitch thisGame, thisController, autoHideDesktop, dragAimSwitch;
    /** The Touch area row (#172): its slider in percent of the box, and the value at its end. */
    private final View reachRow;
    private final Slider reach;
    private final TextView reachText;
    private boolean settingReach, settingDragAim, settingScope;
    private final LinearLayout layoutSection, options, addSection;
    private final TextView selection, sizeText, opacityText, hint, nudgeLabel, opacityLabel, reachLabel;
    private final MaterialButton hide, split, join, hapticsButton, forgetController, smallerButton, largerButton;
    private final MaterialButton nudgeLeft, nudgeUp, nudgeDown, nudgeRight;
    private final ImageView gripIcon;
    private final Chip glyphs;
    private final Slider opacity;
    private boolean collapsed = true;
    private boolean oneRow = true, shortSurface, settingOpacity, steppedBack;
    /** The controls the Add tiles show, so they are built again only when that changes. */
    private String addShown = "";
    private final List<PadEditor.Tile> tiles = new ArrayList<>();
    /**
     * Whether the player has placed the panel with its grip, in this orientation now or before. Then it stays where
     * it was put, its top-left corner at {@link #panelX}, {@link #panelY}, shown kept on the surface, and no longer
     * moves out of the picked control's way by itself.
     */
    private boolean panelPlaced;
    private final PadEditorBar bar;
    private float panelX, panelY, gripRawX, gripRawY, gripFromX, gripFromY;
    /** Once a change of the panel has played, it moves out of the picked control's way with its final size. */
    private final Transition.TransitionListener settled = new Transition.TransitionListener() {
        @Override public void onTransitionEnd(Transition transition) {
            keepClear();
        }

        @Override public void onTransitionStart(Transition transition) { }

        @Override public void onTransitionCancel(Transition transition) { }

        @Override public void onTransitionPause(Transition transition) { }

        @Override public void onTransitionResume(Transition transition) { }
    };

    PadEditorPanel(Context context, PadEditor editor, View surface, float density, boolean perGame, boolean gameAvailable) {
        this.context = context;
        this.editor = editor;
        this.surface = surface;
        this.density = density;
        panel = LayoutInflater.from(context).inflate(R.layout.pad_editor_panel, editor, false);
        modeCapsule = LayoutInflater.from(context).inflate(R.layout.pad_editor_mode_capsule, editor, false);
        inspector = new PadStudioInspector(panel, modeCapsule, editor, this);
        editor.addView(panel, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        FrameLayout.LayoutParams topMarginLp = (FrameLayout.LayoutParams) panel.getLayoutParams();
        topMarginLp.topMargin = Math.round(12 * density);
        panel.setLayoutParams(topMarginLp);
        FrameLayout.LayoutParams capsuleParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        capsuleParams.bottomMargin = Math.round(10 * density);
        editor.addView(modeCapsule, capsuleParams);
        bar = new PadEditorBar(modeCapsule, editor);
        panel.findViewById(R.id.pad_editor_grip).setOnTouchListener((grip, event) -> dragPanel(event));
        gripIcon = panel.findViewById(R.id.pad_editor_grip_icon);
        // A panel that grows or shrinks (the picked control's rows), or a surface that turns or folds, keeps a
        // placed panel whole on the surface.
        panel.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (panelPlaced) showPlacedPanel();
            else if (!collapsed && editor.hasSelection() && (r - l != or - ol || b - t != ob - ot)) {
                panel.post(this::keepClear);
            }
        });
        int[] placed = editor.panelPosition();
        if (placed != null) placePanel(placed[0], placed[1]);
        tray = panel.findViewById(R.id.pad_editor_scroll);
        sizeRow = panel.findViewById(R.id.pad_studio_size_row);
        nudgeRow = panel.findViewById(R.id.pad_studio_nudge_row);
        nudgeLabel = panel.findViewById(R.id.pad_studio_nudge_label);
        opacityRow = panel.findViewById(R.id.pad_studio_opacity_row);
        opacityLabel = panel.findViewById(R.id.pad_studio_opacity_label);
        reachLabel = panel.findViewById(R.id.pad_studio_reach_label);
        selection = panel.findViewById(R.id.pad_editor_selection);
        sizeText = panel.findViewById(R.id.pad_editor_size);
        smallerButton = panel.findViewById(R.id.pad_editor_smaller);
        largerButton = panel.findViewById(R.id.pad_editor_larger);
        nudgeLeft = panel.findViewById(R.id.pad_editor_nudge_left);
        nudgeUp = panel.findViewById(R.id.pad_editor_nudge_up);
        nudgeDown = panel.findViewById(R.id.pad_editor_nudge_down);
        nudgeRight = panel.findViewById(R.id.pad_editor_nudge_right);
        controlSection = panel.findViewById(R.id.pad_editor_control);
        layoutSection = panel.findViewById(R.id.pad_editor_layout);
        addSection = panel.findViewById(R.id.pad_editor_add);
        options = panel.findViewById(R.id.pad_editor_options);
        hide = panel.findViewById(R.id.pad_editor_hide);
        forgetController = panel.findViewById(R.id.pad_editor_forget_controller);
        glyphs = panel.findViewById(R.id.pad_editor_glyphs);
        glyphs.setContentDescription(context.getString(R.string.pad_edit_glyphs));
        glyphs.setOnClickListener(v -> editor.chooseGlyphs());
        pointerMode = panel.findViewById(R.id.pad_editor_pointer_mode);
        mouseCard = panel.findViewById(R.id.pad_editor_mode_mouse);
        mouseCard.setOnClickListener(v -> editor.setPointerMode(PadLayout.PointerMode.MOUSE));
        cameraCard = panel.findViewById(R.id.pad_editor_mode_camera);
        cameraCard.setOnClickListener(v -> editor.setPointerMode(PadLayout.PointerMode.CAMERA));
        split = panel.findViewById(R.id.pad_editor_split);
        split.setOnClickListener(v -> editor.split());
        join = panel.findViewById(R.id.pad_editor_join);
        join.setOnClickListener(v -> editor.join());
        hapticsButton = panel.findViewById(R.id.pad_editor_haptics);
        hapticsButton.setOnClickListener(v -> {
            PadLayout.Control sel = editor.selected();
            if (sel == null) return;
            editor.showSubDialog(PadStylePickers.createHapticDialog(
                    context, editor.draft().spec(sel).haptic, editor::setSelectedControlHaptic));
        });
        dragAimSwitch = panel.findViewById(R.id.pad_editor_drag_aim);
        dragAimSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (!settingDragAim) editor.setSelectedControlDragAim(checked);
        });
        hint = panel.findViewById(R.id.pad_editor_hint);
        opacity = panel.findViewById(R.id.pad_editor_opacity);
        smallerButton.setOnClickListener(v -> editor.scaleBy(-PadEditor.SCALE_STEP));
        largerButton.setOnClickListener(v -> editor.scaleBy(PadEditor.SCALE_STEP));
        nudgeLeft.setOnClickListener(v -> editor.nudgeSelected(-1, 0));
        nudgeUp.setOnClickListener(v -> editor.nudgeSelected(0, -1));
        nudgeDown.setOnClickListener(v -> editor.nudgeSelected(0, 1));
        nudgeRight.setOnClickListener(v -> editor.nudgeSelected(1, 0));
        hide.setOnClickListener(v -> editor.toggleHidden());
        MaterialSwitch gameSwitch = panel.findViewById(R.id.pad_editor_this_game);
        thisGame = gameSwitch;
        gameSwitch.setVisibility(gameAvailable ? View.VISIBLE : View.GONE);
        gameSwitch.setChecked(perGame);
        gameSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (!settingScope) editor.setPerGame(checked);
        });
        autoHideDesktop = panel.findViewById(R.id.pad_editor_auto_hide_desktop);
        autoHideDesktop.setChecked(editor.autoHideDesktop());
        autoHideDesktop.setOnCheckedChangeListener((button, checked) -> editor.setAutoHideDesktop(checked));
        thisController = panel.findViewById(R.id.pad_editor_this_controller);
        opacityText = panel.findViewById(R.id.pad_studio_opacity_value);
        reachRow = panel.findViewById(R.id.pad_studio_reach_row);
        reach = panel.findViewById(R.id.pad_editor_reach);
        reachText = panel.findViewById(R.id.pad_studio_reach_value);
        int thumb = context.getResources().getDimensionPixelSize(R.dimen.nj_size_slider_thumb);
        opacity.setThumbRadius(thumb / 2);
        opacity.setHaloRadius(Math.round(PadLayout.MIN_TOUCH_DP / 2 * density));
        opacity.setLabelFormatter(value -> percent(Math.round(value)));
        opacity.addOnChangeListener((slider, value, fromUser) -> {
            opacityText.setText(percent(Math.round(value)));
            if (fromUser && !settingOpacity) editor.setOpacity(Math.round(value));
        });
        reach.setThumbRadius(thumb / 2);
        reach.setHaloRadius(Math.round(PadLayout.MIN_TOUCH_DP / 2 * density));
        reach.setLabelFormatter(value -> percent(Math.round(value)));
        reach.addOnChangeListener((slider, value, fromUser) -> {
            reachText.setText(percent(Math.round(value)));
            if (fromUser && !settingReach) editor.setReach(Math.round(value));
        });
        refreshTheme();
    }

    boolean isCollapsed() {
        return collapsed;
    }

    /** Explicitly expands or collapses the floating pill window; stays in that state until tapped again. */
    void setCollapsed(boolean nextCollapsed) {
        if (this.collapsed == nextCollapsed) return;
        this.collapsed = nextCollapsed;
        if (nextCollapsed) {
            if (editor.isTestMode()) editor.setTestMode(false);
            inspector.picked();
        }
        transition();
        applyPanelWidth();
        update();
        refreshTheme();
        if (!nextCollapsed) {
            editor.post(this::keepClear);
        }
    }

    private void applyPanelWidth() {
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) panel.getLayoutParams();
        int desired = collapsed
                ? ViewGroup.LayoutParams.WRAP_CONTENT
                : inspector.width(editor.getWidth() > 0 ? editor.getWidth() : Math.round(PadStudioInspector.ROW_WIDTH_DP * density), density);
        if (params.width != desired) {
            params.width = desired;
            panel.setLayoutParams(params);
        }
    }

    void refreshTheme() {
        AppThemePalette palette = AppThemePalette.getCurrent(context);
        int primaryText = palette.getPrimaryTextColor();
        int secondaryText = palette.getSecondaryTextColor();
        ColorStateList accentCsl = ColorStateList.valueOf(palette.accent);
        ColorStateList haloCsl = ColorStateList.valueOf(ColorUtils.setAlphaComponent(palette.accent, 0x55));
        ColorStateList dividerCsl = ColorStateList.valueOf(palette.getDividerColor());
        ColorStateList primaryCsl = ColorStateList.valueOf(primaryText);

        applyFrostedSurface(panel, PANEL_RADIUS_DP);
        applyFrostedSurface(modeCapsule, PANEL_RADIUS_DP);

        inspector.applyTheme(palette, context);
        bar.applyTheme(palette);

        if (gripIcon != null) {
            gripIcon.setColorFilter(secondaryText);
        }
        selection.setTextColor(primaryText);
        sizeText.setTextColor(primaryText);
        opacityText.setTextColor(primaryText);
        reachText.setTextColor(primaryText);
        nudgeLabel.setTextColor(secondaryText);
        opacityLabel.setTextColor(secondaryText);
        reachLabel.setTextColor(secondaryText);
        hint.setTextColor(secondaryText);

        for (MaterialButton btn : new MaterialButton[] {smallerButton, largerButton, nudgeLeft, nudgeUp, nudgeDown, nudgeRight}) {
            btn.setIconTint(primaryCsl);
            btn.setBackgroundTintList(ColorStateList.valueOf(Color.TRANSPARENT));
        }
        int tonalFill = palette.getFrostedCardTint(0x40121826);
        int tonalRim = palette.getCardRimColor();
        int strokePx = PadCustomInspector.outlinePx(context, density, 1f);
        for (MaterialButton btn : new MaterialButton[] {split, join, hide, hapticsButton, forgetController}) {
            btn.setBackgroundTintList(ColorStateList.valueOf(tonalFill));
            btn.setStrokeColor(ColorStateList.valueOf(tonalRim));
            btn.setStrokeWidth(strokePx);
            btn.setTextColor(primaryText);
            btn.setIconTint(primaryCsl);
        }
        glyphs.setChipBackgroundColor(ColorStateList.valueOf(tonalFill));
        glyphs.setChipStrokeColor(ColorStateList.valueOf(tonalRim));
        glyphs.setChipStrokeWidth(strokePx);
        glyphs.setTextColor(primaryText);
        glyphs.setChipIconTint(primaryCsl);

        for (Slider s : new Slider[] {opacity, reach}) {
            s.setThumbTintList(accentCsl);
            s.setThumbStrokeColor(accentCsl);
            s.setTrackActiveTintList(accentCsl);
            s.setTrackInactiveTintList(dividerCsl);
            s.setHaloTintList(haloCsl);
        }

        int[][] swStates = new int[][] {new int[] {android.R.attr.state_checked}, new int[] {}};
        ColorStateList thumbCsl = new ColorStateList(swStates, new int[] {
                palette.getPrimaryTextColor(), palette.getSecondaryTextColor()});
        ColorStateList trackCsl = new ColorStateList(swStates, new int[] {
                palette.accent, AppThemePalette.withAlphaInt(palette.surfaceVariant, 0x88)});
        for (MaterialSwitch sw : new MaterialSwitch[] {thisGame, autoHideDesktop, thisController, dragAimSwitch}) {
            sw.setTextColor(primaryText);
            sw.setThumbTintList(thumbCsl);
            sw.setTrackTintList(trackCsl);
        }

        // Theme inner mode cards (Mouse / Camera) dynamically with frosted/translucent AppThemePalette drawables.
        int cardContentSelected = palette.isLight ? palette.accent : palette.accentLight;
        ColorStateList cardContentCsl = new ColorStateList(
                new int[][] {new int[] {android.R.attr.state_selected}, new int[] {}},
                new int[] {cardContentSelected, primaryText});
        mouseCard.setBackground(PadCustomInspector.cardBackground(context, density));
        cameraCard.setBackground(PadCustomInspector.cardBackground(context, density));
        ((ImageView) panel.findViewById(R.id.pad_editor_mode_mouse_icon)).setImageTintList(cardContentCsl);
        ((ImageView) panel.findViewById(R.id.pad_editor_mode_camera_icon)).setImageTintList(cardContentCsl);
        ((TextView) panel.findViewById(R.id.pad_editor_mode_mouse_title)).setTextColor(cardContentCsl);
        ((TextView) panel.findViewById(R.id.pad_editor_mode_camera_title)).setTextColor(cardContentCsl);
        ((TextView) panel.findViewById(R.id.pad_editor_mode_mouse_summary)).setTextColor(secondaryText);
        ((TextView) panel.findViewById(R.id.pad_editor_mode_camera_summary)).setTextColor(secondaryText);

        for (PadEditor.Tile tile : tiles) {
            tile.refreshTheme();
        }
        if (customInspector != null) {
            customInspector.refreshTheme();
        }
        addShown = "";
        updateAdd();
    }

    /**
     * Applies frosted live blur backed by {@link OneUiThemeApplier#applyFrostedCard} in menu previews
     * (where {@link PortalShaderView} exists) or by {@link UiHelper#attachPanelBackdropBlur} over
     * a live stream in {@code Game}. Fully guarded for Robolectric compatibility.
     */
    private void applyFrostedSurface(View target, float radiusDp) {
        AppThemePalette palette = AppThemePalette.getCurrent(context);
        float radiusPx = radiusDp * density;
        int fill = palette.getFrostedCardTint(0x52121826);
        int rim = palette.getCardRimColor();
        int strokePx = PadCustomInspector.outlinePx(context, density, 1f);

        GradientDrawable base = new GradientDrawable();
        base.setShape(GradientDrawable.RECTANGLE);
        base.setCornerRadius(radiusPx);
        base.setColor(fill);
        if (strokePx > 0) {
            base.setStroke(strokePx, rim);
        }
        if (PortalBackgroundHelper.isRobolectric()) {
            target.setBackground(base);
            return;
        }
        Activity activity = PortalBackgroundHelper.activityOf(context);
        PortalShaderView psv = PortalBackgroundHelper.getShaderView(activity);
        if (psv != null) {
            OneUiThemeApplier.applyFrostedCard(
                    target, psv, FlowingAuroraView.CornerMode.ALL, radiusDp);
        } else {
            target.setBackground(base);
            if (activity != null && target.isAttachedToWindow()) {
                UiHelper.attachPanelBackdropBlur(activity, target, radiusPx);
            }
        }
    }

    /** Attaches live stream backdrop blur once {@link PadEditor} is attached to its window. */
    void attachStreamBlurIfNeeded() {
        if (PortalBackgroundHelper.isRobolectric()) return;
        Activity activity = PortalBackgroundHelper.activityOf(context);
        if (activity == null || PortalBackgroundHelper.getShaderView(activity) != null) return;
        float radiusPx = PANEL_RADIUS_DP * density;
        if (panel.isAttachedToWindow()) {
            UiHelper.attachPanelBackdropBlur(activity, panel, radiusPx);
        }
        if (modeCapsule.isAttachedToWindow()) {
            UiHelper.attachPanelBackdropBlur(activity, modeCapsule, radiusPx);
        }
    }

    private static String percent(int value) {
        return String.format(Locale.getDefault(), "%d %%", value);
    }

    View view() {
        return panel;
    }

    void animateEntrance() {
        if (!PadEditor.transitions || Motion.reduced(context)) return;
        surface.setAlpha(0);
        surface.animate().alpha(1).setDuration(PANEL_MS).setInterpolator(EASE).start();
        panel.setAlpha(0);
        panel.setScaleX(.96f);
        panel.setScaleY(.96f);
        panel.animate().alpha(1).scaleX(1).scaleY(1).setDuration(PANEL_MS).setInterpolator(EASE).start();
        if (!collapsed) {
            modeCapsule.setAlpha(0);
            modeCapsule.animate().alpha(1).setDuration(PANEL_MS).setInterpolator(EASE).start();
        }
    }

    /**
     * The dock steps back while a finger moves or sizes a control, and comes forward again when it lifts: wherever
     * the dock stands, the control under the finger and the lines it lands on are seen.
     */
    void stepBack(boolean back) {
        if (back == steppedBack) return;
        steppedBack = back;
        float alpha = back ? STEPPED_BACK : 1;
        if (!PadEditor.transitions || Motion.reduced(context)) {
            panel.setAlpha(alpha);
            modeCapsule.setAlpha(alpha);
            return;
        }
        panel.animate().alpha(alpha).setDuration(PANEL_MS / 2).setInterpolator(EASE).start();
        modeCapsule.animate().alpha(alpha).setDuration(PANEL_MS / 2).setInterpolator(EASE).start();
    }

    /** The Add tile for {@code control}, or null when the layout shows it; for tests. */
    View tile(PadLayout.Control control) {
        for (PadEditor.Tile tile : tiles) {
            if (tile.control == control) return tile;
        }
        return null;
    }

    void onEditorSizeChanged(int w, int h, int oldw, int oldh) {
        boolean shortSurface = h < SHORT_SURFACE_DP * density, oneRow = inspector.oneRow(w, density);
        int width = collapsed ? ViewGroup.LayoutParams.WRAP_CONTENT : inspector.width(w, density);
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) panel.getLayoutParams();
        if (params.width != width || oneRow != this.oneRow || shortSurface != this.shortSurface) {
            params.width = width;
            editor.post(() -> {
                this.oneRow = oneRow;
                this.shortSurface = shortSurface;
                inspector.arrange(oneRow, width, collapsed);
                update();
                panel.setLayoutParams(params);
                keepClear();
            });
        }
        if (oldw != 0 && oldh != 0 && (w > h) != (oldw > oldh)) {
            editor.post(() -> {
                int[] placed = editor.panelPosition();
                if (placed != null) {
                    placePanel(placed[0], placed[1]);
                } else {
                    unplacePanel();
                }
            });
        } else {
            editor.post(this::showPlacedPanel);
        }
        editor.post(bar::restore);
        int desiredBottomMargin = h > w ? Math.round(h * 0.21f) : Math.round(10 * density);
        FrameLayout.LayoutParams capParams = (FrameLayout.LayoutParams) modeCapsule.getLayoutParams();
        if (capParams != null && capParams.bottomMargin != desiredBottomMargin) {
            capParams.bottomMargin = desiredBottomMargin;
            editor.post(() -> modeCapsule.setLayoutParams(capParams));
        }
    }

    /**
     * The Only with switch for the connected controller {@code name}, on when the layout is already its own; hidden
     * without a controller. Both Only with and Only for this game can be combined freely (nightjar#282).
     */
    void offerController(String name, boolean on) {
        if (name == null) return;
        thisController.setText(thisController.getContext().getString(R.string.pad_edit_this_controller, name));
        thisController.setVisibility(View.VISIBLE);
        thisController.setChecked(on);
        thisController.setOnCheckedChangeListener((button, checked) -> {
            if (!settingScope) editor.setForController(checked);
        });
        if (!on) return;
        forgetController.setText(forgetController.getContext().getString(R.string.pad_edit_forget_controller, name));
        forgetController.setVisibility(View.VISIBLE);
        forgetController.setOnClickListener(v -> editor.forgetControllerLayout());
    }

    private void arrangeLayout() {
        options.setOrientation(shortSurface ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        options.setGravity(shortSurface ? Gravity.CENTER_VERTICAL : Gravity.NO_GRAVITY);
        LinearLayout.LayoutParams game = (LinearLayout.LayoutParams) thisGame.getLayoutParams();
        game.width = shortSurface ? 0 : LinearLayout.LayoutParams.MATCH_PARENT;
        game.weight = shortSurface ? 1 : 0;
        game.setMarginStart(shortSurface ? Math.round(16 * density) : 0);
        thisGame.setLayoutParams(game);
    }

    private boolean dragPanel(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                gripRawX = event.getRawX();
                gripRawY = event.getRawY();
                gripFromX = panel.getX();
                gripFromY = panel.getY();
                return true;
            case MotionEvent.ACTION_MOVE:
                placePanel(gripFromX + event.getRawX() - gripRawX, gripFromY + event.getRawY() - gripRawY);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (panelPlaced) editor.savePanelPosition(Math.round(panelX), Math.round(panelY));
                return true;
            default:
                return false;
        }
    }

    private void placePanel(float x, float y) {
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) panel.getLayoutParams();
        if (!panelPlaced || params.gravity != (Gravity.TOP | Gravity.START)) {
            params.gravity = Gravity.TOP | Gravity.START;
            params.leftMargin = params.topMargin = params.rightMargin = params.bottomMargin = 0;
            panel.setLayoutParams(params);
        }
        panelPlaced = true;
        panelX = Math.max(0, Math.min(maxPanelX(), x));
        panelY = Math.max(0, Math.min(maxPanelY(), y));
        showPlacedPanel();
    }

    private void showPlacedPanel() {
        if (!panelPlaced) return;
        float x = Math.max(0, Math.min(maxPanelX(), panelX)), y = Math.max(0, Math.min(maxPanelY(), panelY));
        panel.setTranslationX(x - panel.getLeft());
        panel.setTranslationY(y - panel.getTop());
    }

    private void unplacePanel() {
        panelPlaced = false;
        panel.setTranslationX(0);
        panel.setTranslationY(0);
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) panel.getLayoutParams();
        params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        params.leftMargin = params.rightMargin = params.bottomMargin = 0;
        params.topMargin = Math.round(12 * density);
        panel.setLayoutParams(params);
        keepClear();
    }

    private float maxPanelX() {
        return editor.getWidth() > 0 && panel.getWidth() > 0 ? Math.max(0, editor.getWidth() - panel.getWidth()) : Float.MAX_VALUE;
    }

    private float maxPanelY() {
        return editor.getHeight() > 0 && panel.getHeight() > 0 ? Math.max(0, editor.getHeight() - panel.getHeight()) : Float.MAX_VALUE;
    }

    void transition() {
        if (!PadEditor.transitions || !editor.isLaidOut() || Motion.reduced(context)) return;
        TransitionSet set = new TransitionSet().setOrdering(TransitionSet.ORDERING_TOGETHER)
                .addTransition(new Fade()).addTransition(new ChangeBounds());
        set.setDuration(PANEL_MS);
        set.setInterpolator(EASE);
        set.excludeTarget(surface, true);
        set.addListener(settled);
        TransitionManager.beginDelayedTransition(editor, set);
    }

    void keepClear() {
        PadLayout.Control selected = editor.selected();
        if (collapsed || !editor.hasSelection() || panel.getWidth() == 0 || panelPlaced || steppedBack) return;
        float[] box = selected != null
                ? editor.draft().bounds(selected, editor.getWidth(), editor.getHeight(), density, new float[4])
                : PadCustomInspector.selectedBox(editor, editor.getWidth(), editor.getHeight(), density, new float[4]);
        if (box == null) return;
        RectF control = new RectF(box[0], box[1], box[0] + box[2], box[1] + box[3]);
        float gap = (PadEditorSurface.OUTLINE_DP + 10) * density;
        control.inset(-gap, -gap);
        RectF under = new RectF(panel.getLeft(), panel.getTop(), panel.getRight(), panel.getBottom());
        if (!RectF.intersects(control, under)) return;
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) panel.getLayoutParams();
        float horizontal = Math.max(control.left, editor.getWidth() - control.right) - panel.getWidth();
        float vertical = Math.max(control.top, editor.getHeight() - control.bottom) - panel.getHeight();
        boolean side = horizontal / control.width() > vertical / control.height();
        boolean right = control.centerX() < editor.getWidth() / 2f;
        boolean bottom = control.centerY() < editor.getHeight() / 2f;
        boolean rtl = editor.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        int sideVertical = shortSurface ? Gravity.TOP : Gravity.CENTER_VERTICAL;
        int gravity = side ? sideVertical | (right != rtl ? Gravity.END : Gravity.START)
                : Gravity.CENTER_HORIZONTAL | (bottom ? Gravity.BOTTOM : Gravity.TOP);
        int margin = Math.max(0, (int) Math.min(16 * density, side ? horizontal : vertical));
        int x = side ? margin : 0, y = side ? (shortSurface ? Math.round(8 * density) : 0) : margin;
        if (params.gravity == gravity && params.topMargin == y && params.leftMargin == x) return;
        transition();
        params.gravity = gravity;
        params.leftMargin = params.rightMargin = x;
        params.topMargin = params.bottomMargin = y;
        panel.setLayoutParams(params);
    }

    void update() {
        PadLayout draft = editor.draft();
        PadLayout.Control selected = editor.selected();
        PadTouchZone selectedZone = editor.selectedZone();
        PadCustomButton selectedButton = editor.selectedButton();
        PadLayout.Spec spec = editor.reference();
        int expandedWidth = inspector.width(
                editor.getWidth() > 0 ? editor.getWidth() : Math.round(PadStudioInspector.ROW_WIDTH_DP * density),
                density);
        inspector.arrange(oneRow, expandedWidth, collapsed);
        modeCapsule.setVisibility(collapsed ? View.GONE : View.VISIBLE);

        String name;
        if (selectedZone != null) {
            name = PadCustomInspector.kindName(context, selectedZone.kind);
        } else if (selectedButton != null) {
            name = selectedButton.effectiveLabel();
        } else {
            name = selected == null ? context.getString(R.string.pad_edit_all) :
                    name(context, selected, draft.glyph());
            if (selected != null && spec.hidden) name = context.getString(R.string.pad_edit_hidden, name);
        }
        selection.setText(name);
        if (selectedZone != null) {
            sizeText.setText(Math.round((selectedZone.right - selectedZone.left) * 100f) + "% × "
                    + Math.round((selectedZone.bottom - selectedZone.top) * 100f) + "%");
        } else if (selectedButton != null) {
            sizeText.setText(percent(Math.round(selectedButton.scale() * 100f)));
        } else {
            sizeText.setText(sizeLabel(spec));
        }
        settingOpacity = true;
        opacity.setValue(Math.max(PadLayout.MIN_OPACITY, Math.min(PadLayout.MAX_OPACITY, Math.round(spec.opacity / 5f) * 5)));
        settingOpacity = false;
        opacityText.setText(percent(Math.round(opacity.getValue())));
        settingReach = true;
        reach.setValue(Math.max(100, Math.min(300, Math.round(spec.reach * 4) * 25)));
        settingReach = false;
        reachText.setText(percent(Math.round(reach.getValue())));

        boolean testing = editor.isTestMode();
        boolean picked = !collapsed && !testing && (selected != null || selectedZone != null || selectedButton != null);
        if (picked || testing || collapsed) inspector.picked();
        inspector.update(updateAdd());
        boolean adding = !collapsed && !testing && !picked && inspector.tray() == PadStudioInspector.ADD;
        boolean more = !collapsed && !testing && !picked && inspector.tray() == PadStudioInspector.MORE;
        tray.setVisibility(picked || adding || more ? View.VISIBLE : View.GONE);
        sizeRow.setVisibility(picked || more ? View.VISIBLE : View.GONE);
        nudgeRow.setVisibility(picked ? View.VISIBLE : View.GONE);
        opacityRow.setVisibility((picked && selected != null) || more ? View.VISIBLE : View.GONE);
        reachRow.setVisibility((picked && selected != null) || more ? View.VISIBLE : View.GONE);
        controlSection.setVisibility(picked && selected != null ? View.VISIBLE : View.GONE);
        if (customInspector == null) {
            customInspector = new PadCustomInspector(context, editor,
                    panel.findViewById(R.id.pad_editor_zone_section),
                    panel.findViewById(R.id.pad_editor_kbm_section), density);
        }
        customInspector.update(!testing ? selectedZone : null, !testing ? selectedButton : null);
        layoutSection.setVisibility(adding || more ? View.VISIBLE : View.GONE);
        addSection.setVisibility(adding ? View.VISIBLE : View.GONE);
        options.setVisibility(more ? View.VISIBLE : View.GONE);
        autoHideDesktop.setVisibility(more ? View.VISIBLE : View.GONE);
        boolean showing = selected != null && spec.hidden;
        hide.setIconResource(showing ? R.drawable.ic_visibility : R.drawable.ic_visibility_off);
        hide.setText(showing ? R.string.pad_edit_show : R.string.pad_edit_hide);
        if (selected != null) {
            PadHapticStyle hs = spec.haptic;
            hapticsButton.setText(hs == null || hs.isDefault()
                    ? context.getString(R.string.pad_haptic_title)
                    : context.getString(R.string.pad_haptic_title) + ": " + PadStylePickers.hapticSummary(context, hs));
        }
        boolean canDragAim = selected != null && selected.supportsDragAim();
        dragAimSwitch.setVisibility(canDragAim ? View.VISIBLE : View.GONE);
        if (canDragAim) {
            settingDragAim = true;
            dragAimSwitch.setChecked(spec.dragAim);
            settingDragAim = false;
        }
        boolean pointerPad = selected == PadLayout.Control.POINTER_PAD;
        pointerMode.setVisibility(pointerPad ? View.VISIBLE : View.GONE);
        boolean camera = draft.pointerMode() == PadLayout.PointerMode.CAMERA;
        mouseCard.setSelected(!camera);
        cameraCard.setSelected(camera);
        hint.setText(pointerPad ? R.string.pad_edit_hint_camera : R.string.pad_edit_hint);
        hint.setVisibility((picked && pointerPad) || (more && !shortSurface) ? View.VISIBLE : View.GONE);
        split.setVisibility(selected != null && PadLayout.members(selected).length > 0 && !spec.hidden ? View.VISIBLE : View.GONE);
        join.setVisibility(selected != null && selected.cluster() != null ? View.VISIBLE : View.GONE);
        glyphs.setText(glyphName(context, draft.glyph()));
        settingScope = true;
        thisGame.setChecked(editor.perGame());
        thisController.setChecked(editor.forController());
        settingScope = false;
        arrangeLayout();
    }

    private boolean updateAdd() {
        PadLayout draft = editor.draft();
        StringBuilder shown = new StringBuilder();
        List<PadLayout.Control> out = new ArrayList<>();
        for (PadLayout.Control control : PadLayout.Control.values()) {
            if (!editor.addable(control)) continue;
            out.add(control);
            shown.append(control.name()).append(',');
        }
        shown.append(PadCustomInspector.addStateKey(draft));
        boolean hasAny = !out.isEmpty() || PadCustomInspector.hasAddableExtras(draft);
        if (shown.toString().equals(addShown)) {
            for (PadEditor.Tile tile : tiles) tile.refresh();
            return hasAny;
        }
        addShown = shown.toString();
        addSection.removeAllViews();
        tiles.clear();
        if (!hasAny) return false;
        int gap = Math.round(PadEditor.TILE_GAP_DP * density);
        TileFlow groups = new TileFlow(context, Math.round(PadEditor.GROUP_GAP_DP * density), gap);
        addSection.addView(groups, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        int secondaryText = AppThemePalette.getCurrent(context).getSecondaryTextColor();
        for (int group : new int[] {PadEditor.GAMEPAD, PadEditor.KEYBOARD_MOUSE, PadEditor.EXTRAS}) {
            TileFlow flow = null;
            for (PadLayout.Control control : out) {
                if (PadEditor.addGroup(control) != group) continue;
                if (flow == null) {
                    flow = ensureAddGroup(groups, group, gap, secondaryText);
                }
                PadEditor.Tile tile = editor.newTile(control);
                tiles.add(tile);
                flow.addView(tile);
            }
            if (group == PadEditor.KEYBOARD_MOUSE) {
                if (draft.touchZones().size() < PadTouchZone.MAX_ZONES) {
                    if (flow == null) flow = ensureAddGroup(groups, group, gap, secondaryText);
                    flow.addView(PadCustomInspector.makeAddTile(context, editor, density, true));
                }
                if (draft.customButtons().size() < PadCustomButton.MAX_CUSTOM_BUTTONS) {
                    if (flow == null) flow = ensureAddGroup(groups, group, gap, secondaryText);
                    flow.addView(PadCustomInspector.makeAddTile(context, editor, density, false));
                }
            }
        }
        return true;
    }

    private TileFlow ensureAddGroup(TileFlow groups, int group, int gap, int color) {
        LinearLayout block = new LinearLayout(context);
        block.setOrientation(LinearLayout.VERTICAL);
        block.addView(heading(groupName(group), R.style.TextAppearance_Nightjar_Caption, color));
        TileFlow flow = new TileFlow(context, gap, gap);
        block.addView(flow);
        groups.addView(block);
        return flow;
    }

    private TextView heading(int text, int appearance, int color) {
        TextView view = new TextView(context);
        TextViewCompat.setTextAppearance(view, appearance);
        view.setTextColor(color);
        view.setText(text);
        view.setPadding(0, Math.round(6 * density), 0, Math.round(4 * density));
        return view;
    }

    private static int groupName(int group) {
        switch (group) {
            case PadEditor.KEYBOARD_MOUSE: return R.string.pad_edit_group_keyboard_mouse;
            case PadEditor.EXTRAS: return R.string.pad_edit_group_extras;
            default: return R.string.pad_edit_group_gamepad;
        }
    }

    /** "120 %", or "150 × 80 %" for a control whose width and height differ. */
    static String sizeLabel(PadLayout.Spec spec) {
        int w = Math.round(spec.widthScale * 100), h = Math.round(spec.heightScale * 100);
        return w == h ? String.format(Locale.getDefault(), "%d %%", w) :
                String.format(Locale.getDefault(), "%d × %d %%", w, h);
    }

    private static String glyphName(Context context, PadLayout.Glyph glyph) {
        switch (glyph) {
            case PLAYSTATION: return context.getString(R.string.pad_glyph_playstation);
            case NINTENDO: return context.getString(R.string.pad_glyph_nintendo);
            default: return context.getString(R.string.pad_glyph_xbox);
        }
    }

    static String name(Context context, PadLayout.Control control, PadLayout.Glyph glyph) {
        if (control.shape == PadLayout.Shape.FACE_BUTTON) {
            return context.getString(R.string.pad_face_button, PadGlyphs.face(glyph, control.memberIndex()));
        }
        switch (control) {
            case DPAD_UP: return context.getString(R.string.pad_dpad_up);
            case DPAD_DOWN: return context.getString(R.string.pad_dpad_down);
            case DPAD_LEFT: return context.getString(R.string.pad_dpad_left);
            case DPAD_RIGHT: return context.getString(R.string.pad_dpad_right);
            case LEFT_STICK: return context.getString(R.string.pad_left_stick);
            case RIGHT_STICK: return context.getString(R.string.pad_right_stick);
            case DPAD: return context.getString(R.string.pad_dpad);
            case FACE: return context.getString(R.string.pad_face);
            case SELECT: return context.getString(R.string.pad_view);
            case START: return context.getString(R.string.pad_menu);
            case HOME: return context.getString(R.string.pad_home);
            case TOUCHPAD: return context.getString(R.string.pad_touchpad);
            case POINTER_PAD: return context.getString(R.string.pad_pointer_touchpad);
            case WASD: return context.getString(R.string.pad_wasd);
            case LEFT_PAD: return context.getString(R.string.pad_left_trackpad);
            case RIGHT_PAD: return context.getString(R.string.pad_right_trackpad);
            case LEFT_GRIP: return context.getString(R.string.pad_left_grip);
            case RIGHT_GRIP: return context.getString(R.string.pad_right_grip);
            default: return control.name();
        }
    }

    /**
     * Lays its children out in rows, as many to a row as fit, {@code across} apart in a row and {@code down} between
     * rows; it is as wide as its widest row unless told otherwise, so a flow of flows wraps each in turn.
     */
    public static final class TileFlow extends ViewGroup {
        private final int across, down;

        public TileFlow(Context context, android.util.AttributeSet attrs) {
            super(context, attrs);
            across = getResources().getDimensionPixelSize(R.dimen.space_xs);
            down = 0;
        }

        TileFlow(Context context, int across, int down) {
            super(context);
            this.across = across;
            this.down = down;
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int mode = MeasureSpec.getMode(widthSpec), size = MeasureSpec.getSize(widthSpec);
            int limit = mode == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE : size;
            int childWidth = mode == MeasureSpec.UNSPECIFIED ? widthSpec : MeasureSpec.makeMeasureSpec(size, MeasureSpec.AT_MOST);
            int x = 0, y = 0, row = 0, widest = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == GONE) continue;
                measureChild(child, childWidth, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                if (x > 0 && x + child.getMeasuredWidth() > limit) {
                    x = 0;
                    y += row + down;
                    row = 0;
                }
                x += child.getMeasuredWidth() + across;
                widest = Math.max(widest, x - across);
                row = Math.max(row, child.getMeasuredHeight());
            }
            setMeasuredDimension(mode == MeasureSpec.EXACTLY ? size : Math.min(limit, widest), resolveSize(y + row, heightSpec));
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int width = r - l, x = 0, y = 0, row = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == GONE) continue;
                int w = child.getMeasuredWidth(), h = child.getMeasuredHeight();
                if (x > 0 && x + w > width) {
                    x = 0;
                    y += row + down;
                    row = 0;
                }
                int left = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? width - x - w : x;
                child.layout(left, y, left + w, y + h);
                x += w + across;
                row = Math.max(row, h);
            }
        }
    }
}
