package io.vela.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.vela.browser.data.BrowserDatabase;
import io.vela.browser.data.DownloadItem;
import io.vela.browser.download.DownloadService;
import io.vela.browser.util.DownloadEvents;
import io.vela.browser.util.Formatters;
import io.vela.browser.util.MediaClassifier;
import io.vela.browser.util.ThemeManager;
import io.vela.browser.util.Ui;
import io.vela.browser.util.UrlHelper;

/** Download manager: live progress, pause/resume/cancel, retry, open and delete. */
public class DownloadsActivity extends Activity {

    private BrowserDatabase db;
    private final List<DownloadItem> items = new ArrayList<>();
    private DownloadAdapter adapter;
    private ListView listView;
    private View emptyView;
    private TextView summaryView;
    private ImageButton clearButton;
    private ExecutorService cleanupExecutor;
    private final DownloadEvents.Listener listener = this::refresh;
    private int appliedThemeStyle;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        appliedThemeStyle = ThemeManager.apply(this);
        super.onCreate(savedInstanceState);
        db = BrowserDatabase.get(this);
        cleanupExecutor = Executors.newSingleThreadExecutor();
        setContentView(R.layout.activity_downloads);
        ThemeManager.applySystemBars(this);

        LinearLayout toolbar = findViewById(R.id.toolbarArea);
        Ui.applyInsets(toolbar, true, false);
        listView = findViewById(R.id.downloadList);
        emptyView = findViewById(R.id.emptyView);
        summaryView = findViewById(R.id.downloadsSummary);
        clearButton = findViewById(R.id.actionButton);
        final ListView list = listView;
        final int baseBottom = list.getPaddingBottom();
        final int baseLeft = list.getPaddingLeft();
        final int baseRight = list.getPaddingRight();
        ViewCompat.setOnApplyWindowInsetsListener(list, (v, insets) -> {
            Insets in = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(baseLeft + in.left, v.getPaddingTop(), baseRight + in.right, baseBottom + in.bottom);
            return insets;
        });
        ViewCompat.requestApplyInsets(list);
        final View rootBottom = findViewById(R.id.storageNote);
        Ui.applyInsets(rootBottom, false, true);

        findViewById(R.id.backButton).setOnClickListener(v -> finish());
        findViewById(R.id.titleView);
        clearButton.setOnClickListener(v -> confirmClearFinished());

