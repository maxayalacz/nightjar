package com.limelight.utils;

import android.app.Activity;
import android.graphics.Bitmap;
import android.media.MediaFormat;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.limelight.Game;

/**
 * Corrects darkened {@link android.view.PixelCopy} readbacks from HDR {@link android.view.SurfaceView}
 * layers into SDR sRGB {@link Bitmap.Config#ARGB_8888} buffers.
 *
 * <p>On Android 13+ (API 33+), AOSP {@code Readback.cpp} runs {@code ToneMapper13} with a 1000-nit
 * display ceiling and divides linear light by {@code 1000.0} nits before encoding sRGB, pushing
 * 203-nit BT.2408 diffuse white down to code {@code ~124/255}. On API &lt; 33, raw BT.2020 PQ/HLG
 * code values are copied as if they were sRGB.
 *
 * <p>Uses precomputed static lookup tables with zero per-frame allocations.
 */
public final class HdrPixelCopyToneMap {
    public static final int TRANSFER_NONE = 0;
    public static final int TRANSFER_PQ = MediaFormat.COLOR_TRANSFER_ST2084;
    public static final int TRANSFER_HLG = MediaFormat.COLOR_TRANSFER_HLG;

    private static final float REF_WHITE_NITS = 203.0f;
    private static final float AOSP_TONEMAP_DISPLAY_MAX_NITS = 1000.0f;
    private static final float TONEMAP_GAIN = AOSP_TONEMAP_DISPLAY_MAX_NITS / REF_WHITE_NITS;
    private static final float SHOULDER_KNEE = 0.75f;
    private static final float SHOULDER_RANGE = 1.0f - SHOULDER_KNEE;
    private static final float SHOULDER_DMAX = TONEMAP_GAIN - SHOULDER_KNEE;

    private static final float[] SRGB_TO_LINEAR = new float[256];
    private static final int[] LINEAR_TO_SRGB = new int[4097];
    private static final float[] PQ_TO_NITS = new float[256];
    private static final float[] HLG_INV_OETF = new float[256];

    static {
        for (int i = 0; i < 256; i++) {
            double s = i / 255.0;
            SRGB_TO_LINEAR[i] = (float) (s <= 0.04045
                    ? s / 12.92
                    : Math.pow((s + 0.055) / 1.055, 2.4));
        }

        for (int i = 0; i <= 4096; i++) {
            double x = i / 4096.0;
            double s = x <= 0.0031308
                    ? 12.92 * x
                    : 1.055 * Math.pow(x, 1.0 / 2.4) - 0.055;
            LINEAR_TO_SRGB[i] = Math.max(0, Math.min(255, (int) Math.round(s * 255.0)));
        }

        final double m1 = 2610.0 / 16384.0;
        final double m2 = 2523.0 / 32.0;
        final double c1 = 3424.0 / 4096.0;
        final double c2 = 2413.0 / 128.0;
        final double c3 = 2392.0 / 128.0;
        PQ_TO_NITS[0] = 0f;
        for (int i = 1; i < 256; i++) {
            double v = i / 255.0;
            double vp = Math.pow(v, 1.0 / m2);
            double num = Math.max(vp - c1, 0.0);
            double den = c2 - c3 * vp;
            PQ_TO_NITS[i] = den > 0.0 ? (float) (10000.0 * Math.pow(num / den, 1.0 / m1)) : 0f;
        }

        final double a = 0.17883277;
        final double b = 0.28466892;
        final double c = 0.55991073;
        HLG_INV_OETF[0] = 0f;
        for (int i = 1; i < 256; i++) {
            double v = i / 255.0;
            HLG_INV_OETF[i] = (float) (v <= 0.5
                    ? (v * v) / 3.0
                    : (Math.exp((v - c) / a) + b) / 12.0);
        }
    }

    private HdrPixelCopyToneMap() { }

    /** Resolves the active HDR transfer on {@code activity}'s video surface, or {@link #TRANSFER_NONE}. */
    public static int resolveTransfer(@Nullable Activity activity) {
        return activity instanceof Game ? ((Game) activity).getActiveHdrSurfaceTransfer() : TRANSFER_NONE;
    }

    /** In-place HDR-to-SDR correction on packed ARGB pixels for the current Android API level. */
    public static void correctPixels(@NonNull int[] pixels, int length, int transfer) {
        correctPixels(pixels, length, transfer, Build.VERSION.SDK_INT);
    }

