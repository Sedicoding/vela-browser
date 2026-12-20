package io.vela.browser.data;

public class BookmarkItem {
    public long id;
    public String title;
    public String url;
    public long createdAt;

    public BookmarkItem() {
    }

    public BookmarkItem(long id, String title, String url, long createdAt) {
        this.id = id;
        this.title = title;
        this.url = url;
        this.createdAt = createdAt;
    }
}
