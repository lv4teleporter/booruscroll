package app.danfeed;

import android.os.Build;
import android.view.View;
import android.view.WindowInsets;

/** Sizes of the status bar, navigation bar and keyboard, across Android versions. */
final class SystemBars {
    interface Listener { void changed(int left, int top, int right, int bottom); }

    @SuppressWarnings("deprecation")
    static void listen(View view, Listener listener) {
        boolean dark = (view.getResources().getConfiguration().uiMode & 0x30) == 0x20;
        setLight(view, !dark);
        view.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                listener.changed(i.left, i.top, i.right, i.bottom);
            } else {
                listener.changed(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets.consumeSystemWindowInsets();
        });
    }

    @SuppressWarnings("deprecation")
    static void setLight(View view, boolean light) {
        view.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            | (light ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0));
    }

    /** For a sheet over a dark backdrop: white status bar icons, navigation bar icons to suit the sheet. */
    @SuppressWarnings("deprecation")
    static void setSheet(View view, boolean light) {
        setLight(view, false);
        if (light) view.setSystemUiVisibility(view.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
    }

    private SystemBars() {}
}
