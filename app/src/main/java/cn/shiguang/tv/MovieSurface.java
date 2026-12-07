package cn.shiguang.tv;

import android.content.Context;
import android.graphics.*;
import android.media.MediaPlayer;
import android.view.*;
import android.widget.FrameLayout;
import java.util.Map;
import java.io.IOException;

// Let Android apply the container transform. Only correct a residual mismatch
// against the gallery's oriented preview. No frames or previews are persisted.
final class MovieSurface extends FrameLayout {
    interface Events {
        void prepared();
        void ended();
        void error(int what,int extra);
    }
    private final MediaPlayer player=new MediaPlayer();
    private final Events events;
    private final String url;
    private final Map<String,String> headers;
    private final MotionSource motion;
    private SurfaceView direct;
    private RotatingOutput rotated;
    private final VideoSignal signal;
    private final int colorMode;
    private final float previewRatio;
    private boolean released,ready,attached,manual;
    private int degrees,w,h;
    private final int[] reference;
    private static final int N=24;

    MovieSurface(Context c,String url,Map<String,String> headers,MotionSource motion,
                 Bitmap cover,int rotation,VideoSignal signal,int colorMode,Events events){
        super(c);
        this.signal=signal;this.events=events;this.motion=motion;this.url=url;this.headers=headers;
        this.colorMode=colorMode;
        reference=cover==null||cover.isRecycled()?null:pixels(Bitmap.createScaledBitmap(cover,N,N,true));
        previewRatio=cover==null?0:(float)cover.getWidth()/cover.getHeight();
        manual=rotation>=0;degrees=manual?rotation:0;
        setFocusable(false);
        android.util.Log.i("YingjiDisplay","signal="+signal.rotation+","+signal.transfer+" encoded="+signal.width+"x"+signal.height);
        boolean matchColor=reference!=null&&colorMode>0&&(signal.transfer==3||
                (colorMode==2&&(signal.transfer==6||signal.transfer==7)));
        if(degrees!=0||signal.rotation>0||(signal.rotation<0&&previewRatio>0&&previewRatio<.93f)||matchColor)useGpu();
        else useDirect();
    }
    private void useDirect(){
        direct=new SurfaceView(getContext());
        direct.getHolder().addCallback(new SurfaceHolder.Callback(){
            public void surfaceCreated(SurfaceHolder holder){if(!released&&rotated==null)attach(holder.getSurface());}
            public void surfaceChanged(SurfaceHolder holder,int format,int w,int h){}
            public void surfaceDestroyed(SurfaceHolder holder){if(rotated==null&&!released)player.setSurface(null);}
        });
        addView(direct,new LayoutParams(-1,-1,Gravity.CENTER));
    }
    private void useGpu(){
        if(rotated!=null)return;
        rotated=new RotatingOutput(getContext(),signal.transfer,degrees,reference,manual,colorMode,new RotatingOutput.Sink(){
            public void available(Surface output){
                if(released)return;
                attach(output);
                if(direct!=null){removeView(direct);direct=null;}
            }
            public void failed(){
                if(released)return;
                RotatingOutput bad=rotated;rotated=null;
                if(bad!=null){bad.dispose();removeView(bad);}
                degrees=0;fit();if(direct==null)useDirect();
            }
            public void match(int turn){
                if(!released&&!manual&&rotated!=null){degrees=turn;rotated.turn(turn);fit();}
            }
        });
        addView(rotated,new LayoutParams(-1,-1,Gravity.CENTER));
    }
    private static int[] pixels(Bitmap b){
        int[] px=new int[N*N];b.getPixels(px,0,N,0,0,N,N);
        return px;
    }
    static int correction(int[] ref,int[] frame){
        double best=-2,second=-2;int angle=0;
        for(int t=0;t<4;t++){
            double a=0,b=0,aa=0,bb=0,ab=0,n=0;
            for(int y=1;y<N-1;y++)for(int x=1;x<N-1;x++){
                int col=x,row=y;
                for(int k=0;k<t;k++){int tmp=col;col=N-1-row;row=tmp;}
                double p=PreviewColor.gray(frame[y*N+x]),q=PreviewColor.gray(ref[row*N+col]);
                a+=p;b+=q;aa+=p*p;bb+=q*q;ab+=p*q;n++;
            }
            double va=aa-a*a/n,vb=bb-b*b/n;
            if(va<64*n||vb<64*n)return -1;
            double score=(ab-a*b/n)/Math.sqrt(va*vb);
            if(score>best){second=best;best=score;angle=t*90;}else second=Math.max(second,score);
        }
        return best>.80&&best-second>.22?angle:-1;
    }
    void fit(){
        if(released||w<1||h<1||!(getParent() instanceof View))return;
        View p=(View)getParent();
        int pw=p.getWidth(),ph=p.getHeight();
        if(pw<=0||ph<=0)return;
        boolean swap=degrees%180!=0;
        float scale=Math.min((float)(swap?ph:pw)/w,(float)(swap?pw:ph)/h);
        FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)getLayoutParams();
        lp.width=Math.max(1,Math.round((swap?h:w)*scale));lp.height=Math.max(1,Math.round((swap?w:h)*scale));
        lp.gravity=Gravity.CENTER;setLayoutParams(lp);
    }
    int rotate(){
        manual=true;degrees=(degrees+90)%360;useGpu();rotated.turn(degrees);fit();return degrees;
    }
    private void attach(Surface output){
        if(released)return;
        try{
            player.setSurface(output);
            if(attached){
                if(ready&&!player.isPlaying())player.seekTo(player.getCurrentPosition(),MediaPlayer.SEEK_CLOSEST);
                return;
            }
            attached=true;
            player.setOnVideoSizeChangedListener((mp,x,y)->{if(!released&&x>0&&y>0){w=x;h=y;fit();}});
            player.setOnPreparedListener(mp->{
                if(released)return;
                ready=true;w=mp.getVideoWidth();h=mp.getVideoHeight();fit();events.prepared();
            });
            player.setOnCompletionListener(mp->{if(!released)events.ended();});
            player.setOnErrorListener((mp,a,b)->{if(!released)events.error(a,b);return true;});
            if(motion!=null)player.setDataSource(motion);
            else player.setDataSource(getContext(),android.net.Uri.parse(url),headers);
            player.prepareAsync();
        }catch(IOException|RuntimeException e){post(()->{if(!released)events.error(1,-1004);});}
    }
    void start(){if(!released&&ready){setKeepScreenOn(true);player.start();}}
    void pause(){if(!released&&ready){setKeepScreenOn(false);if(player.isPlaying())player.pause();}}
    void stopPlayback(){
        if(released)return;
        released=true;setKeepScreenOn(false);player.release();
        if(rotated!=null)rotated.dispose();
        if(motion!=null)motion.close();
    }
}
