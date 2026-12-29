package com.limelight.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.limelight.R;
import com.limelight.binding.input.KeyboardShortcuts;
import com.limelight.binding.input.touch.TouchMode;
import com.limelight.nvstream.jni.NightjarInputJni;
import com.limelight.utils.UiHelper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Fast centered frosted squircle Quick Menu (4x2 customizable tile grid + Quick Menu Editor +
 * Shortcut Picker/Creator). Tapping the Settings gear pill or swiping horizontally dismisses it
 * and opens the overhauled frosted {@link ControlCenterDock} / {@link StreamMenu}.
 */
public final class PortalQuickMenu {
    private static final int NEON_ORANGE = 0xFFFF9100;
    private static final int NEON_RED = 0xFFFF3B5C;
    private static final int START = 1, SELECT = 2, LB = 4, RB = 8, CHORD = START | SELECT | LB | RB;
    private static final String PREF_QM_ORDER = "portal_quick_menu_order_v1";
    private static final String PREF_QM_HIDDEN = "portal_quick_menu_hidden_v1";
    private static final String[] DEFAULT_QM_TILES = {
            "disconnect", "quit", "mouse", "osc",
            "keyboard", "perf", "clip_up", "clip_fetch"
    };
    private static final PathInterpolator SPRING_EASE = new PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f);

    /** Live callbacks bridging the Quick Menu directly to the active stream. */
    public interface Host {
        int getTouchMode();
        void cycleTouchMode();
        boolean isOscVisible();
        void toggleOscLive();
        boolean isPcKeyboardVisible();
        void togglePerfOverlaySessionOnly();
        void sendClipboardLive();
        void fetchClipboardLive();
        void sendKeyboardShortcutLive(int[] keys);
    }

    private final Activity activity;
    private final Supplier<StreamMenu.Options> optionsSupplier;
    private final Consumer<StreamMenu.Item> onItem;
    private final Host host;
    @Nullable private final Runnable onOpenFullMenu;
    private final QuickMenuDialog dialog;
    private final AppThemePalette palette;
    private final StreamPanelBlur blurController;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private SwipeableCardLayout quickMenuCard;
    private Runnable refreshMouseTile;
    private Runnable refreshOscTile;
    private Runnable refreshPerfTile;
    private boolean dismissing = false;

    private boolean builtInChord = true;
    private int menuCombo;
    private final int[] menuComboGate = new int[4];
    private int held;
    private boolean guideDown, chordArmed;

    public PortalQuickMenu(
            @NonNull Activity activity,
            @NonNull Supplier<StreamMenu.Options> optionsSupplier,
            @NonNull Consumer<StreamMenu.Item> onItem,
            @NonNull Host host,
            @Nullable Runnable onOpenFullMenu) {
        this.activity = activity;
        this.optionsSupplier = optionsSupplier;
        this.onItem = onItem;
        this.host = host;
        this.onOpenFullMenu = onOpenFullMenu;
        this.palette = AppThemePalette.getCurrent(activity);
        this.blurController = new StreamPanelBlur(activity);
        this.dialog = new QuickMenuDialog(activity);
        buildUi();
    }

    /** Configures the controller menu combo that dismisses this Quick Menu cleanly. */
    public void setMenuCombo(int mask) {
        builtInChord = mask == NightjarInputJni.menuComboMask("start_select_lb_rb", "off");
        menuCombo = builtInChord ? 0 : mask;
        Arrays.fill(menuComboGate, 0);
    }

    public Dialog dialog() {
        return dialog;
    }

    public void refresh() {
        if (refreshMouseTile != null) refreshMouseTile.run();
        if (refreshOscTile != null) refreshOscTile.run();
        if (refreshPerfTile != null) refreshPerfTile.run();
    }

    public void onHostDismissed() {
        dismissing = true;
        uiHandler.removeCallbacksAndMessages(null);
        blurController.stop();
    }

    public void dismiss() {
        if (dismissing) return;
        dismissing = true;
        uiHandler.removeCallbacksAndMessages(null);
        blurController.stop();
        if (dialog.isShowing()) {
            dialog.dismiss();
        }
    }

    private void openControlCenter() {
        if (dismissing) return;
        // Register the pending transition before dismiss() triggers the host onDismissListener.
        if (onOpenFullMenu != null) {
            onOpenFullMenu.run();
        }
        dismiss();
    }

    private final class QuickMenuDialog extends Dialog {
        private final DpadEchoFilter dpadEchoes = new DpadEchoFilter();

        QuickMenuDialog(@NonNull Context context) {
            super(context, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        }

        @Override
        public void onWindowFocusChanged(boolean hasFocus) {
            if (!hasFocus) {
                dpadEchoes.reset();
                held = 0;
                guideDown = false;
                chordArmed = false;
            }
            super.onWindowFocusChanged(hasFocus);
        }

        @Override
        public boolean dispatchKeyEvent(@NonNull KeyEvent event) {
            if (menuCombo != 0 && fromController(event)) {
                int bit = NightjarInputJni.quitButtonFlag(event.getKeyCode());
                if (bit != 0) {
                    if (event.getRepeatCount() > 0) {
                        if ((menuComboGate[1] & bit) != 0) return true;
                    } else if (event.getAction() == KeyEvent.ACTION_DOWN || event.getAction() == KeyEvent.ACTION_UP) {
                        int step = NightjarInputJni.menuComboGateStep(menuComboGate, bit,
                                event.getAction() == KeyEvent.ACTION_DOWN, menuCombo);
                        if (step == 1) return true;
                        if (step == 3) {
                            dismiss();
                            return true;
                        }
                        if (step == 2 && event.isCanceled()) return true;
                        if (step == 2) {
                            KeyEvent press = KeyEvent.changeAction(event, KeyEvent.ACTION_DOWN);
                            if (!steerClose(press.getKeyCode(), press)) super.dispatchKeyEvent(press);
                        }
                    }
                }
            }
            return dpadEchoes.drop(event) || steerClose(event.getKeyCode(), event) || super.dispatchKeyEvent(event);
        }
    }

    private static boolean fromController(KeyEvent event) {
        int source = event.getSource();
        return (source & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                || (source & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
    }

    private static int chordBit(int key) {
        switch (key) {
            case KeyEvent.KEYCODE_BUTTON_START: return START;
            case KeyEvent.KEYCODE_BUTTON_SELECT: return SELECT;
            case KeyEvent.KEYCODE_BUTTON_L1: return LB;
            case KeyEvent.KEYCODE_BUTTON_R1: return RB;
            default: return 0;
        }
    }

    private boolean steerClose(int key, KeyEvent event) {
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        boolean up = event.getAction() == KeyEvent.ACTION_UP;
        boolean first = down && event.getRepeatCount() == 0;
        if (key == KeyEvent.KEYCODE_BACK
                || key == KeyEvent.KEYCODE_ESCAPE
                || key == KeyEvent.KEYCODE_BUTTON_B) {
            if (!event.hasNoModifiers()) return false;
            if (up && !event.isCanceled()) dismiss();
            return true;
        }
        if (key == KeyEvent.KEYCODE_BUTTON_MODE) {
            if (first) guideDown = true;
            else if (up) {
                boolean close = guideDown && !event.isCanceled();
                guideDown = false;
                if (close) dismiss();
            }
            return true;
        }
        int bit = chordBit(key);
        if (bit != 0) {
            boolean chording = (held & (START | SELECT)) != 0;
            if (first) {
                held |= bit;
                if (held == CHORD && builtInChord) chordArmed = true;
            } else if (up) {
                held &= ~bit;
                if (chordArmed && held == 0) {
                    chordArmed = false;
                    dismiss();
                    return true;
                }
            }
            if ((bit == LB || bit == RB) && (chording || chordArmed)) return true;
        }
        return false;
    }

    private static final class SwipeableCardLayout extends StreamPanelBlur.CardLayout {
        private final int slop;
        private final Runnable onHorizontalSwipe;
        private float downX, downY;
        private boolean swiped;

        SwipeableCardLayout(@NonNull Context context, @NonNull StreamPanelBlur blur,
                            float cornerRadius, @Nullable Runnable onHorizontalSwipe) {
            super(context, blur, cornerRadius, false);
            this.slop = ViewConfiguration.get(context).getScaledTouchSlop();
            this.onHorizontalSwipe = onHorizontalSwipe;
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            if (onHorizontalSwipe == null) return super.onInterceptTouchEvent(ev);
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = ev.getX();
                    downY = ev.getY();
                    swiped = false;
                    break;
                case MotionEvent.ACTION_MOVE: {
                    float dx = Math.abs(ev.getX() - downX);
                    float dy = Math.abs(ev.getY() - downY);
                    if (!swiped && dx > slop * 2 && dx > dy * 1.5f) {
                        swiped = true;
                        onHorizontalSwipe.run();
                        return true;
                    }
                    break;
                }
                default:
                    break;
            }
            return super.onInterceptTouchEvent(ev);
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (onHorizontalSwipe != null && ev.getActionMasked() == MotionEvent.ACTION_MOVE && !swiped) {
                float dx = Math.abs(ev.getX() - downX);
                float dy = Math.abs(ev.getY() - downY);
                if (dx > slop * 2 && dx > dy * 1.5f) {
                    swiped = true;
                    onHorizontalSwipe.run();
                    return true;
                }
            }
            return super.onTouchEvent(ev);
        }
    }

    private void buildUi() {
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);

        final StreamMenu.Options opts = optionsSupplier.get();

        // Fullscreen transparent overlay container catching outside taps
        FrameLayout overlayRoot = new FrameLayout(activity);
        overlayRoot.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlayRoot.setClipChildren(false);
        overlayRoot.setClipToPadding(false);

        final View scrimView = new View(activity);
        scrimView.setBackgroundColor(0x28000000);
        scrimView.setAlpha(0f);
        scrimView.setOnClickListener(v -> dismiss());
        overlayRoot.addView(scrimView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // --- Centered Quick Menu Card (4x2 Squircle Grid + Settings Gear Pill + Edit Button) ---
        final int tileSize = dp(58f);
        final int tileGap = dp(12f);
        final int cardPad = dp(18f);
        final float cardRadius = dp(28f);

        quickMenuCard = new SwipeableCardLayout(
                activity,
                blurController,
                cardRadius,
                onOpenFullMenu != null ? this::openControlCenter : null);
        quickMenuCard.setClickable(true);

        LinearLayout rootColumn = new LinearLayout(activity);
        rootColumn.setOrientation(LinearLayout.VERTICAL);
        rootColumn.setGravity(Gravity.CENTER_HORIZONTAL);
        rootColumn.setPadding(cardPad, cardPad, cardPad, dp(14f));
        rootColumn.setClipChildren(false);
        rootColumn.setClipToPadding(false);

        // 1. Disconnect (Neon Orange icon & outline)
        ImageButton btnDisconnect = createSquircleIconButton(
                activity, R.drawable.ic_qm_disconnect, "Disconnect", tileSize);
        applyNeonTileStyle(btnDisconnect, NEON_ORANGE, false);
        attachFocusRing(btnDisconnect, () -> applyNeonTileStyle(btnDisconnect, NEON_ORANGE, btnDisconnect.isFocused()));
        btnDisconnect.setOnClickListener(v -> {
            animateTileTap(v);
            runItemAndDismiss(StreamMenu.Item.DISCONNECT);
        });

        // 2. Quit Session (Neon Red icon & outline)
        ImageButton btnQuit = createSquircleIconButton(
                activity, R.drawable.ic_qm_quit, "Quit Session", tileSize);
        applyNeonTileStyle(btnQuit, NEON_RED, false);
        attachFocusRing(btnQuit, () -> applyNeonTileStyle(btnQuit, NEON_RED, btnQuit.isFocused()));
        btnQuit.setOnClickListener(v -> {
            animateTileTap(v);
            runItemAndDismiss(StreamMenu.Item.QUIT_GAME);
        });

        // 3. Mouse / Touch Mode Cycle (session-only)
        final boolean canTouch = opts == null || (opts.canSendInput && opts.localOutput);
        ImageButton btnMouseMode = createSquircleIconButton(
                activity, resolveTouchModeIcon(host.getTouchMode()), "Touch / Mouse Mode", tileSize);
        refreshMouseTile = () -> {
            int mode = host.getTouchMode();
            btnMouseMode.setImageResource(resolveTouchModeIcon(mode));
            String[] modeNames = activity.getResources().getStringArray(R.array.stream_touch_modes);
            String desc = (mode >= 0 && mode < modeNames.length) ? modeNames[mode] : "Touch Mode";
            setTooltipAndDesc(btnMouseMode, desc);
            boolean active = (mode != TouchMode.OFF);
            applyToggleTileStyle(btnMouseMode, active, btnMouseMode.isFocused());
        };
        refreshMouseTile.run();
        attachFocusRing(btnMouseMode, refreshMouseTile);
        btnMouseMode.setEnabled(canTouch);
        if (!canTouch) btnMouseMode.setAlpha(0.32f);
        btnMouseMode.setOnClickListener(v -> {
            animateTileTap(v);
            host.cycleTouchMode();
            refreshMouseTile.run();
        });

        // 4. On-Screen Controller Toggle (session-only)
        final boolean canOsc = opts == null || (opts.canSendInput && opts.localOutput);
        ImageButton btnOsc = createSquircleIconButton(
                activity, R.drawable.ic_qm_osc, "On-Screen Controller", tileSize);
        refreshOscTile = () -> applyToggleTileStyle(btnOsc, host.isOscVisible(), btnOsc.isFocused());
        refreshOscTile.run();
        attachFocusRing(btnOsc, refreshOscTile);
        btnOsc.setEnabled(canOsc);
        if (!canOsc) {
            btnOsc.setAlpha(0.32f);
        } else {
            btnOsc.setOnClickListener(v -> {
                animateTileTap(v);
                host.toggleOscLive();
                refreshOscTile.run();
            });
        }

        // 5. On-Screen Keyboard Toggle
        final boolean canInput = opts == null || opts.canSendInput;
        ImageButton btnKeyboard = createSquircleIconButton(
                activity, R.drawable.ic_qm_keyboard, "On-Screen Keyboard", tileSize);
        Runnable refreshKbdTile = () -> applyToggleTileStyle(
                btnKeyboard, host.isPcKeyboardVisible(), btnKeyboard.isFocused());
        refreshKbdTile.run();
        attachFocusRing(btnKeyboard, refreshKbdTile);
        btnKeyboard.setEnabled(canInput);
        if (!canInput) btnKeyboard.setAlpha(0.32f);
        btnKeyboard.setOnClickListener(v -> {
            animateTileTap(v);
            runItemAndDismiss(StreamMenu.Item.PC_KEYBOARD);
        });

        // 6. Performance Stats Toggle (session-only)
        ImageButton btnPerf = createSquircleIconButton(
                activity, R.drawable.ic_qm_perf_stats, "Performance Stats", tileSize);
        refreshPerfTile = () -> {
            StreamMenu.Options cur = optionsSupplier.get();
            boolean shown = cur != null && cur.overlayShown;
            applyToggleTileStyle(btnPerf, shown, btnPerf.isFocused());
        };
        refreshPerfTile.run();
        attachFocusRing(btnPerf, refreshPerfTile);
        btnPerf.setOnClickListener(v -> {
            animateTileTap(v);
            host.togglePerfOverlaySessionOnly();
            refreshPerfTile.run();
        });

        // 7. Upload Clipboard (Send to host)
        ImageButton btnUploadClip = createSquircleIconButton(
                activity, R.drawable.ic_qm_clipboard_upload, "Upload Clipboard", tileSize);
        Runnable refreshUploadTile = () -> applyActionTileStyle(btnUploadClip, false, btnUploadClip.isFocused());
        refreshUploadTile.run();
        attachFocusRing(btnUploadClip, refreshUploadTile);
        btnUploadClip.setOnClickListener(v -> {
            animateTileTap(v);
            flashActionTile(btnUploadClip, refreshUploadTile);
            host.sendClipboardLive();
        });

        // 8. Fetch Clipboard (Get from host)
        ImageButton btnFetchClip = createSquircleIconButton(
                activity, R.drawable.ic_qm_clipboard_fetch, "Fetch Clipboard", tileSize);
        Runnable refreshFetchTile = () -> applyActionTileStyle(btnFetchClip, false, btnFetchClip.isFocused());
        refreshFetchTile.run();
        attachFocusRing(btnFetchClip, refreshFetchTile);
        btnFetchClip.setOnClickListener(v -> {
            animateTileTap(v);
            flashActionTile(btnFetchClip, refreshFetchTile);
            host.fetchClipboardLive();
        });

        final Map<String, View> builtInTiles = new LinkedHashMap<>();
        builtInTiles.put("disconnect", btnDisconnect);
        builtInTiles.put("quit", btnQuit);
        builtInTiles.put("mouse", btnMouseMode);
        builtInTiles.put("osc", btnOsc);
        builtInTiles.put("keyboard", btnKeyboard);
        builtInTiles.put("perf", btnPerf);
        builtInTiles.put("clip_up", btnUploadClip);
        builtInTiles.put("clip_fetch", btnFetchClip);

        final LinearLayout tilesContainer = new LinearLayout(activity);
        tilesContainer.setOrientation(LinearLayout.VERTICAL);
        tilesContainer.setGravity(Gravity.CENTER_HORIZONTAL);
        tilesContainer.setClipChildren(false);
        tilesContainer.setClipToPadding(false);

        final Runnable rebuildGrid = () -> rebuildQuickMenuTiles(
                tilesContainer, builtInTiles, tileSize, tileGap, canInput);
        rebuildGrid.run();
        rootColumn.addView(tilesContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 9. Bottom bar: centered Settings gear pill (opens overhauled Control Center) + Edit button
        final int pillWidth = dp(96f);
        final int pillHeight = dp(36f);
        final FrameLayout bottomBar = new FrameLayout(activity);
        bottomBar.setClipChildren(false);
        bottomBar.setClipToPadding(false);

        final FrameLayout btnSettingsPill = new FrameLayout(activity);
        btnSettingsPill.setFocusable(true);
        btnSettingsPill.setClickable(true);
        setTooltipAndDesc(btnSettingsPill, activity.getString(R.string.stream_menu_settings));

        final ImageView settingsIconView = new ImageView(activity);
        settingsIconView.setImageResource(R.drawable.ic_settings);
        settingsIconView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int gearSize = dp(20f);
        FrameLayout.LayoutParams gearLp = new FrameLayout.LayoutParams(gearSize, gearSize);
        gearLp.gravity = Gravity.CENTER;
        btnSettingsPill.addView(settingsIconView, gearLp);

        final Runnable refreshSettingsPill = () -> applySettingsPillStyle(
                btnSettingsPill, settingsIconView, btnSettingsPill.isFocused());
        refreshSettingsPill.run();
        attachFocusRing(btnSettingsPill, refreshSettingsPill);
        btnSettingsPill.setOnClickListener(v -> {
            animateTileTap(v);
            openControlCenter();
        });

        FrameLayout.LayoutParams pillLp = new FrameLayout.LayoutParams(pillWidth, pillHeight);
        pillLp.gravity = Gravity.CENTER;
        bottomBar.addView(btnSettingsPill, pillLp);

        final int editSize = dp(32f);
        final ImageButton btnEditQuickMenu = new ImageButton(activity);
        btnEditQuickMenu.setImageResource(R.drawable.ic_edit);
        btnEditQuickMenu.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int editPad = dp(7f);
        btnEditQuickMenu.setPadding(editPad, editPad, editPad, editPad);
        btnEditQuickMenu.setFocusable(true);
        btnEditQuickMenu.setClickable(true);
        setTooltipAndDesc(btnEditQuickMenu, "Edit Quick Menu");
        Runnable refreshEditBtn = () -> applyActionTileStyle(
                btnEditQuickMenu, false, btnEditQuickMenu.isFocused());
        refreshEditBtn.run();
        attachFocusRing(btnEditQuickMenu, refreshEditBtn);
        btnEditQuickMenu.setOnClickListener(v -> {
            animateTileTap(v);
            showQuickMenuEditor(rebuildGrid);
        });
        FrameLayout.LayoutParams editLp = new FrameLayout.LayoutParams(editSize, editSize);
        editLp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        bottomBar.addView(btnEditQuickMenu, editLp);

        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, pillHeight);
        barLp.topMargin = dp(12f);
        rootColumn.addView(bottomBar, barLp);

        quickMenuCard.addView(rootColumn, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams quickCardLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        quickCardLp.gravity = Gravity.CENTER;
        overlayRoot.addView(quickMenuCard, quickCardLp);

        dialog.setContentView(overlayRoot);

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setGravity(Gravity.FILL);
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.dimAmount = 0f;
            lp.flags |= WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }
            window.setAttributes(lp);
            View decor = window.getDecorView();
            decor.setPadding(0, 0, 0, 0);
            decor.setBackground(new ColorDrawable(Color.TRANSPARENT));
            decor.setSystemUiVisibility(activity.getWindow().getDecorView().getSystemUiVisibility());
        }

        quickMenuCard.setAlpha(0f);
        quickMenuCard.setScaleX(0.93f);
        quickMenuCard.setScaleY(0.93f);

        dialog.setOnShowListener(d -> {
            blurController.registerTarget(quickMenuCard);
            if (blurController.isBlurActive()) {
                blurController.start();
            }
            scrimView.animate()
                    .alpha(1f)
                    .setDuration(180L)
                    .setInterpolator(SPRING_EASE)
                    .start();
            quickMenuCard.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(210L)
                    .setInterpolator(SPRING_EASE)
                    .setUpdateListener(a -> quickMenuCard.invalidate())
                    .start();
        });
    }

    private void applySettingsPillStyle(View pill, ImageView icon, boolean focused) {
        int fg = palette.getPrimaryTextColor();
        int fgMuted = palette.getSecondaryTextColor();
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(999f));
        bg.setColor(AppThemePalette.withAlpha(palette.surface, focused ? 0.78f : 0.56f));
        float strokePx = focused ? Math.max(1.5f, dp(1.8f)) : UiHelper.getCardOutlineWidthPx(activity, 1.15f);
        bg.setStroke(Math.round(strokePx), focused ? palette.highlight : palette.getCardRimColor());
        pill.setBackground(bg);
        icon.setColorFilter(focused ? fg : fgMuted, PorterDuff.Mode.SRC_IN);
    }

    private ImageButton createSquircleIconButton(Context ctx, int iconRes, String contentDesc, int tileSizePx) {
        ImageButton btn = new ImageButton(ctx);
        btn.setImageResource(iconRes);
        btn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int iconPad = dp(15f);
        btn.setPadding(iconPad, iconPad, iconPad, iconPad);
        btn.setFocusable(true);
        btn.setClickable(true);
        btn.setMinimumWidth(tileSizePx);
        btn.setMinimumHeight(tileSizePx);
        setTooltipAndDesc(btn, contentDesc);
        return btn;
    }

    private void setTooltipAndDesc(View v, String text) {
        v.setContentDescription(text);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            v.setTooltipText(text);
        }
    }

    private void addTileToRow(LinearLayout row, View tile, int tileSizePx, int marginStartPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(tileSizePx, tileSizePx);
        lp.setMarginStart(marginStartPx);
        row.addView(tile, lp);
    }

    static int resolveTouchModeIcon(int mode) {
        switch (mode) {
            case TouchMode.MULTI_TOUCH:
                return R.drawable.ic_qm_mouse_multitouch;
            case TouchMode.TOUCHPAD:
            case TouchMode.LOCAL_CURSOR:
                return R.drawable.ic_qm_mouse_trackpad_natural;
            case TouchMode.TRACKPAD:
                return R.drawable.ic_qm_mouse_trackpad_gaming;
            case TouchMode.DIRECT:
            case TouchMode.OFF:
            default:
                return R.drawable.ic_qm_mouse_absolute;
        }
    }

    private void applyNeonTileStyle(ImageButton btn, int neonRgb, boolean focused) {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(17f));
        bg.setColor(AppThemePalette.withAlpha(neonRgb, focused ? 0.28f : 0.16f));
        bg.setStroke(Math.max(1, dp(focused ? 2.2f : 1.6f)),
                AppThemePalette.withAlpha(neonRgb, focused ? 1.0f : 0.92f));
        btn.setBackground(bg);
        btn.setColorFilter(neonRgb, PorterDuff.Mode.SRC_IN);
    }

    private void applyToggleTileStyle(ImageButton btn, boolean isOn, boolean focused) {
        int fg = palette.getPrimaryTextColor();
        int fgMuted = palette.getSecondaryTextColor();
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(17f));
        if (isOn) {
            bg.setColor(AppThemePalette.withAlpha(palette.accent, focused ? 0.42f : 0.28f));
            int strokeColor = focused ? fg : palette.highlight;
            bg.setStroke(Math.max(1, dp(focused ? 2.1f : 1.5f)), strokeColor);
            btn.setBackground(bg);
            btn.setColorFilter(palette.highlight, PorterDuff.Mode.SRC_IN);
        } else {
            bg.setColor(AppThemePalette.withAlpha(palette.surface, focused ? 0.75f : 0.55f));
            float strokePx = focused ? Math.max(1.5f, dp(1.8f)) : UiHelper.getCardOutlineWidthPx(activity, 1.15f);
            bg.setStroke(Math.round(strokePx), focused ? fg : palette.getCardRimColor());
            btn.setBackground(bg);
            btn.setColorFilter(focused ? fg : AppThemePalette.withAlpha(fgMuted, 0.78f), PorterDuff.Mode.SRC_IN);
        }
    }

    private void applyActionTileStyle(ImageButton btn, boolean lit, boolean focused) {
        int fg = palette.getPrimaryTextColor();
        int fgMuted = palette.getSecondaryTextColor();
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(17f));
        if (lit) {
            bg.setColor(AppThemePalette.withAlpha(palette.accent, 0.36f));
            bg.setStroke(Math.max(1, dp(1.8f)), palette.highlight);
            btn.setBackground(bg);
            btn.setColorFilter(fg, PorterDuff.Mode.SRC_IN);
        } else {
            bg.setColor(AppThemePalette.withAlpha(palette.surface, focused ? 0.75f : 0.55f));
            float strokePx = focused ? Math.max(1.5f, dp(1.9f)) : UiHelper.getCardOutlineWidthPx(activity, 1.15f);
            bg.setStroke(Math.round(strokePx), focused ? palette.highlight : palette.getCardRimColor());
            btn.setBackground(bg);
            btn.setColorFilter(focused ? fg : fgMuted, PorterDuff.Mode.SRC_IN);
        }
    }

    private void attachFocusRing(View btn, Runnable refreshStyle) {
        btn.setOnFocusChangeListener((v, hasFocus) -> {
            refreshStyle.run();
            v.animate()
                    .scaleX(hasFocus ? 1.06f : 1f)
                    .scaleY(hasFocus ? 1.06f : 1f)
                    .setDuration(140L)
                    .setInterpolator(SPRING_EASE)
                    .start();
        });
    }

    private void animateTileTap(View v) {
        v.animate().cancel();
        final float targetScale = v.isFocused() ? 1.06f : 1f;
        v.animate()
                .scaleX(0.90f)
                .scaleY(0.90f)
                .setDuration(75L)
                .setInterpolator(SPRING_EASE)
                .withEndAction(() -> v.animate()
                        .scaleX(targetScale)
                        .scaleY(targetScale)
                        .setDuration(165L)
                        .setInterpolator(SPRING_EASE)
                        .start())
                .start();
    }

    private void flashActionTile(ImageButton btn, Runnable restoreStyle) {
        applyActionTileStyle(btn, true, btn.isFocused());
        uiHandler.postDelayed(() -> {
            if (!dismissing && dialog.isShowing()) {
                restoreStyle.run();
            }
        }, 260L);
    }

    private void runItemAndDismiss(StreamMenu.Item item) {
        onItem.accept(item);
        dismiss();
    }

    private int dp(float val) {
        return Math.round(UiHelper.dpToPx(activity, val));
    }

    // --- Quick Menu Tile Order, Visibility, Shortcuts & Editor ---

    private List<String> loadQuickMenuOrder() {
        String raw = PreferenceManager.getDefaultSharedPreferences(activity).getString(PREF_QM_ORDER, null);
        List<String> order = new ArrayList<>();
        if (raw != null && !raw.trim().isEmpty()) {
            for (String token : raw.split(",")) {
                String t = token.trim();
                if (!t.isEmpty() && !order.contains(t)) {
                    order.add(t);
                }
            }
        }
        for (String def : DEFAULT_QM_TILES) {
            if (!order.contains(def)) {
                order.add(def);
            }
        }
        return order;
    }

    private void saveQuickMenuOrder(List<String> order) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < order.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(order.get(i));
        }
        PreferenceManager.getDefaultSharedPreferences(activity).edit()
                .putString(PREF_QM_ORDER, sb.toString()).apply();
    }

    private Set<String> loadQuickMenuHidden() {
        String raw = PreferenceManager.getDefaultSharedPreferences(activity).getString(PREF_QM_HIDDEN, "");
        Set<String> hidden = new HashSet<>();
        if (raw != null && !raw.trim().isEmpty()) {
            for (String token : raw.split(",")) {
                String t = token.trim();
                if (!t.isEmpty()) hidden.add(t);
            }
        }
        return hidden;
    }

    private void saveQuickMenuHidden(Set<String> hidden) {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (String token : hidden) {
            if (!first) sb.append(',');
            first = false;
            sb.append(token);
        }
        PreferenceManager.getDefaultSharedPreferences(activity).edit()
                .putString(PREF_QM_HIDDEN, sb.toString()).apply();
    }

    private static boolean isBuiltInTile(String id) {
        for (String def : DEFAULT_QM_TILES) {
            if (def.equals(id)) return true;
        }
        return false;
    }

    private String labelForTileId(String id) {
        switch (id) {
            case "disconnect": return "Disconnect";
            case "quit": return "Quit Session";
            case "mouse": return "Mouse / Touch Mode";
            case "osc": return "On-Screen Controller";
            case "keyboard": return "On-Screen Keyboard";
            case "perf": return "Performance Stats";
            case "clip_up": return "Upload Clipboard";
            case "clip_fetch": return "Fetch Clipboard";
            default: break;
        }
        if (id.startsWith("sc_bi:")) {
            String biId = id.substring(6);
            int resId = StreamMenu.builtInLabel(biId);
            if (resId != 0) return activity.getString(resId);
            return biId;
        }
        if (id.startsWith("sc_usr:")) {
            String usrId = id.substring(7);
            for (KeyboardShortcuts.Shortcut sc : KeyboardShortcuts.load(activity)) {
                if (sc.id.equals(usrId)) return sc.name;
            }
        }
        return id;
    }

    private static List<StreamMenuModel.BuiltIn> safeBuiltIns() {
        try {
            return StreamMenuModel.builtIns(new ArrayList<>());
        } catch (Throwable ignored) {
            return new ArrayList<>();
        }
    }

    @Nullable
    private int[] keysForShortcutTileId(String id) {
        if (id.startsWith("sc_bi:")) {
            String biId = id.substring(6);
            for (StreamMenuModel.BuiltIn bi : safeBuiltIns()) {
                if (bi.id.equals(biId)) {
                    return KeyboardShortcuts.parseChord(String.join("+", bi.keys));
                }
            }
        } else if (id.startsWith("sc_usr:")) {
            String usrId = id.substring(7);
            for (KeyboardShortcuts.Shortcut sc : KeyboardShortcuts.load(activity)) {
                if (sc.id.equals(usrId)) return sc.keys();
            }
        }
        return null;
    }

    @Nullable
    private String subtitleForShortcutTileId(String id) {
        if (id.startsWith("sc_bi:")) {
            String biId = id.substring(6);
            for (StreamMenuModel.BuiltIn bi : safeBuiltIns()) {
                if (bi.id.equals(biId)) return bi.label;
            }
        } else if (id.startsWith("sc_usr:")) {
            int[] keys = keysForShortcutTileId(id);
            if (keys != null) return KeyboardShortcuts.format(keys);
        }
        return null;
    }

    private void rebuildQuickMenuTiles(
            LinearLayout container,
            Map<String, View> builtInTiles,
            int tileSize,
            int tileGap,
            boolean canInput) {
        for (View v : builtInTiles.values()) {
            if (v.getParent() instanceof ViewGroup) {
                ((ViewGroup) v.getParent()).removeView(v);
            }
        }
        container.removeAllViews();

        List<String> order = loadQuickMenuOrder();
        Set<String> hidden = loadQuickMenuHidden();
        List<View> visibleTiles = new ArrayList<>();

        for (String id : order) {
            if (hidden.contains(id)) continue;
            View builtIn = builtInTiles.get(id);
            if (builtIn != null) {
                visibleTiles.add(builtIn);
            } else if (id.startsWith("sc_bi:") || id.startsWith("sc_usr:")) {
                int[] keys = keysForShortcutTileId(id);
                if (keys != null && keys.length > 0) {
                    visibleTiles.add(createShortcutTile(id, keys, tileSize, canInput));
                }
            }
        }
        if (visibleTiles.isEmpty()) {
            View disc = builtInTiles.get("disconnect");
            if (disc != null) visibleTiles.add(disc);
        }

        final int perRow = 4;
        LinearLayout currentRow = null;
        for (int i = 0; i < visibleTiles.size(); i++) {
            int col = i % perRow;
            if (col == 0) {
                currentRow = new LinearLayout(activity);
                currentRow.setOrientation(LinearLayout.HORIZONTAL);
                currentRow.setGravity(Gravity.CENTER);
                currentRow.setClipChildren(false);
                currentRow.setClipToPadding(false);
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) rowLp.topMargin = tileGap;
                container.addView(currentRow, rowLp);
            }
            addTileToRow(currentRow, visibleTiles.get(i), tileSize, col == 0 ? 0 : tileGap);
        }
        if (quickMenuCard != null) quickMenuCard.invalidate();
    }

    private View createShortcutTile(String tileId, int[] keys, int tileSize, boolean canInput) {
        String name = labelForTileId(tileId);
        String chord = subtitleForShortcutTileId(tileId);

        LinearLayout tile = new LinearLayout(activity);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        int pad = dp(4f);
        tile.setPadding(pad, pad, pad, pad);
        tile.setFocusable(true);
        tile.setClickable(true);
        setTooltipAndDesc(tile, chord != null ? (name + " (" + chord + ")") : name);

        TextView titleView = new TextView(activity);
        titleView.setText(name);
        titleView.setTextColor(palette.getPrimaryTextColor());
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setGravity(Gravity.CENTER);
        titleView.setMaxLines(2);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tile.addView(titleView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (chord != null && !chord.isEmpty()) {
            TextView sub = new TextView(activity);
            sub.setText(chord);
            sub.setTextColor(palette.highlight);
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f);
            sub.setGravity(Gravity.CENTER);
            sub.setMaxLines(1);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tile.addView(sub, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        Runnable style = () -> {
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(dp(17f));
            bg.setColor(AppThemePalette.withAlpha(palette.surface, tile.isFocused() ? 0.75f : 0.55f));
            float strokePx = tile.isFocused() ? Math.max(1.5f, dp(1.9f)) : UiHelper.getCardOutlineWidthPx(activity, 1.15f);
            bg.setStroke(Math.round(strokePx), tile.isFocused() ? palette.highlight : palette.getCardRimColor());
            tile.setBackground(bg);
        };
        style.run();
        attachFocusRing(tile, style);
        tile.setEnabled(canInput);
        if (!canInput) tile.setAlpha(0.32f);
        tile.setOnClickListener(v -> {
            animateTileTap(v);
            dismiss();
            host.sendKeyboardShortcutLive(keys);
        });
        return tile;
    }

    private void showQuickMenuEditor(Runnable onChanged) {
        final List<String> workingOrder = new ArrayList<>(loadQuickMenuOrder());
        final Set<String> workingHidden = new HashSet<>(loadQuickMenuHidden());

        ScrollView scroll = new ScrollView(activity);
        final LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(14f);
        list.setPadding(pad, dp(8f), pad, dp(8f));
        scroll.addView(list);

        final Runnable[] renderRef = new Runnable[1];
        renderRef[0] = () -> {
            list.removeAllViews();
            for (int i = 0; i < workingOrder.size(); i++) {
                final int index = i;
                final String id = workingOrder.get(i);
                final boolean builtIn = isBuiltInTile(id);
                final boolean isHidden = workingHidden.contains(id);

                LinearLayout row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(8f), dp(6f), dp(8f), dp(6f));
                GradientDrawable rowBg = new GradientDrawable();
                rowBg.setCornerRadius(dp(12f));
                rowBg.setColor(palette.isLight ? 0x16000000 : 0x1EFFFFFF);
                row.setBackground(rowBg);

                LinearLayout textCol = new LinearLayout(activity);
                textCol.setOrientation(LinearLayout.VERTICAL);
                TextView title = new TextView(activity);
                title.setText(labelForTileId(id));
                title.setTextColor(isHidden ? palette.getSecondaryTextColor() : palette.getPrimaryTextColor());
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                title.setTypeface(Typeface.DEFAULT_BOLD);
                textCol.addView(title);

                String sub = builtIn ? (isHidden ? "Hidden" : "Built-in") : subtitleForShortcutTileId(id);
                if (sub != null) {
                    TextView subTv = new TextView(activity);
                    subTv.setText(sub);
                    subTv.setTextColor(palette.getSecondaryTextColor());
                    subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                    textCol.addView(subTv);
                }
                row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView btnUp = createEditorSmallBtn("▲");
                btnUp.setEnabled(index > 0);
                btnUp.setAlpha(index > 0 ? 1f : 0.3f);
                btnUp.setOnClickListener(v -> {
                    if (index > 0) {
                        Collections.swap(workingOrder, index, index - 1);
                        saveQuickMenuOrder(workingOrder);
                        renderRef[0].run();
                        onChanged.run();
                    }
                });
                row.addView(btnUp);

                TextView btnDown = createEditorSmallBtn("▼");
                btnDown.setEnabled(index < workingOrder.size() - 1);
                btnDown.setAlpha(index < workingOrder.size() - 1 ? 1f : 0.3f);
                btnDown.setOnClickListener(v -> {
                    if (index < workingOrder.size() - 1) {
                        Collections.swap(workingOrder, index, index + 1);
                        saveQuickMenuOrder(workingOrder);
                        renderRef[0].run();
                        onChanged.run();
                    }
                });
                row.addView(btnDown);

                if (builtIn) {
                    TextView btnVis = createEditorSmallBtn(isHidden ? "Show" : "Hide");
                    btnVis.setTextColor(isHidden ? palette.highlight : palette.getSecondaryTextColor());
                    btnVis.setOnClickListener(v -> {
                        if (workingHidden.contains(id)) {
                            workingHidden.remove(id);
                        } else {
                            workingHidden.add(id);
                        }
                        saveQuickMenuHidden(workingHidden);
                        renderRef[0].run();
                        onChanged.run();
                    });
                    row.addView(btnVis);
                } else {
                    TextView btnDel = createEditorSmallBtn("✕");
                    btnDel.setTextColor(NEON_RED);
                    btnDel.setOnClickListener(v -> {
                        workingOrder.remove(index);
                        saveQuickMenuOrder(workingOrder);
                        renderRef[0].run();
                        onChanged.run();
                    });
                    row.addView(btnDel);
                }

                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) rowLp.topMargin = dp(6f);
                list.addView(row, rowLp);
            }
        };
        renderRef[0].run();

        new NavigationDialogBuilder(activity)
                .setTitle("Edit Quick Menu")
                .setView(scroll)
                .setPositiveButton("Done", null)
                .setNeutralButton("+ Add Shortcut", (d, w) -> showAddShortcutPicker(workingOrder, () -> {
                    saveQuickMenuOrder(workingOrder);
                    onChanged.run();
                    showQuickMenuEditor(onChanged);
                }))
                .setNegativeButton("Reset", (d, w) -> {
                    workingOrder.clear();
                    Collections.addAll(workingOrder, DEFAULT_QM_TILES);
                    workingHidden.clear();
                    saveQuickMenuOrder(workingOrder);
                    saveQuickMenuHidden(workingHidden);
                    onChanged.run();
                })
                .create()
                .show();
    }

    private TextView createEditorSmallBtn(String text) {
        TextView btn = new TextView(activity);
        btn.setText(text);
        btn.setTextColor(palette.getPrimaryTextColor());
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(8f), dp(6f), dp(8f), dp(6f));
        btn.setFocusable(true);
        btn.setClickable(true);
        return btn;
    }

    private void showAddShortcutPicker(List<String> workingOrder, Runnable onAdded) {
        final List<String> labels = new ArrayList<>();
        final List<String> tokens = new ArrayList<>();

        for (KeyboardShortcuts.Shortcut sc : KeyboardShortcuts.load(activity)) {
            String tok = "sc_usr:" + sc.id;
            if (!workingOrder.contains(tok)) {
                labels.add(sc.name + "  (" + KeyboardShortcuts.format(sc.keys()) + ")");
                tokens.add(tok);
            }
        }
        for (StreamMenuModel.BuiltIn bi : safeBuiltIns()) {
            String tok = "sc_bi:" + bi.id;
            if (!workingOrder.contains(tok)) {
                int resId = StreamMenu.builtInLabel(bi.id);
                String name = resId != 0 ? activity.getString(resId) : bi.id;
                labels.add(name + "  (" + bi.label + ")");
                tokens.add(tok);
            }
        }
        labels.add("+ Create Custom Shortcut…");
        tokens.add("__CREATE_CUSTOM__");

        new NavigationDialogBuilder(activity)
                .setTitle("Add Shortcut to Quick Menu")
                .setItems(labels.toArray(new CharSequence[0]), (d, which) -> {
                    String chosen = tokens.get(which);
                    if ("__CREATE_CUSTOM__".equals(chosen)) {
                        showCreateCustomShortcutDialog(newId -> {
                            String tok = "sc_usr:" + newId;
                            if (!workingOrder.contains(tok)) workingOrder.add(tok);
                            onAdded.run();
                        });
                    } else {
                        workingOrder.add(chosen);
                        onAdded.run();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showCreateCustomShortcutDialog(Consumer<String> onCreated) {
        LinearLayout form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(18f);
        form.setPadding(pad, dp(10f), pad, dp(4f));

        android.widget.EditText nameInput = new android.widget.EditText(activity);
        nameInput.setHint("Label (e.g. Screenshot)");
        nameInput.setTextColor(palette.getPrimaryTextColor());
        nameInput.setHintTextColor(palette.getSecondaryTextColor());
        form.addView(nameInput);

        android.widget.EditText chordInput = new android.widget.EditText(activity);
        chordInput.setHint("Keys (e.g. Ctrl+Shift+S, Alt+F4, Win+D)");
        chordInput.setTextColor(palette.getPrimaryTextColor());
        chordInput.setHintTextColor(palette.getSecondaryTextColor());
        LinearLayout.LayoutParams chordLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chordLp.topMargin = dp(8f);
        form.addView(chordInput, chordLp);

        new NavigationDialogBuilder(activity)
                .setTitle("New Keyboard Shortcut")
                .setView(form)
                .setPositiveButton("Add", (d, w) -> {
                    String chordStr = chordInput.getText().toString().trim();
                    String nameStr = nameInput.getText().toString().trim();
                    try {
                        int[] keys = KeyboardShortcuts.parseChord(chordStr);
                        if (nameStr.isEmpty()) {
                            nameStr = KeyboardShortcuts.format(keys);
                        }
                        String id = UUID.randomUUID().toString();
                        KeyboardShortcuts.Shortcut sc = new KeyboardShortcuts.Shortcut(id, nameStr, keys);
                        List<KeyboardShortcuts.Shortcut> saved = new ArrayList<>(KeyboardShortcuts.load(activity));
                        saved.add(sc);
                        KeyboardShortcuts.save(activity, saved);
                        onCreated.accept(id);
                    } catch (IllegalArgumentException ex) {
                        Toast.makeText(activity,
                                "Invalid key chord (example: Ctrl+Shift+Esc)",
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /**
     * Reusable stream resolution picker shared with the overhauled Control Center Quick tab.
     * Invokes {@code onSelected(width, height)} when the user confirms a preset or custom resolution.
     */
    public static void showResolutionPickerDialog(
            @NonNull Activity activity,
            int curW,
            int curH,
            @NonNull BiConsumer<Integer, Integer> onSelected) {
        DisplayMetrics dm = new DisplayMetrics();
        if (activity.getWindowManager() != null && activity.getWindowManager().getDefaultDisplay() != null) {
            activity.getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        }
        final int nativeW = Math.max(dm.widthPixels, dm.heightPixels);
        final int nativeH = Math.min(dm.widthPixels, dm.heightPixels);

        final int[][] presets = {
                {1280, 720},
                {1920, 1080},
                {2560, 1440},
                {3840, 2160},
                {nativeW > 0 ? nativeW : 1920, nativeH > 0 ? nativeH : 1080}
        };
        final CharSequence[] labels = {
                "720p (1280×720)",
                "1080p (1920×1080)",
                "1440p (2560×1440)",
                "4K (3840×2160)",
                "Native (" + presets[4][0] + "×" + presets[4][1] + ")",
                "Custom…"
        };

        int checked = -1;
        for (int i = 0; i < presets.length; i++) {
            if (presets[i][0] == curW && presets[i][1] == curH) {
                checked = i;
                break;
            }
        }

        new NavigationDialogBuilder(activity)
                .setTitle("Stream Resolution")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    d.dismiss();
                    if (which == presets.length) {
                        showCustomResolutionDialog(activity, curW, curH, onSelected);
                    } else {
                        onSelected.accept(presets[which][0], presets[which][1]);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private static void showCustomResolutionDialog(
            @NonNull Activity activity,
            int currentW,
            int currentH,
            @NonNull BiConsumer<Integer, Integer> onSelected) {
        AppThemePalette palette = AppThemePalette.getCurrent(activity);
        LinearLayout form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.HORIZONTAL);
        form.setGravity(Gravity.CENTER_VERTICAL);
        int pad = Math.round(UiHelper.dpToPx(activity, 18f));
        form.setPadding(pad, Math.round(UiHelper.dpToPx(activity, 12f)), pad, Math.round(UiHelper.dpToPx(activity, 4f)));

        android.widget.EditText wInput = new android.widget.EditText(activity);
        wInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        wInput.setHint("Width");
        wInput.setText(String.valueOf(currentW));
        wInput.setTextColor(palette.getPrimaryTextColor());
        wInput.setHintTextColor(palette.getSecondaryTextColor());
        form.addView(wInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView times = new TextView(activity);
        times.setText("  ×  ");
        times.setTextColor(palette.getSecondaryTextColor());
        times.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        form.addView(times);

        android.widget.EditText hInput = new android.widget.EditText(activity);
        hInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        hInput.setHint("Height");
        hInput.setText(String.valueOf(currentH));
        hInput.setTextColor(palette.getPrimaryTextColor());
        hInput.setHintTextColor(palette.getSecondaryTextColor());
        form.addView(hInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        new NavigationDialogBuilder(activity)
                .setTitle("Custom Resolution")
                .setView(form)
                .setPositiveButton("Apply", (d, w) -> {
                    try {
                        int newW = Integer.parseInt(wInput.getText().toString().trim());
                        int newH = Integer.parseInt(hInput.getText().toString().trim());
                        newW = Math.max(640, Math.min(7680, newW & ~1));
                        newH = Math.max(360, Math.min(4320, newH & ~1));
                        onSelected.accept(newW, newH);
                    } catch (NumberFormatException e) {
                        Toast.makeText(activity, "Enter valid width and height", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
