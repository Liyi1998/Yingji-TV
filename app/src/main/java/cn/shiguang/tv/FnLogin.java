package cn.shiguang.tv;

import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.SecureRandom;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import okhttp3.Cookie;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

/** fnOS desktop authentication. Only the supplied client's CookieJar holds the session. */
public final class FnLogin {
    private FnLogin() {}

    public static void login(OkHttpClient http, String origin, String username,
                             String password, String deviceId) throws Exception {
        HttpUrl base = HttpUrl.get(origin);
        if (!base.username().isEmpty() || !base.password().isEmpty() ||
                !"/".equals(base.encodedPath()) || base.query() != null || base.fragment() != null)
            throw new IOException("请只填飞牛的地址和端口");
        if (username.trim().isEmpty() || password.isEmpty()) throw new IOException("请填写账号和密码");
        String site = base.toString();
        String header = site.substring(0, site.length() - 1);
        String prefix = String.format(Locale.US, "%08x0000000000000000", System.currentTimeMillis() / 1000L);
        String keyId = prefix + "0001", authId = prefix + "0002";
        Exchange exchange = new Exchange(keyId, authId);
        // OkHttp accepts HTTP(S) URLs and upgrades this request to WS(S).
        WebSocket socket = http.newWebSocket(new Request.Builder()
                .url(site + "websocket?type=main").header("Origin", header).build(), exchange);
        try {
            JSONObject pub = exchange.ask(socket, keyId, new JSONObject()
                    .put("reqid", keyId).put("req", "util.crypto.getRSAPub"));
            if (pub.isNull("si") || pub.isNull("pub")) throw new IOException("飞牛没有返回登录公钥");
            JSONObject reply = exchange.ask(socket, authId, encrypt(pub.getString("pub"),
                    new JSONObject().put("reqid", authId).put("req", "user.login")
                            .put("user", username).put("password", password).put("stay", true)
                            .put("deviceType", "Browser").put("deviceName", "Android TV - 映集")
                            .put("did", deviceId).put("ver", 2).put("si", pub.get("si"))));
            if ((reply.optBoolean("isTwofaEnforced") || reply.optBoolean("isBindTwofaSecret"))
                    && !(reply.optBoolean("isBindTwofaSecret") && reply.optBoolean("isTrustedDevice")))
                throw new IOException("此账号需要二次验证，当前电视版尚不支持");
            if (!reply.isNull("ticket") && !reply.optString("ticket").isEmpty()) {
                String body = new JSONObject().put("ticket", reply.getString("ticket")).toString();
                Request req = new Request.Builder().url(site + "app/ticket")
                        .header("Origin", header).header("Referer", site + "login")
                        .post(RequestBody.create(body, MediaType.get("application/json"))).build();
                try (Response res = http.newCall(req).execute()) {
                    if (!res.isSuccessful()) throw new IOException("飞牛会话验证失败（" + res.code() + "）");
                    if (res.headers("Set-Cookie").isEmpty() || http.cookieJar().loadForRequest(
                            HttpUrl.get(site + "p/")).isEmpty())
                        throw new IOException("未收到可用的飞牛会话，请确认地址与 HTTPS 设置");
                }
            } else if (!reply.isNull("token") && !reply.optString("token").isEmpty()) {
                Cookie.Builder token = new Cookie.Builder().name("fnos-token")
                        .value(reply.getString("token")).hostOnlyDomain(base.host()).path("/").httpOnly();
                if (base.isHttps()) token.secure();
                http.cookieJar().saveFromResponse(base, Collections.singletonList(token.build()));
            } else {
                throw new IOException("飞牛未返回登录凭证，请检查系统版本和验证方式");
            }
        } finally {
            socket.cancel();
        }
    }

    private static JSONObject encrypt(String pem, JSONObject data) throws Exception {
        byte[] der = Base64.getDecoder().decode(pem.replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "").replaceAll("\\s+", ""));
        Cipher rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        rsa.init(Cipher.ENCRYPT_MODE, KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der)));
        SecureRandom rng = new SecureRandom();
        byte[] iv = new byte[16], key = new byte[32], plain = data.toString().getBytes(StandardCharsets.UTF_8);
        try {
            rng.nextBytes(iv);
            String alphabet = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";
            for (int i = 0; i < key.length; i++) key[i] = (byte) alphabet.charAt(rng.nextInt(62));
            Cipher aes = Cipher.getInstance("AES/CBC/PKCS5Padding");
            aes.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            Base64.Encoder b64 = Base64.getEncoder();
            return new JSONObject().put("req", "encrypted").put("iv", b64.encodeToString(iv))
                    .put("rsa", b64.encodeToString(rsa.doFinal(key)))
                    .put("aes", b64.encodeToString(aes.doFinal(plain)));
        } finally {
            Arrays.fill(key, (byte) 0);
            Arrays.fill(plain, (byte) 0);
        }
    }

    private static final class Exchange extends WebSocketListener {
        private final String keyId, authId;
        private final ArrayBlockingQueue<Object> responses = new ArrayBlockingQueue<>(4);
        Exchange(String keyId, String authId) { this.keyId = keyId; this.authId = authId; }

        JSONObject ask(WebSocket ws, String id, JSONObject request) throws Exception {
            // OkHttp queues frames until the handshake succeeds.
            if (!ws.send(request.toString())) throw new IOException("飞牛连接已断开");
            Object next = responses.poll(15, TimeUnit.SECONDS);
            if (next == null) throw new IOException("登录超时，请检查飞牛地址及网络");
            if (next instanceof IOException) throw (IOException) next;
            JSONObject result = (JSONObject) next;
            if (!id.equals(result.optString("reqid"))) throw new IOException("飞牛返回了意外的登录响应");
            if (!"succ".equals(result.optString("result"))) {
                int error = result.optInt("errno", result.optInt("code", 0));
                if (error == 131089) throw new IOException("此设备的 IP 已被飞牛暂时限制，请稍后再试");
                String message = id.equals(keyId) ? "飞牛登录服务不可用" : "登录失败，请检查账号和密码";
                throw new IOException(error == 0 ? message : message + "（" + error + "）");
            }
            return result;
        }

        @Override public void onMessage(WebSocket ws, String text) {
            try {
                JSONObject obj = new JSONObject(text);
                String id = obj.optString("reqid");
                if ((keyId.equals(id) || authId.equals(id)) && obj.has("result")
                        && !"doing".equals(obj.optString("result"))) responses.offer(obj);
            } catch (Exception ignored) {
                // Ignore unrelated socket notifications. Never log response material.
            }
        }

        @Override public void onMessage(WebSocket ws, ByteString bytes) { onMessage(ws, bytes.utf8()); }
        @Override public void onFailure(WebSocket ws, Throwable t, Response response) {
            responses.offer(new IOException("无法连接飞牛登录服务，请检查地址、网络和证书"));
        }
        @Override public void onClosing(WebSocket ws, int code, String reason) {
            responses.offer(new IOException("飞牛关闭了登录连接"));
        }
    }
}
