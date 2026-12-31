package com.limelight.utils;

import android.app.Application;
import android.graphics.Bitmap;
import android.graphics.Color;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class HdrPixelCopyToneMapTest {

    @Test
    public void transferNoneLeavesPixelsUnchangedAcrossApiLevels() {
        int[] original = {
                0xFF000000,
                0x807C7C7C,
                0xFF595959,
                0xFF76648F,
                0xFFFFFFFF
        };
        for (int sdk : new int[] {31, 32, 33, 34, 35}) {
            int[] pixels = original.clone();
            HdrPixelCopyToneMap.correctPixels(pixels, pixels.length, HdrPixelCopyToneMap.TRANSFER_NONE, sdk);
            for (int i = 0; i < original.length; i++) {
                assertEquals("sdk=" + sdk + " idx=" + i, original[i], pixels[i]);
            }
        }
    }

    @Test
    public void api33PlusRestoresAospToneMapper13LuminanceAndPreservesAlpha() {
        for (int sdk : new int[] {33, 34, 35}) {
            for (int transfer : new int[] {HdrPixelCopyToneMap.TRANSFER_PQ, HdrPixelCopyToneMap.TRANSFER_HLG}) {
                int[] pixels = {
                        0x40000000, // pure black with alpha 0x40
                        0xFFFFFFFF, // peak white
                        0xB07C7C7C, // 203-nit BT.2408 diffuse white (124/255 after /1000) with alpha 0xB0
                        0xFF595959, // 100-nit grey (89/255)
                        0xFF353535, // 36-nit midtone (53/255)
                        0xFFBC7635  // saturated HDR orange (188, 118, 53)
                };
                HdrPixelCopyToneMap.correctPixels(pixels, pixels.length, transfer, sdk);

                assertEquals(0x40000000, pixels[0]);
                assertEquals(0xFFFFFFFF, pixels[1]);

                assertEquals(0xB0, Color.alpha(pixels[2]));
                int w203 = Color.red(pixels[2]);
                assertTrue("203-nit white should be 238..244, got " + w203, w203 >= 238 && w203 <= 244);
                assertEquals(w203, Color.green(pixels[2]));
                assertEquals(w203, Color.blue(pixels[2]));

                int g100 = Color.red(pixels[3]);
                assertTrue("100-nit grey should be 183..189, got " + g100, g100 >= 183 && g100 <= 189);
                assertEquals(g100, Color.green(pixels[3]));
                assertEquals(g100, Color.blue(pixels[3]));

                int g36 = Color.red(pixels[4]);
                assertTrue("36-nit midtone should be 114..120, got " + g36, g36 >= 114 && g36 <= 120);
                assertEquals(g36, Color.green(pixels[4]));
                assertEquals(g36, Color.blue(pixels[4]));

                int rO = Color.red(pixels[5]);
                int gO = Color.green(pixels[5]);
                int bO = Color.blue(pixels[5]);
                assertTrue("HDR orange must preserve R > G > B: (" + rO + "," + gO + "," + bO + ")",
                        rO > gO && gO > bO);
                assertTrue("HDR orange should stay orange, not clip G to yellow: G=" + gO, gO < 220);
            }
        }
    }

    @Test
    public void api33PlusIsMonotonicAcrossAllGreySteps() {
        int[] greys = new int[256];
        for (int i = 0; i < 256; i++) {
            greys[i] = Color.argb(255, i, i, i);
        }
        HdrPixelCopyToneMap.correctPixels(greys, greys.length, HdrPixelCopyToneMap.TRANSFER_PQ, 34);
        int prev = -1;
        for (int i = 0; i < 256; i++) {
            int cur = Color.red(greys[i]);
            assertTrue("non-monotonic at " + i + ": " + prev + " -> " + cur, cur >= prev);
            assertEquals(cur, Color.green(greys[i]));
            assertEquals(cur, Color.blue(greys[i]));
            prev = cur;
        }
    }

    @Test
    public void preApi33DecodesRawPqAndBt2020AndHlg() {
        for (int sdk : new int[] {31, 32}) {
            int[] pqPixels = {
                    0x55000000, // black with alpha 0x55
                    0xFFFFFFFF, // peak white
                    0xFF76648F, // raw PQ (118, 100, 143) BT.2020 violet test vector
                    0xCC949494  // 203-nit PQ white (148, 148, 148) with alpha 0xCC
            };
            HdrPixelCopyToneMap.correctPixels(pqPixels, pqPixels.length, HdrPixelCopyToneMap.TRANSFER_PQ, sdk);

            assertEquals(0x55000000, pqPixels[0]);
            assertEquals(0xFFFFFFFF, pqPixels[1]);

            int r = Color.red(pqPixels[2]);
            int g = Color.green(pqPixels[2]);
            int b = Color.blue(pqPixels[2]);
            assertTrue("PQ violet R expected 159±8, got " + r, Math.abs(r - 159) <= 8);
            assertTrue("PQ violet G expected 95±8, got " + g, Math.abs(g - 95) <= 8);
            assertTrue("PQ violet B expected 237±8, got " + b, Math.abs(b - 237) <= 8);

            assertEquals(0xCC, Color.alpha(pqPixels[3]));
            int w203 = Color.red(pqPixels[3]);
            assertTrue("PQ 203-nit white expected 238..244, got " + w203, w203 >= 238 && w203 <= 244);

            int[] hlgPixels = {0xFFBFBFBF}; // ~0.75 HLG diffuse white (191/255)
            HdrPixelCopyToneMap.correctPixels(hlgPixels, hlgPixels.length, HdrPixelCopyToneMap.TRANSFER_HLG, sdk);
            int hlgWhite = Color.red(hlgPixels[0]);
            assertTrue("HLG diffuse white expected 235..248, got " + hlgWhite, hlgWhite >= 235 && hlgWhite <= 248);
        }
    }

    @Test
    public void fastBoxBlurFusedOverloadBrightensHdrAndLeavesSdrUntouched() {
        Bitmap hdrBmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
        Bitmap sdrBmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
        hdrBmp.eraseColor(0xFF7C7C7C);
        sdrBmp.eraseColor(0xFF7C7C7C);
        int[] pix = new int[256];
        int[] tmp = new int[256];

        UiHelper.fastBoxBlur(hdrBmp, 2, pix, tmp, HdrPixelCopyToneMap.TRANSFER_PQ);
        UiHelper.fastBoxBlur(sdrBmp, 2, pix, tmp, HdrPixelCopyToneMap.TRANSFER_NONE);

        int hdrCenter = Color.red(hdrBmp.getPixel(8, 8));
        int sdrCenter = Color.red(sdrBmp.getPixel(8, 8));
        assertTrue("HDR blurred 124-grey should lift to 238..244, got " + hdrCenter,
                hdrCenter >= 238 && hdrCenter <= 244);
        assertEquals("SDR blurred 124-grey must stay 124", 124, sdrCenter);

        hdrBmp.recycle();
        sdrBmp.recycle();
    }
}
