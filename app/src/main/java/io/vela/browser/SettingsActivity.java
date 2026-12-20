package io.vela.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.webkit.WebViewDatabase;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.util.Locale;

import io.vela.browser.data.BrowserDatabase;
import io.vela.browser.util.Formatters;
import io.vela.browser.util.Settings;
import io.vela.browser.util.ThemeManager;
import io.vela.browser.util.Ui;

/** Settings screen: themes, search engine, playback, privacy and data controls. */
public class SettingsActivity extends Activity {

    private Settings settings;
    private BrowserDatabase db;
    private LinearLayout container;
    private int appliedThemeStyle;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        appliedThemeStyle = ThemeManager.apply(this);
        super.onCreate(savedInstanceState);
        settings = Settings.get(this);
        db = BrowserDatabase.get(this);
        setContentView(R.layout.activity_settings);
        ThemeManager.applySystemBars(this);

        LinearLayout toolbar = findViewById(R.id.toolbarArea);
        Ui.applyInsets(toolbar, true, false);
        ImageButton back = findViewById(R.id.backButton);
        back.setOnClickListener(v -> finish());
        ScrollView scroll = findViewById(R.id.settingsScroll);
        Ui.applyInsets(scroll, false, true);
        container = findViewById(R.id.settingsContainer);
        buildContent();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (ThemeManager.styleFor(this) != appliedThemeStyle) recreate();
    }

    private void buildContent() {
        container.removeAllViews();

        // Appearance
        addSection("Appearance");
        LinearLayout themeRow = new LinearLayout(this);
        themeRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] values = {Settings.THEME_SYSTEM, Settings.THEME_LIGHT, Settings.THEME_DARK, Settings.THEME_AMOLED};
        String[] labels = {"System", "Light", "Dark", "AMOLED"};
        String selected = settings.getTheme();
        for (int i = 0; i < values.length; i++) {
            final String value = values[i];
            TextView chip = Ui.chip(this, labels[i], value.equals(selected));
            chip.setOnClickListener(v -> {
                if (!value.equals(settings.getTheme())) {
                    settings.setTheme(value);
                    recreate();
                }
            });
            themeRow.addView(chip);
        }
        HorizontalScrollView themeScroller = new HorizontalScrollView(this);
        themeScroller.setHorizontalScrollBarEnabled(false);
        themeScroller.addView(themeRow);
        container.addView(themeScroller);
        addCaption("System follows your device's light or dark mode. AMOLED uses true black pixels to save power on OLED screens.");

        // Search
        addSection("Search");
        final TextView[] searchSummary = new TextView[1];
        TextView searchRow = addActionRow("Search engine", settings.getSearchEngine().label, () ->
                showSearchEngineDialog(searchSummary[0]));
        searchSummary[0] = searchRow;

        // Playback
        addSection("Playback");
        final TextView[] speedSummary = new TextView[1];
        TextView speedRow = addActionRow("Default video speed", Formatters.speed(settings.getDefaultSpeed()), () ->
                showSpeedDialog(speedSummary[0]));
        speedSummary[0] = speedRow;
        addSwitchRow("Auto picture-in-picture",
                "Keep the video playing in a small floating window when you leave Vela from fullscreen or while a video is playing.",
                settings.isAutoPip(), enabled -> settings.setAutoPip(enabled));

        // Privacy
        addSection("Privacy & site");
        addSwitchRow("Save history",
                "Record pages you visit outside private tabs on this device. Private tabs are never recorded.",
                settings.isSaveHistory(), enabled -> settings.setSaveHistory(enabled));
        addSwitchRow("Desktop site",
                "Ask sites for their desktop version using a desktop user agent. Some video sites load heavier pages.",
                settings.isDesktopMode(), enabled -> settings.setDesktopMode(enabled));
        addActionRow("Clear browsing data", "History, cookies, cache, site data", this::confirmClearData);
        addCaption("Private tabs never write history, downloads, bookmarks, or tabs. When the last private tab closes, Vela clears cookies, cache, and site data.");

        // About
        addSection("About");
        container.addView(buildAboutCard());
    }

    private void addSection(String label) {
        TextView header = new TextView(this);
        header.setText(label.toUpperCase(Locale.ROOT));
        header.setTextColor(Ui.attrColor(this, R.attr.velaTextMuted));
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        header.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        header.setLetterSpacing(0.08f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(this, 22);
        lp.bottomMargin = Ui.dp(this, 10);
        lp.setMarginStart(Ui.dp(this, 4));
        container.addView(header, lp);
    }

    private void addCaption(String text) {
        TextView caption = new TextView(this);
        caption.setText(text);
        caption.setTextColor(Ui.attrColor(this, R.attr.velaTextMuted));
        caption.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        caption.setLineSpacing(Ui.dp(this, 2), 1f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(this, 8);
        lp.bottomMargin = Ui.dp(this, 2);
        lp.setMarginStart(Ui.dp(this, 4));
        lp.setMarginEnd(Ui.dp(this, 4));
        container.addView(caption, lp);
    }

    private LinearLayout cardRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 15), Ui.dp(this, 13), Ui.dp(this, 15), Ui.dp(this, 13));
        boolean dark = ThemeManager.isDark(this);
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.RECTANGLE);
        shape.setColor(Ui.attrColor(this, R.attr.velaHomeCard));
        shape.setCornerRadius(Ui.dp(this, 16));
        shape.setStroke(Ui.dp(this, 1), Ui.attrColor(this, R.attr.velaDivider));
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(dark ? 0x33FFFFFF : 0x22000000), shape, null));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(this, 8);
        row.setLayoutParams(lp);
        return row;
    }

    private TextView addActionRow(String titleText, String summaryText, Runnable action) {
        LinearLayout row = cardRow();
        row.setClickable(true);
        row.setFocusable(true);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textsLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        TextView title = new TextView(this);
        title.setText(titleText);
        title.setTextColor(Ui.attrColor(this, R.attr.velaText));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        TextView summary = new TextView(this);
        summary.setText(summaryText);
        summary.setTextColor(Ui.attrColor(this, R.attr.velaTextMuted));
        summary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams summaryLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        summaryLp.topMargin = Ui.dp(this, 2);
        texts.addView(title);
        texts.addView(summary, summaryLp);
        row.addView(texts, textsLp);

        TextView chevron = new TextView(this);
        chevron.setText("›");
        chevron.setTextColor(Ui.attrColor(this, R.attr.velaTextMuted));
        chevron.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        chevron.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams chevronLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chevronLp.setMarginStart(Ui.dp(this, 10));
        row.addView(chevron, chevronLp);

        row.setOnClickListener(v -> action.run());
        container.addView(row);
        return summary;
    }

    private void addSwitchRow(String titleText, String description, boolean checked, final SwitchListener listener) {
        LinearLayout row = cardRow();
        row.setClickable(false);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textsLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textsLp.setMarginEnd(Ui.dp(this, 12));
        TextView title = new TextView(this);
        title.setText(titleText);
        title.setTextColor(Ui.attrColor(this, R.attr.velaText));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        TextView desc = new TextView(this);
        desc.setText(description);
        desc.setTextColor(Ui.attrColor(this, R.attr.velaTextMuted));
        desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        desc.setLineSpacing(Ui.dp(this, 1), 1f);
        LinearLayout.LayoutParams descLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        descLp.topMargin = Ui.dp(this, 2);
        texts.addView(title);
        texts.addView(desc, descLp);
        row.addView(texts, textsLp);

        Switch toggle = new Switch(this);
        toggle.setChecked(checked);
        toggle.setShowText(false);
        toggle.setOnCheckedChangeListener((buttonView, isChecked) -> listener.onChanged(isChecked));
        row.addView(toggle);
        row.setOnClickListener(v -> toggle.toggle());
        container.addView(row);
    }

    private interface SwitchListener {
        void onChanged(boolean enabled);
    }

    private View buildAboutCard() {
        LinearLayout card = cardRow();
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClickable(false);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout mark = new FrameLayout(this);
        mark.setBackgroundResource(R.drawable.bg_brand_mark);
        top.addView(mark, new LinearLayout.LayoutParams(Ui.dp(this, 42), Ui.dp(this, 42)));
        ImageView play = new ImageView(this);
        play.setImageResource(R.drawable.ic_play);
        play.setImageTintList(ColorStateList.valueOf(Ui.attrColor(this, R.attr.velaOnAccent)));
        mark.addView(play, new FrameLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22), Gravity.CENTER));

        LinearLayout nameBox = new LinearLayout(this);
        nameBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        nameLp.setMarginStart(Ui.dp(this, 12));
        TextView name = new TextView(this);
        name.setText("Vela Browser");
        name.setTextColor(Ui.attrColor(this, R.attr.velaText));
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        TextView version = new TextView(this);
        version.setText("Version " + BuildConfig.VERSION_NAME);
        version.setTextColor(Ui.attrColor(this, R.attr.velaTextMuted));
        version.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        nameBox.addView(name);
        nameBox.addView(version);
        top.addView(nameBox, nameLp);
        card.addView(top);

        TextView body = new TextView(this);
        body.setText("A lightweight, video-first browser for Android. One WebView, native video tools, and no accounts, ads, or telemetry.");
        body.setTextColor(Ui.attrColor(this, R.attr.velaTextMuted));
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        body.setLineSpacing(Ui.dp(this, 2), 1f);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = Ui.dp(this, 12);
        card.addView(body, bodyLp);
        return card;
    }

    private void showSearchEngineDialog(final TextView summaryView) {
        final Settings.SearchEngine[] engines = Settings.SearchEngine.values();
        CharSequence[] labels = new CharSequence[engines.length];
        int checked = 0;
        for (int i = 0; i < engines.length; i++) {
            labels[i] = engines[i].label;
            if (engines[i] == settings.getSearchEngine()) checked = i;
        }
        new AlertDialog.Builder(this)
                .setTitle("Search engine")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    settings.setSearchEngine(engines[which]);
                    if (summaryView != null) summaryView.setText(engines[which].label);
                    dialog.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showSpeedDialog(final TextView summaryView) {
        CharSequence[] labels = new CharSequence[Settings.SPEEDS.length];
        int checked = 2;
        for (int i = 0; i < Settings.SPEEDS.length; i++) {
            labels[i] = Formatters.speed(Settings.SPEEDS[i]);
            if (Math.abs(Settings.SPEEDS[i] - settings.getDefaultSpeed()) < 0.01f) checked = i;
        }
        new AlertDialog.Builder(this)
                .setTitle("Default video speed")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    settings.setDefaultSpeed(Settings.SPEEDS[which]);
                    if (summaryView != null) summaryView.setText(Formatters.speed(Settings.SPEEDS[which]));
                    dialog.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void confirmClearData() {
        new AlertDialog.Builder(this)
                .setTitle("Clear browsing data?")
                .setMessage("History, cookies, cache, and site data will be removed from Vela. Bookmarks, downloads, and saved files are kept.")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Clear", (dialog, which) -> clearBrowsingData())
                .show();
    }

    private void clearBrowsingData() {
        try {
            db.clearHistory();
            CookieManager cookies = CookieManager.getInstance();
            cookies.removeAllCookies(value -> cookies.flush());
            WebStorage.getInstance().deleteAllData();
            WebViewDatabase database = WebViewDatabase.getInstance(this);
            database.clearFormData();
            database.clearHttpAuthUsernamePassword();
            settings.requestWebViewCacheClear();
            Ui.toast(this, "Browsing data cleared");
        } catch (Exception e) {
            Ui.toast(this, "Some browsing data could not be cleared");
        }
    }
}
