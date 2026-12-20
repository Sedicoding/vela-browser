package io.vela.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.util.ArrayList;
import java.util.List;

import io.vela.browser.data.BrowserDatabase;
import io.vela.browser.data.HistoryItem;
import io.vela.browser.util.ThemeManager;
import io.vela.browser.util.Ui;
import io.vela.browser.util.UrlHelper;

public class HistoryActivity extends Activity {

    private BrowserDatabase db;
    private final List<HistoryItem> items = new ArrayList<>();
    private HistoryAdapter adapter;
    private ListView listView;
    private View emptyView;
    private ImageButton clearButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeManager.apply(this);
        super.onCreate(savedInstanceState);
        db = BrowserDatabase.get(this);
        setContentView(R.layout.activity_collection);
        ThemeManager.applySystemBars(this);

        LinearLayout toolbar = findViewById(R.id.toolbarArea);
        Ui.applyInsets(toolbar, true, false);
        ((TextView) findViewById(R.id.titleView)).setText(R.string.history);
        findViewById(R.id.backButton).setOnClickListener(v -> finish());
        clearButton = findViewById(R.id.actionButton);
        clearButton.setImageResource(R.drawable.ic_trash);
        clearButton.setContentDescription("Clear history");
        clearButton.setOnClickListener(v -> confirmClear());

        listView = findViewById(R.id.listView);
        emptyView = findViewById(R.id.emptyView);
        Ui.applyInsets(listView, false, true);
        Ui.applyInsets(emptyView, false, true);

        ((ImageView) findViewById(R.id.emptyIcon)).setImageResource(R.drawable.ic_history);
        ((TextView) findViewById(R.id.emptyTitle)).setText(R.string.empty_history_title);
        ((TextView) findViewById(R.id.emptyBody)).setText(R.string.empty_history_body);

        adapter = new HistoryAdapter();
        listView.setAdapter(adapter);
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        items.clear();
        items.addAll(db.getHistory(500));
        adapter.notifyDataSetChanged();
        boolean empty = items.isEmpty();
        listView.setVisibility(empty ? View.GONE : View.VISIBLE);
        emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        clearButton.setVisibility(empty ? View.GONE : View.VISIBLE);
    }

    private void confirmClear() {
        new AlertDialog.Builder(this)
                .setTitle("Clear history?")
                .setMessage("All visited pages will be removed from history. Bookmarks and downloads are kept.")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Clear", (dialog, which) -> {
                    db.clearHistory();
                    refresh();
                })
                .show();
    }

    private void openInBrowser(String url) {
        startActivity(new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_URL, url));
    }

    private class HistoryAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public HistoryItem getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return items.get(position).id;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            final HistoryItem item = getItem(position);
            LinearLayout row = new LinearLayout(HistoryActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(HistoryActivity.this, 16), Ui.dp(HistoryActivity.this, 12),
                    Ui.dp(HistoryActivity.this, 8), Ui.dp(HistoryActivity.this, 12));
            row.setBackgroundResource(selectableBackground());
            row.setClickable(true);
            row.setFocusable(true);

            ImageView icon = new ImageView(HistoryActivity.this);
            icon.setImageResource(R.drawable.ic_history);
            icon.setImageTintList(android.content.res.ColorStateList.valueOf(
                    Ui.attrColor(HistoryActivity.this, R.attr.velaTextMuted)));
            row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(HistoryActivity.this, 20), Ui.dp(HistoryActivity.this, 20)));

            LinearLayout texts = new LinearLayout(HistoryActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams textsLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            textsLp.setMarginStart(Ui.dp(HistoryActivity.this, 14));
            TextView title = new TextView(HistoryActivity.this);
            title.setText(TextUtils.isEmpty(item.title) ? UrlHelper.host(item.url) : item.title);
            title.setTextColor(Ui.attrColor(HistoryActivity.this, R.attr.velaText));
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            title.setMaxLines(1);
            title.setEllipsize(TextUtils.TruncateAt.END);
            TextView sub = new TextView(HistoryActivity.this);
            sub.setText(UrlHelper.host(item.url) + " • " + DateUtils.getRelativeTimeSpanString(
                    item.visitedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS));
            sub.setTextColor(Ui.attrColor(HistoryActivity.this, R.attr.velaTextMuted));
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            sub.setMaxLines(1);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            subLp.topMargin = Ui.dp(HistoryActivity.this, 2);
            texts.addView(title);
            texts.addView(sub, subLp);
            row.addView(texts, textsLp);

            ImageButton remove = new ImageButton(HistoryActivity.this);
            remove.setImageResource(R.drawable.ic_close);
            remove.setImageTintList(android.content.res.ColorStateList.valueOf(
                    Ui.attrColor(HistoryActivity.this, R.attr.velaTextMuted)));
            remove.setBackgroundResource(selectableBackground());
            remove.setPadding(Ui.dp(HistoryActivity.this, 9), Ui.dp(HistoryActivity.this, 9),
                    Ui.dp(HistoryActivity.this, 9), Ui.dp(HistoryActivity.this, 9));
            remove.setContentDescription("Remove from history");
            remove.setOnClickListener(v -> {
                db.deleteHistory(item.id);
                refresh();
            });
            row.addView(remove, new LinearLayout.LayoutParams(Ui.dp(HistoryActivity.this, 38), Ui.dp(HistoryActivity.this, 38)));

            row.setOnClickListener(v -> openInBrowser(item.url));
            return row;
        }
    }

    private int selectableBackground() {
        TypedValue value = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, value, true)) {
            return value.resourceId;
        }
        return 0;
    }
}
