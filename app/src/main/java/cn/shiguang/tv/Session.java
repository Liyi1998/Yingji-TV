package cn.shiguang.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.security.KeyStore;
import java.util.*;
import java.util.concurrent.TimeUnit;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import okhttp3.*;
import org.json.*;

final class Session implements CookieJar {
    private static final String ALIAS="photos-tv-session";
    final String origin;
    final HttpUrl base;
    final OkHttpClient client;
    final FnApi api;
    private final SharedPreferences prefs;
    private final List<Cookie> cookies=new ArrayList<>();
    private boolean persist=false, closed=false;
    static String normalize(String input) {
        String s=input.trim();
        if(!s.contains("://")) s="http://"+s;
        HttpUrl u=HttpUrl.get(s);
        if(!u.username().isEmpty()||!u.password().isEmpty()||!u.encodedPath().equals("/")||u.fragment()!=null||u.query()!=null)
            throw new IllegalArgumentException();
        if(!u.isHttps()&&!u.host().matches("(10\\.|192\\.168\\.|172\\.(1[6-9]|2[0-9]|3[01])\\.)[0-9.]+"))
            throw new IllegalArgumentException();
        return u.toString().substring(0,u.toString().length()-1);
    }
    Session(Context context, String site) {
        prefs=context.getSharedPreferences("session",0);
        origin=normalize(site); base=HttpUrl.get(origin);
        client=new OkHttpClient.Builder().cookieJar(this).followRedirects(false).followSslRedirects(false)
            .connectTimeout(8,TimeUnit.SECONDS).readTimeout(25,TimeUnit.SECONDS)
            .addInterceptor(chain->{
                Request r=chain.request();
                if(!local(r.url())) throw new java.io.IOException("已阻止跨站请求");
                return chain.proceed(r);
            }).build();
        api=new FnApi(client,origin);
    }
    private boolean local(HttpUrl u){return base.host().equals(u.host()) && u.port()==base.port() && base.scheme().equals(u.scheme());}
    @Override public synchronized List<Cookie> loadForRequest(HttpUrl u) {
        List<Cookie> result=new ArrayList<>();
        if(!closed && local(u)) for(Cookie c:cookies) if(c.matches(u)&&c.expiresAt()>System.currentTimeMillis()) result.add(c);
        return result;
    }
    @Override public synchronized void saveFromResponse(HttpUrl u,List<Cookie> received) {
        if(closed||!local(u)) return;
        for(Cookie c:received) {
            cookies.removeIf(old->old.name().equals(c.name()) && old.path().equals(c.path()));
            if(c.expiresAt()>System.currentTimeMillis()) cookies.add(c);
        }
        if(persist) remember();
    }
    private SecretKey key() throws Exception {
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if(store.containsAlias(ALIAS))return (SecretKey)store.getKey(ALIAS,null);
        KeyGenerator gen=KeyGenerator.getInstance("AES","AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
        return gen.generateKey();
    }
    synchronized boolean remember() {
        if(closed)return false;
        try {
            JSONArray arr=new JSONArray();
            for(Cookie c:cookies) arr.put(c.toString());
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE,key());
            cipher.updateAAD(origin.getBytes("UTF-8"));
            String data=Base64.getEncoder().encodeToString(cipher.doFinal(arr.toString().getBytes("UTF-8")));
            prefs.edit().putString("server",origin).putString("iv",Base64.getEncoder().encodeToString(cipher.getIV()))
                .putString("sealed",data).apply();
            persist=true; return true;
        } catch(Exception e){return false;}
    }
    synchronized boolean restore(){
        try {
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Base64.getDecoder().decode(prefs.getString("iv",""))));
            cipher.updateAAD(origin.getBytes("UTF-8"));
            JSONArray a=new JSONArray(new String(cipher.doFinal(Base64.getDecoder().decode(prefs.getString("sealed",""))),"UTF-8"));
            for(int i=0;i<a.length();i++){
                Cookie c=Cookie.parse(base,a.getString(i));
                if(c!=null && c.expiresAt()>System.currentTimeMillis())cookies.add(c);
            }
            persist=!cookies.isEmpty();return persist;
        }catch(Exception e){cookies.clear();return false;}
    }
    synchronized void close(boolean forget){
        closed=true;persist=false;cookies.clear();client.dispatcher().cancelAll();client.connectionPool().evictAll();
        if(forget)prefs.edit().remove("sealed").remove("iv").apply();
    }
}
