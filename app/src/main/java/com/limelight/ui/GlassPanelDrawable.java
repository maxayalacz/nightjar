package com.limelight.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

import androidx.core.content.res.ResourcesCompat;
import androidx.core.graphics.ColorUtils;

import com.limelight.R;

/**
 * The glass panel of a window of its own, a dialog or a sheet: the design's panel recipe over the page's canvas. There is no
 * backdrop to sample from another window, so the fill stands on the canvas, near-opaque, and the rim and sheen say glass.
 * Draws nothing per frame beyond its own three shapes: no blur, no layer.
 */
public final class GlassPanelDrawable extends Drawable {
    private GlassSpec spec;
    private float panelOpacity = -1f;
    private final float[] radii;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hairline = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shape = new Path();
    private final Path rimShape = new Path();
    // Set only for the stream menu, whose recipe can change while it is open.
    private Context menuContext;
    // Over a stream: the menu's recipes, or the HUD's.
    private boolean overStream;
    private int baseFill;
    /** The user's opacity for the fill, or below 0 for the recipe's own. */
    private float fillOpacity = -1f;

    private GlassPanelDrawable(Context context, float[] radii) {
        this.radii = radii;
        rim.setStyle(Paint.Style.STROKE);
        hairline.setStyle(Paint.Style.STROKE);
        hairline.setStrokeWidth(Math.max(1f, context.getResources().getDisplayMetrics().density * 0.5f));
        refreshTheme(context);
    }

    void refreshTheme(Context context) {
        this.panelContext = context;
        boolean day = isDay(context);
        spec = GlassSpec.of(context, "panel", AppTheme.isHighContrast(context) ? GlassTier.SOLID : GlassTier.BAKED, day);
        AppThemePalette palette = AppThemePalette.getCurrent(context);
        fill.setColor(palette.getDialogSurfaceColor(AppThemePalette.isLiveBlurEffective(context)));
        rim.setStrokeWidth(spec.rimWidth);
        hairline.setColor(spec.hairline);
        invalidateSelf();
    }

    private GlassPanelDrawable(Context context, float radius, boolean overBlur) {
        radii = new float[] {radius, radius, radius, radius, radius, radius, radius, radius};
        menuContext = context;
        overStream = true;
        useMenuRecipe(overBlur);
        rim.setStyle(Paint.Style.STROKE);
        hairline.setStyle(Paint.Style.STROKE);
    }

    private GlassPanelDrawable(Context context, float[] radii, GlassSpec spec) {
        this.panelContext = context;
        this.radii = radii;
        this.spec = spec;
        overStream = true;
        setFill(spec.fill);
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(spec.rimWidth);
        hairline.setStyle(Paint.Style.STROKE);
        hairline.setStrokeWidth(Math.max(1f, context.getResources().getDisplayMetrics().density * 0.5f));
        hairline.setColor(spec.hairline);
    }

    /**
     * What stays up over a stream while it plays: the statistics and the keyboards. See-through on every tier and never
     * over a blur, which would compose each stream frame on the GPU; high contrast is solid.
     */
    public static GlassPanelDrawable hud(Context context, float[] radii) {
        return new GlassPanelDrawable(context, radii, AppTheme.isHighContrast(context)
                ? GlassSpec.of(context, "menu", GlassTier.SOLID, false) : GlassSpec.hud(context));
    }

    /** A modal surface over the stream with no blur of its own, such as the controller editor's panel: the menu's near-opaque glass. */
    public static GlassPanelDrawable stream(Context context, float[] radii) {
        return new GlassPanelDrawable(context, radii, GlassSpec.of(context, "menu",
                AppTheme.isHighContrast(context) ? GlassTier.SOLID : GlassTier.BAKED, false));
    }

    /** Whether this is a surface over a stream rather than over a page. */
    boolean overStream() {
        return overStream;
    }

    /**
     * A user's opacity setting for the panel (0 to 1): the fill's own alpha, so 1 is opaque and the recipe's colour stays.
     * Only the fill: what stands on the panel keeps its own.
     */
    public void setFillOpacity(float opacity) {
        fillOpacity = Math.max(0f, Math.min(1f, opacity));
        setFill(baseFill);
        invalidateSelf();
    }

    private void setFill(int color) {
        baseFill = color;
        fill.setColor(fillOpacity < 0f ? color : ColorUtils.setAlphaComponent(color, Math.round(255 * fillOpacity)));
    }

    /**
     * The stream menu: night in every theme. Over a system blur it is the see-through window recipe, otherwise near-opaque over
     * the stream; high contrast is solid.
     */
    public static GlassPanelDrawable menu(Context context, boolean overBlur) {
        return new GlassPanelDrawable(context, context.getResources().getDimension(R.dimen.nj_radius_panel), overBlur);
    }

