package io.vela.browser;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.PictureInPictureParams;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Rational;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebViewDatabase;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

import io.vela.browser.data.BookmarkItem;
import io.vela.browser.data.BrowserDatabase;
import io.vela.browser.data.HistoryItem;
import io.vela.browser.data.TabItem;
import io.vela.browser.download.DownloadService;
import io.vela.browser.download.FileNameSanitizer;
import io.vela.browser.util.BottomSheet;
import io.vela.browser.util.DownloadEvents;
import io.vela.browser.util.Formatters;
import io.vela.browser.util.MediaClassifier;
import io.vela.browser.util.MediaItem;
import io.vela.browser.util.Settings;
import io.vela.browser.util.ThemeManager;
import io.vela.browser.util.Ui;
import io.vela.browser.util.UrlHelper;

/**
 * Vela's single-activity browser shell. A single WebView renders the active tab while
 * background tabs keep their WebView state bundles, which keeps memory low on phones.
 */
public class MainActivity extends Activity {

    public static final String EXTRA_OPEN_URL = "io.vela.browser.OPEN_URL";

    private static final String DESKTOP_UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";
    private static final String TAG = "VelaMain";
    private static final int TAB_LIMIT = 40;
    private static final int REQ_NOTIFICATIONS = 701;

    private static final String[][] QUICK_LINKS = {
            {"YouTube", "https://m.youtube.com/", "Y", "#FF0033"},
            {"Vimeo", "https://vimeo.com/", "V", "#1AB7EA"},
            {"Dailymotion", "https://www.dailymotion.com/", "D", "#1769FF"},
            {"Internet Archive", "https://archive.org/details/movies", "IA", "#4B5563"},
            {"Twitch", "https://m.twitch.tv/", "T", "#9146FF"},
            {"TED", "https://www.ted.com/talks", "T", "#E62B1E"}
    };

    // ------------------------------------------------------------------ state

    private Settings settings;
    private BrowserDatabase db;
    private int appliedThemeStyle;

    private WebView webView;
    private EditText addressInput;
    private View addressPill;
    private ImageView siteIcon;
    private ImageButton reloadButton;
    private ImageButton videoButton;
    private ImageButton menuButton;
    private ImageButton navBack;
    private ImageButton navForward;
    private ImageButton navHome;
    private ImageButton navTabs;
    private ImageButton navDownloads;
    private TextView videoBadge;
    private TextView tabsBadge;
    private TextView downloadsBadge;
    private ProgressBar pageProgress;
    private LinearLayout toolbarArea;
    private LinearLayout bottomBarWrapper;
    private FrameLayout contentContainer;
    private FrameLayout fullscreenContainer;
    private LinearLayout fullscreenChips;
    private TextView pipChip;
    private TextView fullscreenSpeedChip;

    private View homeView;
    private View errorView;
    private TextView errorMessage;
    private GridLayout quickLinks;
    private LinearLayout recentSection;
    private LinearLayout recentContainer;
    private View privateBanner;

    private final List<Tab> tabs = new ArrayList<>();
    private int activeTab = -1;
    private boolean homeVisible = true;
    private boolean errorVisible = false;
    private boolean pageLoading = false;
    private String failedUrl;

    private final LinkedHashMap<String, MediaItem> mediaItems = new LinkedHashMap<>();
    private final LinkedHashMap<String, MediaItem> sniffedItems = new LinkedHashMap<>();
    private boolean videoPlaying = false;
    private int videoWidth = 0;
    private int videoHeight = 0;
    private double videoDuration = 0;
    private float currentSpeed = 1f;
    private boolean desktopMode = false;
    private String baseUserAgent = "";
    private String detectScript = "";
    private boolean documentStartInjected = false;

    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;
    private boolean isFullscreen = false;
    private boolean inPip = false;
    private boolean pendingPip = false;
    private int savedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean overviewPausedForResize = false;
    private final Runnable restoreOverviewRunnable = () -> {
        if (!overviewPausedForResize || webView == null) return;
        overviewPausedForResize = false;
        webView.getSettings().setLoadWithOverviewMode(true);
        webView.requestLayout();
        webView.invalidate();
    };

    private BottomSheet menuSheet;
    private BottomSheet tabsSheet;
    private BottomSheet videosSheet;
    private LinearLayout menuContainer;
    private TextView menuPageLabel;
    private LinearLayout sheetTabsContainer;
    private TextView sheetTabsSubtitle;
    private LinearLayout sheetVideoContainer;
    private TextView sheetVideoSubtitle;
    private LinearLayout sheetSpeedChips;
    private TextView sheetSpeedValue;
    private final List<TextView> speedChipViews = new ArrayList<>();

    private final DownloadEvents.Listener downloadListener = this::updateDownloadsBadge;
    private boolean notificationPermissionAsked = false;

    private static final class Tab {
        long id;
        String title;
        String url;
        boolean incognito;
        Bundle state;

        Tab(String title, String url, boolean incognito) {
            this.title = title;
            this.url = url == null ? "" : url;
            this.incognito = incognito;
        }
    }

    // --------------------------------------------------------------- lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        appliedThemeStyle = ThemeManager.apply(this);
        super.onCreate(null);
        settings = Settings.get(this);
        db = BrowserDatabase.get(this);
        currentSpeed = settings.getDefaultSpeed();
        desktopMode = settings.isDesktopMode();
        setContentView(R.layout.activity_main);
        ThemeManager.applySystemBars(this);

