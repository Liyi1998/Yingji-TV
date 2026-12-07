package cn.shiguang.tv;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Sparse ISO BMFF probe. Offsets are absolute, including when moov follows mdat. */
final class VideoSignal {
    final int rotation,transfer,width,height;
    static final VideoSignal UNKNOWN=new VideoSignal(-1,0,0,0);
    private VideoSignal(int r,int t,int w,int h){rotation=r;transfer=t;width=w;height=h;}

    static VideoSignal read(OkHttpClient client,String url){
        if(client==null||url==null)return UNKNOWN;
        try{return new Probe(client,url).movie();}
        catch(IOException|RuntimeException e){return UNKNOWN;}
    }

    private static final class Box {
        final long data,end;
        final int type;
        Box(long d,long e,int t){data=d;end=e;type=t;}
    }

    private static final class Probe {
        static final Pattern RANGE=Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)",Pattern.CASE_INSENSITIVE);
        final OkHttpClient client;
        final String url;
        final long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(3000);
        final byte[][] blocks=new byte[3][];
        final long[] offsets=new long[3];
        long length=Long.MAX_VALUE;
        int count,remaining=512*1024,boxes;
        Probe(OkHttpClient base,String url){
            this.url=url;
            client=base.newBuilder().followRedirects(false).followSslRedirects(false)
                    .retryOnConnectionFailure(false).connectTimeout(1200,TimeUnit.MILLISECONDS)
                    .readTimeout(1400,TimeUnit.MILLISECONDS).build();
        }
        int at(long pos)throws IOException{
            if(pos<0||pos>=length)throw new IOException();
            for(int i=0;i<count;i++){
                long n=pos-offsets[i];
                if(n>=0&&n<blocks[i].length)return blocks[i][(int)n]&255;
            }
            long time=deadline-System.nanoTime();
            if(count>=3||time<=0||Thread.currentThread().isInterrupted())throw new IOException();
            int limit=Math.min(remaining,count==0?96*1024:count==1?224*1024:remaining);
            long end=pos+Math.min((long)limit,length-pos)-1;
            Request q=new Request.Builder().url(url).header("Range","bytes="+pos+"-"+end)
                    .header("Accept-Encoding","identity").build();
            okhttp3.Call call=client.newCall(q);
            call.timeout().timeout(time,TimeUnit.NANOSECONDS);
            try(Response res=call.execute()){
                if(res.code()!=206||res.body()==null||!"identity".equalsIgnoreCase(res.header("Content-Encoding","identity"))){
                    call.cancel();throw new IOException();
                }
                Matcher m=RANGE.matcher(res.header("Content-Range",""));
                if(!m.matches()||Long.parseLong(m.group(1))!=pos)throw new IOException();
                long last=Long.parseLong(m.group(2)),total=Long.parseLong(m.group(3));
                if(total<=last||last<pos||last>end||(count>0&&total!=length))throw new IOException();
                length=total;
                byte[] b=new byte[(int)(last-pos+1)];
                InputStream in=res.body().byteStream();
                for(int i=0;i<b.length;){
                    int n=in.read(b,i,b.length-i);
                    if(n<=0)throw new IOException();
                    i+=n;
                }
                remaining-=b.length;offsets[count]=pos;blocks[count++]=b;
                return b[0]&255;
            }
        }
        int u16(long p)throws IOException{return (at(p)<<8)|at(p+1);}
        int word(long p)throws IOException{return (u16(p)<<16)|u16(p+2);}
        Box box(long p,long end)throws IOException{
            if(++boxes>4096||p<0||end-p<8)throw new IOException();
            long n=word(p)&0xffffffffL;
            int type=word(p+4),header=8;
            if(n==1){
                if(end-p<16)throw new IOException();
                n=((long)word(p+8)<<32)|(word(p+12)&0xffffffffL);header=16;
            }else if(n==0)n=end-p;
            if(n<header||n>end-p)throw new IOException();
            return new Box(p+header,p+n,type);
        }
        Box find(long p,long end,int type)throws IOException{
            while(end-p>=8){
                Box b=box(p,end);
                if(b.type==type)return b;
                p=b.end;
            }
            return null;
        }
        Box child(Box parent,int type)throws IOException{
            return parent==null?null:find(parent.data,parent.end,type);
        }
        VideoSignal movie()throws IOException{
            at(0);
            Box moov=find(0,length,0x6d6f6f76);
            if(moov==null)return UNKNOWN;
            for(long p=moov.data;moov.end-p>=8;){
                Box tr=box(p,moov.end);p=tr.end;
                if(tr.type!=0x7472616b)continue;
                Box tk=child(tr,0x746b6864),md=child(tr,0x6d646961),hd=child(md,0x68646c72);
                if(tk==null||hd==null||hd.end-hd.data<12||word(hd.data+8)!=0x76696465)continue;
                int version=at(tk.data);
                long m=tk.data+(version==1?52:40);
                if(version>1||tk.end-m<44)continue;
                int a=word(m),b=word(m+4),c=word(m+12),d=word(m+16);
                int rotation=-1;
                if(b==0&&c==0&&a!=0&&d!=0&&((a<0)==(d<0)))rotation=a>0?0:180;
                if(a==0&&d==0&&b!=0&&c!=0&&((b<0)!=(c<0)))rotation=b>0?90:270;
                int w=u16(m+36),h=u16(m+40),transfer=0;
                try{
                    Box sd=child(child(child(md,0x6d696e66),0x7374626c),0x73747364);
                    if(sd!=null&&sd.end-sd.data>=16&&word(sd.data+4)>0){
                        Box sample=box(sd.data+8,sd.end);
                        if(sample.end-sample.data>=78){
                            int sw=u16(sample.data+24),sh=u16(sample.data+26);
                            if(sw>0&&sh>0){w=sw;h=sh;}
                            Box colr=find(sample.data+78,sample.end,0x636f6c72);
                            if(colr!=null&&colr.end-colr.data>=10){
                                int fmt=word(colr.data);
                                if(fmt==0x6e636c78||fmt==0x6e636c63){
                                    int t=u16(colr.data+6);
                                    transfer=t==18?7:t==16?6:t==1||(t>=4&&t<=15)||t==17?3:0;
                                }
                            }
                        }
                    }
                }catch(IOException ignored){/* Preserve a verified tkhd if the probe budget is exhausted. */}
                return new VideoSignal(rotation,transfer,w,h);
            }
            return UNKNOWN;
        }
    }
}
