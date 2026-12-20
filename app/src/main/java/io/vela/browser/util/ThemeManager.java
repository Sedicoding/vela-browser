package io.vela.browser.util;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Build;
import android.view.Window;
import android.view.WindowManager;

import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import io.vela.browser.R;

/** Applies Vela's four theme choices to activities before they inflate their content. */
public final class ThemeManager {

    private ThemeManager() {
    }

    public static int styleFor(Context context) {
        String pref = Settings.get(context).getTheme();
        if (Settings.THEME_AMOLED.equals(pref)) return R.style.Theme_Vela_Amoled;
        if (Settings.THEME_DARK.equals(pref)) return R.style.Theme_Vela_Dark;
        if (Settings.THEME_LIGHT.equals(pref)) return R.style.Theme_Vela_Light;
        boolean systemNight = (context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        return systemNight ? R.style.Theme_Vela_Dark : R.style.Theme_Vela_Light;
    }

    public static int apply(Activity activity) {
        int style = styleFor(activity);
        activity.setTheme(style);
        return style;
    }

    public static boolean isDark(Context context) {
        return styleFor(context) != R.style.Theme_Vela_Light;
    }

    /** Edge-to-edge window setup shared by every Vela screen. Call after setContentView(). */
    public static void applySystemBars(Activity activity) {
        Window window = activity.getWindow();
        WindowCompat.setDecorFitsSystemWindows(window, false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(lp);
        }
        boolean dark = isDark(activity);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(window, window.getDecorView());
        controller.setAppearanceLightStatusBars(!dark);
        controller.setAppearanceLightNavigationBars(!dark);

        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.O) {
            // Android 8.0 has no dark navigation-bar icons, so keep a dark bar behind them.
            window.setNavigationBarColor(dark ? Color.BLACK : 0xFF16181D);
            controller.setAppearanceLightNavigationBars(false);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.setNavigationBarContrastEnforced(false);
            window.setStatusBarContrastEnforced(false);
        }
    }
}
