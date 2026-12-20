package io.vela.browser.data;

public class HistoryItem {
    public long id;
    public String title;
    public String url;
    public long visitedAt;

    public HistoryItem() {
    }

    public HistoryItem(long id, String title, String url, long visitedAt) {
        this.id = id;
        this.title = title;
        this.url = url;
        this.visitedAt = visitedAt;
    }
}
