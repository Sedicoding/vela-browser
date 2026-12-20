package io.vela.browser;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Rational;
import android.view.View;
import android.view.Window;
import android.webkit.CookieManager;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.OptIn;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import io.vela.browser.util.Formatters;
import io.vela.browser.util.Settings;
import io.vela.browser.util.Ui;
import io.vela.browser.util.UrlHelper;

/**
 * Native video player backed by Media3/ExoPlayer. Handles direct files, HLS, DASH,
 * downloaded content URIs, fullscreen playback, speed control and picture-in-picture.
 */
@OptIn(markerClass = UnstableApi.class)
public class PlayerActivity extends Activity {

    public static final String EXTRA_URI = "uri";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_PAGE_URL = "page_url";

    private PlayerView playerView;
    private ExoPlayer player;
    private TextView titleView;
    private TextView speedChip;
    private TextView pipChip;
    private LinearLayout topBar;
    private LinearLayout statusBox;
    private ProgressBar spinner;
    private TextView statusText;
    private Settings settings;
    private float speed = 1f;
    private boolean inPip = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        settings = Settings.get(this);
        speed = settings.getDefaultSpeed();
        Window window = getWindow();
        WindowCompat.setDecorFitsSystemWindows(window, false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            android.view.WindowManager.LayoutParams lp = window.getAttributes();
            lp.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(lp);
        }
        window.setStatusBarColor(Color.BLACK);
        window.setNavigationBarColor(Color.BLACK);
        setContentView(R.layout.activity_player);
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(window, window.getDecorView());
        controller.setAppearanceLightStatusBars(false);
        controller.setAppearanceLightNavigationBars(false);
        controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        controller.hide(WindowInsetsCompat.Type.systemBars());

        playerView = findViewById(R.id.playerView);
        titleView = findViewById(R.id.playerTitle);
        speedChip = findViewById(R.id.playerSpeed);
        pipChip = findViewById(R.id.playerPip);
        topBar = findViewById(R.id.playerTopBar);
        statusBox = findViewById(R.id.playerStatus);
        spinner = findViewById(R.id.playerSpinner);
        statusText = findViewById(R.id.playerStatusText);
        ImageButton back = findViewById(R.id.playerBack);
        Ui.applyInsets(topBar, true, false);

        String uri = getIntent().getStringExtra(EXTRA_URI);
        String title = getIntent().getStringExtra(EXTRA_TITLE);
        String pageUrl = getIntent().getStringExtra(EXTRA_PAGE_URL);
        if (TextUtils.isEmpty(uri)) {
            finish();
            return;
        }
        if (TextUtils.isEmpty(title)) title = titleFromUri(uri);
        titleView.setText(title);

        back.setOnClickListener(v -> finish());
        speedChip.setText(Formatters.speed(speed));
        speedChip.setOnClickListener(v -> cycleSpeed());
        if (supportsPip()) {
            pipChip.setOnClickListener(v -> enterPipNow());
        } else {
            pipChip.setVisibility(View.GONE);
        }

