package com.limelight.console;

import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;

import com.limelight.nativeapi.ConsoleSnapshot;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;

import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Finds what a game shows on its stage and hands it over: the PC's wide art; without that the cover, sharp at the end side and
 * blurred behind everything; without a cover the title's own tile. While wide art may still come the sharp cover waits a moment, so
 * it does not appear only to leave again.
 */
final class StagePicture {
    private static final long WAIT_FOR_WIDE_MS = 600;

    /** The game a picture is for. */
    static final class Subject {
        final String key;
        final String title;
        final String hostUuid;
        final int appId;
        final ConsoleSnapshot.Source source;

        Subject(String key, String title, String hostUuid, int appId, ConsoleSnapshot.Source source) {
            this.key = key;
            this.title = title;
            this.hostUuid = hostUuid;
            this.appId = appId;
            this.source = source;
        }

        static Subject of(HomeModel.GameCard card) {
            return new Subject(HomeAmbience.gameKey(card.hostUuid, card.appId, card.title), card.title, card.hostUuid, card.appId, card.source);
        }
    }

    private final GameStage stage;
    private final Supplier<CoverLoaders> covers;
    private final Function<String, ComputerDetails> hosts;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable giveUp = () -> {
        wideMayCome = false;
        find(true);
    };
    private Subject now;
    private CoverLoaders boundWith;
    /** The cover the stage was bound to; another one may be chosen while the game stays. */
    private String boundKey;
    private boolean artwork = true;
    private boolean wideMayCome;

    StagePicture(GameStage stage, Supplier<CoverLoaders> covers, Function<String, ComputerDetails> hosts) {
        this.stage = stage;
        this.covers = covers;
        this.hosts = hosts;
    }

    /** Home without its artwork (a setting): the plain canvas, and the cover beside the words. */
    void setArtwork(boolean artwork) {
        this.artwork = artwork;
    }

    void show(Subject next, boolean animate) {
        boolean same = now != null && now.key.equals(next.key) && now.source == next.source;
        now = next;
        if (!same) {
            main.removeCallbacks(giveUp);
            boundWith = null;
            wideMayCome = false;
        }
        find(animate);
    }

    /**
     * The page's first frame, before the PC and its library are read: the picture Home had, under the name {@link #find} gives it, so
     * nothing changes when the page knows the game.
     */
    void arrive(CoverGlide.Carried cover, String title) {
        com.limelight.ui.ArtFit.show(stage.coverImage(), cover.art);
        stage.coverText().setVisibility(android.view.View.GONE);
        boolean alwaysCover = com.limelight.ui.StageArt.isPortalFrostedBannerEnabled(stage.getContext());
        boolean chosen = com.limelight.grid.assets.ChosenPictures.isChosen(cover.artKey);
        boolean preferCover = alwaysCover || chosen;
        stage.showCover(cover.sharp || alwaysCover || chosen);
        if (!preferCover && cover.wide != null) stage.art().show(cover.key + ":wide", cover.wide, null, title, false);
        else stage.art().show(cover.key + ":" + cover.artKey + ":cover", null, cover.art, title, false);
    }

    /** A cover arrived, the PC answered, or the loaders exist now. */
    void refresh() {
        if (now != null) find(true);
    }

    void clear(boolean animate) {
        now = null;
        stage.launchArt = null;
        main.removeCallbacks(giveUp);
        stage.art().clear(animate);
        stage.showCover(false);
    }

    void destroy() {
        now = null;
        stage.launchArt = null;
        main.removeCallbacks(giveUp);
    }

    private void find(boolean animate) {
        Subject game = now;
        CoverLoaders loaders = covers.get();
        if (game == null) return;
        ComputerDetails pc = hosts.apply(game.hostUuid);
        NvApp app = CoverLoaders.appOf(game.title, game.appId, game.source);
        ComputerDetails host = game.appId == 0 || loaders == null ? null : loaders.coverHost(pc, app, game.source);
        String artKey = loaders == null ? null : loaders.artKey(host, app);
        boolean alwaysCover = com.limelight.ui.StageArt.isPortalFrostedBannerEnabled(stage.getContext());
        boolean chosen = com.limelight.grid.assets.ChosenPictures.isChosen(artKey);
        boolean ownTile = com.limelight.grid.assets.ChosenPictures.isOwnTile(artKey);
        if (boundWith != loaders || loaders == null || !Objects.equals(boundKey, artKey)) {
            boundWith = loaders;
            boundKey = artKey;
            if (loaders == null || game.appId == 0) {
                stage.coverImage().setImageDrawable(null);
                stage.coverText().setText(game.title);
                stage.coverText().setVisibility(android.view.View.VISIBLE);
            } else {
                loaders.bind(host, app, stage.coverImage(), stage.coverText());
            }
            if (loaders != null && artwork && !chosen) askForWide(game, loaders, pc, app);
        }
        Bitmap wide = loaders == null || !artwork || chosen ? null : loaders.heroArt().peek(pc, app, game.source);
        Bitmap cover = loaders == null || ownTile || (!alwaysCover && !chosen && wide != null) ? null : loaders.peek(host, app);
        Bitmap current = (alwaysCover || chosen) ? (cover != null ? cover : wide) : (wide != null ? wide : cover);
        stage.launchArt = current == null ? null : new GameLaunchArt(game, current);
        stage.showCover(alwaysCover || chosen || (wide == null && !wideMayCome));
        if (!artwork) {
            stage.art().clear(animate);
            return;
        }
        if (ownTile) {
            stage.art().show("tile:" + game.title, null, null, game.title, animate);
            return;
        }
        if (alwaysCover || chosen) {
            if (cover != null) {
                String coverKey = loaders.coverStageKey(host, app);
                stage.art().show(game.key + ":" + coverKey + ":cover", null, cover, game.title, animate);
            } else if (loaders == null || loaders.lacksArt(host, app)) {
                if (!chosen && wide != null) stage.art().show(game.key + ":wide", wide, null, game.title, animate);
                else stage.art().show("tile:" + game.title, null, null, game.title, animate);
            } else {
                // Still loading: another game's picture does not stay behind this one's name.
                stage.art().clear(animate);
            }
            return;
        }
        if (wide != null) {
            stage.art().show(game.key + ":wide", wide, null, game.title, animate);
            return;
        }
        if (cover != null) {
            String coverKey = loaders.coverStageKey(host, app);
            stage.art().show(game.key + ":" + coverKey + ":cover", null, cover, game.title, animate);
        } else if (loaders == null || loaders.lacksArt(host, app)) {
            stage.art().show("tile:" + game.title, null, null, game.title, animate);
        } else {
            // Still loading: another game's picture does not stay behind this one's name.
            stage.art().clear(animate);
        }
    }

    private void askForWide(Subject game, CoverLoaders loaders, ComputerDetails pc, NvApp app) {
        wideMayCome = loaders.heroArt().peek(pc, app, game.source) == null && loaders.heroArt().mayHave(pc, app, game.source);
        if (!wideMayCome) return;
        main.removeCallbacks(giveUp);
        main.postDelayed(giveUp, WAIT_FOR_WIDE_MS);
        loaders.heroArt().load(pc, app, game.source, ready -> {
            if (now == null || !now.key.equals(game.key)) return;
            main.removeCallbacks(giveUp);
            wideMayCome = false;
            find(true);
        });
    }
}
