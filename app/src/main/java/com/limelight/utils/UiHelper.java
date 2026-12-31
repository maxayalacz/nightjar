package com.limelight.utils;

import android.app.Activity;
import androidx.appcompat.app.AlertDialog;
import com.limelight.ui.NavigationDialogBuilder;
import android.app.GameManager;
import android.app.GameState;
import android.app.LocaleManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Build;
import android.os.LocaleList;
import android.view.View;
import android.view.WindowManager;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.limelight.Game;
import com.limelight.R;
import com.limelight.ui.AdaptiveLayout;
import com.limelight.ui.UiNavigation;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.preferences.PreferenceConfiguration;

import java.util.Locale;

/**
 * Shared Android UI utilities for lifecycle-safe dialogs, Game Mode state notifications, app
 * locale application, edge-to-edge root setup, and crash/quit prompts.
 */
public class UiHelper {

    public static void showDialog(Context context, android.app.Dialog dialog) {
        showDialog(context, dialog, null);
    }

    public static void showDialog(Context context, android.app.Dialog dialog,
                                  DialogInterface.OnDismissListener onDismiss) {
        if (context instanceof Activity) {
            Activity activity = (Activity) context;
            if (activity.isFinishing() || activity.isDestroyed()) {
                return;
            }
        }
        if (context instanceof androidx.lifecycle.LifecycleOwner) {
            // Native preferences no longer own the lifecycle of their Material dialogs.
            androidx.lifecycle.Lifecycle lifecycle = ((androidx.lifecycle.LifecycleOwner) context).getLifecycle();
            androidx.lifecycle.LifecycleEventObserver observer = (owner, event) -> {
                if (event == androidx.lifecycle.Lifecycle.Event.ON_DESTROY && dialog.isShowing()) {
                    try {
                        dialog.dismiss();
                    } catch (IllegalArgumentException ignored) {
                        // Window already detached concurrently.
                    }
                }
            };
            dialog.setOnDismissListener(d -> {
                lifecycle.removeObserver(observer);
                if (onDismiss != null) onDismiss.onDismiss(d);
            });
            lifecycle.addObserver(observer);
        } else if (onDismiss != null) {
            dialog.setOnDismissListener(onDismiss);
        }
        // Pad the content before the window first lays out. Padding it after show() resized the
        // dialog mid-animation (the 24dp TV margin), so it looked like it opened twice.
        dialog.create();
        if (context instanceof Activity) {
            AdaptiveLayout.attach((Activity) context, dialog.findViewById(android.R.id.content));
        }
        if (!com.limelight.ui.PortalBackgroundHelper.isRobolectric()) {
            styleDialogSquircle(dialog);
        }
        dialog.show();
        if (!com.limelight.ui.PortalBackgroundHelper.isRobolectric()) {
            styleDialogSquircle(dialog);
        }
    }

    private static void setGameModeStatus(Context context, boolean streaming, boolean interruptible) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                GameManager gameManager = context.getSystemService(GameManager.class);
                if (gameManager == null) {
                    return; // Not supported on this device (e.g., Meta Quest)
                }

