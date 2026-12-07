package cn.shiguang.tv;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ThreadLocalRandom;
import okhttp3.Cookie;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Read-only adapter for the fnOS Photos web API. The caller owns the login cookie jar. */
public final class FnApi {
    private static final String API = "/p/api/v1/";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy:MM:dd", Locale.ROOT);
    private final OkHttpClient http;
    private final HttpUrl base;
    private volatile String prefix;
    private volatile List<Day> timeline;
    private final ShareIndex mineIndex = new ShareIndex();
    private final ShareIndex incomingIndex = new ShareIndex();
    private final Object sharedPageLock = new Object();
    private PhotoCursor sharedCursor;

    public static final class ShareUnavailable extends IOException {
        public ShareUnavailable() { super("共享已取消，或当前账号无权查看此相册"); }
    }

    private static final class ShareIndex {
        final Map<String,Item> byId = new LinkedHashMap<>();
        final Set<String> pageKeys = new HashSet<>();
        int next;
        boolean done;
    }

    private static final class PhotoCursor {
        final Item album;
        final String mode;
        final Set<String> seen = new HashSet<>();
        final Set<String> pageKeys = new HashSet<>();
        List<Day> days;
        int rawOffset, next;
        boolean done;
        PhotoCursor(Item album, String mode) {
            this.album = album;
            this.mode = mode;
        }
    }

    public static final class AuthExpired extends IOException {
        public AuthExpired() { super("登录已过期，请重新连接飞牛"); }
    }

    private static final class RejectedQuery extends IOException {
        final int code;
        RejectedQuery(int code) { super("飞牛相册返回错误 " + code); this.code = code; }
    }

    public FnApi(OkHttpClient http, String origin) {
        this.base = HttpUrl.get(origin).resolve("/");
        this.http = http;
    }

