package com.limelight.preferences;

import static org.junit.Assert.assertSame;

import android.app.Application;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import com.limelight.ui.ContentFrame;
import com.limelight.ui.GlassHost;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class SubPageBackdropTest {
    @Test
    public void findContentFrameWorksDirectlyAndWhenWrappedForFullBleedPortalBackdrop() {
        GlassHost directHost = new GlassHost(RuntimeEnvironment.getApplication(), null);
        ContentFrame directPage = new ContentFrame(RuntimeEnvironment.getApplication(), null);
        directHost.addView(directPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        assertSame(directPage, SubPage.findContentFrame(directHost));

        GlassHost wrappedHost = new GlassHost(RuntimeEnvironment.getApplication(), null);
        FrameLayout wrapper = new FrameLayout(RuntimeEnvironment.getApplication());
        wrapper.setTag("oneui_portal_wrapper");
        ContentFrame wrappedPage = new ContentFrame(RuntimeEnvironment.getApplication(), null);
        wrapper.addView(wrappedPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        wrappedHost.addView(wrapper, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        assertSame(wrappedPage, SubPage.findContentFrame(wrappedHost));
    }
}
