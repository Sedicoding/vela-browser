package io.vela.browser;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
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
import android.widget.TextView;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.util.ArrayList;
import java.util.List;

import io.vela.browser.data.BookmarkItem;
import io.vela.browser.data.BrowserDatabase;
import io.vela.browser.util.ThemeManager;
import io.vela.browser.util.Ui;
import io.vela.browser.util.UrlHelper;

public class BookmarksActivity extends Activity {

    private BrowserDatabase db;
    private final List<BookmarkItem> items = new ArrayList<>();
    private BookmarkAdapter adapter;
    private ListView listView;
    private View emptyView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeManager.apply(this);
        super.onCreate(savedInstanceState);
        db = BrowserDatabase.get(this);
        setContentView(R.layout.activity_collection);
        ThemeManager.applySystemBars(this);

        LinearLayout toolbar = findViewById(R.id.toolbarArea);
        Ui.applyInsets(toolbar, true, false);
        TextView title = findViewById(R.id.titleView);
        title.setText(R.string.bookmarks);
        findViewById(R.id.backButton).setOnClickListener(v -> finish());

        listView = findViewById(R.id.listView);
        emptyView = findViewById(R.id.emptyView);
        Ui.applyInsets(listView, false, true);
        Ui.applyInsets(emptyView, false, true);

        ((ImageView) findViewById(R.id.emptyIcon)).setImageResource(R.drawable.ic_bookmark);
        ((TextView) findViewById(R.id.emptyTitle)).setText(R.string.empty_bookmarks_title);
        ((TextView) findViewById(R.id.emptyBody)).setText(R.string.empty_bookmarks_body);

        adapter = new BookmarkAdapter();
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
        items.addAll(db.getBookmarks());
        adapter.notifyDataSetChanged();
        boolean empty = items.isEmpty();
        listView.setVisibility(empty ? View.GONE : View.VISIBLE);
        emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
    }

    private void openInBrowser(String url) {
        startActivity(new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_URL, url));
    }

    private class BookmarkAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public BookmarkItem getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return items.get(position).id;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            final BookmarkItem item = getItem(position);
            LinearLayout row = new LinearLayout(BookmarksActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(BookmarksActivity.this, 16), Ui.dp(BookmarksActivity.this, 12),
                    Ui.dp(BookmarksActivity.this, 8), Ui.dp(BookmarksActivity.this, 12));
            row.setBackgroundResource(selectableBackground());
            row.setClickable(true);
            row.setFocusable(true);

            String host = UrlHelper.host(item.url);
            String letter = host.isEmpty() ? "?" : host.substring(0, 1).toUpperCase(java.util.Locale.ROOT);
            TextView tile = new TextView(BookmarksActivity.this);
            tile.setText(letter);
            tile.setTextColor(Ui.attrColor(BookmarksActivity.this, R.attr.velaAccent));
            tile.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            tile.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tile.setGravity(Gravity.CENTER);
            tile.setBackground(Ui.rounded(Ui.attrColor(BookmarksActivity.this, R.attr.velaAccentSoft), 11, BookmarksActivity.this));
            row.addView(tile, new LinearLayout.LayoutParams(Ui.dp(BookmarksActivity.this, 38), Ui.dp(BookmarksActivity.this, 38)));

            LinearLayout texts = new LinearLayout(BookmarksActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams textsLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            textsLp.setMarginStart(Ui.dp(BookmarksActivity.this, 12));
            TextView title = new TextView(BookmarksActivity.this);
            title.setText(TextUtils.isEmpty(item.title) ? host : item.title);
            title.setTextColor(Ui.attrColor(BookmarksActivity.this, R.attr.velaText));
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            title.setMaxLines(1);
            title.setEllipsize(TextUtils.TruncateAt.END);
            TextView hostView = new TextView(BookmarksActivity.this);
            hostView.setText(host);
            hostView.setTextColor(Ui.attrColor(BookmarksActivity.this, R.attr.velaTextMuted));
            hostView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            hostView.setMaxLines(1);
            hostView.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams hostLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hostLp.topMargin = Ui.dp(BookmarksActivity.this, 2);
            texts.addView(title);
            texts.addView(hostView, hostLp);
            row.addView(texts, textsLp);

            ImageButton remove = new ImageButton(BookmarksActivity.this);
            remove.setImageResource(R.drawable.ic_trash);
            remove.setImageTintList(android.content.res.ColorStateList.valueOf(
                    Ui.attrColor(BookmarksActivity.this, R.attr.velaTextMuted)));
            remove.setBackgroundResource(selectableBackground());
            remove.setPadding(Ui.dp(BookmarksActivity.this, 9), Ui.dp(BookmarksActivity.this, 9),
                    Ui.dp(BookmarksActivity.this, 9), Ui.dp(BookmarksActivity.this, 9));
            remove.setContentDescription("Remove bookmark");
            remove.setOnClickListener(v -> {
                db.removeBookmark(item.url);
                refresh();
                Ui.toast(BookmarksActivity.this, "Bookmark removed");
            });
            row.addView(remove, new LinearLayout.LayoutParams(Ui.dp(BookmarksActivity.this, 38), Ui.dp(BookmarksActivity.this, 38)));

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