                if (streaming) {
                    gameManager.setGameState(new GameState(false, interruptible ? GameState.MODE_GAMEPLAY_INTERRUPTIBLE : GameState.MODE_GAMEPLAY_UNINTERRUPTIBLE));
                } else {
                    gameManager.setGameState(new GameState(false, GameState.MODE_NONE));
                }
            } catch (Throwable t) {
                // Swallow any failure. Some OEM builds ship partial/incompatible GameManager impls.
            }
        }
    }

    public static void notifyStreamConnecting(Context context) {
        setGameModeStatus(context, true, true);
    }

    public static void notifyStreamConnected(Context context) {
        setGameModeStatus(context, true, false);
    }

    public static void notifyStreamEnteringPiP(Context context) {
        setGameModeStatus(context, true, true);
    }

    public static void notifyStreamExitingPiP(Context context) {
        setGameModeStatus(context, true, false);
    }

    public static void notifyStreamEnded(Context context) {
        setGameModeStatus(context, false, false);
    }

    public static void setLocale(Activity activity)
    {
        SharedPreferences prefs = android.preference.PreferenceManager.getDefaultSharedPreferences(activity);
        String locale = PreferenceConfiguration.DEFAULT_LANGUAGE;
        try {
            String stored = prefs.getString("list_languages", PreferenceConfiguration.DEFAULT_LANGUAGE);
            if (stored != null) locale = stored;
        } catch (ClassCastException ignored) {
        }
        if (!locale.equals(PreferenceConfiguration.DEFAULT_LANGUAGE)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                // On Android 13, migrate this non-default language setting into the OS native API
                LocaleManager localeManager = activity.getSystemService(LocaleManager.class);
                localeManager.setApplicationLocales(LocaleList.forLanguageTags(locale));
                PreferenceConfiguration.completeLanguagePreferenceMigration(activity);
            }
            else {
                Configuration config = new Configuration(activity.getResources().getConfiguration());

                // Some locales include both language and country which must be separated
                // before calling the Locale constructor.
                if (locale.contains("-"))
                {
                    config.locale = new Locale(locale.substring(0, locale.indexOf('-')),
                            locale.substring(locale.indexOf('-') + 1));
                }
                else
                {
                    config.locale = new Locale(locale);
                }

                activity.getResources().updateConfiguration(config, activity.getResources().getDisplayMetrics());
            }
        }
    }

    public static Context localeContext(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return context;
        String language = android.preference.PreferenceManager.getDefaultSharedPreferences(context)
                .getString("list_languages", PreferenceConfiguration.DEFAULT_LANGUAGE);
        if (PreferenceConfiguration.DEFAULT_LANGUAGE.equals(language)) return context;
        Configuration config = new Configuration(context.getResources().getConfiguration());
        config.setLocale(Locale.forLanguageTag(language));
        return context.createConfigurationContext(config);
    }

    public static void notifyNewRootView(final Activity activity)
    {
        View rootView = activity.findViewById(android.R.id.content);

        // Set GameState.MODE_NONE initially for all activities
        setGameModeStatus(activity, false, false);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // Allow this non-streaming activity to layout under notches.
            //
            // We should NOT do this for the Game activity unless
            // the user specifically opts in, because it can obscure
            // parts of the streaming surface.
            activity.getWindow().getAttributes().layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }

        WindowCompat.setDecorFitsSystemWindows(activity.getWindow(), false);
        activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS |
                WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
        boolean oledBlack = com.limelight.ui.AppTheme.isOledBlack(activity);
        int fallbackBarColor = oledBlack ? Color.BLACK : Color.rgb(17, 26, 31);
        activity.getWindow().setStatusBarColor(Color.TRANSPARENT);
        activity.getWindow().setNavigationBarColor(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ?
                Color.TRANSPARENT : fallbackBarColor);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            activity.getWindow().setStatusBarContrastEnforced(false);
            activity.getWindow().setNavigationBarContrastEnforced(false);
            rootView.setForceDarkAllowed(false);
        }
        boolean light = !com.limelight.ui.AppTheme.isDark(activity) &&
                activity.getResources().getBoolean(R.bool.light_system_bars);
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(activity.getWindow(), rootView);
        controller.setAppearanceLightStatusBars(light);
        controller.setAppearanceLightNavigationBars(light);

        if (rootView.getTag(R.id.adaptive_layout) == null) UiNavigation.install(activity, rootView);
        AdaptiveLayout.attach(activity, rootView);
    }

    /** Shows the notice of a crash not acknowledged yet; false when there is none. */
    public static boolean showDecoderCrashDialog(Activity activity) {
        final SharedPreferences prefs = activity.getSharedPreferences("DecoderTombstone", 0);
        com.limelight.binding.video.CrashAccounting.promoteUncleanStreamExit(prefs, android.os.Process.myPid());
        final int crashCount = prefs.getInt("CrashCount", 0);
        int lastNotifiedCrashCount = prefs.getInt("LastNotifiedCrashCount", 0);

        if (crashCount == 0 || crashCount == lastNotifiedCrashCount) return false;
        // The next stream on this PC can try simpler playback without changing any saved settings.
        Dialog.displayDialog(activity, activity.getString(R.string.title_decoding_error),
                activity.getString(R.string.message_decoding_error),
                () -> prefs.edit().putInt("LastNotifiedCrashCount", crashCount).apply());
        return true;
    }

    public static void displayQuitConfirmationDialog(Activity parent, final Runnable onYes, final Runnable onNo) {
        displayQuitConfirmationDialog(parent, R.string.applist_quit_confirmation, onYes, onNo);
    }

    public static void displayQuitConfirmationDialog(Activity parent, int message, final Runnable onYes, final Runnable onNo) {
        DialogInterface.OnClickListener dialogClickListener = new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                switch (which){
                    case DialogInterface.BUTTON_POSITIVE:
                        if (onYes != null) {
                            onYes.run();
                        }
                        break;

                    case DialogInterface.BUTTON_NEGATIVE:
                        if (onNo != null) {
                            onNo.run();
                        }
                        break;
                }
            }
        };

        // Cancel has the first focus: two A presses must not lose the game's unsaved progress.
        AlertDialog.Builder builder = new NavigationDialogBuilder(parent).startOnCancel();
        AlertDialog dialog = builder.setMessage(parent.getResources().getString(message))
                .setPositiveButton(parent.getResources().getString(R.string.applist_menu_quit), dialogClickListener)
                .setNegativeButton(parent.getResources().getString(android.R.string.cancel), dialogClickListener)
                .setOnCancelListener(ignored -> { if (onNo != null) onNo.run(); })
                .create();
        showDialog(parent, dialog);
        if (dialog.isShowing()) {
            markDestructive(dialog);
        }
    }

    public static void displayDeletePcConfirmationDialog(Activity parent, ComputerDetails computer, final Runnable onYes, final Runnable onNo) {
        DialogInterface.OnClickListener dialogClickListener = new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                switch (which){
                    case DialogInterface.BUTTON_POSITIVE:
                        if (onYes != null) {
                            onYes.run();
                        }
                        break;

                    case DialogInterface.BUTTON_NEGATIVE:
                        if (onNo != null) {
                            onNo.run();
                        }
                        break;
                }
            }
        };

        AlertDialog.Builder builder = new NavigationDialogBuilder(parent);
        AlertDialog dialog = builder.setMessage(parent.getResources().getString(R.string.delete_pc_msg))
                .setTitle(computer.displayName())
                .setPositiveButton(parent.getResources().getString(R.string.pcview_menu_delete_pc), dialogClickListener)
                .setNegativeButton(android.R.string.cancel, dialogClickListener)
                .setOnCancelListener(ignored -> { if (onNo != null) onNo.run(); })
                .create();
        showDialog(parent, dialog);
        if (dialog.isShowing()) {
            markDestructive(dialog);
        }
    }

    /**
     * A shown confirmation's positive button that removes or resets something: the one red, in place of the moon.
     */
    public static void markDestructive(AlertDialog dialog) {
        android.widget.Button confirm = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
        confirm.setBackgroundResource(R.drawable.button_danger);
        // A pad's first press must not be the one that destroys: focus starts on the way out, not on the red.
        android.view.View safe = dialog.getButton(DialogInterface.BUTTON_NEGATIVE);
        if (android.os.Build.VERSION.SDK_INT >= 26 && safe != null) {
            confirm.setFocusedByDefault(false);
            safe.setFocusedByDefault(true);
            if (confirm.isFocused()) safe.requestFocus();
        }
        confirm.setTextColor(com.google.android.material.color.MaterialColors.getColor(
                confirm, R.attr.nightjarDangerText,
                androidx.core.content.ContextCompat.getColor(dialog.getContext(), R.color.nj_color_danger_text)));
    }

    public static float dpToPx(Context context, float dp) {
        return dp * context.getResources().getDisplayMetrics().density;
    }

    public static float getCardOutlineWidthPx(Context context, float baseDp) {
        float scale = Math.max(0f, PreferenceConfiguration.readPreferences(context).cardOutlineThicknessPercent / 100f);
        return scale <= 0f ? 0f : Math.max(1f, dpToPx(context, baseDp) * scale);
    }

    public static Activity findActivity(Context context) {
        return com.limelight.ui.PortalBackgroundHelper.activityOf(context);
    }

    public static android.view.SurfaceView findStreamSurfaceView(Activity activity) {
        if (activity == null) return null;
        View v = activity.findViewById(R.id.surfaceView);
        if (v instanceof com.limelight.ui.StreamView) {
            return ((com.limelight.ui.StreamView) v).getSurfaceView();
        }
        return v instanceof android.view.SurfaceView ? (android.view.SurfaceView) v : null;
    }

    public static android.view.TextureView findStreamTextureView(Activity activity) {
        if (activity == null) return null;
        View v = activity.findViewById(R.id.surfaceView);
        return v instanceof android.view.TextureView ? (android.view.TextureView) v : null;
    }

    public static View getMenuForegroundView(Activity activity) {
        if (activity == null) return null;
        View rootView = activity.findViewById(android.R.id.content);
        if (!(rootView instanceof android.widget.FrameLayout)) return null;
        android.widget.FrameLayout contentFrame = (android.widget.FrameLayout) rootView;
        for (int i = 0; i < contentFrame.getChildCount(); i++) {
            View child = contentFrame.getChildAt(i);
            if (child != null
                    && !"oneui_flowing_aurora".equals(child.getTag())
                    && !"oneui_portal_starfield_bg".equals(child.getTag())
                    && !"oneui_portal_handoff_bg".equals(child.getTag())
                    && !"oneui_portal_overlay".equals(child.getTag())) {
                return child;
            }
        }
        return null;
    }

    public static void disableAllActivityTransitions(Activity activity) {
        if (activity == null) return;
        disableActivityTransition(activity, false);
        disableActivityTransition(activity, true);
    }

    @SuppressWarnings("deprecation")
    public static void disableActivityTransition(Activity activity, boolean close) {
        if (activity == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            activity.overrideActivityTransition(
                    close ? Activity.OVERRIDE_TRANSITION_CLOSE : Activity.OVERRIDE_TRANSITION_OPEN,
                    0, 0);
        } else {
            activity.overridePendingTransition(0, 0);
        }
    }

    public static void applyMenuImmersiveMode(Activity activity) {
        if (activity == null || activity.getWindow() == null) return;
        WindowCompat.setDecorFitsSystemWindows(activity.getWindow(), false);
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(
                activity.getWindow(), activity.getWindow().getDecorView());
        if (controller != null) {
            com.limelight.ui.AppThemePalette palette = com.limelight.ui.AppThemePalette.getCurrent(activity);
            controller.setAppearanceLightStatusBars(palette.isLight);
            controller.setAppearanceLightNavigationBars(palette.isLight);
        }
    }

    private static final float ONEUI_DIALOG_SQUIRCLE_RADIUS_DP = 28f;
    private static final float ONEUI_BLUR_RADIUS_DP = 28f;
    private static final int TAG_WINDOW_BLUR_LISTENER = 0x7F0A1201;
    private static final int TAG_DIALOG_BACKDROP_BLUR = 0x7F0A1202;

    public static android.graphics.drawable.GradientDrawable createDialogSquircleDrawable(
            Context context, boolean blurred, float[] cornerRadiiPx) {
        com.limelight.ui.AppThemePalette palette = com.limelight.ui.AppThemePalette.getCurrent(context);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        if (cornerRadiiPx != null && cornerRadiiPx.length == 8) {
            bg.setCornerRadii(cornerRadiiPx);
        } else {
            bg.setCornerRadius(dpToPx(context, ONEUI_DIALOG_SQUIRCLE_RADIUS_DP));
        }
        bg.setColor(palette.getDialogSurfaceColor(blurred));
        int strokePx = Math.round(getCardOutlineWidthPx(context, 1.15f));
        if (strokePx > 0) {
            bg.setStroke(strokePx, palette.getCardRimColor());
        }
        return bg;
    }

    public static void styleDialogSquircle(android.app.Dialog dialog) {
        if (dialog == null || dialog.getWindow() == null) return;
        if (com.limelight.ui.PortalBackgroundHelper.isRobolectric()) return;
        Context context = dialog.getContext();
        android.view.Window window = dialog.getWindow();
        window.setFormat(android.graphics.PixelFormat.TRANSLUCENT);
        window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);

        View decorView = window.getDecorView();
        decorView.setClipToOutline(true);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.setBackgroundDrawable(createDialogSquircleDrawable(context, true, null));
            decorView.setRenderEffect(null);
            applyBoundedWindowBlur(window, context, null);
        } else {
            window.setBackgroundDrawable(createDialogSquircleDrawable(context, false, null));
        }
        clearOpaquePanelBackgrounds(decorView);
        attachDialogBackdropBlur(dialog, decorView);
        applyDialogTextPalette(dialog, decorView);
    }

    private static void applyDialogTextPalette(android.app.Dialog dialog, View decorView) {
        if (dialog == null || decorView == null) return;
        Context ctx = dialog.getContext();
        com.limelight.ui.AppThemePalette palette = com.limelight.ui.AppThemePalette.getCurrent(ctx);
        int primaryText = palette.getPrimaryTextColor();
        int secondaryText = palette.getSecondaryTextColor();
        int accent = palette.getNeonAccent();

        int alertTitleId = ctx.getResources().getIdentifier("alertTitle", "id", ctx.getPackageName());
        int androidTitleId = ctx.getResources().getIdentifier("alertTitle", "id", "android");
        int[] titleIds = { alertTitleId, androidTitleId, android.R.id.title };
        for (int id : titleIds) {
            if (id != 0) {
                View v = decorView.findViewById(id);
                if (v instanceof android.widget.TextView) {
                    ((android.widget.TextView) v).setTextColor(primaryText);
                }
            }
        }
        View msg = decorView.findViewById(android.R.id.message);
        if (msg instanceof android.widget.TextView) {
            ((android.widget.TextView) msg).setTextColor(secondaryText);
        }

        android.widget.ListView lv = null;
        if (dialog instanceof AlertDialog) {
            lv = ((AlertDialog) dialog).getListView();
        } else if (dialog instanceof android.app.AlertDialog) {
            lv = ((android.app.AlertDialog) dialog).getListView();
        }
        if (lv == null) {
            View list = decorView.findViewById(android.R.id.list);
            if (!(list instanceof android.widget.ListView)) {
                int selListId = ctx.getResources().getIdentifier("select_dialog_listview", "id", ctx.getPackageName());
                if (selListId != 0) {
                    list = decorView.findViewById(selListId);
                }
            }
            if (list instanceof android.widget.ListView) {
                lv = (android.widget.ListView) list;
            }
        }
        if (lv != null) {
            lv.setDivider(new android.graphics.drawable.ColorDrawable(palette.getDividerColor()));
            lv.setDividerHeight(Math.max(1, Math.round(dpToPx(ctx, 0.75f))));
            lv.setSelector(createThemedRowSelector(ctx, palette));
            tintDialogChildrenRecursive(lv, palette);
            lv.setOnHierarchyChangeListener(new android.view.ViewGroup.OnHierarchyChangeListener() {
                @Override
                public void onChildViewAdded(View parent, View child) {
                    tintDialogChildrenRecursive(child, palette);
                }

                @Override
                public void onChildViewRemoved(View parent, View child) {}
            });
        }

        // Theme any custom views, EditTexts, SeekBars, StepSliders, CheckBoxes, RadioButtons, Chips, and ProgressIndicators inside the dialog
        tintDialogChildrenRecursive(decorView, palette);
        View edit = decorView.findViewById(android.R.id.edit);
        if (edit instanceof android.widget.EditText) {
            android.widget.EditText et = (android.widget.EditText) edit;
            applyEditTextTheme(et, palette);
            et.setBackgroundTintList(android.content.res.ColorStateList.valueOf(accent));
        }
    }

    public static android.graphics.drawable.Drawable createThemedRowSelector(
            Context ctx, com.limelight.ui.AppThemePalette palette) {
        float r = dpToPx(ctx, 14f);
        android.graphics.drawable.StateListDrawable sld = new android.graphics.drawable.StateListDrawable();

        android.graphics.drawable.GradientDrawable activeBg = new android.graphics.drawable.GradientDrawable();
        activeBg.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        activeBg.setCornerRadius(r);
        activeBg.setColor((0x38 << 24) | (palette.accent & 0x00FFFFFF));
        activeBg.setStroke(Math.max(1, Math.round(dpToPx(ctx, 1.25f))), palette.highlight);

        android.graphics.drawable.GradientDrawable pressedBg = new android.graphics.drawable.GradientDrawable();
        pressedBg.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        pressedBg.setCornerRadius(r);
        pressedBg.setColor((0x42 << 24) | (palette.accent & 0x00FFFFFF));

        sld.addState(new int[]{android.R.attr.state_pressed}, pressedBg);
        sld.addState(new int[]{android.R.attr.state_focused}, activeBg);
        sld.addState(new int[]{android.R.attr.state_selected}, activeBg);
        sld.addState(new int[]{android.R.attr.state_hovered}, pressedBg);
        sld.addState(new int[]{}, new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        return sld;
    }

    /** Programmatic 22dp radio indicator following AppThemePalette (outer ring + inner dot when checked). */
    public static android.graphics.drawable.Drawable createThemedRadioDrawable(
            Context ctx, com.limelight.ui.AppThemePalette palette) {
        int size = Math.max(1, Math.round(dpToPx(ctx, 22f)));
        int stroke = Math.max(1, Math.round(dpToPx(ctx, 2f)));
        int inset = Math.round(dpToPx(ctx, 5f));

        android.graphics.drawable.GradientDrawable outerChecked = new android.graphics.drawable.GradientDrawable();
        outerChecked.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        outerChecked.setSize(size, size);
        outerChecked.setColor(Color.TRANSPARENT);
        outerChecked.setStroke(stroke, palette.accent);

        android.graphics.drawable.GradientDrawable innerDot = new android.graphics.drawable.GradientDrawable();
        innerDot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        innerDot.setColor(palette.accent);

        android.graphics.drawable.LayerDrawable checked = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{outerChecked, innerDot});
        checked.setLayerInset(1, inset, inset, inset, inset);
        checked.setBounds(0, 0, size, size);

        android.graphics.drawable.GradientDrawable unchecked = new android.graphics.drawable.GradientDrawable();
        unchecked.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        unchecked.setSize(size, size);
        unchecked.setColor(Color.TRANSPARENT);
        unchecked.setStroke(stroke, palette.getSecondaryTextColor());
        unchecked.setBounds(0, 0, size, size);

        android.graphics.drawable.StateListDrawable sld = new android.graphics.drawable.StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_checked}, checked);
        sld.addState(new int[]{android.R.attr.state_activated}, checked);
        sld.addState(new int[]{}, unchecked);
        sld.setBounds(0, 0, size, size);
        return sld;
    }

    /** Programmatic 22dp checkbox indicator following AppThemePalette (filled square + contrasting check when checked). */
    public static android.graphics.drawable.Drawable createThemedCheckboxDrawable(
            Context ctx, com.limelight.ui.AppThemePalette palette) {
        int size = Math.max(1, Math.round(dpToPx(ctx, 22f)));
        int stroke = Math.max(1, Math.round(dpToPx(ctx, 2f)));
        float corner = dpToPx(ctx, 4f);
        int checkInset = Math.round(dpToPx(ctx, 3f));
        int onAccent = androidx.core.graphics.ColorUtils.calculateLuminance(palette.accent) > 0.45
                ? 0xFF0B0E14 : 0xFFFFFFFF;

        android.graphics.drawable.GradientDrawable checkedBox = new android.graphics.drawable.GradientDrawable();
        checkedBox.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        checkedBox.setSize(size, size);
        checkedBox.setCornerRadius(corner);
        checkedBox.setColor(palette.accent);

        android.graphics.drawable.Drawable checkIcon = androidx.core.content.ContextCompat.getDrawable(ctx, R.drawable.ic_check);
        android.graphics.drawable.Drawable checked;
        if (checkIcon != null) {
            checkIcon = androidx.core.graphics.drawable.DrawableCompat.wrap(checkIcon.mutate());
            androidx.core.graphics.drawable.DrawableCompat.setTintMode(checkIcon, android.graphics.PorterDuff.Mode.SRC_IN);
            androidx.core.graphics.drawable.DrawableCompat.setTint(checkIcon, onAccent);
            android.graphics.drawable.LayerDrawable layer = new android.graphics.drawable.LayerDrawable(
                    new android.graphics.drawable.Drawable[]{checkedBox, checkIcon});
            layer.setLayerInset(1, checkInset, checkInset, checkInset, checkInset);
            layer.setBounds(0, 0, size, size);
            checked = layer;
        } else {
            checkedBox.setBounds(0, 0, size, size);
            checked = checkedBox;
        }

        android.graphics.drawable.GradientDrawable unchecked = new android.graphics.drawable.GradientDrawable();
        unchecked.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        unchecked.setSize(size, size);
        unchecked.setCornerRadius(corner);
        unchecked.setColor(Color.TRANSPARENT);
        unchecked.setStroke(stroke, palette.getSecondaryTextColor());
        unchecked.setBounds(0, 0, size, size);

        android.graphics.drawable.StateListDrawable sld = new android.graphics.drawable.StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_checked}, checked);
        sld.addState(new int[]{android.R.attr.state_activated}, checked);
        sld.addState(new int[]{}, unchecked);
        sld.setBounds(0, 0, size, size);
        return sld;
    }

    /** Programmatic 22dp SeekBar knob with highlight fill and 3dp accent rim matching Widget.Nightjar.Slider. */
    public static android.graphics.drawable.Drawable createThemedSeekKnob(
            Context ctx, com.limelight.ui.AppThemePalette palette) {
        int size = Math.max(1, Math.round(dpToPx(ctx, 22f)));
        int stroke = Math.max(1, Math.round(dpToPx(ctx, 3f)));
        android.graphics.drawable.GradientDrawable knob = new android.graphics.drawable.GradientDrawable();
        knob.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        knob.setSize(size, size);
        knob.setColor(palette.highlight);
        knob.setStroke(stroke, palette.accent);
        return knob;
    }

    /** Applies theme text, hint, selection highlight, 2dp cursor, and selection handle tints to an EditText. */
    public static void applyEditTextTheme(android.widget.EditText et, com.limelight.ui.AppThemePalette palette) {
        if (et == null || palette == null) return;
        Context ctx = et.getContext();
        et.setTextColor(palette.getPrimaryTextColor());
        et.setHintTextColor(palette.getSecondaryTextColor());
        et.setHighlightColor(com.limelight.ui.AppThemePalette.withAlphaInt(palette.accent, 0x55));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                android.graphics.drawable.GradientDrawable cursor = new android.graphics.drawable.GradientDrawable();
                cursor.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
                cursor.setCornerRadius(dpToPx(ctx, 1f));
                cursor.setColor(palette.accent);
                cursor.setSize(Math.max(2, Math.round(dpToPx(ctx, 2f))), -1);
                et.setTextCursorDrawable(cursor);
            } catch (Throwable ignored) {
            }
            try {
                android.graphics.drawable.Drawable mid = et.getTextSelectHandle();
                if (mid != null) {
                    mid = androidx.core.graphics.drawable.DrawableCompat.wrap(mid.mutate());
                    androidx.core.graphics.drawable.DrawableCompat.setTintMode(mid, android.graphics.PorterDuff.Mode.SRC_IN);
                    androidx.core.graphics.drawable.DrawableCompat.setTint(mid, palette.accent);
                    et.setTextSelectHandle(mid);
                }
                android.graphics.drawable.Drawable left = et.getTextSelectHandleLeft();
                if (left != null) {
                    left = androidx.core.graphics.drawable.DrawableCompat.wrap(left.mutate());
                    androidx.core.graphics.drawable.DrawableCompat.setTintMode(left, android.graphics.PorterDuff.Mode.SRC_IN);
                    androidx.core.graphics.drawable.DrawableCompat.setTint(left, palette.accent);
                    et.setTextSelectHandleLeft(left);
                }
                android.graphics.drawable.Drawable right = et.getTextSelectHandleRight();
                if (right != null) {
                    right = androidx.core.graphics.drawable.DrawableCompat.wrap(right.mutate());
                    androidx.core.graphics.drawable.DrawableCompat.setTintMode(right, android.graphics.PorterDuff.Mode.SRC_IN);
                    androidx.core.graphics.drawable.DrawableCompat.setTint(right, palette.accent);
                    et.setTextSelectHandleRight(right);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    /** Themes buttons inside a MaterialButtonToggleGroup with stateful active/inactive palette colors. */
    public static void styleToggleGroup(
            com.google.android.material.button.MaterialButtonToggleGroup group,
            com.limelight.ui.AppThemePalette palette) {
        int[][] states = new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}};
        android.content.res.ColorStateList bgCsl = new android.content.res.ColorStateList(
                states,
                new int[]{com.limelight.ui.AppThemePalette.withAlphaInt(palette.accent, 0x48),
                        palette.getFrostedCardTint(0x38121826)});
        android.content.res.ColorStateList strokeCsl = new android.content.res.ColorStateList(
                states,
                new int[]{palette.highlight, palette.getCardRimColor()});
        android.content.res.ColorStateList textCsl = new android.content.res.ColorStateList(
                states,
                new int[]{palette.highlight, palette.getPrimaryTextColor()});
        android.content.res.ColorStateList rippleCsl = android.content.res.ColorStateList.valueOf(
                com.limelight.ui.AppThemePalette.withAlphaInt(palette.accent, 0x33));
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof com.google.android.material.button.MaterialButton) {
                com.google.android.material.button.MaterialButton btn =
                        (com.google.android.material.button.MaterialButton) child;
                btn.setBackgroundTintList(bgCsl);
                btn.setStrokeColor(strokeCsl);
                btn.setTextColor(textCsl);
                btn.setIconTint(textCsl);
                btn.setRippleColor(rippleCsl);
            }
        }
    }

    private static void tintDialogChildrenRecursive(View view, com.limelight.ui.AppThemePalette palette) {
        if (view == null || "oneui_dialog_blur_backdrop".equals(view.getTag())) return;
        int primaryText = palette.getPrimaryTextColor();
        int secondaryText = palette.getSecondaryTextColor();
        int accent = palette.getNeonAccent();
        int onAccent = androidx.core.graphics.ColorUtils.calculateLuminance(palette.accent) > 0.45
                ? 0xFF0B0E14 : 0xFFFFFFFF;
        android.content.res.ColorStateList checkTint = new android.content.res.ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_checked},
                        new int[]{android.R.attr.state_activated},
                        new int[]{android.R.attr.state_selected},
                        new int[]{}
                },
                new int[]{accent, accent, accent, secondaryText});
        android.content.res.ColorStateList checkedTextTint = new android.content.res.ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_checked},
                        new int[]{android.R.attr.state_activated},
                        new int[]{}
                },
                new int[]{palette.highlight, palette.highlight, primaryText});

        if (view instanceof com.google.android.material.chip.Chip) {
            com.limelight.ui.OneUiThemeApplier.styleChip((com.google.android.material.chip.Chip) view, palette);
        } else if (view instanceof com.google.android.material.button.MaterialButtonToggleGroup) {
            styleToggleGroup((com.google.android.material.button.MaterialButtonToggleGroup) view, palette);
            return;
        } else if (view instanceof com.google.android.material.textfield.TextInputLayout) {
            com.google.android.material.textfield.TextInputLayout til =
                    (com.google.android.material.textfield.TextInputLayout) view;
            int[][] boxStates = new int[][]{
                    new int[]{android.R.attr.state_focused},
                    new int[]{android.R.attr.state_hovered},
                    new int[]{}
            };
            android.content.res.ColorStateList boxColors = new android.content.res.ColorStateList(boxStates, new int[]{
                    palette.accent, palette.highlight, palette.getCardRimColor()
            });
            til.setBoxStrokeColorStateList(boxColors);
            til.setHintTextColor(android.content.res.ColorStateList.valueOf(palette.highlight));
            til.setDefaultHintTextColor(android.content.res.ColorStateList.valueOf(secondaryText));
            til.setCursorColor(android.content.res.ColorStateList.valueOf(palette.accent));
            applyEditTextTheme(til.getEditText(), palette);
        } else if (view instanceof com.google.android.material.progressindicator.BaseProgressIndicator<?>) {
            com.google.android.material.progressindicator.BaseProgressIndicator<?> pi =
                    (com.google.android.material.progressindicator.BaseProgressIndicator<?>) view;
            pi.setIndicatorColor(palette.accent);
            pi.setTrackColor(com.limelight.ui.AppThemePalette.withAlphaInt(palette.secondaryText, 0x38));
        } else if (view instanceof android.widget.ProgressBar && !(view instanceof android.widget.SeekBar)) {
            android.widget.ProgressBar pb = (android.widget.ProgressBar) view;
            android.content.res.ColorStateList accentCsl = android.content.res.ColorStateList.valueOf(palette.accent);
            pb.setIndeterminateTintList(accentCsl);
            if (pb.getIndeterminateDrawable() != null) {
                android.graphics.drawable.Drawable d = androidx.core.graphics.drawable.DrawableCompat.wrap(
                        pb.getIndeterminateDrawable().mutate());
                androidx.core.graphics.drawable.DrawableCompat.setTint(d, palette.accent);
                pb.setIndeterminateDrawable(d);
            }
            pb.setProgressTintList(accentCsl);
            pb.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(
                    com.limelight.ui.AppThemePalette.withAlphaInt(palette.secondaryText, 0x38)));
        } else if (view instanceof android.widget.CheckedTextView) {
            android.widget.CheckedTextView ctv = (android.widget.CheckedTextView) view;
            ctv.setTextColor(checkedTextTint);
            boolean isMultiChoice = view.getParent() instanceof android.widget.ListView
                    && ((android.widget.ListView) view.getParent()).getChoiceMode()
                        == android.widget.ListView.CHOICE_MODE_MULTIPLE;
            android.graphics.drawable.Drawable indicator = isMultiChoice
                    ? createThemedCheckboxDrawable(ctv.getContext(), palette)
                    : createThemedRadioDrawable(ctv.getContext(), palette);
            if (ctv.getCheckMarkDrawable() != null) {
                ctv.setCheckMarkTintList(null);
                ctv.setCheckMarkDrawable(indicator);
            } else {
                android.graphics.drawable.Drawable[] rel = ctv.getCompoundDrawablesRelative();
                if (rel[0] != null) {
                    androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(ctv, null);
                    ctv.setCompoundDrawablesRelativeWithIntrinsicBounds(indicator, rel[1], rel[2], rel[3]);
                } else {
                    android.graphics.drawable.Drawable[] abs = ctv.getCompoundDrawables();
                    if (abs[0] != null) {
                        androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(ctv, null);
                        ctv.setCompoundDrawablesWithIntrinsicBounds(indicator, abs[1], abs[2], abs[3]);
                    }
                }
            }
        } else if (view instanceof androidx.appcompat.widget.SwitchCompat) {
            androidx.appcompat.widget.SwitchCompat sw = (androidx.appcompat.widget.SwitchCompat) view;
            sw.setTextColor(primaryText);
            sw.setThumbTintList(new android.content.res.ColorStateList(
                    new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                    new int[]{palette.highlight, secondaryText}));
            sw.setTrackTintList(new android.content.res.ColorStateList(
                    new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                    new int[]{(0x78 << 24) | (palette.accent & 0x00FFFFFF), (0x44 << 24) | (secondaryText & 0x00FFFFFF)}));
            if (sw instanceof com.google.android.material.materialswitch.MaterialSwitch) {
                ((com.google.android.material.materialswitch.MaterialSwitch) sw).setTrackDecorationTintList(
                        new android.content.res.ColorStateList(
                                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                                new int[]{palette.highlight, (0x66 << 24) | (secondaryText & 0x00FFFFFF)}));
            }
        } else if (view instanceof android.widget.CompoundButton) {
            android.widget.CompoundButton cb = (android.widget.CompoundButton) view;
            if (cb instanceof com.google.android.material.radiobutton.MaterialRadioButton) {
                ((com.google.android.material.radiobutton.MaterialRadioButton) cb).setUseMaterialThemeColors(false);
            } else if (cb instanceof com.google.android.material.checkbox.MaterialCheckBox) {
                com.google.android.material.checkbox.MaterialCheckBox mcb =
                        (com.google.android.material.checkbox.MaterialCheckBox) cb;
                mcb.setUseMaterialThemeColors(false);
                mcb.setButtonIconTintList(android.content.res.ColorStateList.valueOf(onAccent));
            }
            cb.setTextColor(checkedTextTint);
            androidx.core.widget.CompoundButtonCompat.setButtonTintMode(cb, android.graphics.PorterDuff.Mode.SRC_IN);
            androidx.core.widget.CompoundButtonCompat.setButtonTintList(cb, checkTint);
            if (androidx.core.widget.CompoundButtonCompat.getButtonDrawable(cb) == null
                    && cb.getCompoundDrawablesRelative()[0] != null) {
                androidx.core.widget.TextViewCompat.setCompoundDrawableTintMode(cb, android.graphics.PorterDuff.Mode.SRC_IN);
                androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(cb, checkTint);
            }
        } else if (view instanceof com.google.android.material.slider.Slider) {
            if (view instanceof com.limelight.ui.GlassSlider) {
                ((com.limelight.ui.GlassSlider) view).refreshTheme();
            } else {
                com.google.android.material.slider.Slider sl = (com.google.android.material.slider.Slider) view;
                android.content.res.ColorStateList accentCsl = android.content.res.ColorStateList.valueOf(palette.accent);
                sl.setThumbTintList(android.content.res.ColorStateList.valueOf(palette.highlight));
                sl.setThumbStrokeColor(accentCsl);
                sl.setTrackActiveTintList(accentCsl);
                sl.setTrackInactiveTintList(android.content.res.ColorStateList.valueOf(
                        (0x44 << 24) | (secondaryText & 0x00FFFFFF)));
                sl.setHaloTintList(android.content.res.ColorStateList.valueOf(
                        (0x55 << 24) | (palette.accent & 0x00FFFFFF)));
            }
        } else if (view instanceof android.widget.SeekBar) {
            android.widget.SeekBar sb = (android.widget.SeekBar) view;
            sb.setProgressTintList(android.content.res.ColorStateList.valueOf(palette.accent));
            sb.setThumbTintList(null);
            sb.setThumb(createThemedSeekKnob(sb.getContext(), palette));
            sb.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(
                    (0x44 << 24) | (secondaryText & 0x00FFFFFF)));
        } else if (view instanceof android.widget.EditText) {
            android.widget.EditText et = (android.widget.EditText) view;
            applyEditTextTheme(et, palette);
            et.setBackgroundTintList(android.content.res.ColorStateList.valueOf(accent));
        } else if (view instanceof android.widget.TextView && !(view instanceof android.widget.Button)) {
            android.widget.TextView tv = (android.widget.TextView) view;
            if (tv.getId() != android.R.id.message) {
                tv.setTextColor(primaryText);
            }
        }

        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup vg = (android.view.ViewGroup) view;
            for (int i = 0; i < vg.getChildCount(); i++) {
                tintDialogChildrenRecursive(vg.getChildAt(i), palette);
            }
        }
    }

    private static final int TAG_DIALOG_BACKDROP_ACTIVE = 0x7F0A1203;

    private static void attachDialogBackdropBlur(final android.app.Dialog dialog, final View decorView) {
        if (!(decorView instanceof android.view.ViewGroup)) return;
        final Activity activity = findActivity(dialog.getContext());
        if (activity == null || activity.isFinishing() || activity.getWindow() == null) return;
        if (Boolean.TRUE.equals(decorView.getTag(TAG_DIALOG_BACKDROP_ACTIVE))) return;
        decorView.setTag(TAG_DIALOG_BACKDROP_BLUR, Boolean.TRUE);
        decorView.setTag(TAG_DIALOG_BACKDROP_ACTIVE, Boolean.TRUE);

        final Runnable captureAndApply = () -> captureDialogBackdrop(activity, decorView, null, true);
        if (decorView.getWidth() > 0 && decorView.getHeight() > 0) {
            decorView.post(captureAndApply);
        } else {
            decorView.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                           int oldLeft, int oldTop, int oldRight, int oldBottom) {
                    if (right - left > 0 && bottom - top > 0) {
                        v.removeOnLayoutChangeListener(this);
                        v.post(captureAndApply);
                    }
                }
            });
        }
    }

    /** Public hook so ActionSheet and overlay panels can use live stream or Portal backdrop blur with uniform corner radius. */
    public static void attachPanelBackdropBlur(Activity activity, View panelRoot, float cornerRadiusPx) {
        attachPanelBackdropBlur(activity, panelRoot, new float[] {
                cornerRadiusPx, cornerRadiusPx, cornerRadiusPx, cornerRadiusPx,
                cornerRadiusPx, cornerRadiusPx, cornerRadiusPx, cornerRadiusPx
        });
    }

    /**
     * Public hook supporting 8-float per-corner radii (top-left, top-right, bottom-right, bottom-left pairs)
     * and surviving removeAllViews() / detach+re-attach lifecycles.
     */
    public static void attachPanelBackdropBlur(Activity activity, View panelRoot, float[] cornerRadiiPx) {
        if (activity == null || panelRoot == null || com.limelight.ui.PortalBackgroundHelper.isRobolectric()) return;
        if (!(panelRoot instanceof android.view.ViewGroup)) return;
        final float[] radii = (cornerRadiiPx != null && cornerRadiiPx.length == 8)
                ? cornerRadiiPx.clone() : null;
        panelRoot.setOutlineProvider(new android.view.ViewOutlineProvider() {
            private final android.graphics.Path path = new android.graphics.Path();

            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                int w = view.getWidth();
                int h = view.getHeight();
                if (w <= 0 || h <= 0) return;
                if (radii != null) {
                    boolean uniform = true;
                    for (int i = 1; i < 8; i++) {
                        if (Math.abs(radii[i] - radii[0]) > 0.5f) {
                            uniform = false;
                            break;
                        }
                    }
                    if (uniform) {
                        outline.setRoundRect(0, 0, w, h, radii[0]);
                    } else {
                        path.reset();
                        path.addRoundRect(0f, 0f, w, h, radii, android.graphics.Path.Direction.CW);
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            outline.setPath(path);
                        } else {
                            //noinspection deprecation
                            outline.setConvexPath(path);
                        }
                    }
                } else {
                    outline.setRoundRect(0, 0, w, h, dpToPx(view.getContext(), ONEUI_DIALOG_SQUIRCLE_RADIUS_DP));
                }
            }
        });
        panelRoot.setClipToOutline(true);

        boolean active = Boolean.TRUE.equals(panelRoot.getTag(TAG_DIALOG_BACKDROP_ACTIVE));
        boolean hasBackdrop = panelRoot.findViewWithTag("oneui_dialog_blur_backdrop") != null;
        if (active && hasBackdrop && panelRoot.isAttachedToWindow()) return;

        panelRoot.setTag(TAG_DIALOG_BACKDROP_BLUR, Boolean.TRUE);
        panelRoot.setTag(TAG_DIALOG_BACKDROP_ACTIVE, Boolean.TRUE);
        Runnable start = () -> captureDialogBackdrop(activity, panelRoot, radii, false);
        if (panelRoot.getWidth() > 0 && panelRoot.getHeight() > 0 && panelRoot.isAttachedToWindow()) {
            panelRoot.post(start);
        } else {
            panelRoot.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                    if (r - l > 0 && b - t > 0) {
                        v.removeOnLayoutChangeListener(this);
                        v.post(start);
                    }
                }
            });
        }
    }

    private static void captureDialogBackdrop(final Activity activity, final View decorView,
                                              final float[] cornerRadiiPx, final boolean allowCrossWindowBlur) {
        if (activity.isFinishing() || !decorView.isAttachedToWindow()) {
            decorView.setTag(TAG_DIALOG_BACKDROP_ACTIVE, Boolean.FALSE);
            return;
        }
        if (!com.limelight.ui.AppThemePalette.isLiveBlurEffective(activity)) {
            decorView.setTag(TAG_DIALOG_BACKDROP_ACTIVE, Boolean.FALSE);
            return;
        }

        final android.view.SurfaceView surfaceView = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
                ? findStreamSurfaceView(activity) : null;
        final android.view.TextureView textureView = (surfaceView == null)
                ? findStreamTextureView(activity) : null;

        final boolean[] stopped = { false };
        final boolean[] inFlight = { false };
        final android.graphics.Bitmap[] buffers = new android.graphics.Bitmap[2];
        final int[] bufferIndex = { 0 };
        final int[] bufferSize = { 0, 0 };
        final long[] lastCaptureMs = { 0L };
        final android.os.Handler mainHandler = new android.os.Handler(android.os.Looper.getMainLooper());

        final int blurPct = Math.max(0, Math.min(2000,
                PreferenceConfiguration.readPreferences(activity).blurAmountPercent));
        final float captureScale = blurPct == 0 ? 0.50f
                : (blurPct <= 35 ? 0.42f : (blurPct <= 80 ? 0.30f : 0.22f));

        final Runnable ensureBuffers = () -> {
            int dialogW = decorView.getWidth();
            int dialogH = decorView.getHeight();
            if (dialogW <= 0 || dialogH <= 0) return;
            int bw = Math.max(1, Math.round(dialogW * captureScale));
            int bh = Math.max(1, Math.round(dialogH * captureScale));
            if (buffers[0] == null || bufferSize[0] != bw || bufferSize[1] != bh) {
                buffers[0] = android.graphics.Bitmap.createBitmap(bw, bh, android.graphics.Bitmap.Config.ARGB_8888);
                buffers[1] = android.graphics.Bitmap.createBitmap(bw, bh, android.graphics.Bitmap.Config.ARGB_8888);
                bufferSize[0] = bw;
                bufferSize[1] = bh;
            }
        };

        if ((surfaceView != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) || textureView != null) {
            final Runnable[] tickHolder = new Runnable[1];
            tickHolder[0] = () -> {
                if (stopped[0] || activity.isFinishing() || !decorView.isAttachedToWindow()) return;
                View videoView = surfaceView != null ? surfaceView : textureView;
                boolean ready = surfaceView != null
                        ? (surfaceView.getWidth() > 0 && surfaceView.getHeight() > 0
                            && surfaceView.getHolder().getSurface().isValid())
                        : (textureView != null && textureView.isAvailable()
                            && textureView.getWidth() > 0 && textureView.getHeight() > 0);
                if (inFlight[0] || !ready) {
                    mainHandler.postDelayed(tickHolder[0], 24L);
                    return;
                }
                int dialogW = decorView.getWidth();
                int dialogH = decorView.getHeight();
                if (dialogW <= 0 || dialogH <= 0) {
                    mainHandler.postDelayed(tickHolder[0], 24L);
                    return;
                }
                ensureBuffers.run();
                final int idx = bufferIndex[0];
                final android.graphics.Bitmap target = buffers[idx];
                int[] dialogLoc = new int[2];
                int[] svLoc = new int[2];
                decorView.getLocationOnScreen(dialogLoc);
                videoView.getLocationOnScreen(svLoc);

                int svW = videoView.getWidth();
                int svH = videoView.getHeight();
                int interLeft = Math.max(svLoc[0], dialogLoc[0]);
                int interTop = Math.max(svLoc[1], dialogLoc[1]);
                int interRight = Math.min(svLoc[0] + svW, dialogLoc[0] + dialogW);
                int interBottom = Math.min(svLoc[1] + svH, dialogLoc[1] + dialogH);
                if (interRight <= interLeft || interBottom <= interTop) {
                    mainHandler.postDelayed(tickHolder[0], 24L);
                    return;
                }

                if (surfaceView == null) {
                    // TextureView capture path
                    try {
                        android.graphics.Bitmap full = textureView.getBitmap(
                                Math.max(32, Math.round(svW * captureScale)),
                                Math.max(32, Math.round(svH * captureScale)));
                        if (full != null) {
                            target.eraseColor(Color.BLACK);
                            float sx = full.getWidth() / (float) svW;
                            float sy = full.getHeight() / (float) svH;
                            android.graphics.Rect srcR = new android.graphics.Rect(
                                    Math.max(0, Math.round((interLeft - svLoc[0]) * sx)),
                                    Math.max(0, Math.round((interTop - svLoc[1]) * sy)),
                                    Math.min(full.getWidth(), Math.round((interRight - svLoc[0]) * sx)),
                                    Math.min(full.getHeight(), Math.round((interBottom - svLoc[1]) * sy)));
                            android.graphics.RectF dstR = new android.graphics.RectF(
                                    (interLeft - dialogLoc[0]) * captureScale,
                                    (interTop - dialogLoc[1]) * captureScale,
                                    (interRight - dialogLoc[0]) * captureScale,
                                    (interBottom - dialogLoc[1]) * captureScale);
                            new android.graphics.Canvas(target).drawBitmap(full, srcR, dstR, null);
                            full.recycle();
                            applyBitmapToDialogBackdrop(decorView, target, blurPct, cornerRadiiPx);
                            bufferIndex[0] = 1 - idx;
                        }
                    } catch (Throwable ignored) { }
                    if (!stopped[0] && decorView.isAttachedToWindow()) {
                        mainHandler.postDelayed(tickHolder[0], 24L);
                    }
                    return;
                }

                android.graphics.Rect surfaceFrame = surfaceView.getHolder().getSurfaceFrame();
                int bufW = (surfaceFrame != null && surfaceFrame.width() > 0) ? surfaceFrame.width() : svW;
                int bufH = (surfaceFrame != null && surfaceFrame.height() > 0) ? surfaceFrame.height() : svH;
                float scaleX = bufW / (float) svW;
                float scaleY = bufH / (float) svH;
                android.graphics.Rect srcRect = new android.graphics.Rect(
                        Math.max(0, Math.round((interLeft - svLoc[0]) * scaleX)),
                        Math.max(0, Math.round((interTop - svLoc[1]) * scaleY)),
                        Math.min(bufW, Math.round((interRight - svLoc[0]) * scaleX)),
                        Math.min(bufH, Math.round((interBottom - svLoc[1]) * scaleY)));
                if (srcRect.isEmpty()) {
                    mainHandler.postDelayed(tickHolder[0], 24L);
                    return;
                }

                final boolean fullCoverage = (interLeft == dialogLoc[0] && interTop == dialogLoc[1]
                        && interRight == dialogLoc[0] + dialogW && interBottom == dialogLoc[1] + dialogH);
                final int subW = Math.max(1, Math.round((interRight - interLeft) * captureScale));
                final int subH = Math.max(1, Math.round((interBottom - interTop) * captureScale));
                final android.graphics.Bitmap copyDest = fullCoverage
                        ? target
                        : android.graphics.Bitmap.createBitmap(subW, subH, android.graphics.Bitmap.Config.ARGB_8888);
                final float dstLeft = (interLeft - dialogLoc[0]) * captureScale;
                final float dstTop = (interTop - dialogLoc[1]) * captureScale;

                final int hdrTransfer = HdrPixelCopyToneMap.resolveTransfer(activity);
                inFlight[0] = true;
                try {
                    android.view.PixelCopy.request(
                            surfaceView, srcRect, copyDest, result -> {
                                inFlight[0] = false;
                                if (!stopped[0] && result == android.view.PixelCopy.SUCCESS
                                        && decorView.isAttachedToWindow()) {
                                    if (hdrTransfer != HdrPixelCopyToneMap.TRANSFER_NONE) {
                                        HdrPixelCopyToneMap.correctBitmap(copyDest, hdrTransfer, null);
                                    }
                                    if (!fullCoverage) {
                                        target.eraseColor(Color.BLACK);
                                        new android.graphics.Canvas(target).drawBitmap(copyDest, dstLeft, dstTop, null);
                                        copyDest.recycle();
                                    }
                                    applyBitmapToDialogBackdrop(decorView, target, blurPct, cornerRadiiPx);
                                    bufferIndex[0] = 1 - idx;
                                } else if (!fullCoverage) {
                                    copyDest.recycle();
                                }
                                if (!stopped[0] && decorView.isAttachedToWindow()) {
                                    mainHandler.postDelayed(tickHolder[0], 20L);
                                }
                            }, mainHandler);
                } catch (IllegalArgumentException | IllegalStateException ignored) {
                    inFlight[0] = false;
                    if (!fullCoverage) copyDest.recycle();
                }
            };

            decorView.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View v) { }
                @Override
                public void onViewDetachedFromWindow(View v) {
                    stopped[0] = true;
                    decorView.setTag(TAG_DIALOG_BACKDROP_ACTIVE, Boolean.FALSE);
                    mainHandler.removeCallbacks(tickHolder[0]);
                    android.widget.ImageView backdrop = decorView.findViewWithTag("oneui_dialog_blur_backdrop");
                    if (backdrop != null) backdrop.setImageDrawable(null);
                    v.removeOnAttachStateChangeListener(this);
                }
            });
            tickHolder[0].run();
            return;
        }

        // Dialog windows on menu screens: when API 31+ cross-window blur is active (or blurPct == 0), let SurfaceFlinger
        // composite the live themed PortalShaderView + foreground UI directly through the translucent squircle window.
        // In-window panels (allowCrossWindowBlur == false) do not receive cross-window blur, so they always composite below.
        if (allowCrossWindowBlur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            WindowManager wm = activity.getSystemService(WindowManager.class);
            if (blurPct == 0 || (wm != null && wm.isCrossWindowBlurEnabled())) {
                return;
            }
        }

        // Fallback for devices where cross-window blur is disabled, API < 31, or in-window panels:
        // composite PortalShaderView blurred backdrop + menu foreground UI into the card!
        final View activityDecor = activity.getWindow().getDecorView();
        final Runnable captureActivityFrame = () -> {
            if (stopped[0] || activity.isFinishing() || !decorView.isAttachedToWindow()) return;
            if (activityDecor.getWidth() <= 0 || activityDecor.getHeight() <= 0
                    || decorView.getWidth() <= 0 || decorView.getHeight() <= 0) return;
            ensureBuffers.run();
            int idx = bufferIndex[0];
            android.graphics.Bitmap target = buffers[idx];
            int[] dialogLoc = new int[2];
            decorView.getLocationOnScreen(dialogLoc);

            com.limelight.ui.AppThemePalette palette = com.limelight.ui.AppThemePalette.getCurrent(activity);
            target.eraseColor(palette.background | 0xFF000000);
            android.graphics.Canvas canvas = new android.graphics.Canvas(target);
            com.limelight.ui.PortalShaderView portal = com.limelight.ui.PortalBackgroundHelper.getShaderView(activity);
            if (portal != null && portal.getWidth() > 0 && portal.getHeight() > 0) {
                android.graphics.Bitmap portalBmp = portal.getBlurredBitmap();
                if (portalBmp != null && !portalBmp.isRecycled()) {
                    int[] portalLoc = new int[2];
                    portal.getLocationOnScreen(portalLoc);
                    float sx = portalBmp.getWidth() / (float) portal.getWidth();
                    float sy = portalBmp.getHeight() / (float) portal.getHeight();
                    int relX = dialogLoc[0] - portalLoc[0];
                    int relY = dialogLoc[1] - portalLoc[1];
                    android.graphics.Rect srcR = new android.graphics.Rect(
                            Math.max(0, Math.round(relX * sx)),
                            Math.max(0, Math.round(relY * sy)),
                            Math.min(portalBmp.getWidth(), Math.round((relX + decorView.getWidth()) * sx)),
                            Math.min(portalBmp.getHeight(), Math.round((relY + decorView.getHeight()) * sy)));
                    if (!srcR.isEmpty()) {
                        android.graphics.Rect dstR = new android.graphics.Rect(0, 0, target.getWidth(), target.getHeight());
                        android.graphics.Paint bmpPaint = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG);
                        canvas.drawBitmap(portalBmp, srcR, dstR, bmpPaint);
                    }
                }
            }
            // Only draw foreground UI for dialogs or when no PortalShaderView covers it, avoiding self-recursion for in-window panels.
            if (allowCrossWindowBlur) {
                View fgView = getMenuForegroundView(activity);
                if (fgView != null && fgView.getVisibility() == View.VISIBLE) {
                    int[] fgLoc = new int[2];
                    fgView.getLocationOnScreen(fgLoc);
                    canvas.save();
                    canvas.scale(captureScale, captureScale);
                    canvas.translate(fgLoc[0] - dialogLoc[0], fgLoc[1] - dialogLoc[1]);
                    fgView.draw(canvas);
                    canvas.restore();
                }
            }
            applyBitmapToDialogBackdrop(decorView, target, blurPct, cornerRadiiPx);
            bufferIndex[0] = 1 - idx;
            lastCaptureMs[0] = android.os.SystemClock.uptimeMillis();
        };

        final android.view.ViewTreeObserver.OnPreDrawListener preDrawListener = () -> {
            if (!stopped[0] && decorView.isAttachedToWindow() && !inFlight[0]) {
                long now = android.os.SystemClock.uptimeMillis();
                if (now - lastCaptureMs[0] >= 32L) {
                    inFlight[0] = true;
                    decorView.post(() -> {
                        try {
                            captureActivityFrame.run();
                        } finally {
                            inFlight[0] = false;
                        }
                    });
                }
            }
            return true;
        };

        activityDecor.getViewTreeObserver().addOnPreDrawListener(preDrawListener);
        decorView.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { }
            @Override
            public void onViewDetachedFromWindow(View v) {
                stopped[0] = true;
                decorView.setTag(TAG_DIALOG_BACKDROP_ACTIVE, Boolean.FALSE);
                if (activityDecor.getViewTreeObserver().isAlive()) {
                    activityDecor.getViewTreeObserver().removeOnPreDrawListener(preDrawListener);
                }
                android.widget.ImageView backdrop = decorView.findViewWithTag("oneui_dialog_blur_backdrop");
                if (backdrop != null) backdrop.setImageDrawable(null);
                v.removeOnAttachStateChangeListener(this);
            }
        });
        captureActivityFrame.run();
    }

    private static void applyBitmapToDialogBackdrop(View decorView, android.graphics.Bitmap bitmap,
                                                    int blurPct, float[] cornerRadiiPx) {
        if (!(decorView instanceof android.view.ViewGroup) || bitmap == null || bitmap.isRecycled()) return;
        android.view.ViewGroup group = (android.view.ViewGroup) decorView;
        Context ctx = decorView.getContext();
        com.limelight.ui.AppThemePalette palette = com.limelight.ui.AppThemePalette.getCurrent(ctx);
        int overlayTint = palette.getDialogOverlayTint();

        android.widget.ImageView backdrop = group.findViewWithTag("oneui_dialog_blur_backdrop");
        if (backdrop == null) {
            backdrop = new android.widget.ImageView(ctx);
            backdrop.setTag("oneui_dialog_blur_backdrop");
            backdrop.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            backdrop.setClickable(false);
            backdrop.setFocusable(false);
            backdrop.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            group.addView(backdrop, 0, new android.widget.FrameLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT));

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                float radiusDp = 22f * (blurPct / 100f);
                if (radiusDp > 0.5f) {
                    float radiusPx = dpToPx(ctx, Math.min(64f, radiusDp));
                    android.graphics.RenderEffect blur = android.graphics.RenderEffect.createBlurEffect(
                            radiusPx, radiusPx, android.graphics.Shader.TileMode.CLAMP);
                    android.graphics.RenderEffect tinted = android.graphics.RenderEffect.createColorFilterEffect(
                            new android.graphics.PorterDuffColorFilter(overlayTint, android.graphics.PorterDuff.Mode.SRC_OVER), blur);
                    backdrop.setRenderEffect(tinted);
                } else {
                    backdrop.setRenderEffect(null);
                    backdrop.setColorFilter(overlayTint, android.graphics.PorterDuff.Mode.SRC_OVER);
                }
            } else {
                backdrop.setColorFilter(overlayTint, android.graphics.PorterDuff.Mode.SRC_OVER);
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                int dialogStroke = Math.round(getCardOutlineWidthPx(ctx, 1.15f));
                if (dialogStroke > 0) {
                    android.graphics.drawable.GradientDrawable border = new android.graphics.drawable.GradientDrawable();
                    border.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
                    border.setColor(Color.TRANSPARENT);
                    if (cornerRadiiPx != null && cornerRadiiPx.length == 8) {
                        border.setCornerRadii(cornerRadiiPx);
                    } else {
                        border.setCornerRadius(dpToPx(ctx, ONEUI_DIALOG_SQUIRCLE_RADIUS_DP));
                    }
                    border.setStroke(dialogStroke, palette.getCardRimColor());
                    decorView.setForeground(border);
                } else {
                    decorView.setForeground(null);
                }
            }
            decorView.setClipToOutline(true);
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && blurPct > 0) {
            int boxRadius = Math.max(1, Math.min(18, Math.round(6f * (blurPct / 100f))));
            fastBoxBlur(bitmap, boxRadius);
        }
        backdrop.setImageBitmap(bitmap);
    }

    @androidx.annotation.RequiresApi(api = Build.VERSION_CODES.S)
    private static void applyBoundedWindowBlur(android.view.Window window, Context context, float[] cornerRadiiPx) {
        WindowManager wm = context.getSystemService(WindowManager.class);
        boolean blurEffective = com.limelight.ui.AppThemePalette.isLiveBlurEffective(context);
        int blurPct = blurEffective
                ? Math.max(0, Math.min(2000, PreferenceConfiguration.readPreferences(context).blurAmountPercent))
                : 0;
        final int blurRadiusPx = blurPct <= 0 ? 0
                : Math.max(1, Math.round(dpToPx(context, Math.min(64f, ONEUI_BLUR_RADIUS_DP * (blurPct / 100f)))));
        final java.util.function.Consumer<Boolean> updateBlur = enabled -> {
            boolean useBlurred = enabled || blurRadiusPx == 0;
            window.setBackgroundDrawable(createDialogSquircleDrawable(context, useBlurred, cornerRadiiPx));
            try {
                window.setBackgroundBlurRadius(enabled ? blurRadiusPx : 0);
            } catch (Throwable ignored) {
            }
        };

        boolean blurEnabled = wm != null && wm.isCrossWindowBlurEnabled();
        updateBlur.accept(blurEnabled);

        View decorView = window.getDecorView();
        if (wm == null || Boolean.TRUE.equals(decorView.getTag(TAG_WINDOW_BLUR_LISTENER))) {
            return;
        }
        decorView.setTag(TAG_WINDOW_BLUR_LISTENER, Boolean.TRUE);
        decorView.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                wm.addCrossWindowBlurEnabledListener(updateBlur);
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                wm.removeCrossWindowBlurEnabledListener(updateBlur);
            }
        });
        if (decorView.isAttachedToWindow()) {
            wm.addCrossWindowBlurEnabledListener(updateBlur);
        }
    }

    private static void clearOpaquePanelBackgrounds(View decorView) {
        if (!(decorView instanceof android.view.ViewGroup)) return;
        android.view.ViewGroup group = (android.view.ViewGroup) decorView;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (!"oneui_dialog_blur_backdrop".equals(child.getTag())) {
                child.setBackground(null);
            }
        }
        View content = decorView.findViewById(android.R.id.content);
        if (content != null) content.setBackground(null);
        Context ctx = decorView.getContext();
        int[] panelIds = {
                ctx.getResources().getIdentifier("parentPanel", "id", "android"),
                ctx.getResources().getIdentifier("parentPanel", "id", ctx.getPackageName()),
                androidx.appcompat.R.id.parentPanel,
                androidx.appcompat.R.id.topPanel,
                androidx.appcompat.R.id.contentPanel,
                androidx.appcompat.R.id.customPanel,
                androidx.appcompat.R.id.buttonPanel
        };
        for (int id : panelIds) {
            if (id != 0) {
                View panel = decorView.findViewById(id);
                if (panel != null) panel.setBackground(null);
            }
        }
    }

    public static void fastBoxBlur(android.graphics.Bitmap bitmap, int radius) {
        if (bitmap == null || radius < 1) return;
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        if (w <= 1 || h <= 1) return;
        int[] pix = new int[w * h];
        int[] tmp = new int[w * h];
        fastBoxBlur(bitmap, radius, pix, tmp);
    }

    public static void fastBoxBlur(android.graphics.Bitmap bitmap, int radius, int[] pix, int[] tmp) {
        fastBoxBlur(bitmap, radius, pix, tmp, HdrPixelCopyToneMap.TRANSFER_NONE);
    }

    public static void fastBoxBlur(android.graphics.Bitmap bitmap, int radius, int[] pix, int[] tmp, int hdrTransfer) {
        if (bitmap == null || bitmap.isRecycled()) return;
        if (radius < 1) {
            if (hdrTransfer != HdrPixelCopyToneMap.TRANSFER_NONE) {
                HdrPixelCopyToneMap.correctBitmap(bitmap, hdrTransfer, pix);
            }
            return;
        }
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        if (w <= 1 || h <= 1) return;
        int n = w * h;
        if (pix == null || pix.length < n) pix = new int[n];
        if (tmp == null || tmp.length < n) tmp = new int[n];
        bitmap.getPixels(pix, 0, w, 0, 0, w, h);
        if (hdrTransfer != HdrPixelCopyToneMap.TRANSFER_NONE) {
            HdrPixelCopyToneMap.correctPixels(pix, n, hdrTransfer);
        }
        int div = radius * 2 + 1;
        for (int pass = 0; pass < 2; pass++) {
            for (int y = 0; y < h; y++) {
                int row = y * w;
                int rSum = 0, gSum = 0, bSum = 0;
                for (int i = -radius; i <= radius; i++) {
                    int c = pix[row + Math.max(0, Math.min(w - 1, i))];
                    rSum += (c >> 16) & 0xFF;
                    gSum += (c >> 8) & 0xFF;
                    bSum += c & 0xFF;
                }
                for (int x = 0; x < w; x++) {
                    tmp[row + x] = 0xFF000000 | ((rSum / div) << 16) | ((gSum / div) << 8) | (bSum / div);
                    int add = pix[row + Math.min(w - 1, x + radius + 1)];
                    int rem = pix[row + Math.max(0, x - radius)];
                    rSum += ((add >> 16) & 0xFF) - ((rem >> 16) & 0xFF);
                    gSum += ((add >> 8) & 0xFF) - ((rem >> 8) & 0xFF);
                    bSum += (add & 0xFF) - (rem & 0xFF);
                }
            }
            for (int x = 0; x < w; x++) {
                int rSum = 0, gSum = 0, bSum = 0;
                for (int i = -radius; i <= radius; i++) {
                    int c = tmp[Math.max(0, Math.min(h - 1, i)) * w + x];
                    rSum += (c >> 16) & 0xFF;
                    gSum += (c >> 8) & 0xFF;
                    bSum += c & 0xFF;
                }
                for (int y = 0; y < h; y++) {
                    pix[y * w + x] = 0xFF000000 | ((rSum / div) << 16) | ((gSum / div) << 8) | (bSum / div);
                    int add = tmp[Math.min(h - 1, y + radius + 1) * w + x];
                    int rem = tmp[Math.max(0, y - radius) * w + x];
                    rSum += ((add >> 16) & 0xFF) - ((rem >> 16) & 0xFF);
                    gSum += ((add >> 8) & 0xFF) - ((rem >> 8) & 0xFF);
                    bSum += (add & 0xFF) - (rem & 0xFF);
                }
            }
        }
        bitmap.setPixels(pix, 0, w, 0, 0, w, h);
    }
}