    /** The system turned its blur on or off while the menu is open. */
    void setOverBlur(boolean overBlur) {
        if (menuContext == null) return;
        useMenuRecipe(overBlur);
        onBoundsChange(getBounds());
        invalidateSelf();
    }

    private void useMenuRecipe(boolean overBlur) {
        boolean hc = AppTheme.isHighContrast(menuContext);
        spec = hc ? GlassSpec.of(menuContext, "menu", GlassTier.SOLID, false)
                : overBlur ? GlassSpec.menuWindow(menuContext) : GlassSpec.of(menuContext, "menu", GlassTier.BAKED, false);
        if (hc) {
            setFill(spec.fill);
        } else {
            AppThemePalette palette = AppThemePalette.getCurrent(menuContext);
            setFill(palette.getDialogSurfaceColor(overBlur || AppThemePalette.isLiveBlurEffective(menuContext)));
        }
        rim.setStrokeWidth(spec.rimWidth);
    }

    private float opacityScale = 1f;

    /** Scales panel opacity (0..1); high-contrast solid panels stay at full opacity. */
    public void setOpacityScale(float scale) {
        opacityScale = Math.max(0f, Math.min(1f, scale));
        int alpha = (spec != null && spec.solid) ? 255 : Math.round(255f * opacityScale);
        rim.setAlpha(alpha);
        if (spec == null || !spec.solid) {
            setAlpha(alpha);
        }
        invalidateSelf();
    }

    int rimAlpha() {
        return rim.getAlpha();
    }

    /** What the panel is filled with now. */
    int fillColor() {
        return fill.getColor();
    }

    /** All corners round: a dialog. */
    public static GlassPanelDrawable dialog(Context context) {
        float r = context.getResources().getDimension(R.dimen.nj_radius_panel);
        return new GlassPanelDrawable(context, new float[] {r, r, r, r, r, r, r, r});
    }

    /** The top corners round: a sheet along the bottom edge. */
    public static GlassPanelDrawable sheet(Context context) {
        float r = context.getResources().getDimension(R.dimen.nj_radius_sheet);
        return new GlassPanelDrawable(context, new float[] {r, r, r, r, 0, 0, 0, 0});
    }

    private static int canvas(Context context, AppTheme.Look look) {
        int id = isDay(context) ? R.color.nj_day_color_canvas : R.color.nj_color_canvas;
        return AppTheme.isOledBlack(context) ? 0xFF000000 : ResourcesCompat.getColor(context.getResources(), id, null);
    }

    /** By day only on a light theme: a stream stays night in every theme, and its dialogs with it. */
    static boolean isDay(Context context) {
        android.util.TypedValue light = new android.util.TypedValue();
        return AppTheme.look(context) == AppTheme.Look.DAY
                && context.getTheme().resolveAttribute(androidx.appcompat.R.attr.isLightTheme, light, true) && light.data != 0;
    }

    /** The material's fill, which is translucent over a backdrop, as it stands on a plain canvas. */
    static int fillOn(int canvas, int materialFill) {
        return ColorUtils.compositeColors(materialFill, canvas);
    }

    /**
     * How dark the page behind a centred dialog goes. A TV's night page goes deeper than under a sheet: the dialog stands in
     * the middle of a page seen from across the room, and the title and cards it covers must read as behind it, not cut.
     */
    public static float dialogBackdropDim(Context context) {
        boolean television = (context.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_TYPE_MASK)
                == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION;
        if (!television || isDay(context)) return backdropDim(context);
        return 1f - ResourcesCompat.getFloat(context.getResources(), R.dimen.nj_dialog_tv_backdrop_brightness);
    }

    /** How dark the page behind a dialog goes: from the design's backdrop brightness, barely by day. */
    public static float backdropDim(Context context) {
        return 1f - ResourcesCompat.getFloat(context.getResources(),
                isDay(context) ? R.dimen.nj_day_sheet_backdrop_brightness : R.dimen.nj_sheet_backdrop_brightness);
    }

    private Context panelContext;
    private boolean overCrossWindowBlur;
    private final Paint blurPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private boolean portalTickRegistered;

    /** Marks whether a live MenuBlurWindow is active behind this panel so fill uses frosted alpha. */
    void setOverCrossWindowBlur(boolean active) {
        if (overCrossWindowBlur == active) return;
        overCrossWindowBlur = active;
        Context ctx = panelContext != null ? panelContext : menuContext;
        if (ctx != null) {
            AppThemePalette palette = AppThemePalette.getCurrent(ctx);
            fill.setColor(palette.getDialogSurfaceColor(active || AppThemePalette.isLiveBlurEffective(ctx)));
        }
        invalidateSelf();
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        float inset = spec.rimWidth / 2f;
        shape.reset();
        shape.addRoundRect(new RectF(bounds), radii, Path.Direction.CW);
        float[] inner = new float[8];
        for (int i = 0; i < 8; i++) inner[i] = Math.max(0f, radii[i] - inset);
        rimShape.reset();
        rimShape.addRoundRect(new RectF(bounds.left + inset, bounds.top + inset, bounds.right - inset, bounds.bottom - inset),
                inner, Path.Direction.CW);
        rim.setShader(null);
    }

