package com.limelight.console;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Looper;

import com.limelight.grid.assets.ChosenPictures;
import com.limelight.nativeapi.ConsoleSnapshot;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;
import com.limelight.ui.MotionTest;
import com.limelight.ui.StageArt;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.time.Duration;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 34, application = Application.class, qualifiers = "w960dp-h540dp-land-night-mdpi")
public class StagePictureFrostedTest {
    @After
    public void tearDown() {
        ReflectionHelpers.callStaticMethod(StageArt.class, "setForcePortalBannerForTest",
                ClassParameter.from(Boolean.class, null));
        CoverLoaders.clearMemoryCache();
        HeroArtLoader.clearMemoryCache();
    }

    private static Bitmap plain(int w, int h, int color) {
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        bmp.eraseColor(color);
        return bmp;
    }

    private static void awaitLayer(GameStage stage, String expectedKey) throws Exception {
        for (int i = 0; i < 400; i++) {
            if (expectedKey.equals(stage.art().shown())
                    && ReflectionHelpers.getField(stage.art(), "now") != null) {
                return;
            }
            Thread.sleep(5);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(5));
        }
        assertEquals(expectedKey, stage.art().shown());
        assertNotNull("StageArt layer should finish baking", ReflectionHelpers.getField(stage.art(), "now"));
    }

    @Test
    public void frostedBannerAlwaysShowsSharpCoverEvenWhenWideArtExists() throws Exception {
        ReflectionHelpers.callStaticMethod(StageArt.class, "setForcePortalBannerForTest",
                ClassParameter.from(Boolean.class, Boolean.TRUE));
        try (var controller = Robolectric.buildActivity(MotionTest.Screen.class).setup().visible()) {
            GameStage stage = new GameStage(controller.get());
            StagePicture picture = new StagePicture(stage, () -> null, uuid -> null);
            Bitmap cover = plain(120, 180, Color.rgb(30, 210, 70));
            Bitmap wide = plain(640, 360, Color.rgb(220, 30, 30));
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
            String expectedKey = "host:1:art1:cover";
            awaitLayer(stage, expectedKey);
            int dominant = ReflectionHelpers.callInstanceMethod(stage.art(), "dominantColor");
            assertTrue("frosted banner dominant color must follow green cover, not red wide art, got " + Integer.toHexString(dominant),
                    Color.green(dominant) > Color.red(dominant) && Color.green(dominant) > Color.blue(dominant));
        }
    }

    private static ConsoleSnapshot.Source makeSource(String hostUuid, int appId, String title, String heroPath) {
        return ReflectionHelpers.callConstructor(
                ConsoleSnapshot.Source.class,
                ClassParameter.from(String.class, hostUuid),
                ClassParameter.from(String.class, "TestPC"),
                ClassParameter.from(int.class, appId),
                ClassParameter.from(String.class, "inst-" + appId),
                ClassParameter.from(String.class, title),
                ClassParameter.from(String.class, "game-" + appId),
                ClassParameter.from(boolean.class, false),
                ClassParameter.from(String.class, null),
                ClassParameter.from(String.class, null),
                ClassParameter.from(Boolean.class, Boolean.TRUE),
                ClassParameter.from(String.class, "uuid-" + appId),
                ClassParameter.from(boolean.class, false),
                ClassParameter.from(String.class, null),
                ClassParameter.from(String.class, null),
                ClassParameter.from(String.class, null),
                ClassParameter.from(boolean.class, true),
                ClassParameter.from(Long.class, null),
                ClassParameter.from(Integer.class, null),
                ClassParameter.from(Boolean.class, Boolean.TRUE),
                ClassParameter.from(java.util.List.class, java.util.Collections.emptyList()),
                ClassParameter.from(boolean.class, false),
                ClassParameter.from(String.class, heroPath),
                ClassParameter.from(String.class, null),
                ClassParameter.from(String.class, null));
    }

    @Test
    public void chosenPictureAndOwnTileOverrideWideArt() throws Exception {
        try (var controller = Robolectric.buildActivity(MotionTest.Screen.class).setup().visible()) {
            var appCtx = controller.get();
            ComputerDetails pc = new ComputerDetails();
            pc.uuid = "pc-stage-test";
            pc.name = "TestPC";
            pc.activeAddress = new ComputerDetails.AddressTuple("127.0.0.1", 47989);

            CoverLoaders loaders = new CoverLoaders(appCtx, "client-uid", LibraryActivity.COVER_WIDTH_DP);
            try {
                // 1) Custom chosen cover overrides wide hero art even when frosted banner is off.
                ConsoleSnapshot.Source src = makeSource(pc.uuid, 101, "Chosen Game", "hero/path");
                NvApp game = CoverLoaders.appOf("Chosen Game", 101, src);
                assertTrue(ChosenPictures.choose(appCtx, pc.uuid, game, new byte[] {1, 2, 3, 4}));
                String chosenKey = ChosenPictures.artKey(appCtx, pc.uuid, game);
                assertTrue(ChosenPictures.isChosen(chosenKey));
                assertFalse(ChosenPictures.isOwnTile(chosenKey));

                Bitmap wide = plain(640, 360, Color.rgb(230, 30, 30));
                Bitmap customCover = plain(120, 180, Color.rgb(30, 120, 240));
                com.limelight.grid.assets.ArtCache heroMem = ReflectionHelpers.getStaticField(HeroArtLoader.class, "MEMORY");
                heroMem.put(HeroArtLoader.keyOf(pc, game, src), wide);

                Object assetLoader = ReflectionHelpers.callInstanceMethod(loaders, "loader",
                        ClassParameter.from(ComputerDetails.class, pc));
                Object memLoader = ReflectionHelpers.getField(assetLoader, "memoryLoader");
                com.limelight.grid.assets.CachedAppAssetLoader.LoaderTuple tuple = ReflectionHelpers.callConstructor(
                        com.limelight.grid.assets.CachedAppAssetLoader.LoaderTuple.class,
                        ClassParameter.from(ComputerDetails.class, pc),
                        ClassParameter.from(NvApp.class, game),
                        ClassParameter.from(String.class, chosenKey));
                ReflectionHelpers.callInstanceMethod(memLoader, "populateCache",
                        ClassParameter.from(com.limelight.grid.assets.CachedAppAssetLoader.LoaderTuple.class, tuple),
                        ClassParameter.from(com.limelight.grid.assets.ScaledBitmap.class,
                                new com.limelight.grid.assets.ScaledBitmap(120, 180, customCover)));

                GameStage stage = new GameStage(appCtx);
                StagePicture picture = new StagePicture(stage, () -> loaders, uuid -> pc);
                StagePicture.Subject subject = new StagePicture.Subject("game:" + pc.uuid + ":101", "Chosen Game", pc.uuid, 101, src);
                picture.show(subject, false);
                String expectedKey = subject.key + ":" + chosenKey + ":cover";
                awaitLayer(stage, expectedKey);
                assertTrue("chosen picture must show sharp cover", stage.coverShown());
                int dominant = ReflectionHelpers.callInstanceMethod(stage.art(), "dominantColor");
                assertTrue("chosen cover must tint blue, not red wide art, got " + Integer.toHexString(dominant),
                        Color.blue(dominant) > Color.red(dominant));

                // 2) Choosing Nightjar's own tile overrides wide art and uses tile:<title>.
                assertTrue(ChosenPictures.choose(appCtx, pc.uuid, game, null));
                String ownTileKey = ChosenPictures.artKey(appCtx, pc.uuid, game);
                assertTrue(ChosenPictures.isOwnTile(ownTileKey));
                picture.refresh();
                assertEquals("tile:Chosen Game", stage.art().shown());

                ChosenPictures.automatic(appCtx, pc.uuid, game);
            } finally {
                loaders.release();
            }
        }
    }

    @Test
    public void infoCoverCacheSuppliesCoverAndDominantColorWhenHostIsNull() throws Exception {
        ReflectionHelpers.callStaticMethod(StageArt.class, "setForcePortalBannerForTest",
                ClassParameter.from(Boolean.class, Boolean.TRUE));
        try (var controller = Robolectric.buildActivity(MotionTest.Screen.class).setup().visible()) {
            var appCtx = controller.get();
            CoverLoaders loaders = new CoverLoaders(appCtx, "client-uid", LibraryActivity.COVER_WIDTH_DP);
            try {
                ConsoleSnapshot.Source src = makeSource("pc-info", 202, "Info Covered Game", null);
                NvApp game = CoverLoaders.appOf("Info Covered Game", 202, src);
                Bitmap infoCover = plain(120, 180, Color.rgb(180, 40, 220));
                CoverLoaders.putInfoCoverForTest(game, LibraryActivity.COVER_WIDTH_DP, infoCover);

                assertSame(infoCover, loaders.peek(null, game));
                assertFalse(loaders.lacksArt(null, game));
                String stageKey = loaders.coverStageKey(null, game);
                assertEquals("info:" + game.getAssetCacheKey() + "@" + LibraryActivity.COVER_WIDTH_DP, stageKey);

                GameStage stage = new GameStage(appCtx);
                StagePicture picture = new StagePicture(stage, () -> loaders, uuid -> null);
                StagePicture.Subject subject = new StagePicture.Subject("game:pc-info:202", "Info Covered Game", "pc-info", 202, src);
                picture.show(subject, false);
                String expectedKey = subject.key + ":" + stageKey + ":cover";
                awaitLayer(stage, expectedKey);
                int dominant = ReflectionHelpers.callInstanceMethod(stage.art(), "dominantColor");
                assertTrue("INFO_COVER_CACHE cover must tint purple/magenta, got " + Integer.toHexString(dominant),
                        Color.blue(dominant) > Color.green(dominant) && Color.red(dominant) > Color.green(dominant));
            } finally {
                loaders.release();
            }
        }
    }
}
