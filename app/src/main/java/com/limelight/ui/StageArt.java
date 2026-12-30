package com.limelight.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.ComposeShader;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.util.LruCache;
import android.view.View;
import android.view.animation.LinearInterpolator;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.core.graphics.ColorUtils;

import com.google.android.material.color.MaterialColors;
import com.limelight.R;
import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.utils.UiHelper;

import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * The stage's art and the scrims that keep the words on it readable over any picture (client/design/README.md, "The stage in
 * numbers"). Wide art fills the end side over a blurred copy of itself and fades into the canvas; a game with only a cover, or with no
 * art at all, gives the blurred layer alone. It has no frame and no edge.
 *
 * <p>When the Portal frosted banner is active on device (non-high-contrast), it renders a rounded frosted glass card tinted by the
 * game artwork's extracted dominant color over the live blurred Portal starfield.
 */
public final class StageArt extends View {
    /** The blur of the layer under the picture, and how far it reaches past the box so no edge of it shows. */
    private static final float BLUR_DP = 44f, OVERSCAN = .12f;
    private static final int THUMB = 96;
    private static final int DOMINANT_THUMB = 24;
    private static final float TILE_STRENGTH = .8f, DAY_STRENGTH = .62f;
    /** How far the art goes on under the stage of a wide window. */
    public static final int BELOW_DP = 64;
    /** The scrim behind the words of a wide window: flat to here, gone there, in parts of the width. */
    private static final float WORDS_FLAT = .38f, WORDS_GONE = .84f, WORDS_EDGE = 1.16f;
    private static final float[] SMOOTH = {1f, .957f, .844f, .684f, .5f, .316f, .156f, .043f, 0f};

    private static final Executor WORKER = worker();
    private static final LruCache<String, Bitmap> AMBIENTS = new LruCache<>(24);
    private static final LruCache<String, Integer> DOMINANT_COLORS = new LruCache<>(32);
    @Nullable private static Boolean sForcePortalBannerForTest;

    /** Whether the rounded dominant-color frosted glass banner replaces full-bleed canvas scrims. */
    public static boolean isPortalFrostedBannerEnabled(Context context) {
        return (!PortalBackgroundHelper.isRobolectric() || Boolean.TRUE.equals(sForcePortalBannerForTest))
                && !AppTheme.isHighContrast(context);
    }

    /** Test hook enabling/disabling the frosted banner mode under Robolectric. */
    static void setForcePortalBannerForTest(@Nullable Boolean force) {
        sForcePortalBannerForTest = force;
    }

