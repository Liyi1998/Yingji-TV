package cn.shiguang.tv;

import android.content.Context;
import android.graphics.*;
import android.util.LruCache;
import android.widget.ImageView;
import androidx.exifinterface.media.ExifInterface;
import java.util.concurrent.*;
import java.io.*;
import okhttp3.Response;

final class Pictures {
    private final Context context;
    private final LruCache<String,Bitmap> memory=new LruCache<String,Bitmap>((int)Math.min(Runtime.getRuntime().maxMemory()/6,32L*1024*1024)){
        protected int sizeOf(String k,Bitmap b){return b.getAllocationByteCount();}
    };
    private final ExecutorService thumbs=Executors.newFixedThreadPool(4), large=Executors.newFixedThreadPool(2);
    Pictures(Context c){context=c.getApplicationContext();}
    void stop(){thumbs.shutdownNow();large.shutdownNow();memory.evictAll();}
    static String key(Item i){return (i.album?"a":"p")+i.id;}
    Bitmap preview(Item item){return memory.get(key(item));}
    void load(ImageView target,Item item,Session session,boolean big,Runnable success,Runnable fail){
        Object token=new Object();target.setTag(token);
        Bitmap cached=memory.get(key(item));target.setImageBitmap(cached);
        if(cached!=null&&!big){if(success!=null)success.run();return;}
        (big?large:thumbs).execute(()->{
            try {
                if(target.getTag()!=token)return;
                byte[] bytes;
                if(session==null) {
                    try(InputStream in=context.getAssets().open("demo/"+item.id)){bytes=read(in,12*1024*1024);}
                }else{
                    try(Response r=session.api.image(item,big)){
                        if(!r.isSuccessful()||r.body()==null)throw new IOException();
                        bytes=read(r.body().byteStream(),(big?32:6)*1024*1024);
                    }
                }
                if(target.getTag()!=token)return;
                Bitmap image=decode(bytes,big);
                if(!big&&!thumbs.isShutdown())memory.put(key(item),image);
                target.post(()->{if(target.getTag()==token){target.setImageBitmap(image);if(success!=null)success.run();}});
            }catch(Exception|OutOfMemoryError e){
                target.post(()->{if(target.getTag()==token&&fail!=null)fail.run();});
            }
        });
    }
    static byte[] read(InputStream in,int max)throws IOException{
        ByteArrayOutputStream buf=new ByteArrayOutputStream(32768);
        byte[] block=new byte[32768];int n;
        while((n=in.read(block))!=-1){if(buf.size()+n>max)throw new IOException();buf.write(block,0,n);}
        return buf.toByteArray();
    }
    static Bitmap decode(byte[] bytes,boolean big)throws IOException{
        BitmapFactory.Options opt=new BitmapFactory.Options();
        opt.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(bytes,0,bytes.length,opt);
        if(opt.outWidth<1||opt.outHeight<1)throw new IOException();
        int s=1;
        while((long)(opt.outWidth/s)*(opt.outHeight/s)>(big?6500000:350000))s*=2;
        opt.inSampleSize=s;opt.inJustDecodeBounds=false;
        Bitmap b=BitmapFactory.decodeByteArray(bytes,0,bytes.length,opt);
        if(b==null)throw new IOException();
        try{
            ExifInterface e=new ExifInterface(new ByteArrayInputStream(bytes));
            if(e.getRotationDegrees()!=0||e.isFlipped()){
                Matrix matrix=new Matrix();if(e.isFlipped())matrix.postScale(-1,1);matrix.postRotate(e.getRotationDegrees());
                return Bitmap.createBitmap(b,0,0,b.getWidth(),b.getHeight(),matrix,true);
            }
        }catch(IOException ignored){}
        return b;
    }
}
