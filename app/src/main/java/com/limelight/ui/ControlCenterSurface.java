/**
 * What the open Control Center is drawn on (nightjar#61), as nightjar-policy's {@code control_center::surface} says for
 * this moment: the game blurred behind it, a baked panel, or solid black under high contrast.
 *
 * <p>Closed, it holds nothing: no window, no listener, no frame work. {@link #open} asks the policy once; only a blurred
 * answer opens the one {@link MenuBlurWindow}, sized to the Control Center's own bounds, and only then does it listen for
 * what can take the blur away while it is open: the system's blur switch, battery saver, heat. Any of them drops to the
 * baked panel at once: the opaque fill first, then the blur window goes, so no frame shows a see-through panel over a
 * sharp game. It stays baked until the Control Center closes; a window opened later would stand over the panel, not
 * under it. {@link #close} removes the window and stops listening.
 */
package com.limelight.ui;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.PowerManager;
import android.view.View;
import android.view.ViewTreeObserver;

import androidx.core.content.ContextCompat;

import com.limelight.R;

import java.util.function.Consumer;
import java.util.function.Function;

final class ControlCenterSurface {
    /** What the device says right now and how to hear it change: the system's in the app, a registry of its own in a test. */
    interface Signals {
        /** The system can blur across windows now (API 31+, its switch on). */
        boolean blurEnabled();

        boolean powerSave();

        /** Thermal status severe or worse. */
        boolean thermalSevere();

        /** Calls {@code changed} on the main thread when any of the three may have changed. */
        void listen(Runnable changed);

        void unlisten();
    }

    /** For a test: its registry in place of the system's. */
    static Function<Activity, Signals> signalsForTest;

    private final Activity owner;
    private final View panel;
    private final Glass glass;
    private final int[] at = new int[2];
    private Signals signals;
    private MenuBlurWindow blur;
    private StreamPanelBlur streamBlur;
    private String kind;
    private boolean listening;
    private boolean trackingPreDraw;
    // Tracks window-origin shifts (e.g. immersive bars toggling) that do not fire a layout change on panel (#61).
    private final ViewTreeObserver.OnPreDrawListener preDraw = () -> {
        place();
        return true;
    };

    /** {@code panel} is the Control Center itself: the blur lies under exactly its bounds. */
    ControlCenterSurface(Activity owner, View panel, Glass glass) {
        this.owner = owner;
        this.panel = panel;
        this.glass = glass;
    }

    /** {@link ControlCenterModel#BLURRED}, {@code BAKED} or {@code SOLID} while open; null while closed. */
    String kind() {
        return kind;
    }

    /** The blur under the panel while it is open and blurred; null otherwise. */
    MenuBlurWindow blurWindow() {
        return blur;
    }

    /** The single-pass frosted stream blur controller active on real devices; null in Robolectric or high contrast. */
    StreamPanelBlur streamBlur() {
        return streamBlur;
    }

    /** Whether it listens to the device now: only while a blur stands under the panel. */
    boolean listening() {
        return listening;
    }

    Glass glass() {
        return glass;
    }

    /** Before the Control Center's own window shows, so the blur stands under it: it blurs the game, not the panel. */
    void open() {
        if (kind != null) return;
        if (!PortalBackgroundHelper.isRobolectric()) {
            if (AppTheme.isHighContrast(owner)) {
                kind = ControlCenterModel.SOLID;
                glass.setStreamBlur(null, null);
                glass.refreshAppearance(owner);
                glass.show(kind);
                return;
            }
            signals = signalsForTest != null ? signalsForTest.apply(owner) : new SystemSignals(owner);
            int windowBlurPx = StreamPanelBlur.windowBlurRadiusPx(owner);
            if (windowBlurPx > 0
                    && signals.blurEnabled()
                    && !signals.powerSave()
                    && !signals.thermalSevere()) {
                try {
                    blur = MenuBlurWindow.open(owner, windowBlurPx, glass.radii());
                } catch (RuntimeException e) {
                    blur = null;
                }
            }
            if (blur != null) {
                glass.setStreamBlur(null, null);
                glass.refreshAppearance(owner);
                kind = ControlCenterModel.BLURRED;
                glass.show(kind);
                listening = true;
                signals.listen(this::changed);
                attachPreDraw();
                return;
            }
            streamBlur = new StreamPanelBlur(owner);
            glass.setStreamBlur(streamBlur, panel);
            glass.refreshAppearance(owner);
            boolean active = streamBlur.isBlurActive();
            kind = active ? ControlCenterModel.BLURRED : ControlCenterModel.BAKED;
            glass.show(kind);
            if (active) {
                streamBlur.start();
                listening = true;
                signals.listen(this::changed);
            } else {
                signals = null;
            }
            return;
        }
        signals = signalsForTest != null ? signalsForTest.apply(owner) : new SystemSignals(owner);
        String wanted = decide();
        if (ControlCenterModel.BLURRED.equals(wanted)) {
            try {
                blur = MenuBlurWindow.open(owner, GlassSpec.menuWindowBlurPx(owner), glass.radii());
            } catch (RuntimeException e) {
                // A stream whose window is going takes no new window: the baked panel needs none.
                blur = null;
            }
            if (blur == null) {
                wanted = ControlCenterModel.BAKED;
            }
        }
        kind = wanted;
        glass.show(kind);
        if (blur != null) {
            listening = true;
            signals.listen(this::changed);
            attachPreDraw();
        }
    }