        bindViews();
        Ui.applyInsets(toolbarArea, true, false);
        Ui.applyInsetsWithIme(bottomBarWrapper);
        loadDetectScript();
        setupWebView();
        setupListeners();
        buildQuickLinks();
        restoreSession();
        updateDownloadsBadge();
        consumeOpenUrlIntent();
    }

    @Override
    protected void onStart() {
        super.onStart();
        DownloadEvents.addListener(downloadListener);
        updateDownloadsBadge();
    }

    @Override
    protected void onStop() {
        DownloadEvents.removeListener(downloadListener);
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (ThemeManager.styleFor(this) != appliedThemeStyle) {
            recreate();
            return;
        }
        float wanted = settings.getDefaultSpeed();
        if (Math.abs(wanted - currentSpeed) > 0.001f) {
            currentSpeed = wanted;
            evaluateJavascript("window.__vela && window.__vela.setSpeed && window.__vela.setSpeed("
                    + Float.toString(currentSpeed) + ")");
            updateSpeedUi();
        }
        if (settings.isDesktopMode() != desktopMode) {
            desktopMode = settings.isDesktopMode();
            applyUserAgent(webView.getSettings());
            if (!homeVisible && UrlHelper.isHttpUrl(currentPageUrl())) webView.reload();
        }
        if (settings.consumeWebViewCacheClear() && webView != null) {
            webView.clearCache(true);
            webView.clearFormData();
        }
        updateDownloadsBadge();
        updateNavButtons();
        updateVideoUi();
        updatePipParams();
        if (homeVisible) refreshHome();
    }

    @Override
    protected void onPause() {
        persistTabs();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        DownloadEvents.removeListener(downloadListener);
        dismissSheets();
        if (webView != null) {
            try {
                webView.stopLoading();
                webView.destroy();
            } catch (Exception ignored) {
                // Nothing useful to do while tearing down.
            }
        }
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        consumeOpenUrlIntent();
    }

    private void consumeOpenUrlIntent() {
        Intent intent = getIntent();
        if (intent == null || !intent.hasExtra(EXTRA_OPEN_URL)) return;
        String url = intent.getStringExtra(EXTRA_OPEN_URL);
        Intent clean = new Intent(intent);
        clean.removeExtra(EXTRA_OPEN_URL);
        setIntent(clean);
        if (!UrlHelper.isHttpUrl(url)) return;
        if (MediaClassifier.classifyUrl(url) != null) {
            openPlayer(url, titleFromUrl(url), null);
        } else {
            openUrlInNewTab(url);
        }
    }

    // ----------------------------------------------------------------- binding

    private void bindViews() {
        webView = findViewById(R.id.webView);
        addressInput = findViewById(R.id.addressInput);
        addressPill = findViewById(R.id.addressPill);
        siteIcon = findViewById(R.id.siteIcon);
        reloadButton = findViewById(R.id.reloadButton);
        videoButton = findViewById(R.id.videoButton);
        menuButton = findViewById(R.id.menuButton);
        navBack = findViewById(R.id.navBack);
        navForward = findViewById(R.id.navForward);
        navHome = findViewById(R.id.navHome);
        navTabs = findViewById(R.id.navTabs);
        navDownloads = findViewById(R.id.navDownloads);
        videoBadge = findViewById(R.id.videoBadge);
        tabsBadge = findViewById(R.id.tabsBadge);
        downloadsBadge = findViewById(R.id.downloadsBadge);
        pageProgress = findViewById(R.id.pageProgress);
        toolbarArea = findViewById(R.id.toolbarArea);
        bottomBarWrapper = findViewById(R.id.bottomBarWrapper);
        contentContainer = findViewById(R.id.contentContainer);
        fullscreenContainer = findViewById(R.id.fullscreenContainer);
        fullscreenChips = findViewById(R.id.fullscreenChips);
        pipChip = findViewById(R.id.pipChip);
        fullscreenSpeedChip = findViewById(R.id.fullscreenSpeedChip);
        homeView = findViewById(R.id.homeView);
        errorView = findViewById(R.id.errorView);
        errorMessage = findViewById(R.id.errorMessage);
        quickLinks = findViewById(R.id.quickLinks);
        recentSection = findViewById(R.id.recentSection);
        recentContainer = findViewById(R.id.recentContainer);
        privateBanner = findViewById(R.id.privateBanner);
    }

    private void loadDetectScript() {
        try (InputStream in = getAssets().open("detect.js");
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            detectScript = new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            detectScript = "";
        }
    }

    private String injectedScript() {
        return "window.__VELA_DEFAULT_SPEED__ = " + Float.toString(currentSpeed) + ";\n" + detectScript;
    }

    @SuppressLint("SetJavaScriptEnabled")
    @SuppressWarnings("deprecation")
    private void setupWebView() {
        WebSettings ws = webView.getSettings();
        baseUserAgent = ws.getUserAgentString();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        ws.setBuiltInZoomControls(false);
        ws.setDisplayZoomControls(false);
        ws.setSupportZoom(true);
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(false);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        ws.setCacheMode(WebSettings.LOAD_DEFAULT);
        ws.setSafeBrowsingEnabled(true);
        applyUserAgent(ws);
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(ws, ThemeManager.isDark(this));
        }

        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(webView, true);

        webView.setBackgroundColor(Ui.attrColor(this, R.attr.velaBg));
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG);
        webView.addJavascriptInterface(new VelaBridge(), "VelaNative");
        webView.setWebViewClient(new VelaWebViewClient());
        webView.setWebChromeClient(new VelaChromeClient());
        webView.setDownloadListener(this::onDownloadRequested);
        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);

        if (!TextUtils.isEmpty(detectScript)) {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                try {
                    WebViewCompat.addDocumentStartJavaScript(webView, injectedScript(), Collections.singleton("*"));
                    documentStartInjected = true;
                } catch (Throwable ignored) {
                    documentStartInjected = false;
                }
            } else {
                // Older WebView providers get the script at onPageStarted instead.
                documentStartInjected = false;
            }
        }
    }

    private void applyUserAgent(WebSettings ws) {
        if (settings.isDesktopMode()) {
            ws.setUserAgentString(DESKTOP_UA);
        } else {
            ws.setUserAgentString(baseUserAgent + " Vela/1.0");
        }
    }

    private void setupListeners() {
        addressInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN)) {
                navigateFromAddress();
                return true;
            }
            return false;
        });
        addressInput.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) {
                addressInput.post(() -> {
                    if (addressInput.hasFocus()) {
                        addressInput.selectAll();
                        showKeyboard(addressInput);
                    }
                });
            } else {
                updateAddressBar();
            }
        });

        reloadButton.setOnClickListener(v -> {
            if (pageLoading) {
                webView.stopLoading();
                pageLoading = false;
                pageProgress.setVisibility(View.INVISIBLE);
                return;
            }
            if (errorVisible && failedUrl != null) {
                navigateTo(failedUrl, true);
            } else if (!homeVisible) {
                webView.reload();
            }
        });
        videoButton.setOnClickListener(v -> showVideosSheet());
        menuButton.setOnClickListener(v -> showMenuSheet());
        navBack.setOnClickListener(v -> handleBack());
        navForward.setOnClickListener(v -> {
            if (webView.canGoForward()) webView.goForward();
        });
        navHome.setOnClickListener(v -> goHome());
        navTabs.setOnClickListener(v -> showTabsSheet());
        navDownloads.setOnClickListener(v -> {
            dismissSheets();
            startActivity(new Intent(this, DownloadsActivity.class));
        });
        findViewById(R.id.errorRetry).setOnClickListener(v -> {
            if (failedUrl != null) navigateTo(failedUrl, true);
        });
        pipChip.setOnClickListener(v -> {
            pendingPip = false;
            enterPipNow();
        });
        fullscreenSpeedChip.setOnClickListener(v -> cycleSpeed());
    }

    // -------------------------------------------------------------- home page

    private void buildQuickLinks() {
        quickLinks.removeAllViews();
        int margin = Ui.dp(this, 5);
        boolean dark = ThemeManager.isDark(this);
        int rippleColor = dark ? 0x33FFFFFF : 0x22000000;
        for (int i = 0; i < QUICK_LINKS.length; i++) {
            String[] data = QUICK_LINKS[i];
            final String url = data[1];

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12));
            card.setMinimumHeight(Ui.dp(this, 62));
            card.setClickable(true);
            card.setFocusable(true);
            GradientDrawable shape = new GradientDrawable();
            shape.setShape(GradientDrawable.RECTANGLE);
            shape.setColor(Ui.attrColor(this, R.attr.velaHomeCard));
            shape.setCornerRadius(Ui.dp(this, 16));
            shape.setStroke(Ui.dp(this, 1), Ui.attrColor(this, R.attr.velaDivider));
            card.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), shape, null));

            GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                    GridLayout.spec(i / 2), GridLayout.spec(i % 2, 1, 1f));
            lp.width = 0;
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.setMargins(margin, margin, margin, margin);
            card.setLayoutParams(lp);

            TextView tile = new TextView(this);
            tile.setText(data[2]);
            tile.setTextColor(Color.WHITE);
            tile.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            tile.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tile.setGravity(Gravity.CENTER);
            tile.setBackground(Ui.rounded(Color.parseColor(data[3]), 11, this));
            LinearLayout.LayoutParams tileLp = new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36));
            card.addView(tile, tileLp);

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams textsLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            textsLp.setMarginStart(Ui.dp(this, 10));

            TextView name = new TextView(this);
            name.setText(data[0]);
            name.setTextColor(Ui.attrColor(this, R.attr.velaText));
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            name.setMaxLines(1);
            name.setEllipsize(TextUtils.TruncateAt.END);

            TextView host = new TextView(this);
            host.setText(UrlHelper.host(url));
            host.setTextColor(Ui.attrColor(this, R.attr.velaTextMuted));
            host.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            host.setMaxLines(1);
            host.setEllipsize(TextUtils.TruncateAt.END);

            texts.addView(name);
            texts.addView(host);
            card.addView(texts, textsLp);

            card.setOnClickListener(v -> navigateTo(url, true));
            quickLinks.addView(card);
        }
    }

    private void refreshHome() {
        Tab cur = currentTab();
        boolean priv = cur != null && cur.incognito;
        privateBanner.setVisibility(priv ? View.VISIBLE : View.GONE);
        recentContainer.removeAllViews();
        if (priv || !settings.isSaveHistory()) {
            recentSection.setVisibility(View.GONE);
            return;
        }
        List<HistoryItem> recent = db.getHistory(4);
        if (recent.isEmpty()) {
            recentSection.setVisibility(View.GONE);
            return;
        }
        recentSection.setVisibility(View.VISIBLE);
        for (HistoryItem item : recent) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10));
            row.setBackgroundResource(selectableBackground());
            row.setClickable(true);
            row.setFocusable(true);

            ImageView icon = new ImageView(this);
            icon.setImageResource(R.drawable.ic_history);
            icon.setImageTintList(ColorStateList.valueOf(Ui.attrColor(this, R.attr.velaTextMuted)));
            row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18)));

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            tlp.setMarginStart(Ui.dp(this, 12));

            TextView title = new TextView(this);
            title.setText(TextUtils.isEmpty(item.title) ? UrlHelper.host(item.url) : item.title);
            title.setTextColor(Ui.attrColor(this, R.attr.velaText));
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            title.setMaxLines(1);
            title.setEllipsize(TextUtils.TruncateAt.END);

            TextView host = new TextView(this);
            host.setText(UrlHelper.host(item.url));
            host.setTextColor(Ui.attrColor(this, R.attr.velaTextMuted));
            host.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            host.setMaxLines(1);
            host.setEllipsize(TextUtils.TruncateAt.END);

            texts.addView(title);
            texts.addView(host);
            row.addView(texts, tlp);
            row.setOnClickListener(v -> navigateTo(item.url, true));
            recentContainer.addView(row);
        }
    }

    private int selectableBackground() {
        TypedValue value = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, value, true)) {
            return value.resourceId;
        }
        return 0;
    }

    // ------------------------------------------------------------------- tabs

    private Tab currentTab() {
        if (activeTab < 0 || activeTab >= tabs.size()) return null;
        return tabs.get(activeTab);
    }

    private void restoreSession() {
        List<TabItem> saved = db.getTabs();
        for (TabItem item : saved) {
            if (item.url == null || UrlHelper.isHomeUrl(item.url) || UrlHelper.isHttpUrl(item.url)) {
                tabs.add(new Tab(TextUtils.isEmpty(item.title) ? "New tab" : item.title,
                        item.url == null ? "" : item.url, false));
            }
        }
        if (tabs.isEmpty()) tabs.add(new Tab("New tab", "", false));
        int index = Math.max(0, Math.min(settings.getActiveTabIndex(), tabs.size() - 1));
        activeTab = -1;
        switchToTab(index, false);
    }

    private void switchToTab(int index, boolean saveCurrent) {
        if (index < 0 || index >= tabs.size()) return;
        if (saveCurrent) saveActiveTabState();
        activeTab = index;
        Tab tab = tabs.get(index);
        clearMedia();
        hideError();
        updateTabBadge();

        if (UrlHelper.isHomeUrl(tab.url)) {
            homeVisible = true;
            homeView.setVisibility(View.VISIBLE);
            pageLoading = false;
            pageProgress.setVisibility(View.INVISIBLE);
            if (webView != null) webView.loadUrl("about:blank");
            refreshHome();
        } else {
            homeVisible = false;
            homeView.setVisibility(View.GONE);
            pageLoading = true;
            pageProgress.setVisibility(View.VISIBLE);
            pageProgress.setProgress(5);
            boolean restored = false;
            if (tab.state != null) {
                Bundle state = tab.state;
                tab.state = null;
                try {
                    restored = webView.restoreState(state) != null;
                } catch (Exception ignored) {
                    restored = false;
                }
            }
            if (!restored) webView.loadUrl(tab.url);
            final int loadedIndex = index;
            handler.postDelayed(() -> {
                if (activeTab == loadedIndex && pageLoading && webView.getProgress() >= 100) {
                    pageLoading = false;
                    pageProgress.setVisibility(View.INVISIBLE);
                }
            }, 900);
        }
        updateAddressBar();
        updateNavButtons();
        updateVideoUi();
        updatePipParams();
    }

    private void saveActiveTabState() {
        Tab tab = currentTab();
        if (tab == null) return;
        evaluateJavascript("window.__vela && window.__vela.pauseAll && window.__vela.pauseAll()");
        if (UrlHelper.isHomeUrl(tab.url) || homeVisible || errorVisible) {
            tab.state = null;
            return;
        }
        try {
            Bundle state = new Bundle();
            webView.saveState(state);
            tab.state = state;
        } catch (Exception ignored) {
            tab.state = null;
        }
    }

    private void newTab(boolean incognito) {
        if (tabs.size() >= TAB_LIMIT) {
            Ui.toast(this, "Tab limit reached (" + TAB_LIMIT + ")");
            return;
        }
        Tab cur = currentTab();
        if (cur != null) saveActiveTabState();
        Tab tab = new Tab("New tab", "", incognito);
        tabs.add(tab);
        activeTab = -1;
        switchToTab(tabs.size() - 1, false);
        persistTabs();
        updateChrome();
    }

    private void openUrlInNewTab(String url) {
        if (tabs.size() >= TAB_LIMIT) {
            Ui.toast(this, "Tab limit reached (" + TAB_LIMIT + ")");
            return;
        }
        Tab cur = currentTab();
        if (cur != null) saveActiveTabState();
        Tab tab = new Tab(titleFromUrl(url), url, false);
        tabs.add(tab);
        switchToTab(tabs.size() - 1, false);
        persistTabs();
        updateChrome();
    }

    private void closeTab(int index) {
        if (index < 0 || index >= tabs.size()) return;
        boolean closingActive = index == activeTab;
        Tab removed = tabs.remove(index);
        if (tabs.isEmpty()) {
            tabs.add(new Tab("New tab", "", false));
            activeTab = -1;
            switchToTab(0, false);
        } else if (closingActive) {
            activeTab = -1;
            switchToTab(Math.min(index, tabs.size() - 1), false);
        } else if (index < activeTab) {
            activeTab--;
        }
        persistTabs();
        updateChrome();
        updateAddressBar();
        updateTabBadge();
        if (removed.incognito && countPrivateTabs() == 0) clearPrivateData();
    }

    private void closeAllTabs() {
        boolean hadPrivate = false;
        for (Tab tab : tabs) {
            if (tab.incognito) {
                hadPrivate = true;
                break;
            }
        }
        tabs.clear();
        tabs.add(new Tab("New tab", "", false));
        activeTab = -1;
        switchToTab(0, false);
        persistTabs();
        updateChrome();
        if (hadPrivate) clearPrivateData();
    }

    private int countPrivateTabs() {
        int count = 0;
        for (Tab tab : tabs) if (tab.incognito) count++;
        return count;
    }

    private void persistTabs() {
        if (db == null || tabs.isEmpty()) return;
        List<TabItem> list = new ArrayList<>();
        int activePersisted = -1;
        int nonPrivateIndex = 0;
        for (int i = 0; i < tabs.size(); i++) {
            Tab tab = tabs.get(i);
            if (tab.incognito) continue;
            if (i == activeTab) activePersisted = nonPrivateIndex;
            TabItem item = new TabItem(TextUtils.isEmpty(tab.title) ? "New tab" : tab.title,
                    tab.url == null ? "" : tab.url, false, nonPrivateIndex);
            list.add(item);
            nonPrivateIndex++;
        }
        db.replaceTabs(list);
        if (activePersisted >= 0) {
            settings.setActiveTabIndex(activePersisted);
        } else if (!list.isEmpty()) {
            int keep = Math.max(0, Math.min(settings.getActiveTabIndex(), list.size() - 1));
            settings.setActiveTabIndex(keep);
        }
    }

    private void clearPrivateData() {
        try {
            CookieManager cookies = CookieManager.getInstance();
            cookies.removeAllCookies(value -> cookies.flush());
            WebStorage.getInstance().deleteAllData();
            WebViewDatabase database = WebViewDatabase.getInstance(this);
            database.clearFormData();
            database.clearHttpAuthUsernamePassword();
            if (webView != null) {
                webView.clearCache(true);
                webView.clearFormData();
            }
            Ui.toast(this, "Private browsing data cleared");
        } catch (Exception ignored) {
            // Best-effort cleanup; never let it break tab closing.
        }
    }

    // ------------------------------------------------------------- navigation

    private void navigateFromAddress() {
        String input = addressInput.getText() == null ? "" : addressInput.getText().toString();
        String url = UrlHelper.toNavigableUrl(input, settings.getSearchEngine().template);
        if (url == null) {
            Ui.toast(this, "Enter a web address or search");
            return;
        }
        releaseAddressFocus();
        navigateTo(url, true);
    }

    private void navigateTo(String url, boolean fromUser) {
        if (url == null) return;
        if (!UrlHelper.isHttpUrl(url)) {
            openExternal(url);
            return;
        }
        Tab cur = currentTab();
        if (cur == null) return;
        String mediaKind = MediaClassifier.classifyUrl(url);
        if (mediaKind != null) {
            String page = UrlHelper.isHttpUrl(cur.url) ? cur.url : null;
            openPlayer(url, titleFromUrl(url), page);
            return;
        }
        dismissSheets();
        releaseAddressFocus();
        cur.url = url;
        cur.state = null;
        cur.title = TextUtils.isEmpty(cur.title) || "New tab".equals(cur.title) ? UrlHelper.host(url) : cur.title;
        homeVisible = false;
        errorVisible = false;
        failedUrl = null;
        homeView.setVisibility(View.GONE);
        errorView.setVisibility(View.GONE);
        pageLoading = true;
        pageProgress.setVisibility(View.VISIBLE);
        pageProgress.setProgress(5);
        webView.loadUrl(url);
        updateAddressBar();
        updateChrome();
    }

    private void goHome() {
        Tab cur = currentTab();
        if (cur == null) return;
        evaluateJavascript("window.__vela && window.__vela.pauseAll && window.__vela.pauseAll()");
        releaseAddressFocus();
        cur.url = "";
        cur.title = "New tab";
        cur.state = null;
        clearMedia();
        errorVisible = false;
        failedUrl = null;
        errorView.setVisibility(View.GONE);
        homeVisible = true;
        homeView.setVisibility(View.VISIBLE);
        pageLoading = false;
        pageProgress.setVisibility(View.INVISIBLE);
        webView.loadUrl("about:blank");
        refreshHome();
        updateAddressBar();
        updateChrome();
        persistTabs();
    }

    private void handleBack() {
        if (isFullscreen || customView != null) {
            exitFullscreen();
            return;
        }
        if (homeVisible) {
            if (webView.canGoBack()) {
                webView.goBack();
            } else {
                finish();
            }
            return;
        }
        if (webView.canGoBack()) {
            webView.goBack();
        } else {
            finish();
        }
    }

    @Override
    public void onBackPressed() {
        if (inPip) {
            super.onBackPressed();
            return;
        }
        handleBack();
    }

    private void hideHome() {
        homeVisible = false;
        homeView.setVisibility(View.GONE);
    }

    private void hideError() {
        errorVisible = false;
        failedUrl = null;
        if (errorView != null) errorView.setVisibility(View.GONE);
    }

    private void showError(String url, int errorCode) {
        failedUrl = url;
        errorVisible = true;
        homeVisible = false;
        homeView.setVisibility(View.GONE);
        errorView.setVisibility(View.VISIBLE);
        pageLoading = false;
        pageProgress.setVisibility(View.INVISIBLE);
        boolean offline = errorCode == WebViewClient.ERROR_HOST_LOOKUP
                || errorCode == WebViewClient.ERROR_CONNECT
                || errorCode == WebViewClient.ERROR_TIMEOUT;
        errorMessage.setText(offline ? R.string.error_offline : R.string.error_generic);
        updateAddressBar();
        updateChrome();
    }

    private void openExternal(String url) {
        try {
            Intent intent;
            if (url.startsWith("intent:")) {
                intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
                // Never let a web page target an explicit component through an intent: URL.
                intent.setComponent(null);
                intent.setSelector(null);
                intent.addCategory(Intent.CATEGORY_BROWSABLE);
            } else {
                intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            }
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            Ui.toast(this, "No app can open that link");
        } catch (Exception e) {
            Ui.toast(this, "No app can open that link");
        }
    }

    private void openPlayer(String url, String title, String pageUrl) {
        dismissSheets();
        Intent intent = new Intent(this, PlayerActivity.class)
                .putExtra(PlayerActivity.EXTRA_URI, url)
                .putExtra(PlayerActivity.EXTRA_TITLE, title)
                .putExtra(PlayerActivity.EXTRA_PAGE_URL, pageUrl);
        startActivity(intent);
    }

    private String currentPageUrl() {
        Tab cur = currentTab();
        if (cur == null || !UrlHelper.isHttpUrl(cur.url)) return null;
        return cur.url;
    }

    private String titleFromUrl(String url) {
        String value = url == null ? "" : url;
        int hash = value.indexOf('#');
        if (hash >= 0) value = value.substring(0, hash);
        int query = value.indexOf('?');
        if (query >= 0) value = value.substring(0, query);
        int slash = value.lastIndexOf('/');
        String last = slash >= 0 ? value.substring(slash + 1) : value;
        last = UrlHelper.safeDecode(last);
        if (TextUtils.isEmpty(last) || last.matches("^[a-zA-Z]+://.*")) {
            last = UrlHelper.host(url);
        }
        return TextUtils.isEmpty(last) ? "Video" : last;
    }

    private void releaseAddressFocus() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null && addressInput.getWindowToken() != null) {
                imm.hideSoftInputFromWindow(addressInput.getWindowToken(), 0);
            }
        } catch (Exception ignored) {
        }
        addressInput.clearFocus();
        if (webView != null) webView.requestFocus();
    }

    private void showKeyboard(View view) {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT);
        } catch (Exception ignored) {
        }
    }

    private void hideKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            View focused = getCurrentFocus();
            if (imm != null && focused != null) {
                imm.hideSoftInputFromWindow(focused.getWindowToken(), 0);
            }
        } catch (Exception ignored) {
        }
    }

    // --------------------------------------------------------------- UI chrome

    private void updateChrome() {
        updateAddressBar();
        updateNavButtons();
        updateTabBadge();
        updateVideoUi();
        updateDownloadsBadge();
    }

    private void updateAddressBar() {
        Tab cur = currentTab();
        boolean priv = cur != null && cur.incognito;
        String url = cur != null && !UrlHelper.isHomeUrl(cur.url) ? cur.url : "";
        if (!addressInput.hasFocus()) {
            addressInput.setText(url);
            if (!TextUtils.isEmpty(url)) addressInput.setSelection(addressInput.getText().length());
        }
        int iconRes;
        int iconAttr;
        if (priv) {
            iconRes = R.drawable.ic_private;
            iconAttr = R.attr.velaAccent;
        } else if (url.startsWith("https://")) {
            iconRes = R.drawable.ic_lock;
            iconAttr = R.attr.velaTextMuted;
        } else {
            iconRes = R.drawable.ic_globe;
            iconAttr = R.attr.velaTextMuted;
        }
        siteIcon.setImageResource(iconRes);
        siteIcon.setImageTintList(ColorStateList.valueOf(Ui.attrColor(this, iconAttr)));
        int pillColor = Ui.attrColor(this, priv ? R.attr.velaAccentSoft : R.attr.velaField);
        ViewCompat.setBackgroundTintList(addressPill, ColorStateList.valueOf(pillColor));
        addressInput.setHint(priv ? "Search privately or enter address" : getString(R.string.address_hint));
        addressInput.setTextColor(Ui.attrColor(this, R.attr.velaText));
        addressInput.setHintTextColor(Ui.attrColor(this, R.attr.velaTextMuted));
    }

    private void updateNavButtons() {
        boolean canBack = webView != null && webView.canGoBack();
        boolean canForward = webView != null && webView.canGoForward();
        navBack.setEnabled(canBack);
        navBack.setAlpha(canBack ? 1f : 0.35f);
        navForward.setEnabled(canForward);
        navForward.setAlpha(canForward ? 1f : 0.35f);
    }

    private void updateTabBadge() {
        int count = tabs.size();
        tabsBadge.setText(count > 99 ? "99+" : String.valueOf(Math.max(1, count)));
        if (tabsSheet != null && tabsSheet.isShowing()) renderTabsSheet();
    }

    private void updateDownloadsBadge() {
        if (downloadsBadge == null || db == null) return;
        int count = db.countUnfinishedDownloads();
        if (count > 0) {
            downloadsBadge.setVisibility(View.VISIBLE);
            downloadsBadge.setText(count > 9 ? "9+" : String.valueOf(count));
        } else {
            downloadsBadge.setVisibility(View.GONE);
        }
    }

    private void updateVideoUi() {
        int count = mediaItems.size();
        if (count > 0) {
            videoBadge.setVisibility(View.VISIBLE);
            videoBadge.setText(count > 9 ? "9+" : String.valueOf(count));
            videoButton.setImageTintList(ColorStateList.valueOf(Ui.attrColor(this, R.attr.velaAccent)));
        } else {
            videoBadge.setVisibility(View.GONE);
            videoButton.setImageTintList(ColorStateList.valueOf(Ui.attrColor(this, R.attr.velaText)));
        }
    }

    // ---------------------------------------------------------- media / bridge

    private class VelaBridge {
        @JavascriptInterface
        public void postMessage(String json) {
            if (json == null || json.length() > 220_000) return;
            runOnUiThread(() -> handleBridgeMessage(json));
        }
    }

    private void handleBridgeMessage(String json) {
        if (isFinishing() || isDestroyed()) return;
        try {
            JSONObject message = new JSONObject(json);
            String type = message.optString("type");
            if ("media".equals(type)) {
                JSONArray array = message.optJSONArray("items");
                LinkedHashMap<String, MediaItem> fresh = new LinkedHashMap<>();
                if (array != null) {
                    for (int i = 0; i < array.length() && fresh.size() < 40; i++) {
                        JSONObject obj = array.optJSONObject(i);
                        if (obj == null) continue;
                        MediaItem item = parseMedia(obj, message.optString("pageUrl"));
                        if (item == null) continue;
                        fresh.put(mediaKey(item), item);
                    }
                }
                // Keep native traffic detections that the page script has not reported yet.
                for (MediaItem sniffed : sniffedItems.values()) {
                    String key = mediaKey(sniffed);
                    if (!fresh.containsKey(key)) fresh.put(key, sniffed);
                }
                mediaItems.clear();
                mediaItems.putAll(fresh);
                updateVideoUi();
                updatePipParams();
                if (videosSheet != null && videosSheet.isShowing()) renderVideoRows();
            } else if ("state".equals(type)) {
                boolean wasPlaying = videoPlaying;
                videoPlaying = message.optBoolean("playing", false);
                videoWidth = message.optInt("width", videoWidth);
                videoHeight = message.optInt("height", videoHeight);
                videoDuration = message.optDouble("duration", videoDuration);
                if (wasPlaying != videoPlaying) updatePipParams();
            }
        } catch (Exception ignored) {
            // Malformed page data must never crash the browser.
        }
    }

    private MediaItem parseMedia(JSONObject obj, String pageUrl) {
        MediaItem item = new MediaItem();
        item.protectedStream = obj.optBoolean("protectedStream", false);
        String url = obj.optString("url", "");
        if (item.protectedStream) {
            item.url = "protected:stream";
        } else if (UrlHelper.isHttpUrl(url)) {
            item.url = url;
        } else {
            return null;
        }
        item.kind = obj.optString("kind", "");
        if (TextUtils.isEmpty(item.kind)) item.kind = MediaClassifier.classify(item.url, obj.optString("mime", ""));
        if (TextUtils.isEmpty(item.kind)) item.kind = MediaClassifier.DIRECT;
        item.title = obj.optString("title", "");
        item.pageTitle = obj.optString("pageTitle", "");
        item.poster = obj.optString("poster", "");
        item.mime = obj.optString("mime", "");
        item.origin = obj.optString("origin", "page");
        item.width = obj.optInt("width", 0);
        item.height = obj.optInt("height", 0);
        item.duration = obj.optDouble("duration", 0);
        item.pageUrl = UrlHelper.isHttpUrl(pageUrl) ? pageUrl : currentPageUrl();
        item.downloadable = !item.protectedStream && MediaClassifier.isDownloadable(item.kind)
                && obj.optBoolean("downloadable", true);
        item.id = mediaKey(item);
        return item;
    }

    private String mediaKey(MediaItem item) {
        return item.protectedStream ? "protected:stream" : MediaItem.keyFor(item.url);
    }

    private void addSniffedMedia(String url) {
        if (!UrlHelper.isHttpUrl(url)) return;
        String kind = MediaClassifier.classifyUrl(url);
        if (kind == null || MediaClassifier.isSegmentFile(url)) return;
        String key = MediaItem.keyFor(url);
        if (sniffedItems.containsKey(key)) return;
        MediaItem item = new MediaItem();
        item.url = url;
        item.kind = kind;
        Tab cur = currentTab();
        item.title = cur != null && !TextUtils.isEmpty(cur.title) ? cur.title : titleFromUrl(url);
        item.pageTitle = item.title;
        item.pageUrl = currentPageUrl();
        item.origin = "network";
        item.downloadable = MediaClassifier.isDownloadable(kind);
        item.id = key;
        sniffedItems.put(key, item);
        if (!mediaItems.containsKey(key)) {
            if (mediaItems.size() >= 40) return;
            mediaItems.put(key, item);
            updateVideoUi();
            updatePipParams();
            if (videosSheet != null && videosSheet.isShowing()) renderVideoRows();
        }
    }

    private void clearMedia() {
        mediaItems.clear();
        sniffedItems.clear();
        videoPlaying = false;
        videoWidth = 0;
        videoHeight = 0;
        videoDuration = 0;
        updateVideoUi();
    }

    private void evaluateJavascript(final String script) {
        if (webView == null) return;
        runOnUiThread(() -> {
            try {
                webView.evaluateJavascript(script, null);
            } catch (Exception ignored) {
            }
        });
    }

    // ------------------------------------------------------------ web callbacks

    private void handlePageStarted(String url) {
        if (UrlHelper.isHomeUrl(url)) {
            Tab cur = currentTab();
            if (cur != null) cur.url = "";
            pageLoading = false;
            pageProgress.setVisibility(View.INVISIBLE);
            errorVisible = false;
            failedUrl = null;
            errorView.setVisibility(View.GONE);
            homeVisible = true;
            homeView.setVisibility(View.VISIBLE);
            refreshHome();
            updateAddressBar();
            updateChrome();
            return;
        }
        if (!UrlHelper.isHttpUrl(url)) return;
        Tab cur = currentTab();
        if (cur == null) return;
        cur.url = url;
        homeVisible = false;
        errorVisible = false;
        failedUrl = null;
        homeView.setVisibility(View.GONE);
        errorView.setVisibility(View.GONE);
        pageLoading = true;
        pageProgress.setVisibility(View.VISIBLE);
        if (pageProgress.getProgress() < 10) pageProgress.setProgress(10);
        clearMedia();
        updateAddressBar();
        updateNavButtons();
        if (!documentStartInjected && !TextUtils.isEmpty(detectScript)) {
            webView.evaluateJavascript(injectedScript(), null);
        }
    }

    private void handlePageFinished(WebView view, String url) {
        if (UrlHelper.isHomeUrl(url)) {
            Tab tab = currentTab();
            if (tab != null && UrlHelper.isHomeUrl(tab.url)) {
                homeVisible = true;
                homeView.setVisibility(View.VISIBLE);
            }
            updateChrome();
            return;
        }
        if (!UrlHelper.isHttpUrl(url)) return;
        String currentWebUrl = view.getUrl();
        if (currentWebUrl != null && !currentWebUrl.equals(url)) return;
        Tab cur = currentTab();
        if (cur == null) return;
        pageLoading = false;
        pageProgress.setProgress(100);
        pageProgress.setVisibility(View.INVISIBLE);
        if (errorVisible) return;
        cur.url = url;
        cur.state = null;
        String title = view.getTitle();
        if (TextUtils.isEmpty(title) || title.equals(url)) title = UrlHelper.host(url);
        cur.title = title;
        if (!cur.incognito && settings.isSaveHistory()) {
            db.recordVisit(title, url);
        }
        String probe = "(function(){if(window.__vela){window.__vela.setSpeed(" + Float.toString(currentSpeed)
                + ");return window.__vela.rescan();}return -1;})()";
        view.evaluateJavascript(probe, value -> {
            if ((value == null || "null".equals(value) || "-1".equals(value)) && !TextUtils.isEmpty(detectScript)) {
                view.evaluateJavascript(injectedScript()
                        + "\n;(function(){if(window.__vela){window.__vela.setSpeed(" + Float.toString(currentSpeed)
                        + ");window.__vela.rescan();}})();", null);
            }
        });
        updateAddressBar();
        updateChrome();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (overviewPausedForResize) {
            handler.removeCallbacks(restoreOverviewRunnable);
            handler.postDelayed(restoreOverviewRunnable, 450);
        }
    }

    private class VelaWebViewClient extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            String url = request.getUrl().toString();
            if (UrlHelper.isHttpUrl(url)) {
                if (MediaClassifier.classifyUrl(url) != null) {
                    Tab cur = currentTab();
                    openPlayer(url, titleFromUrl(url), cur != null && UrlHelper.isHttpUrl(cur.url) ? cur.url : null);
                    return true;
                }
                return false;
            }
            if (url.startsWith("about:") || url.startsWith("javascript:") || url.startsWith("data:")) {
                return false;
            }
            openExternal(url);
            return true;
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            handlePageStarted(url);
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            handlePageFinished(view, url);
        }

        @Override
        public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
            super.doUpdateVisitedHistory(view, url, isReload);
            if (url == null || !UrlHelper.isHttpUrl(url) || homeVisible) return;
            Tab cur = currentTab();
            if (cur != null) {
                cur.url = url;
                if (!addressInput.hasFocus()) updateAddressBar();
                updateNavButtons();
            }
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (request == null || !request.isForMainFrame()) return;
            String url = request.getUrl().toString();
            if (!UrlHelper.isHttpUrl(url)) return;
            showError(url, error != null ? error.getErrorCode() : WebViewClient.ERROR_UNKNOWN);
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            try {
                if (request != null && request.getUrl() != null) {
                    final String url = request.getUrl().toString();
                    if (UrlHelper.isHttpUrl(url) && MediaClassifier.classifyUrl(url) != null
                            && !MediaClassifier.isSegmentFile(url)) {
                        runOnUiThread(() -> addSniffedMedia(url));
                    }
                }
            } catch (Exception ignored) {
            }
            return null;
        }
    }

    private class VelaChromeClient extends WebChromeClient {
        @Override
        public void onReceivedTitle(WebView view, String title) {
            Tab cur = currentTab();
            if (cur != null && !homeVisible && title != null && !title.trim().isEmpty()) {
                cur.title = title.trim();
                updateTabBadge();
            }
        }

        @Override
        public void onProgressChanged(WebView view, int newProgress) {
            if (pageLoading && newProgress < 100) {
                pageProgress.setVisibility(View.VISIBLE);
                pageProgress.setProgress(Math.max(5, newProgress));
            }
        }

        @Override
        public void onShowCustomView(View view, CustomViewCallback callback) {
            if (customView != null) {
                callback.onCustomViewHidden();
                return;
            }
            customView = view;
            customViewCallback = callback;
            isFullscreen = true;
            savedOrientation = getRequestedOrientation();
            if (view.getParent() instanceof ViewGroup) {
                ((ViewGroup) view.getParent()).removeView(view);
            }
            fullscreenContainer.addView(view, 0, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            fullscreenContainer.setVisibility(View.VISIBLE);
            fullscreenChips.setVisibility(View.VISIBLE);
            fullscreenChips.bringToFront();
            fullscreenContainer.setKeepScreenOn(true);
            hideSystemBarsForFullscreen();
            hideKeyboard();
            view.requestFocus();
            if (videoWidth > 0 && videoHeight > 0) {
                setRequestedOrientation(videoWidth >= videoHeight
                        ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        : ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
            }
            updateSpeedUi();
            if (pendingPip) {
                pendingPip = false;
                handler.postDelayed(MainActivity.this::enterPipNow, 350);
            }
        }

        @Override
        public void onHideCustomView() {
            hideCustomViewInternal(true);
        }

        @Override
        public void onPermissionRequest(PermissionRequest request) {
            if (request != null) request.deny();
        }

        @Override
        public boolean onJsAlert(WebView view, String url, String message, final android.webkit.JsResult result) {
            if (inPip || isFinishing() || isDestroyed()) {
                result.cancel();
                return true;
            }
            new AlertDialog.Builder(MainActivity.this)
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok, (dialog, which) -> result.confirm())
                    .setOnCancelListener(dialog -> result.cancel())
                    .show();
            return true;
        }

        @Override
        public boolean onJsConfirm(WebView view, String url, String message, final android.webkit.JsResult result) {
            if (inPip || isFinishing() || isDestroyed()) {
                result.cancel();
                return true;
            }
            new AlertDialog.Builder(MainActivity.this)
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok, (dialog, which) -> result.confirm())
                    .setNegativeButton(android.R.string.cancel, (dialog, which) -> result.cancel())
                    .setOnCancelListener(dialog -> result.cancel())
                    .show();
            return true;
        }
    }

    // ------------------------------------------------------ fullscreen and PiP

    private void hideSystemBarsForFullscreen() {
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        controller.hide(WindowInsetsCompat.Type.systemBars());
    }

    private void showSystemBars() {
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        controller.show(WindowInsetsCompat.Type.systemBars());
    }

    private void exitFullscreen() {
        if (!isFullscreen && customView == null) return;
        evaluateJavascript("window.__vela && window.__vela.exitFullscreen && window.__vela.exitFullscreen()");
        // Most players exit through document.exitFullscreen(); if they don't, hide the
        // custom view ourselves and let the callback finish the page-side cleanup.
        handler.postDelayed(() -> {
            if (isFullscreen) hideCustomViewInternal(true);
        }, 380);
    }

    private void hideCustomViewInternal(boolean notifyCallback) {
        if (customView == null && !isFullscreen) return;
        View view = customView;
        WebChromeClient.CustomViewCallback callback = customViewCallback;
        customView = null;
        customViewCallback = null;
        isFullscreen = false;
        pendingPip = false;
        if (view != null && view.getParent() instanceof ViewGroup) {
            ((ViewGroup) view.getParent()).removeView(view);
        }
        fullscreenContainer.setVisibility(View.GONE);
        fullscreenContainer.setKeepScreenOn(false);
        fullscreenChips.setVisibility(View.GONE);
        if (!inPip) showSystemBars();
        // While the window rotates back from fullscreen, overview mode can leave the
        // WebView zoomed out to fit the old landscape width. Disable it for the resize
        // and restore it once the new configuration has been laid out.
        if (webView != null) {
            overviewPausedForResize = true;
            webView.getSettings().setLoadWithOverviewMode(false);
            handler.removeCallbacks(restoreOverviewRunnable);
            handler.postDelayed(restoreOverviewRunnable, 1100);
        }
        setRequestedOrientation(savedOrientation == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                ? ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED : savedOrientation);
        savedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
        if (notifyCallback && callback != null) {
            try {
                callback.onCustomViewHidden();
            } catch (Exception ignored) {
            }
        }
        updateAddressBar();
        updateNavButtons();
    }

    private boolean supportsPip() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    private Rational pipAspectRatio() {
        int w = videoWidth;
        int h = videoHeight;
        if ((w <= 0 || h <= 0) && customView != null && customView.getWidth() > 0 && customView.getHeight() > 0) {
            w = customView.getWidth();
            h = customView.getHeight();
        }
        if (w <= 0 || h <= 0) {
            w = 16;
            h = 9;
        }
        double ratio = (double) w / (double) h;
        if (ratio > 2.39) {
            w = 239;
            h = 100;
        } else if (ratio < 1.0 / 2.39) {
            w = 100;
            h = 239;
        }
        int gcd = gcd(w, h);
        return new Rational(Math.max(1, w / gcd), Math.max(1, h / gcd));
    }

    private static int gcd(int a, int b) {
        while (b != 0) {
            int t = a % b;
            a = b;
            b = t;
        }
        return Math.max(1, a);
    }

    private PictureInPictureParams buildPipParams() {
        PictureInPictureParams.Builder builder = new PictureInPictureParams.Builder()
                .setAspectRatio(pipAspectRatio());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setSeamlessResizeEnabled(true);
        }
        return builder.build();
    }

    private void updatePipParams() {
        if (!supportsPip()) return;
        try {
            setPictureInPictureParams(buildPipParams());
        } catch (Exception ignored) {
        }
    }

    private void enterPipNow() {
        if (!supportsPip()) {
            Ui.toast(this, "Picture-in-picture needs Android 8.0 or newer");
            return;
        }
        try {
            boolean entered = enterPictureInPictureMode(buildPipParams());
            if (!entered) Ui.toast(this, "Picture-in-picture isn't available right now");
        } catch (Exception e) {
            Ui.toast(this, "Picture-in-picture isn't available right now");
        }
    }

    private void requestPip() {
        if (!supportsPip()) {
            Ui.toast(this, "Picture-in-picture needs Android 8.0 or newer");
            return;
        }
        if (isFullscreen || customView != null) {
            pendingPip = false;
            enterPipNow();
            return;
        }
        if (!videoPlaying && mediaItems.isEmpty()) {
            Ui.toast(this, "Play a video first, then tap PiP");
            return;
        }
        pendingPip = true;
        evaluateJavascript("window.__vela && window.__vela.requestFullscreen && window.__vela.requestFullscreen()");
        handler.postDelayed(() -> {
            if (pendingPip && !isFullscreen) {
                pendingPip = false;
                enterPipNow();
            }
        }, 650);
    }

    @Override
    protected void onUserLeaveHint() {
        if (!inPip && settings.isAutoPip() && supportsPip() && (isFullscreen || videoPlaying)) {
            enterPipNow();
        }
        super.onUserLeaveHint();
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        inPip = isInPictureInPictureMode;
        if (isInPictureInPictureMode) {
            toolbarArea.setVisibility(View.GONE);
            bottomBarWrapper.setVisibility(View.GONE);
            fullscreenChips.setVisibility(View.GONE);
            if (!isFullscreen) {
                homeView.setVisibility(View.GONE);
                errorView.setVisibility(View.GONE);
            }
            addressInput.clearFocus();
            hideKeyboard();
        } else {
            toolbarArea.setVisibility(View.VISIBLE);
            bottomBarWrapper.setVisibility(View.VISIBLE);
            fullscreenChips.setVisibility(isFullscreen ? View.VISIBLE : View.GONE);
            if (!isFullscreen) {
                if (homeVisible) homeView.setVisibility(View.VISIBLE);
                if (errorVisible) errorView.setVisibility(View.VISIBLE);
            }
            updateAddressBar();
            updateChrome();
            updatePipParams();
        }
    }

    // --------------------------------------------------------------- downloads

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
                && !notificationPermissionAsked) {
            notificationPermissionAsked = true;
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATIONS);
        }
    }

    private void onDownloadRequested(String url, String userAgent, String contentDisposition,
                                     String mimetype, long contentLength) {
        Tab cur = currentTab();
        if (cur != null && cur.incognito) {
            Ui.toast(this, "Downloads are off in private tabs");
            return;
        }
        if (url == null || url.startsWith("blob:")) {
            Ui.toast(this, "This stream is generated inside the browser and can't be downloaded");
            return;
        }
        if (!UrlHelper.isHttpUrl(url)) return;
        String fileName = FileNameSanitizer.fromContentDisposition(contentDisposition);
        if (TextUtils.isEmpty(fileName)) {
            String last = titleFromUrl(url);
            if (!TextUtils.isEmpty(last) && !last.equals(UrlHelper.host(url))) fileName = last;
        }
        String kind = MediaClassifier.classify(url, mimetype);
        if (MediaClassifier.HLS.equals(kind)) {
            if (TextUtils.isEmpty(fileName)) fileName = "vela-video.ts";
        } else {
            kind = "direct";
            if (TextUtils.isEmpty(fileName)) fileName = "vela-download.bin";
        }
        requestNotificationPermissionIfNeeded();
        DownloadService.enqueue(this, url, fileName, currentPageUrl(), kind, mimetype);
        Ui.toast(this, "Download started");
        updateDownloadsBadge();
    }

    // ------------------------------------------------------------------ sheets

    private void dismissSheets() {
        if (menuSheet != null) {
            try {
                menuSheet.dismiss();
            } catch (Exception ignored) {
            }
            menuSheet = null;
        }
        if (tabsSheet != null) {
            try {
                tabsSheet.dismiss();
            } catch (Exception ignored) {
            }
            tabsSheet = null;
        }
        if (videosSheet != null) {
            try {
                videosSheet.dismiss();
            } catch (Exception ignored) {
            }
            videosSheet = null;
        }
        sheetTabsContainer = null;
        sheetTabsSubtitle = null;
        sheetVideoContainer = null;
        sheetVideoSubtitle = null;
        sheetSpeedChips = null;
        sheetSpeedValue = null;
        speedChipViews.clear();
    }

    private void showMenuSheet() {
        if (menuSheet != null && menuSheet.isShowing()) {
            menuSheet.dismiss();
            return;
        }
        dismissSheets();
        View content = getLayoutInflater().inflate(R.layout.sheet_menu, null);
        menuContainer = content.findViewById(R.id.menuContainer);
        menuPageLabel = content.findViewById(R.id.menuPageLabel);
        Tab cur = currentTab();
        String label = homeVisible || cur == null ? "Start page" : (TextUtils.isEmpty(cur.title) ? "Page" : cur.title);
        menuPageLabel.setText(label);
        menuContainer.removeAllViews();

        boolean priv = cur != null && cur.incognito;
        boolean hasPage = cur != null && UrlHelper.isHttpUrl(cur.url) && !homeVisible;
        boolean bookmarked = hasPage && !priv && db.isBookmarked(cur.url);
        if (!priv) {
            addMenuRow(bookmarked ? R.drawable.ic_bookmark_filled : R.drawable.ic_bookmark,
                    bookmarked ? "Remove bookmark" : "Bookmark this page", null,
                    bookmarked ? R.attr.velaAccent : R.attr.velaText, this::toggleBookmark);
        }
        addMenuRow(R.drawable.ic_history, "History", null, R.attr.velaText,
                () -> launchActivity(HistoryActivity.class));
        addMenuRow(R.drawable.ic_download, "Downloads", null, R.attr.velaText,
                () -> launchActivity(DownloadsActivity.class));
        addMenuRow(R.drawable.ic_desktop, "Desktop site", settings.isDesktopMode() ? "On" : "Off",
                R.attr.velaText, this::toggleDesktopSite);
        if (videoPlaying || !mediaItems.isEmpty()) {
            addMenuRow(R.drawable.ic_pip, "Picture-in-picture", null, R.attr.velaText, () -> {
                dismissSheets();
                requestPip();
            });
        }
        addMenuRow(R.drawable.ic_share, "Share page", null, R.attr.velaText, this::sharePage);
        addMenuRow(R.drawable.ic_private, "New private tab", null, R.attr.velaText, () -> {
            dismissSheets();
            newTab(true);
        });
        addMenuRow(R.drawable.ic_settings, "Settings", null, R.attr.velaText,
                () -> launchActivity(SettingsActivity.class));

        menuSheet = BottomSheet.show(this, content);
        menuSheet.setOnDismissListener(dialog -> {
            menuSheet = null;
            menuContainer = null;
            menuPageLabel = null;
        });
    }

    private void addMenuRow(int iconRes, String label, String trailing, int iconAttr, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Ui.dp(this, 52));
        row.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        row.setBackgroundResource(selectableBackground());
        row.setClickable(true);
        row.setFocusable(true);

        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setImageTintList(ColorStateList.valueOf(Ui.attrColor(this, iconAttr)));
        row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22)));

        TextView text = new TextView(this);
        text.setText(label);
        text.setTextColor(Ui.attrColor(this, R.attr.velaText));
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textLp.setMarginStart(Ui.dp(this, 14));
        row.addView(text, textLp);

        if (trailing != null) {
            TextView extra = new TextView(this);
            extra.setText(trailing);
            extra.setTextColor(Ui.attrColor(this, R.attr.velaTextMuted));
            extra.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            row.addView(extra);
        }
        row.setOnClickListener(v -> action.run());
        menuContainer.addView(row);
    }

    private void launchActivity(Class<?> cls) {
        dismissSheets();
        startActivity(new Intent(this, cls));
    }

    private void toggleBookmark() {
        Tab cur = currentTab();
        dismissSheets();
        if (cur == null || !UrlHelper.isHttpUrl(cur.url) || homeVisible) {
            Ui.toast(this, "Open a page first");
            return;
        }
        if (cur.incognito) {
            Ui.toast(this, "Bookmarks are off in private tabs");
            return;
        }
        if (db.isBookmarked(cur.url)) {
            db.removeBookmark(cur.url);
            Ui.toast(this, "Bookmark removed");
        } else {
            db.addBookmark(cur.title, cur.url);
            Ui.toast(this, "Bookmarked");
        }
    }

    private void toggleDesktopSite() {
        dismissSheets();
        boolean enabled = !settings.isDesktopMode();
        settings.setDesktopMode(enabled);
        desktopMode = enabled;
        applyUserAgent(webView.getSettings());
        if (!homeVisible && UrlHelper.isHttpUrl(currentPageUrl())) webView.reload();
        Ui.toast(this, enabled ? "Desktop site on" : "Mobile site on");
    }

    private void sharePage() {
        Tab cur = currentTab();
        dismissSheets();
        if (cur == null || !UrlHelper.isHttpUrl(cur.url) || homeVisible) {
            Ui.toast(this, "Nothing to share yet");
            return;
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, cur.title);
        send.putExtra(Intent.EXTRA_TEXT, cur.url);
        try {
            startActivity(Intent.createChooser(send, "Share page"));
        } catch (Exception e) {
            Ui.toast(this, "No app can share this page");
        }
    }

    // ------------------------------------------------------------------- tabs sheet

    private void showTabsSheet() {
        dismissSheets();
        View content = getLayoutInflater().inflate(R.layout.sheet_tabs, null);
        sheetTabsContainer = content.findViewById(R.id.tabsContainer);
        sheetTabsSubtitle = content.findViewById(R.id.tabsSubtitle);
        content.findViewById(R.id.closeAllTabs).setOnClickListener(v -> {
            closeAllTabs();
            if (tabsSheet != null && tabsSheet.isShowing()) renderTabsSheet();
        });
        content.findViewById(R.id.newTabButton).setOnClickListener(v -> {
            dismissSheets();
            newTab(false);
        });
        content.findViewById(R.id.newPrivateTabButton).setOnClickListener(v -> {
            dismissSheets();
            newTab(true);
        });
        renderTabsSheet();
        tabsSheet = BottomSheet.show(this, content);
        tabsSheet.setOnDismissListener(dialog -> {
            tabsSheet = null;
            sheetTabsContainer = null;
            sheetTabsSubtitle = null;
        });
    }

    private void renderTabsSheet() {
        if (sheetTabsContainer == null) return;
        int privateCount = countPrivateTabs();
        sheetTabsSubtitle.setText(tabs.size() + (tabs.size() == 1 ? " tab" : " tabs")
                + (privateCount > 0 ? " • " + privateCount + " private" : ""));
        sheetTabsContainer.removeAllViews();
        for (int i = 0; i < tabs.size(); i++) {
            sheetTabsContainer.addView(buildTabRow(i));
        }
    }

    private View buildTabRow(final int index) {
        final Tab tab = tabs.get(index);
        boolean active = index == activeTab;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Ui.dp(this, 56));
        row.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8));
        if (active) {
            row.setBackground(Ui.rounded(Ui.attrColor(this, R.attr.velaAccentSoft), 12, this));
        } else {
            row.setBackgroundResource(selectableBackground());
        }
        row.setClickable(true);
        row.setFocusable(true);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.bottomMargin = Ui.dp(this, 4);
        row.setLayoutParams(rowLp);

        ImageView icon = new ImageView(this);
        icon.setImageResource(tab.incognito ? R.drawable.ic_private : R.drawable.ic_tab);
        icon.setImageTintList(ColorStateList.valueOf(Ui.attrColor(this,
                active || tab.incognito ? R.attr.velaAccent : R.attr.velaTextMuted)));
        row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20)));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textsLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textsLp.setMarginStart(Ui.dp(this, 12));

        TextView title = new TextView(this);
        title.setText(TextUtils.isEmpty(tab.title) ? "New tab" : tab.title);
        title.setTextColor(Ui.attrColor(this, R.attr.velaText));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);

        TextView subtitle = new TextView(this);
        String host = UrlHelper.isHomeUrl(tab.url) ? "Start page" : UrlHelper.host(tab.url);
        subtitle.setText(tab.incognito ? "Private • " + host : host);
        subtitle.setTextColor(Ui.attrColor(this, R.attr.velaTextMuted));
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        subtitle.setMaxLines(1);
        subtitle.setEllipsize(TextUtils.TruncateAt.END);

        texts.addView(title);
        texts.addView(subtitle);
        row.addView(texts, textsLp);

        ImageButton close = new ImageButton(this);
        close.setImageResource(R.drawable.ic_close);
        close.setImageTintList(ColorStateList.valueOf(Ui.attrColor(this, R.attr.velaTextMuted)));
        close.setBackgroundResource(selectableBackground());
        close.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
        close.setContentDescription("Close tab");
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36));
        closeLp.setMarginStart(Ui.dp(this, 4));
        close.setOnClickListener(v -> {
            closeTab(index);
            if (tabsSheet != null && tabsSheet.isShowing()) renderTabsSheet();
        });
        row.addView(close, closeLp);

        row.setOnClickListener(v -> {
            if (index != activeTab) switchToTab(index, true);
            dismissSheets();
        });
        return row;
    }

    // ------------------------------------------------------------------ videos sheet

    private void showVideosSheet() {
        if (homeVisible || currentTab() == null) {
            Ui.toast(this, "Open a video page first");
            return;
        }
        if (videosSheet != null && videosSheet.isShowing()) {
            videosSheet.dismiss();
            return;
        }
        dismissSheets();
        View content = getLayoutInflater().inflate(R.layout.sheet_videos, null);
        sheetVideoContainer = content.findViewById(R.id.videoContainer);
        sheetVideoSubtitle = content.findViewById(R.id.videoSubtitle);
        sheetSpeedChips = content.findViewById(R.id.speedChips);
        sheetSpeedValue = content.findViewById(R.id.speedValue);
        content.findViewById(R.id.videoRefresh).setOnClickListener(v -> {
            evaluateJavascript("window.__vela && window.__vela.rescan && window.__vela.rescan()");
            handler.postDelayed(() -> {
                if (videosSheet != null && videosSheet.isShowing()) renderVideoRows();
            }, 450);
        });
        speedChipViews.clear();
        sheetSpeedChips.removeAllViews();
        for (float rate : Settings.SPEEDS) {
            TextView chip = Ui.chip(this, Formatters.speed(rate), Math.abs(rate - currentSpeed) < 0.001f);
            chip.setTag(rate);
            chip.setOnClickListener(v -> applySpeedToPage((Float) v.getTag(), true));
            sheetSpeedChips.addView(chip);
            speedChipViews.add(chip);
        }
        updateSpeedUi();
        renderVideoRows();
        videosSheet = BottomSheet.show(this, content);
        videosSheet.setOnDismissListener(dialog -> {
            videosSheet = null;
            sheetVideoContainer = null;
            sheetVideoSubtitle = null;
            sheetSpeedChips = null;
            sheetSpeedValue = null;
            speedChipViews.clear();
        });
        evaluateJavascript("window.__vela && window.__vela.rescan && window.__vela.rescan()");
    }

    private void renderVideoRows() {
        if (sheetVideoContainer == null || sheetVideoSubtitle == null) return;
        sheetVideoContainer.removeAllViews();
        int ready = 0;
        for (MediaItem item : mediaItems.values()) if (item.downloadAllowed()) ready++;
        if (mediaItems.isEmpty()) {
            sheetVideoSubtitle.setText("Nothing detected yet");
            sheetVideoContainer.addView(buildEmptyVideoHint());
            return;
        }
        sheetVideoSubtitle.setText(mediaItems.size() + (mediaItems.size() == 1 ? " found" : " found")
                + " • " + ready + (ready == 1 ? " ready to download" : " ready to download"));
        for (MediaItem item : mediaItems.values()) {
            sheetVideoContainer.addView(buildVideoRow(item));
        }
    }

    private View buildEmptyVideoHint() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(Ui.dp(this, 18), Ui.dp(this, 28), Ui.dp(this, 18), Ui.dp(this, 20));

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_video);
        icon.setImageTintList(ColorStateList.valueOf(Ui.attrColor(this, R.attr.velaTextMuted)));
        box.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32)));

        TextView title = new TextView(this);
        title.setText("No videos detected yet");
        title.setTextColor(Ui.attrColor(this, R.attr.velaText));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = Ui.dp(this, 12);
        box.addView(title, tlp);

        TextView body = new TextView(this);
        body.setText("Start playing the video, then tap Scan again. Vela also watches network requests for .mp4, .m3u8 and .mpd files.");
        body.setTextColor(Ui.attrColor(this, R.attr.velaTextMuted));
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        body.setGravity(Gravity.CENTER);
        body.setLineSpacing(Ui.dp(this, 2), 1f);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = Ui.dp(this, 6);
        box.addView(body, blp);
        return box;
    }

    private View buildVideoRow(final MediaItem item) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        card.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = Ui.dp(this, 8);
        card.setLayoutParams(cardLp);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout tile = new FrameLayout(this);
        tile.setBackground(Ui.rounded(Ui.attrColor(this, R.attr.velaAccentSoft), 12, this));
        top.addView(tile, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));

        ImageView icon = new ImageView(this);
        icon.setImageResource(item.protectedStream ? R.drawable.ic_private : R.drawable.ic_video);
        icon.setImageTintList(ColorStateList.valueOf(Ui.attrColor(this, R.attr.velaAccent)));
        tile.addView(icon, new FrameLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22), Gravity.CENTER));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textsLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textsLp.setMarginStart(Ui.dp(this, 12));

        TextView title = new TextView(this);
        title.setText(item.shortTitle());
        title.setTextColor(Ui.attrColor(this, R.attr.velaText));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);

        TextView detail = new TextView(this);
        detail.setText(item.detailLine());
        detail.setTextColor(Ui.attrColor(this, R.attr.velaTextMuted));
        detail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        detail.setMaxLines(2);
        LinearLayout.LayoutParams detailLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        detailLp.topMargin = Ui.dp(this, 2);

        texts.addView(title);
        texts.addView(detail, detailLp);
        top.addView(texts, textsLp);
        card.addView(top);

        final Tab tab = currentTab();
        final boolean priv = tab != null && tab.incognito;
        String note = null;
        if (item.protectedStream) {
            note = "Stream only — generated in the player, cannot be downloaded";
        } else if (!item.downloadAllowed()) {
            if (MediaClassifier.DASH.equals(item.kind)) {
                note = "Playback only — DASH downloads aren't supported";
            } else if (!item.downloadable) {
                note = "Playback only";
            }
        } else if (priv) {
            note = "Downloads are off in private tabs";
        }

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionsLp.topMargin = Ui.dp(this, 10);

        if (note != null) {
            TextView noteView = new TextView(this);
            noteView.setText(note);
            noteView.setTextColor(Ui.attrColor(this, R.attr.velaTextMuted));
            noteView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            noteView.setLineSpacing(Ui.dp(this, 1), 1f);
            actions.addView(noteView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }

        if (item.playable()) {
            TextView play = Ui.textButton(this, "Play", false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 36));
            lp.setMarginStart(Ui.dp(this, 8));
            play.setLayoutParams(lp);
            play.setOnClickListener(v -> {
                dismissSheets();
                openPlayer(item.url, item.shortTitle(),
                        UrlHelper.isHttpUrl(item.pageUrl) ? item.pageUrl : currentPageUrl());
            });
            actions.addView(play);
        }

        if (item.downloadAllowed() && !priv) {
            final TextView download = Ui.textButton(this, "Download", true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 36));
            lp.setMarginStart(Ui.dp(this, 8));
            download.setLayoutParams(lp);
            download.setOnClickListener(v -> {
                requestNotificationPermissionIfNeeded();
                DownloadService.enqueue(MainActivity.this, item.url, item.shortTitle(),
                        currentPageUrl(), item.kind, item.mime);
                download.setEnabled(false);
                download.setText("Added");
                download.setAlpha(0.65f);
                Ui.toast(MainActivity.this, "Download started");
                updateDownloadsBadge();
            });
            actions.addView(download);
        }

        if (actions.getChildCount() > 0) card.addView(actions, actionsLp);
        return card;
    }

    // ------------------------------------------------------------------- speed

    private void applySpeedToPage(float rate, boolean persist) {
        float clamped = Math.max(0.25f, Math.min(4f, rate));
        currentSpeed = clamped;
        if (persist) settings.setDefaultSpeed(clamped);
        evaluateJavascript("window.__vela && window.__vela.setSpeed && window.__vela.setSpeed("
                + Float.toString(clamped) + ")");
        updateSpeedUi();
    }

    private void cycleSpeed() {
        int current = -1;
        for (int i = 0; i < Settings.SPEEDS.length; i++) {
            if (Math.abs(Settings.SPEEDS[i] - currentSpeed) < 0.01f) {
                current = i;
                break;
            }
        }
        float next = Settings.SPEEDS[(current + 1 + Settings.SPEEDS.length) % Settings.SPEEDS.length];
        applySpeedToPage(next, true);
    }

    private void updateSpeedUi() {
        String label = Formatters.speed(currentSpeed);
        if (fullscreenSpeedChip != null) fullscreenSpeedChip.setText(label);
        if (sheetSpeedValue != null) sheetSpeedValue.setText(label);
        for (TextView chip : speedChipViews) {
            Object tag = chip.getTag();
            boolean selected = tag instanceof Float && Math.abs((Float) tag - currentSpeed) < 0.001f;
            Ui.setChipSelected(chip, selected);
        }
    }
}
