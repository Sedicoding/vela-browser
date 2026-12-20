package io.vela.browser.data;

public class TabItem {
    public long id;
    public String title;
    public String url;
    public boolean incognito;
    public int position;

    public TabItem() {
    }

    public TabItem(String title, String url, boolean incognito, int position) {
        this.title = title;
        this.url = url;
        this.incognito = incognito;
        this.position = position;
    }
}