    private void attachPreDraw() {
        if (trackingPreDraw) return;
        ViewTreeObserver vto = panel.getViewTreeObserver();
        if (vto.isAlive()) {
            vto.addOnPreDrawListener(preDraw);
            trackingPreDraw = true;
        }
    }

    private void detachPreDraw() {
        if (!trackingPreDraw) return;
        trackingPreDraw = false;
        ViewTreeObserver vto = panel.getViewTreeObserver();
        if (vto.isAlive()) vto.removeOnPreDrawListener(preDraw);
    }

    private String decide() {
        String answer = ControlCenterModel.surface(true, GlassTier.land(owner).key(), signals.blurEnabled(),
                signals.powerSave(), signals.thermalSevere(), AppTheme.isHighContrast(owner));
        return answer == null ? ControlCenterModel.BAKED : answer;
    }

    // The system's switch, battery saver or heat changed while a blur stands under the panel.
    private void changed() {
        if (streamBlur != null) {
            refreshAppearance();
            return;
        }
        if (blur == null || signals == null) return;
        if (!PortalBackgroundHelper.isRobolectric()) {
            boolean keep = !AppTheme.isHighContrast(owner)
                    && StreamPanelBlur.windowBlurRadiusPx(owner) > 0
                    && signals.blurEnabled()
                    && !signals.powerSave()
                    && !signals.thermalSevere();
            if (keep) {
                glass.refreshAppearance(owner);
                panel.invalidate();
                return;
            }
            kind = AppTheme.isHighContrast(owner) ? ControlCenterModel.SOLID : ControlCenterModel.BAKED;
            glass.refreshAppearance(owner);
            glass.show(kind);
            removeBlur();
            stopListening();
            panel.invalidate();
            return;
        }
        String now = decide();
        if (ControlCenterModel.BLURRED.equals(now)) return;
        // The opaque surface first, then the window: never a see-through panel over a sharp game.
        kind = now;
        glass.show(now);
        removeBlur();
        stopListening();
    }

    /** Re-evaluates palette, outline thickness, and battery saver state while open. */
    void refreshAppearance() {
        glass.refreshAppearance(owner);
        if (blur != null && !PortalBackgroundHelper.isRobolectric()) {
            int windowBlurPx = StreamPanelBlur.windowBlurRadiusPx(owner);
            boolean keep = !AppTheme.isHighContrast(owner)
                    && windowBlurPx > 0
                    && (signals == null || (signals.blurEnabled() && !signals.powerSave() && !signals.thermalSevere()));
            if (!keep) {
                kind = AppTheme.isHighContrast(owner) ? ControlCenterModel.SOLID : ControlCenterModel.BAKED;
                glass.show(kind);
                removeBlur();
                stopListening();
            } else {
                blur.updateRadius(windowBlurPx);
            }
            panel.invalidate();
            return;
        }
        if (streamBlur != null) {
            streamBlur.onBatterySaverChanged();
            boolean active = streamBlur.isBlurActive();
            kind = AppTheme.isHighContrast(owner)
                    ? ControlCenterModel.SOLID
                    : (active ? ControlCenterModel.BLURRED : ControlCenterModel.BAKED);
            glass.show(kind);
        }
        panel.invalidate();
    }

