/**
 * The colours the controller settings' pictures are drawn with, read from the theme once per change of it.
 */
package com.limelight.ui;

import android.content.Context;
import android.view.View;

import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.google.android.material.color.MaterialColors;
import com.limelight.R;

final class StudioInk {
    final boolean highContrast;
    final int ink, muted, moon, onMoon, rim, card, accent;

    StudioInk(View view) {
        Context context = view.getContext();
        highContrast = AppTheme.isHighContrast(context);
        AppThemePalette palette = AppThemePalette.getCurrent(context);
        ink = highContrast ? 0xFFFFFFFF : palette.getPrimaryTextColor();
        muted = highContrast ? 0xFFFFFFFF : palette.getSecondaryTextColor();
        moon = highContrast ? ContextCompat.getColor(context, R.color.nj_hc_color_moon) : palette.accent;
        int onAccent = ColorUtils.calculateLuminance(palette.accent) > 0.45 ? 0xFF0B0E14 : 0xFFFFFFFF;
        onMoon = ControllerStudioCardView.resolvePrimaryButtonInk(onAccent, moon);
        rim = highContrast ? ContextCompat.getColor(context, R.color.nj_hc_color_rim) : palette.getCardRimColor();
        card = highContrast ? 0xFF000000 : palette.getFrostedCardTint(0x66121826);
        accent = highContrast
                ? ControllerStudioCardView.resolveAccentInk(moon, card, ink, true)
                : palette.highlight;
    }

    static int faint(int color, int alpha) {
        return ColorUtils.setAlphaComponent(color, alpha);
    }

    /** A line or fill of the ink that recedes, except in high contrast, where nothing does. */
    int soft(int alpha) {
        return highContrast ? ink : faint(ink, alpha);
    }

    /** The fill behind a picture's shape. */
    int well() {
        return highContrast ? 0xFF000000 : faint(ink, 0x14);
    }

    /** What the game gets, as an area; high contrast draws outlines only. */
    int glow(int alpha) {
        return highContrast ? 0 : faint(moon, alpha);
    }
}