    private java.lang.ref.WeakReference<android.view.View> hostViewRef;
    private final int[] hostLoc = new int[2];
    private final int[] psvLoc = new int[2];
    private final Rect srcRect = new Rect();

    public void setHostView(android.view.View host) {
        this.hostViewRef = host == null ? null : new java.lang.ref.WeakReference<>(host);
    }

    @Override
    public void draw(Canvas canvas) {
        Context ctx = panelContext != null ? panelContext : menuContext;
        if (!overStream && !overCrossWindowBlur && ctx != null
                && AppThemePalette.isLiveBlurEffective(ctx) && !PortalBackgroundHelper.isRobolectric()) {
            android.app.Activity act = PortalBackgroundHelper.activityOf(ctx);
            PortalShaderView psv = PortalBackgroundHelper.getShaderView(act);
            if (psv != null && psv.getWidth() > 0 && psv.getHeight() > 0) {
                if (!portalTickRegistered) {
                    portalTickRegistered = true;
                    psv.registerFrostedDrawable(this);
                }
                android.graphics.Bitmap bmp = psv.getBlurredBitmap();
                if (bmp != null && !bmp.isRecycled()) {
                    int satPct = com.limelight.preferences.PreferenceConfiguration
                            .readPreferences(ctx).blurSaturationPercent;
                    android.graphics.ColorMatrix cm = new android.graphics.ColorMatrix();
                    cm.setSaturation(Math.max(0f, Math.min(3f, satPct / 100f)));
                    blurPaint.setColorFilter(new android.graphics.ColorMatrixColorFilter(cm));
                    Rect bounds = getBounds();
                    android.view.View host = hostViewRef != null ? hostViewRef.get() : null;
                    canvas.save();
                    canvas.clipPath(shape);
                    if (host != null && host.isAttachedToWindow()) {
                        host.getLocationOnScreen(hostLoc);
                        psv.getLocationOnScreen(psvLoc);
                        int relX = hostLoc[0] - psvLoc[0];
                        int relY = hostLoc[1] - psvLoc[1];
                        float sx = bmp.getWidth() / (float) psv.getWidth();
                        float sy = bmp.getHeight() / (float) psv.getHeight();
                        int sl = Math.max(0, Math.min(bmp.getWidth() - 1, Math.round(relX * sx)));
                        int st = Math.max(0, Math.min(bmp.getHeight() - 1, Math.round(relY * sy)));
                        int sr = Math.max(sl + 1, Math.min(bmp.getWidth(), Math.round((relX + bounds.width()) * sx)));
                        int sb = Math.max(st + 1, Math.min(bmp.getHeight(), Math.round((relY + bounds.height()) * sy)));
                        srcRect.set(sl, st, sr, sb);
                        canvas.drawBitmap(bmp, srcRect, bounds, blurPaint);
                    } else {
                        canvas.drawBitmap(bmp, null, bounds, blurPaint);
                    }
                    canvas.restore();
                }
            }
        }
        canvas.drawPath(shape, fill);
        if (spec.rimWidth > 0f) {
            rim.setShader(null);
            if (ctx != null) {
                rim.setColor(AppThemePalette.getCurrent(ctx).getCardRimColor());
            }
            rim.setStrokeWidth(spec.rimWidth);
            canvas.drawPath(rimShape, rim);
        }
    }

    /** The rim keeps a black panel apart from a black page. */
    float rimWidth() {
        return spec.rimWidth;
    }

    /** Its shape, so the window's shadow and any clip follow the corners. */
    @Override
    public void getOutline(Outline outline) {
        Rect bounds = getBounds();
        float radius = radii[0];
        // A sheet's square bottom edge lies below the window: a round rect is the one outline every Android can clip to.
        outline.setRoundRect(bounds.left, bounds.top, bounds.right, bounds.bottom + (radii[4] > 0f ? 0 : Math.round(radius)), radius);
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

    private void rim(float width, int color) {
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(width);
        rim.setColor(color);
    }

    public void setOpacity(float opacity) {
        panelOpacity = Math.max(0f, Math.min(1f, opacity));
        fill.setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(fill.getColor(), Math.round(255 * panelOpacity)));
        invalidateSelf();
    }

    public static GlassPanelDrawable menuOnPage(Context context) {
        float r = context.getResources().getDimension(R.dimen.nj_radius_panel);
        GlassPanelDrawable menu = new GlassPanelDrawable(context, new float[] {r, r, r, r, r, r, r, r});
        return menu;
    }
}