    /** Updates the live blur outline corner radii when switching between Sheet and Dock. */
    void updateRadii(float[] radii) {
        if (blur != null) {
            blur.updateRadii(radii);
            place();
            return;
        }
        if (streamBlur != null) {
            streamBlur.onGeometryChanged();
        }
    }

    /** Notifies live blur backdrop after panel geometry or dock side changes. */
    void onGeometryChanged() {
        if (streamBlur != null) {
            streamBlur.onGeometryChanged();
        }
    }

    /**
     * Drops MenuBlurWindow to the baked panel on shape change; StreamPanelBlur survives resize/orientation cleanly.
     */
    void bake() {
        if (streamBlur != null) {
            streamBlur.onGeometryChanged();
            return;
        }
        if (blur == null) return;
        kind = ControlCenterModel.BAKED;
        glass.show(kind);
        removeBlur();
        stopListening();
    }

    /** Lays the blur under the panel where it is now; a page that changes its height moves it. */
    void place() {
        if (streamBlur != null) {
            panel.invalidate();
            return;
        }
        if (blur == null) return;
        panel.getLocationOnScreen(at);
        blur.cover(at[0], at[1], panel.getWidth(), panel.getHeight());
    }

    private void removeBlur() {
        detachPreDraw();
        if (blur == null) return;
        MenuBlurWindow open = blur;
        blur = null;
        open.close();
    }

    private void stopListening() {
        if (!listening) return;
        listening = false;
        if (signals != null) signals.unlisten();
    }

    /** Removes the blur window / stops stream blur worker and stops listening: closed Control Center carries nothing. */
    void close() {
        stopListening();
        removeBlur();
        if (streamBlur != null) {
            streamBlur.stop();
            streamBlur = null;
        }
        glass.setStreamBlur(null, null);
        signals = null;
        kind = null;
    }

    /** The system's own signals. Everything it registers in {@link #listen} is gone after {@link #unlisten}. */
    static final class SystemSignals implements Signals {
        private final Activity owner;
        private final PowerManager power;
        private Consumer<Boolean> blurListener;
        private BroadcastReceiver saver;
        private PowerManager.OnThermalStatusChangedListener thermal;
        // What the system's listener last said; null before it spoke.
        private Boolean blurOn;

        SystemSignals(Activity owner) {
            this.owner = owner;
            power = (PowerManager) owner.getApplicationContext().getSystemService(Context.POWER_SERVICE);
        }

        @Override
        public boolean blurEnabled() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false;
            if (MenuBlurWindow.enabledForTest != null) return MenuBlurWindow.enabledForTest;
            return blurOn != null ? blurOn : MenuBlurWindow.systemSwitch(owner);
        }

        @Override
        public boolean powerSave() {
            return power != null && power.isPowerSaveMode();
        }

        @Override
        public boolean thermalSevere() {
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && power != null
                    && power.getCurrentThermalStatus() >= PowerManager.THERMAL_STATUS_SEVERE;
        }