    private static String md5(String value) throws Exception {
        byte[] digest = MessageDigest.getInstance("MD5").digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder(32);
        for (byte b : digest) hex.append(Character.forDigit((b >>> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
        return hex.toString();
    }

    // Same GET canonicalization as the Photos /p/ web client. These are public client
    // protocol constants. They supply no credentials or permissions without a session.
    static String signature(String path, Map<String,String> query, String nonce, String timestamp) throws Exception {
        StringBuilder values = new StringBuilder();
        for (Map.Entry<String,String> entry : new TreeMap<>(query).entrySet()) {
            if (values.length() > 0) values.append('&');
            values.append(entry.getKey()).append('=').append(entry.getValue());
        }
        String sign = md5("NDzZTVxnRKP8Z0jXg1VAMonaG8akvh_" + path + "_" + nonce + "_" + timestamp
                + "_" + md5(values.toString()) + "_EAECCF25-80A6-4666-A7C2-A76904A74AB6");
        return "nonce=" + nonce + "&timestamp=" + timestamp + "&sign=" + sign;
    }

    private JSONObject get(String api, String... params) throws Exception {
        String path = API + api;
        HttpUrl.Builder url = base.newBuilder().encodedPath(path);
        Map<String,String> query = new TreeMap<>();
        for (int i = 0; i < params.length; i += 2) {
            if (params[i+1] != null) query.put(params[i], params[i+1]);
        }
        for (Map.Entry<String,String> entry : query.entrySet()) url.addQueryParameter(entry.getKey(), entry.getValue());
        String auth = signature(path, query, Integer.toString(ThreadLocalRandom.current().nextInt(100000, 1000000)),
                Long.toString(System.currentTimeMillis()));
        Request req = new Request.Builder().url(url.build()).header("authx", auth)
                .header("Accept", "application/json").header("Referer", base.resolve("/p/").toString()).build();
        try (Response res = http.newCall(req).execute()) {
            if (res.code() == 401 || res.isRedirect()) throw new AuthExpired();
            if (res.code() == 403 || res.code() == 404) throw new RejectedQuery(res.code());
            if (res.code() == 400 || res.code() == 422) throw new RejectedQuery(res.code());
            if (!res.isSuccessful() || res.body() == null) throw new IOException("相册请求失败，HTTP " + res.code());
            String body = res.body().string().trim();
            if (body.startsWith("<") || body.equals("invalid token")) throw new AuthExpired();
            JSONObject result = new JSONObject(body);
            int code = result.optInt("code", 0);
            if (code == 401) throw new AuthExpired();
            if (code != 0) throw new RejectedQuery(code);
            JSONObject data = result.optJSONObject("data");
            if (data == null && result.has("list")) return result;
            if (data == null) throw new IOException("飞牛相册返回的数据不完整");
            return data;
        }
    }

    private static String field(JSONObject object, String... names) {
        if (object != null) for (String name : names) {
            if (object.isNull(name)) continue;
            String v = object.optString(name, "").trim();
            if (!v.isEmpty()) return v;
        }
        return "";
    }

    private static long epoch(String stamp) {
        try {
            if (stamp.matches("\\d{10,13}")) {
                long n = Long.parseLong(stamp);
                return stamp.length() == 10 ? n * 1000 : n;
            }
            if (stamp.length() >= 19) {
                String iso = stamp.substring(0,10).replace(':','-') + "T" + stamp.substring(11,19);
                return LocalDateTime.parse(iso).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
            }
        } catch (RuntimeException ignored) { }
        return 0;
    }

    private static final class Day {
        final LocalDate date;
        final int count;
        Day(JSONObject o) {
            date = LocalDate.of(o.optInt("year"), o.optInt("month"), o.optInt("day"));
            count = o.optInt("itemCount");
        }
    }

    private List<Day> days(boolean refresh) throws Exception {
        List<Day> cached = timeline;
        if (!refresh && cached != null) return cached;
        JSONArray list = get("gallery/timeline").getJSONArray("list");
        List<Day> result = new ArrayList<>();
        for (int i = 0; i < list.length(); i++) {
            Day day = new Day(list.getJSONObject(i));
            if (day.count > 0) result.add(day);
        }
        result.sort(Comparator.comparing((Day d) -> d.date).reversed());
        timeline = result;
        return result;
    }

    private static Item photo(JSONObject raw) throws IOException {
        String id = field(raw, "id", "photoId");
        if (id.isEmpty()) throw new IOException("飞牛相册未返回照片编号");
        String title = field(raw, "fileName", "name");
        boolean video = "video".equalsIgnoreCase(field(raw, "category"))
                || title.toLowerCase(Locale.ROOT).matches(".*\\.(mp4|m4v|mov|mkv|avi|webm|3gp|ts|m2ts)$");
        long date = epoch(field(raw, "dateTime", "captureTime", "createdAt"));
        String info = "";
        if (video) {
            int seconds = raw.optInt("mediaDuration");
            if (seconds > 0) info = seconds >= 3600
                    ? String.format(Locale.ROOT,"%d:%02d:%02d",seconds/3600,seconds/60%60,seconds%60)
                    : String.format(Locale.ROOT,"%d:%02d",seconds/60,seconds%60);
        }
        return new Item(id, title.isEmpty() ? (video ? "视频" : "照片") : title, date, false, video, info, raw);
    }

    private static List<Item> parsePhotos(JSONArray arr) throws Exception {
        List<Item> result = new ArrayList<>(arr.length());
        for (int i = 0; i < arr.length(); i++) result.add(photo(arr.getJSONObject(i)));
        return result;
    }

    private List<Item> range(Day first, Day last, int skip, int size) throws Exception {
        return parsePhotos(get("gallery/getList",
                "mode", "index",
                "start_time", DATE.format(last.date) + " 00:00:00",
                "end_time", DATE.format(first.date) + " 23:59:59",
                "offset", Integer.toString(skip), "limit", Integer.toString(size)).getJSONArray("list"));
    }

    public List<Item> photos(String albumId, int offset, int limit) throws Exception {
        if (offset < 0 || limit <= 0) throw new IllegalArgumentException("分页参数无效");
        if (albumId != null) {
            return parsePhotos(get("album/photos", "album_id", albumId, "sort_by", "date_time",
                    "sort_direction", "desc", "offset", Integer.toString(offset),
                    "limit", Integer.toString(limit)).getJSONArray("list"));
        }
        List<Day> days = days(offset == 0);
        int start = 0, skip = offset;
        while (start < days.size() && skip >= days.get(start).count) skip -= days.get(start++).count;
        if (start == days.size()) return Collections.emptyList();
        int end = start, available = days.get(start).count - skip;
        while (available < limit && end + 1 < days.size()) available += days.get(++end).count;
        int wanted = Math.min(limit, available);
        // Batch consecutive dates. Some app builds only accept one date per request.
        if (end > start) {
            try {
                List<Item> out = range(days.get(start), days.get(end), skip, wanted);
                if (out.size() == wanted) return out;
            } catch (RejectedQuery ignored) {
                if (ignored.code == 403 || ignored.code == 404) throw ignored;
                // Retry a single day only for rejected parameters, never on network or session errors.
            }
        }
        List<Item> out = new ArrayList<>();
        for (int index = start; index <= end && out.size() < wanted; index++) {
            Day day = days.get(index);
            int count = Math.min(wanted - out.size(), day.count - skip);
            out.addAll(range(day, day, skip, count));
            skip = 0;
        }
        return out;
    }

    public List<Item> albums() throws Exception {
        JSONArray list = get("album/list","sort_direction","desc","sort_by","date_time",
                "offset","0","limit","1000").getJSONArray("list");
        List<Item> out = new ArrayList<>();
        for (int i = 0; i < list.length(); i++) {
            JSONObject row = list.getJSONObject(i);
            String id = field(row, "albumId", "id");
            if (id.isEmpty()) continue;
            int count = row.optInt("photoCount") + row.optInt("videoCount");
            out.add(new Item(id, field(row,"albumName","name"), 0, true, false, count + " 项", row));
        }
        return out;
    }

    // A grant is scoped to the current login. Never use a grant ID, target user ID,
    // owner ID or external share-link token as an album ID.
    private static String grantAlbumId(JSONObject row) {
        String id = field(row, "albumId");
        return id.matches("[1-9][0-9]*") ? id : "";
    }

    private JSONObject shareGet(String endpoint, String... params) throws Exception {
        try {
            return get(endpoint, params);
        } catch (RejectedQuery e) {
            if (e.code == 403 || e.code == 404 || e.code == 4005) throw new ShareUnavailable();
            throw e;
        }
    }

    private static JSONArray shareRows(JSONObject data) throws IOException {
        JSONArray rows = data.optJSONArray("list");
        if (rows != null) return rows;
        if (data.has("list") && data.isNull("list")) return new JSONArray();
        if (data.optInt("total", -1) == 0) return new JSONArray();
        throw new IOException("飞牛没有返回共享相册列表");
    }

    private static int total(JSONObject data) {
        return data.optInt("total", data.optInt("totalCount", -1));
    }

    private static Item grantItem(JSONObject row, String id, boolean mine) {
        String name = field(row, "albumName");
        String owner = field(row, "ownerName");
        int count = row.optInt("photoCount") + row.optInt("videoCount");
        String subtitle = (!mine && !owner.isEmpty() ? owner + " · " : "") + count + " 项";
        return new Item(id, name.isEmpty() ? "未命名相册" : name, 0, true, false, subtitle, row);
    }

    /** The web client requests 1000 grants at a time. Page the distinct albums,
     * not grant rows: an album may be granted through both a user and a group. */
    public List<Item> sharedAlbums(boolean mine, int offset, int limit) throws Exception {
        if (offset < 0 || limit <= 0) throw new IllegalArgumentException("分页参数无效");
        String endpoint = mine ? "album_grant/list_mine" : "album_grant/list_to_me";
        ShareIndex index = mine ? mineIndex : incomingIndex;
        synchronized (index) {
            if (offset == 0) {
                index.byId.clear();
                index.pageKeys.clear();
                index.next = 0;
                index.done = false;
            }
            final int batch = 1000;
            while (!index.done && index.byId.size() < (long) offset + limit) {
                JSONObject data = shareGet(endpoint, "sort_by", "share_mod_time", "sort_direction", "desc",
                        "offset", Integer.toString(index.next), "limit", Integer.toString(batch));
                JSONArray rows = shareRows(data);
                StringBuilder key = new StringBuilder();
                for (int i = 0; i < rows.length(); i++) {
                    JSONObject row = rows.optJSONObject(i);
                    String id = grantAlbumId(row);
                    key.append(id).append(',');
                    if (!id.isEmpty() && !index.byId.containsKey(id)) index.byId.put(id, grantItem(row, id, mine));
                }
                index.next += rows.length();
                int count = total(data);
                index.done = rows.length() == 0 || !index.pageKeys.add(md5(key.toString()))
                        || (count >= 0 ? index.next >= count : rows.length() < batch);
            }
            List<Item> page = new ArrayList<>();
            int i = 0;
            for (Item item : index.byId.values()) {
                if (i++ < offset) continue;
                page.add(item);
                if (page.size() >= limit) break;
            }
            return page;
        }
    }

    private static boolean listed(ShareIndex index, Item album) {
        synchronized (index) { return index.byId.get(album.id) == album; }
    }

    private String checkGrant(Item album) throws Exception {
        if (album == null || !album.album || !grantAlbumId(album.raw).equals(album.id)
                || album.id.isEmpty()) throw new ShareUnavailable();
        boolean mine = listed(mineIndex, album);
        if (!mine && !listed(incomingIndex, album)) throw new ShareUnavailable();
        JSONObject detail = shareGet("album/item", "album_id", album.id,
                "sort_by", "date_time", "sort_direction", "desc");
        if (detail.has("albumId") && !album.id.equals(grantAlbumId(detail))) throw new ShareUnavailable();
        String owner = field(album.raw, "ownerId");
        if (!owner.isEmpty() && detail.has("ownerId") && !owner.equals(field(detail,"ownerId")))
            throw new ShareUnavailable();
        String permission = field(detail, "grantPermission");
        // Individual, group and all-user grants are resolved by the NAS. A contributor
        // can also read. Never infer access by comparing grant target IDs to user IDs.
        if (!mine && !"read".equals(permission) && !"add".equals(permission)) throw new ShareUnavailable();
        JSONArray grants = detail.optJSONArray("grants");
        if (mine && grants != null && grants.length() == 0) throw new ShareUnavailable();
        int category = detail.optInt("category", album.raw.optInt("category"));
        int display = detail.optInt("displayType", album.raw.optInt("displayType"));
        return category == 1 ? "baby" : display == 1 ? "normal" : "flat";
    }

    private List<Day> sharedDays(String id, boolean baby) throws Exception {
        JSONObject timeline = baby ? shareGet("album/baby/timeline", "albumId", id)
                : shareGet("album/normal/timeline", "albumId", id,
                        "sortBy", "date_time", "sortDirection", "desc");
        JSONArray rows = shareRows(timeline);
        List<Day> result = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            Day day = new Day(rows.getJSONObject(i));
            if (day.count > 0) result.add(day);
        }
        result.sort(Comparator.comparing((Day d) -> d.date).reversed());
        return result;
    }

    private JSONArray sharedBatch(PhotoCursor cursor, int size) throws Exception {
        if (size < 1) throw new IOException("共享相册分页数量无效");
        String id = cursor.album.id;
        if ("flat".equals(cursor.mode)) {
            JSONObject data = shareGet("album/photos", "album_id", id, "sort_by", "date_time",
                    "sort_direction", "desc", "offset", Integer.toString(cursor.rawOffset),
                    "limit", Integer.toString(size));
            JSONArray rows = shareRows(data);
            int count = total(data);
            cursor.done = count >= 0 ? cursor.rawOffset + rows.length() >= count : rows.length() < size;
            return rows;
        }
        boolean baby = "baby".equals(cursor.mode);
        if (cursor.days == null) cursor.days = sharedDays(id, baby);
        int skip = cursor.rawOffset;
        for (Day day : cursor.days) {
            if (skip >= day.count) {
                skip -= day.count;
                continue;
            }
            String date = DATE.format(day.date);
            int take = Math.max(1, Math.min(size, day.count - skip));
            JSONArray page = shareRows(shareGet("album/" + cursor.mode + "/getList", "albumId", id,
                    "startTime", date + " 00:00:00", "endTime", date + " 23:59:59",
                    "sortDirection", baby ? null : "desc", "offset", Integer.toString(skip),
                    "limit", Integer.toString(take)));
            if (page.length() > 0) return page;
            // A day's count may be stale. Continue at the next date, never the personal gallery.
            cursor.rawOffset += day.count - skip;
            skip = 0;
        }
        return new JSONArray();
    }

    /** Recheck the grant on every page. A denied request never falls back to the gallery. */
    public List<Item> sharedPhotos(Item album, int offset, int limit) throws Exception {
        if (offset < 0 || limit <= 0) throw new IllegalArgumentException("分页参数无效");
        synchronized (sharedPageLock) {
            String mode = checkGrant(album);
            PhotoCursor cursor = sharedCursor;
            if (offset == 0 || cursor == null || cursor.album != album || !cursor.mode.equals(mode)
                    || cursor.next != offset) cursor = new PhotoCursor(album, mode);
            // Discard partial pagination state on failure. Retrying must not skip any items.
            sharedCursor = null;
            List<Item> out = new ArrayList<>();
            while (!cursor.done && out.size() < limit) {
                // next is an absolute item index, out.size() belongs to this page only.
                // Don't subtract already delivered items twice when crossing dates.
                int remaining = limit - out.size();
                int ask = cursor.next < offset ? Math.min(1000, offset - cursor.next) : Math.min(1000, remaining);
                JSONArray rows = sharedBatch(cursor, ask);
                if (rows.length() == 0) { cursor.done = true; break; }
                StringBuilder pageKey = new StringBuilder();
                for (int i = 0; i < rows.length(); i++) {
                    Item item = photo(rows.getJSONObject(i));
                    pageKey.append(item.id).append(',');
                    cursor.rawOffset++;
                    if (!cursor.seen.add(item.id)) continue;
                    cursor.next++;
                    if (cursor.next <= offset) continue;
                    out.add(item);
                    if (out.size() == limit) break;
                }
                if ("flat".equals(mode) && !cursor.pageKeys.add(md5(pageKey.toString()))) cursor.done = true;
            }
            sharedCursor = cursor;
            return out;
        }
    }

    private HttpUrl local(String url) throws IOException {
        HttpUrl dest = url.isEmpty() ? null : base.resolve("/p/").resolve(url);
        if (dest == null || !dest.host().equals(base.host()) || dest.port() != base.port()
                || !dest.scheme().equals(base.scheme()) || !dest.username().isEmpty()
                || !dest.password().isEmpty()) throw new IOException("媒体地址不属于当前飞牛");
        return dest;
    }

    private synchronized String prefix() throws Exception {
        if (prefix == null) {
            String value = field(get("server/sys_info"), "thumbnailUrlPrefix");
            if (value.isEmpty()) throw new IOException("飞牛未返回图片地址");
            prefix = value.endsWith("/") ? value : value + "/";
        }
        return prefix;
    }

    private static JSONObject thumbnails(Item item) {
        JSONObject extra = item.raw.optJSONObject("additional");
        return extra == null ? null : extra.optJSONObject("thumbnail");
    }

    private HttpUrl imageUrl(Item item, boolean large) throws Exception {
        String url = item.album ? field(item.raw,"posterUrl") : large
                ? field(thumbnails(item),"mUrl","originalUrl","sUrl")
                : field(thumbnails(item),"sUrl","xsUrl","mUrl","xxsUrl");
        if (!url.isEmpty()) return local(url);
        String id = item.album ? field(item.raw,"coverId") : item.id;
        String uuid = field(item.raw, item.album ? "coverUUID" : "photoUUID","uuid");
        if (id.isEmpty() || uuid.isEmpty()) throw new IOException("暂无缩略图");
        return local(prefix() + "p/t/").newBuilder().addPathSegment(id)
                .addPathSegment(large ? "m" : "s").addPathSegment(uuid).build();
    }

    public Response image(Item item, boolean large) throws Exception {
        Request request = new Request.Builder().url(imageUrl(item,large)).build();
        Response result = http.newCall(request).execute();
        if (result.code() == 401 || result.isRedirect()) {
            result.close();
            throw new AuthExpired();
        }
        return result;
    }

    MotionSource motionSource(Item item) throws Exception {
        if(!item.embedded())return null;
        String url=field(thumbnails(item),"originalUrl");
        String uuid=field(item.raw,"photoUUID","uuid");
        if(url.isEmpty()&&uuid.isEmpty())throw new IOException("没有实况原图");
        HttpUrl origin=url.isEmpty()?local(prefix()+"p/t/").newBuilder().addPathSegment(item.id)
                .addPathSegment("o").addPathSegment(uuid).build():local(url);
        try(Response response=http.newCall(new Request.Builder().url(origin).build()).execute()){
            if(!response.isSuccessful()||response.body()==null)throw new IOException("无法读取实况原图");
            return MotionSource.read(response.body().byteStream(),response.body().contentLength());
        }
    }
    public String videoUrl(Item item) throws Exception {
        String url = item.live()?field(thumbnails(item), "videoUrl"):"";
        return !url.isEmpty() ? local(url).toString()
                : local(prefix() + "v/").newBuilder().addPathSegment(item.id).build().toString();
    }

    public Map<String,String> videoHeaders(Item item) throws Exception {
        HttpUrl url = HttpUrl.get(videoUrl(item));
        List<String> values = new ArrayList<>();
        for (Cookie c : http.cookieJar().loadForRequest(url)) if (c.matches(url)) values.add(c.name() + "=" + c.value());
        Map<String,String> result = new HashMap<>();
        if (!values.isEmpty()) result.put("Cookie", String.join("; ", values));
        result.put("Referer", base.resolve("/p/").toString());
        result.put("android-allow-cross-domain-redirect", "0");
        return result;
    }
}
