package com.limelight.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.limelight.R;
import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.utils.HdrPixelCopyToneMap;
import com.limelight.utils.UiHelper;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Shared single-pass off-UI-thread {@link PixelCopy} / {@link TextureView} live stream blur helper
 * used by {@link PortalQuickMenu}, {@link ControlCenterDock}, and {@link ActionSheet} over live streams.
 *
 * <p>Uses triple-buffered ARGB_8888 bitmaps processed on a dedicated worker {@link HandlerThread}
 * with {@link UiHelper#fastBoxBlur}, applies {@code blurSaturationPercent} via {@link ColorMatrix},
 * supports arbitrary 8-float per-corner radii, scales rim strokes by {@code cardOutlineThicknessPercent},
 * and falls back cleanly to a matte/opaque palette surface under battery saver, 0% blur, 100% tint,
 * high contrast, or Robolectric.
 */
final class StreamPanelBlur {
    private static final long IDLE_CAPTURE_INTERVAL_MS = 25L;
    private static final long ACTIVE_CAPTURE_INTERVAL_MS = 16L;

    private final Activity activity;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private HandlerThread workerThread;
    private Handler workerHandler;
    private final List<WeakReference<View>> targetViews = new ArrayList<>();
    private final int[] surfaceLoc = new int[2];
    private final int[] drawViewLoc = new int[2];
    private final Bitmap[] buffers = new Bitmap[3];
    private int[] scratchPix;
    private int[] scratchTmp;

    private int writeIndex = 0;
    private volatile Bitmap readyBitmap = null;
    private volatile int surfaceScreenLeft = 0;
    private volatile int surfaceScreenTop = 0;
    private volatile int surfaceWidth = 0;
    private volatile int surfaceHeight = 0;

    private volatile boolean running = false;
    private volatile boolean inFlight = false;
    private volatile boolean animating = false;
    private volatile boolean batterySaver = false;
    private volatile boolean hasSeenNonBlackFrame = false;
    private volatile int consecutiveFailures = 0;
    private volatile int blurPct;
    private volatile int blurRadius;
    private volatile int blurSaturationPct;
    private volatile int captureLongEdge;

    private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clipPath = new Path();
    private final Path rimPath = new Path();
    private final RectF boundsRect = new RectF();
    private final Rect srcRect = new Rect();
    private final RectF dstRect = new RectF();
    private final float[] innerRadii = new float[8];

    private final Runnable invalidateTargetsRunnable = () -> {
        for (int i = targetViews.size() - 1; i >= 0; i--) {
            View v = targetViews.get(i).get();
            if (v == null) {
                targetViews.remove(i);
            } else if (v.getVisibility() == View.VISIBLE) {
                v.invalidate();
            }
        }
    };

    private final Runnable captureTick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            requestFrameCapture();
            long interval = animating ? ACTIVE_CAPTURE_INTERVAL_MS : IDLE_CAPTURE_INTERVAL_MS;
            mainHandler.postDelayed(this, interval);
        }
    };

    StreamPanelBlur(@NonNull Activity activity) {
        this.activity = activity;
        rimPaint.setStyle(Paint.Style.STROKE);
        recomputeFromPrefs();
    }

    void recomputeFromPrefs() {
        AppThemePalette palette = AppThemePalette.getCurrent(activity);
        PreferenceConfiguration cfg = PreferenceConfiguration.readPreferences(activity);
        int rawBlurPct = Math.max(0, Math.min(2000, cfg.blurAmountPercent));
        this.blurSaturationPct = Math.max(0, Math.min(500, cfg.blurSaturationPercent));
        this.batterySaver = PreferenceConfiguration.isUiBatterySaverEffective(activity);
        boolean highContrast = AppTheme.isHighContrast(activity);
        if (PortalBackgroundHelper.isRobolectric()
                || highContrast
                || batterySaver
                || rawBlurPct <= 0
                || palette.getEffectiveTintAmount() >= 100) {
            this.blurPct = 0;
            this.blurRadius = 0;
            this.captureLongEdge = 160;
        } else {
            this.blurPct = rawBlurPct;
            this.blurRadius = Math.max(1, Math.min(18, Math.round(5f * (rawBlurPct / 100f))));
            this.captureLongEdge = chooseCaptureLongEdge(rawBlurPct);
        }
        applySaturationFilter();
    }

    private void applySaturationFilter() {
        int satPct = blurSaturationPct;
        if (satPct != 100) {
            ColorMatrix cm = new ColorMatrix();
            cm.setSaturation(satPct / 100f);
            bmpPaint.setColorFilter(new ColorMatrixColorFilter(cm));
        } else {
            bmpPaint.setColorFilter(null);
        }
    }

    private static int chooseCaptureLongEdge(int blurPct) {
        if (blurPct <= 35) return 280;
        if (blurPct <= 85) return 220;
        if (blurPct <= 140) return 160;
        return 120;
    }

    static int windowBlurRadiusPx(@NonNull Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return 0;
        if (!AppThemePalette.isLiveBlurEffective(context)
                || PreferenceConfiguration.isUiBatterySaverEffective(context)
                || AppTheme.isHighContrast(context)) {
            return 0;
        }
        int rawBlurPct = Math.max(0, Math.min(2000, PreferenceConfiguration.readPreferences(context).blurAmountPercent));
        if (rawBlurPct <= 0) return 0;
        return Math.max(1, Math.min(180, Math.round(UiHelper.dpToPx(context, Math.min(64f, 28f * (rawBlurPct / 100f))))));
    }

    boolean isBlurActive() {
        return !PortalBackgroundHelper.isRobolectric()
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
                && blurRadius > 0;
    }

    boolean isBatterySaver() {
        return batterySaver;
    }

    int getBlurPct() {
        return blurPct;
    }

    int getBlurSaturationPct() {
        return blurSaturationPct;
    }

    void setAnimating(boolean animating) {
        this.animating = animating;
    }

    void onBatterySaverChanged() {
        recomputeFromPrefs();
        if (!isBlurActive()) {
            stop();
        } else if (!running) {
            start();
        }
        mainHandler.post(invalidateTargetsRunnable);
    }

    void onGeometryChanged() {
        if (running && !inFlight) {
            mainHandler.removeCallbacks(captureTick);
            mainHandler.post(captureTick);
        }
        mainHandler.post(invalidateTargetsRunnable);
    }

    void registerTarget(@Nullable View view) {
        if (view == null) return;
        for (int i = targetViews.size() - 1; i >= 0; i--) {
            View existing = targetViews.get(i).get();
            if (existing == null) {
                targetViews.remove(i);
            } else if (existing == view) {
                return;
            }
        }
        targetViews.add(new WeakReference<>(view));
    }

    void unregisterTarget(@Nullable View view) {
        if (view == null) return;
        for (int i = targetViews.size() - 1; i >= 0; i--) {
            View existing = targetViews.get(i).get();
            if (existing == null || existing == view) {
                targetViews.remove(i);
            }
        }
    }

    void start() {
        if (PortalBackgroundHelper.isRobolectric()
                || Build.VERSION.SDK_INT < Build.VERSION_CODES.N
                || running
                || blurRadius <= 0) {
            return;
        }
        running = true;
        hasSeenNonBlackFrame = false;
        consecutiveFailures = 0;
        workerThread = new HandlerThread("StreamPanelBlurThread");
        workerThread.start();
        workerHandler = new Handler(workerThread.getLooper());
        mainHandler.removeCallbacks(captureTick);
        mainHandler.post(captureTick);
    }

    void stop() {
        running = false;
        inFlight = false;
        animating = false;
        hasSeenNonBlackFrame = false;
        consecutiveFailures = 0;
        mainHandler.removeCallbacks(captureTick);
        mainHandler.removeCallbacks(invalidateTargetsRunnable);
        if (workerHandler != null) {
            workerHandler.removeCallbacksAndMessages(null);
            workerHandler = null;
        }
        if (workerThread != null) {
            workerThread.quitSafely();
            workerThread = null;
        }
        readyBitmap = null;
        scratchPix = null;
        scratchTmp = null;
    }

    @Nullable Bitmap getReadyBitmap() { return readyBitmap; }
    int getSurfaceScreenLeft() { return surfaceScreenLeft; }
    int getSurfaceScreenTop() { return surfaceScreenTop; }
    int getSurfaceWidth() { return surfaceWidth; }
    int getSurfaceHeight() { return surfaceHeight; }

    /**
     * Draws a screen-aligned cropped live-blur backdrop inside {@code bounds} using 8-float {@code radii},
     * followed by the active {@link AppThemePalette} tint (or matte/solid fallback) and rim stroke.
     *
     * @param dialogSurface true for Control Center / ActionSheet popupTint, false for Quick Menu surface tint.
     * @param solid         true for high-contrast solid black + 2dp rim.
     */
    boolean drawBackdrop(@NonNull Canvas canvas, @Nullable View hostView, @NonNull Context context,
                         @NonNull RectF bounds, @NonNull float[] radii, boolean dialogSurface, boolean solid) {
        if (bounds.width() <= 0f || bounds.height() <= 0f) return false;
        AppThemePalette palette = AppThemePalette.getCurrent(context);
        boolean drewBlur = false;

        clipPath.rewind();
        clipPath.addRoundRect(bounds, radii, Path.Direction.CW);

        canvas.save();
        canvas.clipPath(clipPath);

        if (!solid && !PortalBackgroundHelper.isRobolectric() && hostView != null && hostView.isAttachedToWindow()) {
            Bitmap bmp = readyBitmap;
            int sw = surfaceWidth;
            int sh = surfaceHeight;
            if (bmp != null && !bmp.isRecycled() && sw > 0 && sh > 0) {
                hostView.getLocationOnScreen(drawViewLoc);
                int originL = surfaceScreenLeft;
                int originT = surfaceScreenTop;
                int bw = bmp.getWidth();
                int bh = bmp.getHeight();
                float scaleX = bw / (float) sw;
                float scaleY = bh / (float) sh;

                int srcL = Math.max(0, Math.min(bw - 1, Math.round((drawViewLoc[0] - originL) * scaleX)));
                int srcT = Math.max(0, Math.min(bh - 1, Math.round((drawViewLoc[1] - originT) * scaleY)));
                int srcR = Math.max(srcL + 1, Math.min(bw, Math.round((drawViewLoc[0] + bounds.width() - originL) * scaleX)));
                int srcB = Math.max(srcT + 1, Math.min(bh, Math.round((drawViewLoc[1] + bounds.height() - originT) * scaleY)));

                srcRect.set(srcL, srcT, srcR, srcB);
                canvas.drawBitmap(bmp, srcRect, bounds, bmpPaint);
                drewBlur = true;
            }
        }

        int fillColor;
        boolean useFrostedTint = drewBlur || blurPct <= 0 || (running && consecutiveFailures < 3);
        if (solid) {
            fillColor = ContextCompat.getColor(context, R.color.nj_surface_control_center_solid_fill);
        } else {
            boolean matteFallback = !drewBlur && batterySaver;
            if (matteFallback) {
                fillColor = (dialogSurface ? palette.popupTint : palette.surface) | 0xFF000000;
            } else if (dialogSurface) {
                fillColor = palette.getDialogSurfaceColor(useFrostedTint);
            } else {
                fillColor = palette.getQuickMenuCardTint(useFrostedTint);
            }
        }
        if ((fillColor >>> 24) > 0) {
            fillPaint.setColor(fillColor);
            canvas.drawRect(bounds, fillPaint);
        }
        canvas.restore();

        drawRim(canvas, context, palette, bounds, radii, solid);
        return drewBlur;
    }

    void drawTintOnly(@NonNull Canvas canvas, @NonNull Context context,
                      @NonNull RectF bounds, @NonNull float[] radii,
                      boolean dialogSurface, boolean solid) {
        if (bounds.width() <= 0f || bounds.height() <= 0f) return;
        AppThemePalette palette = AppThemePalette.getCurrent(context);
        int fillColor = solid
                ? ContextCompat.getColor(context, R.color.nj_surface_control_center_solid_fill)
                : (dialogSurface ? palette.getDialogSurfaceColor(true) : palette.getQuickMenuCardTint(true));
        if ((fillColor >>> 24) > 0) {
            clipPath.rewind();
            clipPath.addRoundRect(bounds, radii, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clipPath);
            fillPaint.setColor(fillColor);
            canvas.drawRect(bounds, fillPaint);
            canvas.restore();
        }
        drawRim(canvas, context, palette, bounds, radii, solid);
    }

    private void drawRim(@NonNull Canvas canvas, @NonNull Context context, @NonNull AppThemePalette palette,
                         @NonNull RectF bounds, @NonNull float[] radii, boolean solid) {
        float strokeW;
        int rimColor;
        if (solid) {
            strokeW = 2f * context.getResources().getDisplayMetrics().density;
            rimColor = ContextCompat.getColor(context, R.color.nj_hc_color_rim);
        } else {
            strokeW = UiHelper.getCardOutlineWidthPx(context, 1.15f);
            rimColor = palette.getCardRimColor();
        }
        if (strokeW > 0.1f && (rimColor >>> 24) > 0) {
            float inset = strokeW * 0.5f;
            dstRect.set(bounds.left + inset, bounds.top + inset, bounds.right - inset, bounds.bottom - inset);
            for (int i = 0; i < 8; i++) {
                innerRadii[i] = Math.max(0f, radii[i] - inset);
            }
            rimPath.rewind();
            rimPath.addRoundRect(dstRect, innerRadii, Path.Direction.CW);
            rimPaint.setStrokeWidth(strokeW);
            rimPaint.setColor(rimColor);
            canvas.drawPath(rimPath, rimPaint);
        }
    }

    static float[] uniformRadii(float r) {
        return new float[] { r, r, r, r, r, r, r, r };
    }

    static float[] topRadii(float r) {
        return new float[] { r, r, r, r, 0f, 0f, 0f, 0f };
    }

    static void applyOutline(@NonNull Outline outline, @NonNull Rect bounds, @NonNull float[] radii) {
        float r = radii[0];
        boolean squareBottom = radii[4] <= 0f && radii[5] <= 0f && radii[6] <= 0f && radii[7] <= 0f;
        outline.setRoundRect(
                bounds.left,
                bounds.top,
                bounds.right,
                bounds.bottom + (squareBottom ? Math.round(r) : 0),
                r);
    }

    private void requestFrameCapture() {
        if (PortalBackgroundHelper.isRobolectric()
                || Build.VERSION.SDK_INT < Build.VERSION_CODES.N
                || inFlight
                || activity == null
                || activity.isFinishing()) {
            return;
        }
        Handler bg = workerHandler;
        if (bg == null) return;

        SurfaceView surfaceView = UiHelper.findStreamSurfaceView(activity);
        TextureView textureView = (surfaceView == null)
                ? UiHelper.findStreamTextureView(activity) : null;
        boolean hasSurface = surfaceView != null && surfaceView.getWidth() > 0 && surfaceView.getHeight() > 0
                && surfaceView.getHolder().getSurface().isValid();
        boolean hasTexture = !hasSurface && textureView != null && textureView.isAvailable()
                && textureView.getWidth() > 0 && textureView.getHeight() > 0;
        if (!hasSurface && !hasTexture) return;

        final View videoView = hasSurface ? surfaceView : textureView;
        final int sw = Math.max(1, Math.round(videoView.getWidth() * videoView.getScaleX()));
        final int sh = Math.max(1, Math.round(videoView.getHeight() * videoView.getScaleY()));
        videoView.getLocationOnScreen(surfaceLoc);
        final int sl = surfaceLoc[0];
        final int st = surfaceLoc[1];

        int bw;
        int bh;
        if (sw >= sh) {
            bw = captureLongEdge;
            bh = Math.max(16, Math.round(captureLongEdge * (sh / (float) sw)));
        } else {
            bh = captureLongEdge;
            bw = Math.max(16, Math.round(captureLongEdge * (sw / (float) sh)));
        }

        if (buffers[0] == null || buffers[0].getWidth() != bw || buffers[0].getHeight() != bh) {
            for (int i = 0; i < buffers.length; i++) {
                buffers[i] = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            }
            readyBitmap = null;
        }
        final int neededPixels = bw * bh;
        if (scratchPix == null || scratchPix.length < neededPixels) {
            scratchPix = new int[neededPixels];
            scratchTmp = new int[neededPixels];
        }

        final int idx = writeIndex;
        final Bitmap target = buffers[idx];
        if (hasTexture) {
            inFlight = true;
            try {
                textureView.getBitmap(target);
                bg.post(() -> {
                    if (!running) {
                        inFlight = false;
                        return;
                    }
                    int radius = blurRadius;
                    if (radius > 0) {
                        UiHelper.fastBoxBlur(target, radius, scratchPix, scratchTmp);
                    }
                    surfaceScreenLeft = sl;
                    surfaceScreenTop = st;
                    surfaceWidth = sw;
                    surfaceHeight = sh;
                    readyBitmap = target;
                    consecutiveFailures = 0;
                    writeIndex = (idx + 1) % buffers.length;
                    inFlight = false;
                    mainHandler.post(invalidateTargetsRunnable);
                });
            } catch (Throwable ignored) {
                consecutiveFailures++;
                inFlight = false;
            }
            return;
        }

        final int hdrTransfer = HdrPixelCopyToneMap.resolveTransfer(activity);
        inFlight = true;
        try {
            PixelCopy.request(surfaceView, target, copyResult -> {
                if (!running || copyResult != PixelCopy.SUCCESS) {
                    if (running && copyResult != PixelCopy.SUCCESS) {
                        consecutiveFailures++;
                        if (consecutiveFailures == 3) {
                            mainHandler.post(invalidateTargetsRunnable);
                        }
                    }
                    inFlight = false;
                    return;
                }
                if (!hasSeenNonBlackFrame && isLikelyBlackFrame(target)) {
                    consecutiveFailures++;
                    if (consecutiveFailures == 3) {
                        mainHandler.post(invalidateTargetsRunnable);
                    }
                    inFlight = false;
                    return;
                }
                hasSeenNonBlackFrame = true;
                int radius = blurRadius;
                if (radius > 0) {
                    UiHelper.fastBoxBlur(target, radius, scratchPix, scratchTmp, hdrTransfer);
                } else if (hdrTransfer != HdrPixelCopyToneMap.TRANSFER_NONE) {
                    HdrPixelCopyToneMap.correctBitmap(target, hdrTransfer, scratchPix);
                }
                surfaceScreenLeft = sl;
                surfaceScreenTop = st;
                surfaceWidth = sw;
                surfaceHeight = sh;
                readyBitmap = target;
                consecutiveFailures = 0;
                writeIndex = (idx + 1) % buffers.length;
                inFlight = false;
                mainHandler.post(invalidateTargetsRunnable);
            }, bg);
        } catch (IllegalArgumentException | IllegalStateException e) {
            consecutiveFailures++;
            inFlight = false;
        }
    }

    /** Samples a 5x5 grid across {@code bmp} and returns true if every sampled pixel is RGB black. */
    static boolean isLikelyBlackFrame(@Nullable Bitmap bmp) {
        if (bmp == null || bmp.isRecycled()) return true;
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        if (w <= 0 || h <= 0) return true;
        for (int gy = 0; gy < 5; gy++) {
            int y = (int) ((gy + 0.5f) * h / 5f);
            if (y >= h) y = h - 1;
            for (int gx = 0; gx < 5; gx++) {
                int x = (int) ((gx + 0.5f) * w / 5f);
                if (x >= w) x = w - 1;
                if ((bmp.getPixel(x, y) & 0x00FFFFFF) != 0) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Drawable wrapper rendering {@link StreamPanelBlur} with arbitrary 8-float per-corner radii. */
    static final class BackdropDrawable extends Drawable {
        private final Context context;
        private final StreamPanelBlur blur;
        private final boolean dialogSurface;
        private final RectF rectF = new RectF();
        private float[] radii;
        private boolean windowBlurActive;
        private WeakReference<View> hostRef;

        BackdropDrawable(@NonNull Context context, @NonNull StreamPanelBlur blur,
                         @NonNull float[] radii, boolean dialogSurface) {
            this.context = context;
            this.blur = blur;
            this.dialogSurface = dialogSurface;
            this.radii = Arrays.copyOf(radii, 8);
        }

        void setWindowBlurActive(boolean active) {
            if (this.windowBlurActive == active) return;
            this.windowBlurActive = active;
            View host = hostRef != null ? hostRef.get() : null;
            if (host != null) {
                if (active) blur.unregisterTarget(host);
                else blur.registerTarget(host);
            }
            invalidateSelf();
        }

        void attachView(@Nullable View view) {
            View old = hostRef != null ? hostRef.get() : null;
            if (old != null && old != view) {
                blur.unregisterTarget(old);
            }
            hostRef = view == null ? null : new WeakReference<>(view);
            if (view != null && !windowBlurActive) {
                blur.registerTarget(view);
            }
        }

        void detach() {
            View old = hostRef != null ? hostRef.get() : null;
            if (old != null) {
                blur.unregisterTarget(old);
            }
            hostRef = null;
        }

        void setRadii(@NonNull float[] radii) {
            this.radii = Arrays.copyOf(radii, 8);
            invalidateSelf();
        }

        float[] radii() {
            return radii.clone();
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            rectF.set(b);
            if (windowBlurActive) {
                blur.drawTintOnly(canvas, context, rectF, radii, dialogSurface, AppTheme.isHighContrast(context));
                return;
            }
            View host = hostRef != null ? hostRef.get() : null;
            blur.drawBackdrop(canvas, host, context, rectF, radii, dialogSurface, AppTheme.isHighContrast(context));
        }

        @Override
        public void getOutline(@NonNull Outline outline) {
            applyOutline(outline, getBounds(), radii);
        }

        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(@Nullable ColorFilter filter) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** FrameLayout card drawing {@link StreamPanelBlur} behind its children with arbitrary 8-float radii. */
    static class CardLayout extends FrameLayout {
        private final StreamPanelBlur blur;
        private final boolean dialogSurface;
        private final RectF cardBounds = new RectF();
        private final Rect outlineRect = new Rect();
        private float[] radii;
        private boolean windowBlurActive;

        CardLayout(@NonNull Context context, @NonNull StreamPanelBlur blur,
                   float cornerRadius, boolean dialogSurface) {
            this(context, blur, uniformRadii(cornerRadius), dialogSurface);
        }

        CardLayout(@NonNull Context context, @NonNull StreamPanelBlur blur,
                   @NonNull float[] radii, boolean dialogSurface) {
            super(context);
            this.blur = blur;
            this.radii = Arrays.copyOf(radii, 8);
            this.dialogSurface = dialogSurface;
            setWillNotDraw(false);
            setClickable(true);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outlineRect.set(0, 0, view.getWidth(), view.getHeight());
                    applyOutline(outline, outlineRect, CardLayout.this.radii);
                }
            });
            setClipToOutline(true);
            blur.registerTarget(this);
        }

        void setWindowBlurActive(boolean active) {
            if (this.windowBlurActive == active) return;
            this.windowBlurActive = active;
            if (active) {
                blur.unregisterTarget(this);
            } else {
                blur.registerTarget(this);
            }
            invalidate();
        }

        void setRadii(@NonNull float[] radii) {
            this.radii = Arrays.copyOf(radii, 8);
            invalidateOutline();
            invalidate();
        }

        void refreshRimOutline() {
            invalidate();
        }

        @Override
        protected void onDetachedFromWindow() {
            blur.unregisterTarget(this);
            super.onDetachedFromWindow();
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (!windowBlurActive) {
                blur.registerTarget(this);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            cardBounds.set(0f, 0f, w, h);
            if (windowBlurActive) {
                blur.drawTintOnly(canvas, getContext(), cardBounds, radii, dialogSurface,
                        AppTheme.isHighContrast(getContext()));
                return;
            }
            blur.drawBackdrop(canvas, this, getContext(), cardBounds, radii, dialogSurface,
                    AppTheme.isHighContrast(getContext()));
        }
    }
}
