package io.vela.browser.util;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Locale;

/** Typed access to Vela's user preferences. */
public final class Settings {

    public static final String THEME_SYSTEM = "system";
    public static final String THEME_LIGHT = "light";
    public static final String THEME_DARK = "dark";
    public static final String THEME_AMOLED = "amoled";

    private static final String PREFS = "vela_settings";
    private static final String KEY_THEME = "theme";
    private static final String KEY_SEARCH = "search_engine";
    private static final String KEY_AUTO_PIP = "auto_pip";
    private static final String KEY_SAVE_HISTORY = "save_history";
    private static final String KEY_SPEED = "default_speed";
    private static final String KEY_ACTIVE_TAB = "active_tab";
    private static final String KEY_DESKTOP = "desktop_site";
    private static final String KEY_CLEAR_CACHE = "clear_cache_requested";

    public enum SearchEngine {
        GOOGLE("Google", "https://www.google.com/search?q=%s"),
        DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com/?q=%s"),
        BING("Bing", "https://www.bing.com/search?q=%s"),
        BRAVE("Brave Search", "https://search.brave.com/search?q=%s"),
        STARTPAGE("Startpage", "https://www.startpage.com/sp/search?query=%s");

        public final String label;
        public final String template;

        SearchEngine(String label, String template) {
            this.label = label;
            this.template = template;
        }
    }

    public static final float[] SPEEDS = {0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f};

    private final SharedPreferences prefs;

    private Settings(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static Settings get(Context context) {
        return new Settings(context);
    }

    public String getTheme() {
        return prefs.getString(KEY_THEME, THEME_SYSTEM);
    }

    public void setTheme(String theme) {
        prefs.edit().putString(KEY_THEME, theme).apply();
    }

    public SearchEngine getSearchEngine() {
        String name = prefs.getString(KEY_SEARCH, SearchEngine.DUCKDUCKGO.name());
        try {
            return SearchEngine.valueOf(name);
        } catch (IllegalArgumentException e) {
            return SearchEngine.DUCKDUCKGO;
        }
    }

    public void setSearchEngine(SearchEngine engine) {
        prefs.edit().putString(KEY_SEARCH, engine.name()).apply();
    }

    public boolean isAutoPip() {
        return prefs.getBoolean(KEY_AUTO_PIP, true);
    }

    public void setAutoPip(boolean enabled) {
        prefs.edit().putBoolean(KEY_AUTO_PIP, enabled).apply();
    }

    public boolean isSaveHistory() {
        return prefs.getBoolean(KEY_SAVE_HISTORY, true);
    }

    public void setSaveHistory(boolean enabled) {
        prefs.edit().putBoolean(KEY_SAVE_HISTORY, enabled).apply();
    }

    public float getDefaultSpeed() {
        float value = prefs.getFloat(KEY_SPEED, 1f);
        if (value < 0.25f || value > 4f) return 1f;
        return value;
    }

    public void setDefaultSpeed(float speed) {
        prefs.edit().putFloat(KEY_SPEED, speed).apply();
    }

    public int getActiveTabIndex() {
        return prefs.getInt(KEY_ACTIVE_TAB, 0);
    }

    public void setActiveTabIndex(int index) {
        prefs.edit().putInt(KEY_ACTIVE_TAB, Math.max(0, index)).apply();
    }

    public boolean isDesktopMode() {
        return prefs.getBoolean(KEY_DESKTOP, false);
    }

    public void setDesktopMode(boolean enabled) {
        prefs.edit().putBoolean(KEY_DESKTOP, enabled).apply();
    }

    /** Asks the browser activity to clear its WebView cache the next time it resumes. */
    public void requestWebViewCacheClear() {
        prefs.edit().putBoolean(KEY_CLEAR_CACHE, true).apply();
    }

    public boolean consumeWebViewCacheClear() {
        boolean requested = prefs.getBoolean(KEY_CLEAR_CACHE, false);
        if (requested) prefs.edit().putBoolean(KEY_CLEAR_CACHE, false).apply();
        return requested;
    }

    public static String themeLabel(String theme) {
        switch (theme == null ? "" : theme.toLowerCase(Locale.ROOT)) {
            case THEME_LIGHT:
                return "Light";
            case THEME_DARK:
                return "Dark";
            case THEME_AMOLED:
                return "AMOLED";
            default:
                return "System";
        }
    }
}