        @Override
        public void listen(Runnable changed) {
            unlisten();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                blurListener = on -> {
                    blurOn = on;
                    changed.run();
                };
                owner.getWindowManager().addCrossWindowBlurEnabledListener(blurListener);
            }
            saver = new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    changed.run();
                }
            };
            ContextCompat.registerReceiver(owner, saver, new IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                    ContextCompat.RECEIVER_NOT_EXPORTED);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && power != null) {
                thermal = status -> owner.runOnUiThread(changed);
                power.addThermalStatusListener(thermal);
            }
        }

        @Override
        public void unlisten() {
            if (blurListener != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                owner.getWindowManager().removeCrossWindowBlurEnabledListener(blurListener);
            }
            blurListener = null;
            blurOn = null;
            if (saver != null) {
                try {
                    owner.unregisterReceiver(saver);
                } catch (IllegalArgumentException ignored) {
                    // The activity already dropped its receivers while it went.
                }
                saver = null;
            }
            if (thermal != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && power != null) {
                power.removeThermalStatusListener(thermal);
            }
            thermal = null;
        }
    }

    /**
     * The Control Center's panel: Obsidian Night in every theme. Over a blur the see-through fill, baked the near-opaque
     * one, both under a rim lit from above; under high contrast solid black inside a 2 dp rim. Its colours are the
     * {@code surface.controlCenter.*} tokens, never the theme's.
     */
    static final class Glass extends Drawable {
        private int blurredFill, bakedFill, solidFill, rimTop, solidRim;
        private float rimWidth, solidRimWidth;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();
        private float[] radii = new float[8];
        private String kind = ControlCenterModel.BAKED;
        private StreamPanelBlur streamBlur;
        private View hostView;
        private Context lastContext;

        Glass(Context context) {
            rim.setStyle(Paint.Style.STROKE);
            refreshAppearance(context);
        }

        void setStreamBlur(StreamPanelBlur streamBlur, View hostView) {
            if (this.streamBlur != null && this.hostView != null) {
                this.streamBlur.unregisterTarget(this.hostView);
            }
            this.streamBlur = streamBlur;
            this.hostView = hostView;
            if (this.streamBlur != null && this.hostView != null) {
                this.streamBlur.registerTarget(this.hostView);
            }
            invalidateSelf();
        }

        void refreshAppearance(Context context) {
            lastContext = context;
            android.content.res.Resources res = context.getResources();
            AppThemePalette palette = AppThemePalette.getCurrent(context);
            blurredFill = palette.getDialogSurfaceColor(true);
            int rawBaked = palette.getDialogSurfaceColor(false);
            bakedFill = android.graphics.Color.alpha(rawBaked) < 0xE0
                    ? androidx.core.graphics.ColorUtils.setAlphaComponent(rawBaked, 0xE6)
                    : rawBaked;
            solidFill = ContextCompat.getColor(context, R.color.nj_surface_control_center_solid_fill);
            rimTop = palette.getCardRimColor();
            solidRim = ContextCompat.getColor(context, R.color.nj_hc_color_rim);
            float density = res.getDisplayMetrics().density;
            rimWidth = com.limelight.utils.UiHelper.getCardOutlineWidthPx(context, 1.0f);
            solidRimWidth = 2 * density;
            onBoundsChange(getBounds());
            invalidateSelf();
        }

        /** The corners, as {@link Path#addRoundRect} takes them. */
        void setRadii(float[] radii) {
            this.radii = radii.clone();
            onBoundsChange(getBounds());
            invalidateSelf();
        }

        float[] radii() {
            return radii.clone();
        }

        /** The surface to draw: {@link ControlCenterModel#BLURRED}, {@code BAKED} or {@code SOLID}. */
        void show(String kind) {
            if (kind == null || kind.equals(this.kind)) return;
            this.kind = kind;
            onBoundsChange(getBounds());
            invalidateSelf();
        }

        String kind() {
            return kind;
        }

        int fillColor() {
            return ControlCenterModel.SOLID.equals(kind) ? solidFill
                    : ControlCenterModel.BLURRED.equals(kind) ? blurredFill : bakedFill;
        }

        /** The rim's width in pixels: 2 dp under high contrast. */
        float rimWidth() {
            return ControlCenterModel.SOLID.equals(kind) ? solidRimWidth : rimWidth;
        }

        int rimTopColor() {
            return ControlCenterModel.SOLID.equals(kind) ? solidRim : rimTop;
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            if (bounds.isEmpty()) return;
            rim.setStrokeWidth(rimWidth());
            rim.setColor(rimTopColor());
        }

        @Override
        public void draw(Canvas canvas) {
            rect.set(getBounds());
            if (streamBlur != null && lastContext != null) {
                streamBlur.drawBackdrop(canvas, hostView, lastContext, rect, radii, true,
                        ControlCenterModel.SOLID.equals(kind));
                return;
            }
            path.rewind();
            path.addRoundRect(rect, radii, Path.Direction.CW);
            fill.setColor(fillColor());
            canvas.drawPath(path, fill);
            float w = rimWidth();
            if (w > 0.1f) {
                float inset = w / 2f;
                rect.inset(inset, inset);
                float[] inner = new float[8];
                for (int i = 0; i < 8; i++) inner[i] = Math.max(0f, radii[i] - inset);
                path.rewind();
                path.addRoundRect(rect, inner, Path.Direction.CW);
                rim.setStrokeWidth(w);
                rim.setColor(rimTopColor());
                canvas.drawPath(path, rim);
            }
        }

        @Override
        public void getOutline(Outline outline) {
            StreamPanelBlur.applyOutline(outline, getBounds(), radii);
        }

        @Override
        public void setAlpha(int alpha) {
            fill.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter filter) {
            fill.setColorFilter(filter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
