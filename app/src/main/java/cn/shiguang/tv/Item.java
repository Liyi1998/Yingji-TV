package cn.shiguang.tv;
import org.json.JSONObject;
public final class Item {
    public final String id, title, subtitle;
    public final long epochMillis;
    public final boolean album, video;
    public final JSONObject raw;
    public boolean live(){
        if(album||video||raw==null||raw.optInt("isCanPreview",1)==0)return false;
        int type=raw.optInt("isLive",raw.optBoolean("isLive",false)?1:0);
        return type>=1&&type<=5;
    }
    public boolean embedded(){
        if(!live())return false;
        int type=raw.optInt("isLive");
        return (type==2||type==3)&&!"heic".equalsIgnoreCase(raw.optString("fileType").trim())
                &&!title.toLowerCase(java.util.Locale.ROOT).endsWith(".heic");
    }
    public boolean playable(){return video||live();}
    public Item(String id, String title, long epochMillis, boolean album, boolean video, String subtitle, JSONObject raw) {
        this.id=id; this.title=title; this.epochMillis=epochMillis; this.album=album; this.video=video;
        this.subtitle=subtitle; this.raw=raw;
    }
}
