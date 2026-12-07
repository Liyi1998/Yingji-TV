package cn.shiguang.tv;
import org.json.JSONObject;
public final class Item {
    public final String id, title, subtitle;
    public final long epochMillis;
    public final boolean album, video;
    public final JSONObject raw;
    public Item(String id, String title, long epochMillis, boolean album, boolean video, String subtitle, JSONObject raw) {
        this.id=id; this.title=title; this.epochMillis=epochMillis; this.album=album; this.video=video;
        this.subtitle=subtitle; this.raw=raw;
    }
}