        playerView.setBackgroundColor(Color.BLACK);
        playerView.setShutterBackgroundColor(Color.BLACK);
        playerView.setUseController(true);
        playerView.setControllerShowTimeoutMs(3200);
        playerView.setControllerAutoShow(true);
        playerView.setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER);

        Uri mediaUri = Uri.parse(uri);
        MediaItem.Builder mediaBuilder = new MediaItem.Builder()
                .setUri(mediaUri)
                .setMediaMetadata(new MediaMetadata.Builder().setTitle(title).build());

        ExoPlayer.Builder builder = new ExoPlayer.Builder(this);
        if (UrlHelper.isHttpUrl(uri)) {
            Map<String, String> headers = new HashMap<>();
            if (UrlHelper.isHttpUrl(pageUrl)) headers.put("Referer", pageUrl);
            try {
                String cookie = CookieManager.getInstance().getCookie(uri);
                if (!TextUtils.isEmpty(cookie)) headers.put("Cookie", cookie);
            } catch (Exception ignored) {
            }
            DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                    .setUserAgent("Mozilla/5.0 (Linux; Android 14) Vela/1.0")
                    .setConnectTimeoutMs(20_000)
                    .setReadTimeoutMs(30_000)
                    .setAllowCrossProtocolRedirects(true)
                    .setDefaultRequestProperties(headers);
            DefaultDataSource.Factory dataSource = new DefaultDataSource.Factory(this, http);
            builder.setMediaSourceFactory(new DefaultMediaSourceFactory(dataSource));
        }
        player = builder.build();
        player.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(), true);
        player.setHandleAudioBecomingNoisy(true);
        player.setPlaybackSpeed(speed);
        player.setMediaItem(mediaBuilder.build());
        player.setPlayWhenReady(true);
        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_BUFFERING) {
                    spinner.setVisibility(View.VISIBLE);
                    statusText.setText("Buffering…");
                    statusBox.setVisibility(inPip ? View.GONE : View.VISIBLE);
                } else if (state == Player.STATE_READY || state == Player.STATE_ENDED) {
                    statusBox.setVisibility(View.GONE);
                }
            }

            @Override
            public void onVideoSizeChanged(VideoSize videoSize) {
                updatePipParams();
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                showPlayerError(error);
            }
        });
        playerView.setPlayer(player);
        player.prepare();
        updatePipParams();
    }

    private void cycleSpeed() {
        int current = -1;
        for (int i = 0; i < Settings.SPEEDS.length; i++) {
            if (Math.abs(Settings.SPEEDS[i] - speed) < 0.01f) {
                current = i;
                break;
            }
        }
        speed = Settings.SPEEDS[(current + 1 + Settings.SPEEDS.length) % Settings.SPEEDS.length];
        if (player != null) player.setPlaybackSpeed(speed);
        settings.setDefaultSpeed(speed);
        speedChip.setText(Formatters.speed(speed));
    }

    private void showPlayerError(PlaybackException error) {
        spinner.setVisibility(View.GONE);
        statusText.setText(friendlyError(error));
        statusBox.setVisibility(inPip ? View.GONE : View.VISIBLE);
    }

    private String friendlyError(PlaybackException error) {
        int code = error == null ? PlaybackException.ERROR_CODE_UNSPECIFIED : error.errorCode;
        if (code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                || code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                || code == PlaybackException.ERROR_CODE_IO_UNSPECIFIED) {
            return "Couldn't reach the video source.\nCheck your connection and try again.";
        }
        if (code == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS) {
            return "The server refused the video request.\nThe link may have expired or need a browser session.";
        }
        if (code == PlaybackException.ERROR_CODE_DECODING_FAILED
                || code == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                || code == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED) {
            return "This video format isn't supported by your device.";
        }
        return "This video could not be played.";
    }

    private String titleFromUri(String uri) {
        String value = uri;
        int hash = value.indexOf('#');
        if (hash >= 0) value = value.substring(0, hash);
        int query = value.indexOf('?');
        if (query >= 0) value = value.substring(0, query);
        int slash = value.lastIndexOf('/');
        String last = slash >= 0 ? value.substring(slash + 1) : value;
        last = UrlHelper.safeDecode(last);
        return TextUtils.isEmpty(last) ? "Video" : last;
    }

    // ---------------------------------------------------------------- PiP

    private boolean supportsPip() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    private Rational pipAspectRatio() {
        int w = 16;
        int h = 9;
        if (player != null) {
            VideoSize size = player.getVideoSize();
            if (size.width > 0 && size.height > 0) {
                w = size.width;
                h = size.height;
            }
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

    @Override
    protected void onUserLeaveHint() {
        if (!inPip && settings.isAutoPip() && supportsPip() && player != null && player.isPlaying()) {
            enterPipNow();
        }
        super.onUserLeaveHint();
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        inPip = isInPictureInPictureMode;
        topBar.setVisibility(inPip ? View.GONE : View.VISIBLE);
        if (inPip) {
            statusBox.setVisibility(View.GONE);
        } else if (player != null && player.getPlaybackState() == Player.STATE_BUFFERING) {
            statusBox.setVisibility(View.VISIBLE);
        }
    }

    // ------------------------------------------------------------- lifecycle

    @Override
    protected void onStop() {
        super.onStop();
        // An activity that is visible in PiP is paused, not stopped, so reaching onStop
        // means the player is no longer on screen (including after PiP is closed).
        if (player != null) {
            player.setPlayWhenReady(false);
        }
    }

    @Override
    protected void onDestroy() {
        if (player != null) {
            playerView.setPlayer(null);
            player.release();
            player = null;
        }
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && !inPip) {
            WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
            controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            controller.hide(WindowInsetsCompat.Type.systemBars());
        }
    }
}