    private static Executor worker() {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 1, 20, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), task -> {
            Thread thread = new Thread(task, "stage-art");
            thread.setDaemon(true);
            thread.setPriority(Thread.NORM_PRIORITY - 1);
            return thread;
        });
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    /** One game's picture: the blurred layer, dominant tint color, and the sharp one over it if the PC sent wide art. */
    private static final class Layer {
        final Bitmap ambient;
        final Bitmap picture;
        final int dominantColor;
        Shader masked;
        /** This game's finished stage from Android 10 on; null until it is drawn and after the box or its scrims changed. */
        Kept kept;

        Layer(Bitmap ambient, Bitmap picture, int dominantColor) {
            this.ambient = ambient;
            this.picture = picture;
            this.dominantColor = dominantColor;
        }
    }

    /** A game's art under its scrims, painted once and kept by the GPU. It goes with its {@link Layer}, and its memory with the last draw. */
    @RequiresApi(Build.VERSION_CODES.Q)
    private static final class Kept {
        private final RenderNode node = new RenderNode("stage-art");

        Kept(StageArt art, Layer layer, int w, int h) {
            node.setPosition(0, 0, w, h);
            node.setUseCompositingLayer(true, null);
            Canvas canvas = node.beginRecording(w, h);
            try {
                art.draw(canvas, layer, w, h, 1f);
                art.drawScrims(canvas, w, h);
            } finally {
                node.endRecording();
            }
        }

        static void draw(Canvas canvas, StageArt art, Layer layer, float alpha) {
            // The platform empties a kept drawing when its window stops or its view is hidden.
            if (layer.kept == null || !layer.kept.node.hasDisplayList()) layer.kept = new Kept(art, layer, art.getWidth(), art.getHeight());
            layer.kept.node.setAlpha(alpha);
            canvas.drawRenderNode(layer.kept.node);
        }
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final PageMetrics metrics;
    private final boolean phone;
    private final int canvasColor;
    private final boolean day;
    private final float words;
    private final float edge, underBar;
    private final Paint bitmap = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Paint sharp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Paint startScrim = new Paint(Paint.DITHER_FLAG);
    private final Paint topScrim = new Paint(Paint.DITHER_FLAG);
    private final Paint bottomScrim = new Paint(Paint.DITHER_FLAG);
    private final Rect from = new Rect();
    private final RectF to = new RectF();
    private final RectF cardRect = new RectF();
    private final RectF cardRimRect = new RectF();
    private final Path cardPath = new Path();
    private final Paint cardBlurPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint cardWashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cardRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int[] screenLoc = new int[2];
    private final Rect portalDst = new Rect();
    private Drawable portalTickListener;
    private float cardCornerRadius;
    private Layer now, before;
    private float shown = 1f;
    private ValueAnimator fade;
    private String wanted;
    private int topInset;
    private boolean bar = true;
    private float topReach;

    public StageArt(Context context) {
        this(context, null);
    }

    public StageArt(Context context, AttributeSet attrs) {
        super(context, attrs);
        metrics = PageMetrics.of(context);
        phone = metrics.phone();
        AppTheme.Look look = AppTheme.look(context);
        day = look == AppTheme.Look.DAY;
        boolean contrast = look == AppTheme.Look.HIGH_CONTRAST;
        canvasColor = MaterialColors.getColor(context, R.attr.glassCanvas, Color.BLACK) | 0xFF000000;
        words = wordsStrength(look);
        edge = contrast ? .96f : day ? .86f : .80f;
        underBar = contrast ? .90f : day ? .74f : .66f;
        cardRimPaint.setStyle(Paint.Style.STROKE);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setWillNotDraw(false);
    }

    /** Sets the rounded frosted card bounds in this view's coordinates. */
    public void setCardBounds(float left, float top, float right, float bottom, float cornerRadiusPx) {
        if (cardRect.left == left && cardRect.top == top && cardRect.right == right
                && cardRect.bottom == bottom && cardCornerRadius == cornerRadiusPx) {
            return;
        }
        cardRect.set(left, top, right, bottom);
        cardCornerRadius = Math.max(0f, cornerRadiusPx);
        cardPath.reset();
        if (!cardRect.isEmpty()) {
            cardPath.addRoundRect(cardRect, cardCornerRadius, cardCornerRadius, Path.Direction.CW);
        }
        invalidate();
    }

    /** Returns the current frosted banner card bounds (empty when not set). */
    public RectF cardBounds() {
        return new RectF(cardRect);
    }

    /** Refreshes active theme tint/rim styling. */
    public void refreshTheme() {
        invalidate();
    }

    /** Extracts a balanced dominant glass tint color from game artwork (safe on HARDWARE and software bitmaps). */
    static int extractDominantColor(@Nullable Bitmap source, int fallbackColor, boolean lightTheme) {
        if (source == null || source.isRecycled() || source.getWidth() <= 0 || source.getHeight() <= 0) {
            return fallbackColor | 0xFF000000;
        }
        Bitmap readable = source;
        Bitmap copied = null;
        Bitmap thumb = null;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    && source.getConfig() == Bitmap.Config.HARDWARE) {
                copied = source.copy(Bitmap.Config.ARGB_8888, false);
                if (copied == null) {
                    return fallbackColor | 0xFF000000;
                }
                readable = copied;
            }
            int w = Math.max(1, Math.min(DOMINANT_THUMB, readable.getWidth()));
            int h = Math.max(1, Math.min(DOMINANT_THUMB, readable.getHeight()));
            thumb = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Paint samplePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
            new Canvas(thumb).drawBitmap(
                    readable,
                    new Rect(0, 0, readable.getWidth(), readable.getHeight()),
                    new Rect(0, 0, w, h),
                    samplePaint);
            int[] pixels = new int[w * h];
            thumb.getPixels(pixels, 0, w, 0, 0, w, h);

            final int bins = 24;
            float[] binWeight = new float[bins];
            float[] binR = new float[bins];
            float[] binG = new float[bins];
            float[] binB = new float[bins];
            float totalWeight = 0f, sumR = 0f, sumG = 0f, sumB = 0f;
            float[] hsv = new float[3];

            for (int px : pixels) {
                if (Color.alpha(px) < 128) continue;
                int r = Color.red(px);
                int g = Color.green(px);
                int b = Color.blue(px);
                Color.RGBToHSV(r, g, b, hsv);
                float sat = hsv[1];
                float val = hsv[2];
                float chroma = sat * val;
                float wAll = 0.25f + 2.5f * chroma;
                totalWeight += wAll;
                sumR += r * wAll;
                sumG += g * wAll;
                sumB += b * wAll;

                if (sat >= 0.14f && val >= 0.12f) {
                    int bin = Math.min(bins - 1, Math.max(0, (int) (hsv[0] / (360f / bins))));
                    binWeight[bin] += wAll;
                    binR[bin] += r * wAll;
                    binG[bin] += g * wAll;
                    binB[bin] += b * wAll;
                }
            }

            int bestBin = -1;
            float bestW = 0f;
            for (int i = 0; i < bins; i++) {
                if (binWeight[i] > bestW) {
                    bestW = binWeight[i];
                    bestBin = i;
                }
            }

            int chosen;
            if (bestBin >= 0 && bestW > 0f) {
                chosen = Color.rgb(
                        Math.round(binR[bestBin] / bestW),
                        Math.round(binG[bestBin] / bestW),
                        Math.round(binB[bestBin] / bestW));
            } else if (totalWeight > 0f) {
                int avg = Color.rgb(
                        Math.round(sumR / totalWeight),
                        Math.round(sumG / totalWeight),
                        Math.round(sumB / totalWeight));
                chosen = ColorUtils.blendARGB(avg, fallbackColor | 0xFF000000, 0.25f);
            } else {
                chosen = fallbackColor | 0xFF000000;
            }

            Color.colorToHSV(chosen, hsv);
            hsv[1] = Math.min(hsv[1], 0.78f);
            if (lightTheme) {
                hsv[2] = Math.max(0.35f, Math.min(0.82f, hsv[2]));
            } else {
                hsv[2] = Math.max(0.28f, Math.min(0.76f, hsv[2]));
            }
            return Color.HSVToColor(hsv) | 0xFF000000;
        } catch (RuntimeException | OutOfMemoryError ignored) {
            return fallbackColor | 0xFF000000;
        } finally {
            if (thumb != null && !thumb.isRecycled()) {
                thumb.recycle();
            }
            if (copied != null && !copied.isRecycled()) {
                copied.recycle();
            }
        }
    }

    /** Returns the dominant color of the current layer (for tests and tint checks). */
    int dominantColor() {
        return now != null ? now.dominantColor : AppThemePalette.getCurrent(getContext()).surface;
    }

    private void ensurePortalLiveListener() {
        if (portalTickListener != null || PortalBackgroundHelper.isRobolectric()) return;
        android.app.Activity act = PortalBackgroundHelper.activityOf(getContext());
        PortalShaderView psv = PortalBackgroundHelper.getShaderView(act);
        if (psv == null) return;
        portalTickListener = new Drawable() {
            @Override public void draw(Canvas canvas) { }
            @Override public void setAlpha(int alpha) { }
            @Override public void setColorFilter(android.graphics.ColorFilter cf) { }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
            @Override public void invalidateSelf() { StageArt.this.postInvalidateOnAnimation(); }
        };
        psv.registerFrostedDrawable(portalTickListener);
    }

    /** How strongly the canvas covers the art behind the words: enough for 4.5:1 over a white picture at night, a black one by day. */
    static float wordsStrength(AppTheme.Look look) {
        return look == AppTheme.Look.HIGH_CONTRAST ? .94f : look == AppTheme.Look.DAY ? .84f : .74f;
    }

    /** The window's own top inset: the scrim behind the bar goes on above it. */
    public void setTopInset(int pixels) {
        if (topInset == pixels) return;
        topInset = pixels;
        shade(getWidth(), getHeight());
        invalidate();
    }

    /**
     * Whether the page has a bar over the art, as most do. Without one the picture reaches the window's edge, and only the top inset,
     * the status bar's clock, is shaded.
     */
    void setBar(boolean shown) {
        if (bar == shown) return;
        bar = shown;
        shade(getWidth(), getHeight());
        invalidate();
    }

    @Override
    public boolean hasOverlappingRendering() {
        return false;
    }

    /**
     * Shows a game's art. {@code key} names the picture: asked again with the same one it does nothing. With neither {@code wide}
     * nor {@code cover} the title's tile gives its hue.
     */
    public void show(String key, Bitmap wide, Bitmap cover, String title, boolean animate) {
        if (Objects.equals(wanted, key)) return;
        wanted = key;
        // The bake depends on the box's shape, which is the same for every window of a form, and on the look.
        String bakeKey = key + "|" + metrics.form + metrics.large + "|" + canvasColor + day;
        int fallbackTint = AppThemePalette.getCurrent(getContext()).accent;
        Bitmap ready = AMBIENTS.get(bakeKey);
        Integer cachedDom = DOMINANT_COLORS.get(bakeKey);
        if (ready != null && cachedDom != null) {
            swap(new Layer(ready, wide, cachedDom), animate);
            return;
        }
        boolean tile = wide == null && cover == null;
        Bitmap source = wide != null ? wide : cover != null ? cover : NoArtTile.ambientSource(getContext(), title);
        float strength = (day ? DAY_STRENGTH : 1f) * (tile ? TILE_STRENGTH : 1f);
        int[] size = thumb();
        float sigma = BLUR_DP * size[0] / boxWidthDp();
        boolean lightTheme = day;
        WORKER.execute(() -> {
            Bitmap baked;
            int dominant;
            Bitmap sw = null;
            try {
                Bitmap readable = source;
                if (source != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        && source.getConfig() == Bitmap.Config.HARDWARE) {
                    sw = source.copy(Bitmap.Config.ARGB_8888, false);
                    if (sw != null) readable = sw;
                }
                baked = ready != null ? ready : BackdropBlur.ambient(readable, canvasColor, size[0], size[1], sigma, strength);
                dominant = cachedDom != null ? cachedDom : extractDominantColor(readable, fallbackTint, lightTheme);
            } catch (RuntimeException | OutOfMemoryError e) {
                com.limelight.LimeLog.warning("No ambient for the stage: " + e);
                // The last game's picture must not stand behind this one's name.
                main.post(() -> {
                    if (key.equals(wanted)) swap(null, animate);
                });
                return;
            } finally {
                if (sw != null && sw != source && !sw.isRecycled()) {
                    sw.recycle();
                }
            }
            main.post(() -> {
                AMBIENTS.put(bakeKey, baked);
                DOMINANT_COLORS.put(bakeKey, dominant);
                if (key.equals(wanted)) swap(new Layer(baked, wide, dominant), animate);
            });
        });
    }

    /** The plain canvas: nothing to show, or the player turned Home's artwork off. */
    public void clear(boolean animate) {
        if (wanted == null && now == null) return;
        wanted = null;
        swap(null, animate);
    }

    /** What the view shows or is about to: for tests and for the page that asks twice. */
    public String shown() {
        return wanted;
    }

    boolean hasPicture() {
        return now != null && now.picture != null;
    }

    private float boxWidthDp() {
        return Math.max(1, getResources().getConfiguration().screenWidthDp);
    }

    private int[] thumb() {
        float height = phone ? metrics.stage : metrics.stage + BELOW_DP;
        float aspect = boxWidthDp() / height;
        return aspect >= 1f ? new int[] {THUMB, Math.max(8, Math.round(THUMB / aspect))}
                : new int[] {Math.max(8, Math.round(THUMB * aspect)), THUMB};
    }

    private void swap(Layer next, boolean animate) {
        if (fade != null) fade.cancel();
        boolean moves = animate && isShown() && Motion.canAnimate(getContext());
        before = moves ? now : null;
        now = next;
        shown = moves ? 0f : 1f;
        invalidate();
        if (!moves) return;
        fade = ValueAnimator.ofFloat(0f, 1f);
        fade.setDuration(getResources().getInteger(R.integer.nj_motion_ambient_ms));
        fade.setInterpolator(new LinearInterpolator());
        fade.addUpdateListener(value -> {
            shown = (float) value.getAnimatedValue();
            invalidate();
        });
        fade.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (fade != animation) return;
                fade = null;
                before = null;
                shown = 1f;
                invalidate();
            }
        });
        fade.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (fade != null) fade.cancel();
        fade = null;
        before = null;
        shown = 1f;
        portalTickListener = null;
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        if (now != null) now.masked = null;
        if (before != null) before.masked = null;
        shade(w, h);
    }

    private int veil(float alpha) {
        return ColorUtils.setAlphaComponent(canvasColor, Math.round(255 * Math.max(0f, Math.min(1f, alpha))));
    }

    /** The scrims, shaded once for each size. */
    private void shade(int w, int h) {
        if (now != null) now.kept = null;
        if (before != null) before.kept = null;
        if (w <= 0 || h <= 0) return;
        float inset = topInset;
        float[] at = !bar ? new float[] {0, 12, 24} : phone ? new float[] {0, 34, 72, 112} : new float[] {0, 48, 84, 118, 150};
        float[] alpha = !bar ? new float[] {underBar, .22f, 0f} : phone ? new float[] {edge, .62f, .22f, 0f}
                : new float[] {edge, underBar, .34f, .10f, 0f};
        topReach = inset + metrics.px(at[at.length - 1]);
        float[] stops = new float[at.length + 1];
        int[] colors = new int[at.length + 1];
        colors[0] = veil(bar ? edge : underBar);
        for (int i = 0; i < at.length; i++) {
            stops[i + 1] = (inset + metrics.px(at[i])) / topReach;
            colors[i + 1] = veil(alpha[i]);
        }
        topScrim.setShader(new LinearGradient(0, 0, 0, topReach, colors, stops, Shader.TileMode.CLAMP));

        float[] up = phone ? new float[] {0f, .14f, .28f, .44f} : new float[] {0f, .07f, .15f, .25f, .36f, .48f};
        float[] solid = phone ? new float[] {1f, .72f, .28f, 0f} : new float[] {1f, .95f, .76f, .42f, .14f, 0f};
        int[] ground = new int[up.length];
        for (int i = 0; i < up.length; i++) ground[i] = veil(solid[i]);
        bottomScrim.setShader(new LinearGradient(0, h, 0, 0, ground, up, Shader.TileMode.CLAMP));

        if (phone) return;
        int steps = SMOOTH.length;
        float[] across = new float[steps + 1];
        int[] side = new int[steps + 1];
        side[0] = veil(words * WORDS_EDGE);
        for (int i = 0; i < steps; i++) {
            across[i + 1] = WORDS_FLAT + (WORDS_GONE - WORDS_FLAT) * i / (steps - 1);
            side[i + 1] = veil(words * SMOOTH[i]);
        }
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        startScrim.setShader(new LinearGradient(rtl ? w : 0, 0, rtl ? 0 : w, 0, side, across, Shader.TileMode.CLAMP));
    }

    @Override
    public void onRtlPropertiesChanged(int layoutDirection) {
        super.onRtlPropertiesChanged(layoutDirection);
        if (now != null) now.masked = null;
        shade(getWidth(), getHeight());
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        if (isPortalFrostedBannerEnabled(getContext())) {
            drawFrostedCard(canvas);
            return;
        }
        if (now == null && before == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && canvas.isHardwareAccelerated()) {
            if (before != null) Kept.draw(canvas, this, before, 1f);
            if (now != null) Kept.draw(canvas, this, now, shown);
            else canvas.drawColor(veil(shown));
            return;
        }
        if (before != null) draw(canvas, before, w, h, 1f);
        if (now != null) draw(canvas, now, w, h, shown);
        // Fading out to the plain canvas: the old layer sinks into it.
        else canvas.drawColor(veil(shown));
        drawScrims(canvas, w, h);
    }

    private void drawFrostedCard(Canvas canvas) {
        if (cardRect.isEmpty()) return;
        Context ctx = getContext();
        AppThemePalette palette = AppThemePalette.getCurrent(ctx);
        int baseSurface = palette.surface | 0xFF000000;
        int tint;
        if (before != null && now != null) {
            tint = ColorUtils.blendARGB(before.dominantColor, now.dominantColor, shown);
        } else if (now != null) {
            tint = now.dominantColor;
        } else if (before != null) {
            tint = ColorUtils.blendARGB(before.dominantColor, baseSurface, shown);
        } else {
            tint = baseSurface;
        }

        int saved = canvas.save();
        canvas.clipPath(cardPath);

        boolean drewLiveBlur = false;
        if (AppThemePalette.isLiveBlurEffective(ctx) && !PortalBackgroundHelper.isRobolectric()) {
            android.app.Activity act = PortalBackgroundHelper.activityOf(ctx);
            PortalShaderView psv = PortalBackgroundHelper.getShaderView(act);
            if (psv != null) {
                ensurePortalLiveListener();
                Bitmap bmp = psv.getBlurredBitmap();
                if (bmp != null && !bmp.isRecycled()) {
                    getLocationOnScreen(screenLoc);
                    int screenW = getResources().getDisplayMetrics().widthPixels;
                    int screenH = getResources().getDisplayMetrics().heightPixels;
                    if (screenW > 0 && screenH > 0) {
                        int satPct = PreferenceConfiguration.readPreferences(ctx).blurSaturationPercent;
                        ColorMatrix cm = new ColorMatrix();
                        cm.setSaturation(Math.max(0f, Math.min(3f, satPct / 100f)));
                        cardBlurPaint.setColorFilter(new ColorMatrixColorFilter(cm));
                        portalDst.set(-screenLoc[0], -screenLoc[1], screenW - screenLoc[0], screenH - screenLoc[1]);
                        canvas.drawBitmap(bmp, null, portalDst, cardBlurPaint);
                        drewLiveBlur = true;
                    }
                }
            }
        }

        // Translucent dominant-color glass tint: deeper surface bias behind text side, richer artwork tint toward cover side.
        float tintPct = Math.max(0f, Math.min(100f, palette.getEffectiveTintAmount())) / 100f;
        float textAlpha = drewLiveBlur ? (0.48f + 0.30f * tintPct) : (0.76f + 0.18f * tintPct);
        float glowAlpha = drewLiveBlur ? (0.38f + 0.28f * tintPct) : (0.64f + 0.22f * tintPct);
        int textColor = AppThemePalette.withAlpha(ColorUtils.blendARGB(baseSurface, tint, 0.36f), textAlpha);
        int glowColor = AppThemePalette.withAlpha(ColorUtils.blendARGB(baseSurface, tint, 0.72f), glowAlpha);
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        cardWashPaint.setShader(new LinearGradient(
                rtl ? cardRect.right : cardRect.left, cardRect.top,
                rtl ? cardRect.left : cardRect.right, cardRect.bottom,
                textColor, glowColor, Shader.TileMode.CLAMP));
        canvas.drawRect(cardRect, cardWashPaint);
        cardWashPaint.setShader(null);
        canvas.restoreToCount(saved);

        // Flat uniform card rim following the active app theme (no specular highlights).
        float strokePx = UiHelper.getCardOutlineWidthPx(ctx, 1.15f);
        if (strokePx > 0f) {
            float half = strokePx * 0.5f;
            cardRimRect.set(cardRect.left + half, cardRect.top + half, cardRect.right - half, cardRect.bottom - half);
            cardRimPaint.setColor(palette.getCardRimColor());
            cardRimPaint.setStrokeWidth(strokePx);
            float rimRadius = Math.max(0f, cardCornerRadius - half);
            canvas.drawRoundRect(cardRimRect, rimRadius, rimRadius, cardRimPaint);
        }
    }

    private void drawScrims(Canvas canvas, int w, int h) {
        if (!phone) canvas.drawRect(0, 0, w, h, startScrim);
        if (bar || topInset > 0) canvas.drawRect(0, 0, w, Math.min(h, topReach), topScrim);
        canvas.drawRect(0, h * (phone ? .56f : .52f), w, h, bottomScrim);
    }

    private void draw(Canvas canvas, Layer layer, int w, int h, float alpha) {
        int a = Math.round(255 * alpha);
        if (a == 0) return;
        from.set(0, 0, layer.ambient.getWidth(), layer.ambient.getHeight());
        to.set(-w * OVERSCAN, -h * OVERSCAN, w * (1 + OVERSCAN), h * (1 + OVERSCAN));
        bitmap.setAlpha(a);
        int saved = canvas.save();
        canvas.clipRect(0, 0, w, h);
        canvas.drawBitmap(layer.ambient, from, to, bitmap);
        canvas.restoreToCount(saved);
        if (layer.picture == null || layer.picture.isRecycled()) return;
        if (layer.masked == null) layer.masked = masked(layer.picture, w, h);
        sharp.setShader(layer.masked);
        sharp.setAlpha(a);
        canvas.drawRect(pictureLeft(w, h), 0, pictureLeft(w, h) + pictureWidth(w, h), h, sharp);
    }

    /** On a wide window the picture stands at the end side: 80% of the width, or twice its own height if that is more. */
    private float pictureWidth(int w, int h) {
        return phone ? w : Math.min(w, Math.max(w * .8f, h * 2f));
    }

    private float pictureLeft(int w, int h) {
        return getLayoutDirection() == LAYOUT_DIRECTION_RTL ? 0 : w - pictureWidth(w, h);
    }

    /** The picture filling its place, cropped around its middle; on a wide window its start edge fades in over a third of it. */
    private Shader masked(Bitmap picture, int w, int h) {
        float width = pictureWidth(w, h), left = pictureLeft(w, h);
        float scale = Math.max(width / picture.getWidth(), (float) h / picture.getHeight());
        float x = phone ? .74f : .50f, y = phone ? .50f : .42f;
        Matrix place = new Matrix();
        place.setScale(scale, scale);
        place.postTranslate(left + (width - picture.getWidth() * scale) * x, (h - picture.getHeight() * scale) * y);
        BitmapShader art = new BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        art.setLocalMatrix(place);
        if (phone) return art;
        // Since Android 12 a ComposeShader leaves the paint's filter out, and art drawn larger than it is gets steps.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) art.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        float start = rtl ? left + width : left, full = rtl ? left + width * .66f : left + width * .34f;
        LinearGradient mask = new LinearGradient(start, 0, full, 0, 0x00FFFFFF, 0xFFFFFFFF, Shader.TileMode.CLAMP);
        return new ComposeShader(art, mask, PorterDuff.Mode.DST_IN);
    }
}
