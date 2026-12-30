package com.limelight.console;

import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.graphics.Bitmap;

import com.limelight.ui.MotionTest;
import com.limelight.ui.StageArt;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class, qualifiers = "w960dp-h540dp-land-night-mdpi")
public class StagePictureFrostedTest {
    @Test
    public void frostedBannerAlwaysShowsSharpCoverEvenWhenWideArtExists() {
        ReflectionHelpers.callStaticMethod(StageArt.class, "setForcePortalBannerForTest",
                ClassParameter.from(Boolean.class, Boolean.TRUE));
        try (var controller = Robolectric.buildActivity(MotionTest.Screen.class).setup().visible()) {
            GameStage stage = new GameStage(controller.get());
            StagePicture picture = new StagePicture(stage, () -> null, uuid -> null);
            Bitmap cover = Bitmap.createBitmap(120, 180, Bitmap.Config.ARGB_8888);
            Bitmap wide = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888);
            CoverGlide.Carried carried = ReflectionHelpers.callConstructor(
                    CoverGlide.Carried.class,
                    ClassParameter.from(String.class, "host:1"),
                    ClassParameter.from(Bitmap.class, cover),
                    ClassParameter.from(android.graphics.RectF.class, new android.graphics.RectF(0, 0, 120, 180)),
                    ClassParameter.from(float.class, 12f),
                    ClassParameter.from(float.class, 1f),
                    ClassParameter.from(boolean.class, false),
                    ClassParameter.from(Bitmap.class, wide),
                    ClassParameter.from(String.class, "art1"));
            picture.arrive(carried, "Portal 2");
            assertTrue("sharp cover thumbnail must stay visible on frosted banner even with wide art",
                    stage.coverShown());
        } finally {
            ReflectionHelpers.callStaticMethod(StageArt.class, "setForcePortalBannerForTest",
                    ClassParameter.from(Boolean.class, null));
        }
    }
}