        adapter = new DownloadAdapter();
        listView.setAdapter(adapter);
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (ThemeManager.styleFor(this) != appliedThemeStyle) {
            recreate();
            return;
        }
        refresh();
    }

    @Override
    protected void onStart() {
        super.onStart();
        DownloadEvents.addListener(listener);
        refresh();
    }

    @Override
    protected void onStop() {
        DownloadEvents.removeListener(listener);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        DownloadEvents.removeListener(listener);
        if (cleanupExecutor != null) cleanupExecutor.shutdown();
        super.onDestroy();
    }

    private void refresh() {
        if (adapter == null || isFinishing() || isDestroyed()) return;
        items.clear();
        items.addAll(db.getDownloads());
        int unfinished = 0;
        long completedBytes = 0;
        boolean hasTerminal = false;
        for (DownloadItem d : items) {
            if (d.isUnfinished()) unfinished++;
            if (DownloadItem.STATUS_COMPLETED.equals(d.status)) completedBytes += d.totalBytes;
            if (d.isTerminal()) hasTerminal = true;
        }
        adapter.notifyDataSetChanged();
        boolean empty = items.isEmpty();
        listView.setVisibility(empty ? View.GONE : View.VISIBLE);
        emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        summaryView.setVisibility(empty ? View.GONE : View.VISIBLE);
        clearButton.setVisibility(hasTerminal ? View.VISIBLE : View.GONE);
        if (!empty) {
            StringBuilder sb = new StringBuilder();
            sb.append(items.size()).append(items.size() == 1 ? " download" : " downloads");
            if (unfinished > 0) sb.append(" • ").append(unfinished).append(" in progress");
            sb.append(" • ").append(Formatters.bytes(completedBytes)).append(" saved");
            summaryView.setText(sb.toString());
        }
    }

    private void confirmClearFinished() {
        new AlertDialog.Builder(this)
                .setTitle("Clear finished downloads?")
                .setMessage("Completed files and failed records will be removed. Files saved in Downloads/Vela are deleted too.")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Clear", (dialog, which) -> {
                    for (DownloadItem item : new ArrayList<>(items)) {
                        if (DownloadItem.STATUS_COMPLETED.equals(item.status)) {
                            deleteCompleted(item);
                        } else if (DownloadItem.STATUS_FAILED.equals(item.status)) {
                            DownloadService.cancel(this, item.id);
                        }
                    }
                    refresh();
                })
                .show();
    }

    private void deleteCompleted(final DownloadItem item) {
        db.deleteDownloadRow(item.id);
        final String publicUri = item.publicUri;
        final String filePath = item.filePath;
        cleanupExecutor.execute(() -> {
            if (!TextUtils.isEmpty(publicUri)) {
                try {
                    getContentResolver().delete(Uri.parse(publicUri), null, null);
                } catch (Exception ignored) {
                }
            }
            if (!TextUtils.isEmpty(filePath)) {
                try {
                    new File(filePath).delete();
                    new File(filePath + ".part").delete();
                } catch (Exception ignored) {
                }
            }
        });
        DownloadEvents.notifyChanged();
    }

    private void openCompleted(DownloadItem item) {
        Uri uri = null;
        try {
            if (!TextUtils.isEmpty(item.publicUri)) {
                uri = Uri.parse(item.publicUri);
            } else if (!TextUtils.isEmpty(item.filePath) && new File(item.filePath).exists()) {
                uri = FileProvider.getUriForFile(this, getPackageName() + ".files", new File(item.filePath));
            }
        } catch (Exception ignored) {
        }
        if (uri == null) {
            Ui.toast(this, "That file is no longer on this device");
            return;
        }
        boolean video = isVideo(item);
        if (video) {
            startActivity(new Intent(this, PlayerActivity.class)
                    .putExtra(PlayerActivity.EXTRA_URI, uri.toString())
                    .putExtra(PlayerActivity.EXTRA_TITLE, item.title)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            return;
        }
        Intent view = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, TextUtils.isEmpty(item.mime) ? "*/*" : item.mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(view);
        } catch (Exception e) {
            Ui.toast(this, "No app can open this file");
        }
    }

    private boolean isVideo(DownloadItem item) {
        if (MediaClassifier.HLS.equals(item.kind) || MediaClassifier.DIRECT.equals(item.kind)) return true;
        String mime = item.mime == null ? "" : item.mime.toLowerCase(Locale.ROOT);
        if (mime.startsWith("video/")) return true;
        String name = !TextUtils.isEmpty(item.title) ? item.title.toLowerCase(Locale.ROOT) : "";
        return name.matches(".*\\.(mp4|m4v|webm|mkv|mov|ts|3gp|ogv)$");
    }

    private class DownloadAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public DownloadItem getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return items.get(position).id;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            Holder holder;
            if (convertView == null) {
                convertView = buildRow();
                holder = (Holder) convertView.getTag();
            } else {
                holder = (Holder) convertView.getTag();
            }
            bind(holder, getItem(position));
            return convertView;
        }
    }

    private static class Holder {
        TextView title;
        TextView detail;
        TextView status;
        ProgressBar progress;
        LinearLayout actions;
        ImageView icon;
    }

    private View buildRow() {
        FrameLayout outer = new FrameLayout(this);
        outer.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4));
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        card.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        outer.addView(card, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout tile = new FrameLayout(this);
        tile.setBackground(Ui.rounded(Ui.attrColor(this, R.attr.velaAccentSoft), 11, this));
        top.addView(tile, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_video);
        icon.setImageTintList(android.content.res.ColorStateList.valueOf(Ui.attrColor(this, R.attr.velaAccent)));
        tile.addView(icon, new FrameLayout.LayoutParams(Ui.dp(this, 21), Ui.dp(this, 21), Gravity.CENTER));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textsLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textsLp.setMarginStart(Ui.dp(this, 12));
        TextView title = new TextView(this);
        title.setTextColor(Ui.attrColor(this, R.attr.velaText));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        TextView detail = new TextView(this);
        detail.setTextColor(Ui.attrColor(this, R.attr.velaTextMuted));
        detail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        detail.setMaxLines(1);
        detail.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams detailLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        detailLp.topMargin = Ui.dp(this, 2);
        texts.addView(title);
        texts.addView(detail, detailLp);
        top.addView(texts, textsLp);
        card.addView(top);

        ProgressBar progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.attrColor(this, R.attr.velaAccent)));
        progress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Ui.attrColor(this, R.attr.velaDivider)));
        LinearLayout.LayoutParams progressLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 5));
        progressLp.topMargin = Ui.dp(this, 10);
        card.addView(progress, progressLp);

        TextView status = new TextView(this);
        status.setTextColor(Ui.attrColor(this, R.attr.velaTextMuted));
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        status.setLineSpacing(Ui.dp(this, 1), 1f);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusLp.topMargin = Ui.dp(this, 8);
        card.addView(status, statusLp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionsLp.topMargin = Ui.dp(this, 10);
        card.addView(actions, actionsLp);

        Holder holder = new Holder();
        holder.title = title;
        holder.detail = detail;
        holder.status = status;
        holder.progress = progress;
        holder.actions = actions;
        holder.icon = icon;
        outer.setTag(holder);
        return outer;
    }

    private void bind(final Holder h, final DownloadItem item) {
        h.title.setText(TextUtils.isEmpty(item.title) ? "Download" : item.title);
        String kindLabel = MediaClassifier.HLS.equals(item.kind) ? "HLS video" : "File";
        h.detail.setText(kindLabel + " • " + UrlHelper.host(item.url)
                + (TextUtils.isEmpty(item.mime) ? "" : " • " + shortMime(item.mime)));
        h.icon.setImageResource(isVideo(item) ? R.drawable.ic_video : R.drawable.ic_download);

        boolean running = DownloadItem.STATUS_RUNNING.equals(item.status);
        boolean queued = DownloadItem.STATUS_QUEUED.equals(item.status);
        boolean paused = DownloadItem.STATUS_PAUSED.equals(item.status);
        boolean completed = DownloadItem.STATUS_COMPLETED.equals(item.status);
        boolean failed = DownloadItem.STATUS_FAILED.equals(item.status);

        int progress = Formatters.progress(item);
        boolean indeterminate = running && item.totalBytes <= 0 && item.segmentsTotal <= 0;
        h.progress.setVisibility(completed || failed ? View.GONE : View.VISIBLE);
        h.progress.setIndeterminate(indeterminate);
        if (!indeterminate) h.progress.setProgress(progress);

        String status;
        if (running) {
            if (item.totalBytes > 0) {
                status = "Downloading • " + progress + "% • " + Formatters.bytes(item.downloadedBytes)
                        + " of " + Formatters.bytes(item.totalBytes);
            } else if (item.segmentsTotal > 0) {
                status = "Downloading • segment " + Math.min(item.segmentsDone + 1, item.segmentsTotal)
                        + " of " + item.segmentsTotal + " • " + Formatters.bytes(item.downloadedBytes) + " saved";
            } else {
                status = "Downloading • " + Formatters.bytes(item.downloadedBytes) + " saved";
            }
        } else if (queued) {
            status = "Queued — waiting for the current download";
        } else if (paused) {
            if (item.totalBytes > 0) {
                status = "Paused • " + progress + "% • " + Formatters.bytes(item.downloadedBytes)
                        + " of " + Formatters.bytes(item.totalBytes);
            } else if (item.segmentsTotal > 0) {
                status = "Paused • " + item.segmentsDone + " of " + item.segmentsTotal
                        + " segments • " + Formatters.bytes(item.downloadedBytes) + " saved";
            } else {
                status = "Paused • " + Formatters.bytes(item.downloadedBytes) + " saved";
            }
        } else if (completed) {
            status = "Completed • " + Formatters.bytes(item.totalBytes) + " • "
                    + (TextUtils.isEmpty(item.publicUri) ? "saved in Vela's Downloads folder" : "saved to Downloads/Vela");
        } else {
            status = "Failed" + (TextUtils.isEmpty(item.error) ? "" : " • " + item.error);
        }
        h.status.setText(status);

        h.actions.removeAllViews();
        if (running || queued) {
            TextView pause = smallButton("Pause", true, Ui.attrColor(this, R.attr.velaOnAccent));
            pause.setLayoutParams(buttonLp(false));
            pause.setOnClickListener(v -> DownloadService.pause(this, item.id));
            h.actions.addView(pause);
            TextView cancel = smallButton("Cancel", false, Ui.attrColor(this, R.attr.velaDanger));
            cancel.setLayoutParams(buttonLp(true));
            cancel.setOnClickListener(v -> DownloadService.cancel(this, item.id));
            h.actions.addView(cancel);
        } else if (paused) {
            TextView resume = smallButton("Resume", true, Ui.attrColor(this, R.attr.velaOnAccent));
            resume.setLayoutParams(buttonLp(false));
            resume.setOnClickListener(v -> DownloadService.resume(this, item.id));
            h.actions.addView(resume);
            TextView cancel = smallButton("Cancel", false, Ui.attrColor(this, R.attr.velaDanger));
            cancel.setLayoutParams(buttonLp(true));
            cancel.setOnClickListener(v -> DownloadService.cancel(this, item.id));
            h.actions.addView(cancel);
        } else if (failed) {
            TextView retry = smallButton("Retry", true, Ui.attrColor(this, R.attr.velaOnAccent));
            retry.setLayoutParams(buttonLp(false));
            retry.setOnClickListener(v -> DownloadService.resume(this, item.id));
            h.actions.addView(retry);
            TextView remove = smallButton("Delete", false, Ui.attrColor(this, R.attr.velaDanger));
            remove.setLayoutParams(buttonLp(true));
            remove.setOnClickListener(v -> DownloadService.cancel(this, item.id));
            h.actions.addView(remove);
        } else if (completed) {
            TextView open = smallButton(isVideo(item) ? "Play" : "Open", true, Ui.attrColor(this, R.attr.velaOnAccent));
            open.setLayoutParams(buttonLp(false));
            open.setOnClickListener(v -> openCompleted(item));
            h.actions.addView(open);
            TextView remove = smallButton("Delete", false, Ui.attrColor(this, R.attr.velaDanger));
            remove.setLayoutParams(buttonLp(true));
            remove.setOnClickListener(v -> {
                new AlertDialog.Builder(this)
                        .setTitle("Delete download?")
                        .setMessage(item.title + "\nThis removes the file from your device.")
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton("Delete", (dialog, which) -> {
                            deleteCompleted(item);
                            refresh();
                        })
                        .show();
            });
            h.actions.addView(remove);
        }
    }

    private LinearLayout.LayoutParams buttonLp(boolean marginStart) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 36));
        if (marginStart) lp.setMarginStart(Ui.dp(this, 8));
        return lp;
    }

    private TextView smallButton(String text, boolean primary, int textColor) {
        TextView button = Ui.textButton(this, text, primary);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        button.setPadding(Ui.dp(this, 14), Ui.dp(this, 6), Ui.dp(this, 14), Ui.dp(this, 6));
        button.setTextColor(textColor);
        return button;
    }

    private String shortMime(String mime) {
        if (mime == null) return "";
        int semi = mime.indexOf(';');
        String value = semi >= 0 ? mime.substring(0, semi) : mime;
        return value.trim();
    }
}