    /** In-place HDR-to-SDR correction on packed ARGB pixels for an explicit {@code sdkInt}. */
    public static void correctPixels(@NonNull int[] pixels, int length, int transfer, int sdkInt) {
        if ((transfer != TRANSFER_PQ && transfer != TRANSFER_HLG) || length <= 0) {
            return;
        }
        int n = Math.min(length, pixels.length);
        if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            for (int i = 0; i < n; i++) {
                int px = pixels[i];
                int a = px & 0xFF000000;
                float rLin = SRGB_TO_LINEAR[(px >>> 16) & 0xFF];
                float gLin = SRGB_TO_LINEAR[(px >>> 8) & 0xFF];
                float bLin = SRGB_TO_LINEAR[px & 0xFF];
                float maxLin = Math.max(rLin, Math.max(gLin, bLin));
                if (maxLin <= 0f) {
                    continue;
                }
                float y = applyShoulder(maxLin * TONEMAP_GAIN);
                float scale = y / maxLin;
                pixels[i] = a
                        | (linearToSrgbByte(rLin * scale) << 16)
                        | (linearToSrgbByte(gLin * scale) << 8)
                        | linearToSrgbByte(bLin * scale);
            }
            return;
        }

        final boolean isHlg = transfer == TRANSFER_HLG;
        for (int i = 0; i < n; i++) {
            int px = pixels[i];
            int a = px & 0xFF000000;
            int r8 = (px >>> 16) & 0xFF;
            int g8 = (px >>> 8) & 0xFF;
            int b8 = px & 0xFF;
            float r2020;
            float g2020;
            float b2020;
            if (isHlg) {
                float rE = HLG_INV_OETF[r8];
                float gE = HLG_INV_OETF[g8];
                float bE = HLG_INV_OETF[b8];
                float y2020 = 0.2627f * rE + 0.6780f * gE + 0.0593f * bE;
                float ootf = y2020 > 0f ? (float) (1000.0 * Math.pow(y2020, 0.2)) : 0f;
                r2020 = rE * ootf;
                g2020 = gE * ootf;
                b2020 = bE * ootf;
            } else {
                r2020 = PQ_TO_NITS[r8];
                g2020 = PQ_TO_NITS[g8];
                b2020 = PQ_TO_NITS[b8];
            }
            // ITU-R BT.2087 linear BT.2020 -> BT.709 / sRGB matrix.
            float r709 = Math.max(0f, 1.6604910f * r2020 - 0.5876411f * g2020 - 0.0728499f * b2020);
            float g709 = Math.max(0f, -0.1245505f * r2020 + 1.1328999f * g2020 - 0.0083494f * b2020);
            float b709 = Math.max(0f, -0.0181508f * r2020 - 0.1005789f * g2020 + 1.1187297f * b2020);
            float maxNits = Math.max(r709, Math.max(g709, b709));
            if (maxNits <= 0f) {
                pixels[i] = a;
                continue;
            }
            float y = applyShoulder(maxNits / REF_WHITE_NITS);
            float scale = y / maxNits;
            pixels[i] = a
                    | (linearToSrgbByte(r709 * scale) << 16)
                    | (linearToSrgbByte(g709 * scale) << 8)
                    | linearToSrgbByte(b709 * scale);
        }
    }

    /** In-place HDR-to-SDR correction on {@code bitmap} using the current Android API level. */
    public static void correctBitmap(@Nullable Bitmap bitmap, int transfer, @Nullable int[] scratchPix) {
        correctBitmap(bitmap, transfer, scratchPix, Build.VERSION.SDK_INT);
    }

    /** In-place HDR-to-SDR correction on {@code bitmap} for an explicit {@code sdkInt}. */
    public static void correctBitmap(@Nullable Bitmap bitmap, int transfer, @Nullable int[] scratchPix, int sdkInt) {
        if (bitmap == null || bitmap.isRecycled() || (transfer != TRANSFER_PQ && transfer != TRANSFER_HLG)) {
            return;
        }
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        int n = w * h;
        if (n <= 0) {
            return;
        }
        int[] pix = (scratchPix != null && scratchPix.length >= n) ? scratchPix : new int[n];
        bitmap.getPixels(pix, 0, w, 0, 0, w, h);
        correctPixels(pix, n, transfer, sdkInt);
        bitmap.setPixels(pix, 0, w, 0, 0, w, h);
    }

    private static float applyShoulder(float x) {
        if (x <= 0f) return 0f;
        if (x <= SHOULDER_KNEE) return x;
        if (x >= TONEMAP_GAIN) return 1f;
        float d = x - SHOULDER_KNEE;
        return SHOULDER_KNEE + SHOULDER_RANGE * (d * (SHOULDER_DMAX + SHOULDER_RANGE))
                / (SHOULDER_DMAX * (d + SHOULDER_RANGE));
    }

    private static int linearToSrgbByte(float v) {
        if (v <= 0f) return 0;
        if (v >= 1f) return 255;
        return LINEAR_TO_SRGB[Math.round(v * 4096f)];
    }
}
