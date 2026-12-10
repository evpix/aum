package ru.evpix.aum;

import android.app.Activity;
import android.view.View;
import android.view.WindowInsets;

/**
 * Edge-to-edge window insets (targetSdk 35+, enforced from Android 15):
 * the window draws behind the system bars, so the app keeps its own
 * content clear of them. The toolbar surface grows up into the status bar
 * area — the same look the app had with an opaque statusBarColor — and the
 * content view pads itself away from the navigation bar and display
 * cutouts. On Androids below 15 the window never draws behind the bars:
 * the insets arrive zeroed and the listeners are no-ops.
 */
final class Bars {

    private Bars() {}

    /** Call right after setContentView (layout must contain R.id.toolbar). */
    static void apply(final Activity a) {
        final View content = a.findViewById(android.R.id.content);
        final View toolbar = a.findViewById(R.id.toolbar);
        if (content == null || toolbar == null) return;

        // sides + bottom: the window background shows behind the nav bar
        // and any display cutout; padding is rewritten from the insets on
        // every dispatch, so rotation is handled too
        content.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(insets.getSystemWindowInsetLeft(), 0,
                    insets.getSystemWindowInsetRight(),
                    insets.getSystemWindowInsetBottom());
            return insets; // pass through — the toolbar needs them as well
        });

        // top: the toolbar keeps its surface color behind the status bar;
        // left/right padding (16dp) is preserved as is
        toolbar.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(v.getPaddingLeft(), insets.getSystemWindowInsetTop(),
                    v.getPaddingRight(), v.getPaddingBottom());
            return insets;
        });
    }
}
